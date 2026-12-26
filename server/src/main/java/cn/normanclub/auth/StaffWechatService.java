package cn.normanclub.auth;

import cn.normanclub.auth.AuthMapper.Staff;
import cn.normanclub.auth.StaffWechatMapper.Flow;
import cn.normanclub.business.AuditService;
import cn.normanclub.common.ApiException;
import cn.normanclub.security.AbuseService;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import static cn.normanclub.common.ApiException.require;

/** The QR contains a scan ticket only. Only the issuing ops browser can finish a request. */
@Service
class StaffWechatService {
    static final int TTL = 120;
    static final String PHONE_PAGE = "/mobile/static/staff-wechat/confirm.html";
    private static final String EXPIRED = "二维码已失效，请在电脑上刷新后重试";
    private static final String TAKEN = "该微信已绑定管理账号，请先在原账号解绑";
    private final AuthMapper accounts;
    private final StaffWechatMapper flows;
    private final AuthService auth;
    private final WechatLoginConfig wechat;
    private final WechatLoginProvider provider;
    private final Clock clock;
    private final PasswordEncoder passwords;
    private final AbuseService abuse;
    private final AuditService audit;
    private final Crypto crypto;
    private final TransactionTemplate tx;

    StaffWechatService(AuthMapper accounts, StaffWechatMapper flows, AuthService auth, WechatLoginConfig wechat,
            WechatLoginProvider provider, Clock clock, PasswordEncoder passwords, AbuseService abuse,
            AuditService audit, Crypto crypto, PlatformTransactionManager manager) {
        this.accounts = accounts;
        this.flows = flows;
        this.auth = auth;
        this.wechat = wechat;
        this.provider = provider;
        this.clock = clock;
        this.passwords = passwords;
        this.abuse = abuse;
        this.audit = audit;
        this.crypto = crypto;
        this.tx = new TransactionTemplate(manager);
    }

    record Start(String ticket, String url, int expiresIn) {}
    record Approval(String proof, String workspace, String operation, String account, String club, String device, String host) {}
    record Result(String status, AuthService.Login login) {}

    boolean bound(Actor actor) {
        Staff current = actor != null && actor.staff() ? accounts.staff(actor.id()) : null;
        return current != null && current.wechatSubjectHash != null;
    }

    private void checkRole(Staff staff, String workspace) {
        require(AuthService.enabled(staff), 403, "管理账号不可用");
        if ("official".equals(workspace))
            require("admin".equals(staff.role) && Actor.OFFICIAL.equals(staff.clubId), 403, "此账号没有官方管理权限");
    }

    private Staff verifyOwner(Actor actor, String password, String ip) {
        require(actor != null && actor.staff() && !actor.bearer(), 403, "请登录管理后台");
        abuse.limit("staff-wx-password", actor.id(), 8, 300_000);
        Staff current = accounts.staff(actor.id());
        if (!AuthService.enabled(current) || password.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(password, current.passwordHash)) {
            abuse.loginFailed(ip);
            throw new ApiException(403, "管理密码不正确");
        }
        Staff locked = accounts.lockStaff(actor.id());
        require(AuthService.enabled(locked) && Crypto.equal(locked.passwordHash, current.passwordHash), 403, "请重新登录");
        checkSession(actor.id(), actor.tokenHash());
        return locked;
    }

    private void checkSession(String staffId, String hash) {
        var s = accounts.lockSession(hash);
        long now = clock.millis();
        require(s != null && staffId.equals(s.accountId) && "staff".equals(s.audience) && !s.bearer
            && s.expiresAt > now && now - s.lastSeenAt <= 1_800_000, 403, "原管理会话已失效，请重新登录");
    }

    @Transactional
    public Start start(String site, String workspace, String device, String browser, Actor actor, String password, String ip) {
        abuse.limit("staff-wx-start", ip, 30, 60_000);
        var f = new Flow();
        if (password != null) {
            Staff staff = verifyOwner(actor, password, ip);
            checkRole(staff, workspace);
            f.staffId = staff.id;
            f.bindingId = staff.wechatBindingId;
            f.sessionHash = actor.tokenHash();
        } else {
            require(actor == null, 409, "当前浏览器已登录，请刷新页面");
        }
        String ticket = Crypto.token();
        f.ticketHash = Crypto.sha256(ticket);
        f.desktopHash = Crypto.sha256(browser);
        f.siteOrigin = site;
        f.workspace = workspace;
        f.deviceLabel = device;
        f.expiresAt = clock.millis() + TTL * 1000L;
        flows.create(f);
        return new Start(ticket, site + PHONE_PAGE + "#" + ticket, TTL);
    }

    @Transactional
    public void unbind(Actor actor, String password, String ip) {
        Staff staff = verifyOwner(actor, password, ip);
        require(staff.wechatSubjectHash != null, 409, "当前账号尚未绑定微信");
        flows.change(staff.id, null, null);
        flows.revokeOthers(staff.id, actor.tokenHash());
        audit.record(staff.name, "解绑管理微信", staff.id, "已撤销其他管理会话");
    }

    String authorize(String site, String ticket, String phone) {
        String state = Crypto.id("");
        require(flows.authorize(site, Crypto.sha256(ticket), Crypto.sha256(state), Crypto.sha256(phone), clock.millis()) == 1,
            410, EXPIRED);
        return wechat.h5Authorization(site + PHONE_PAGE, "snsapi_base", state);
    }

    Approval identify(String site, String phone, String state, String code) {
        String phoneHash = Crypto.sha256(phone);
        require(flows.consumeState(site, Crypto.sha256(state), phoneHash, clock.millis()) == 1, 410, EXPIRED);
        String subject = crypto.digest("staff-wechat\n" + wechat.h5.id() + "\n" + provider.h5(code));
        return tx.execute(status -> {
            Flow f = flows.phone(site, phoneHash, "pending", clock.millis());
            require(f != null, 410, EXPIRED);
            String owner = flows.owner(subject);
            if (f.binding()) {
                require(owner == null, 409, f.staffId.equals(owner) ? "已绑定此微信，无需重复操作" : TAKEN);
            } else {
                require(owner != null, 403, "该微信未绑定管理账号，请先在电脑使用账号密码登录并绑定");
                f.staffId = owner;
            }
            Staff staff = accounts.lockStaff(f.staffId);
            checkRole(staff, f.workspace);
            if (f.binding()) {
                checkBinding(f, staff);
            } else {
                require(Crypto.equal(subject, staff.wechatSubjectHash), 410, EXPIRED);
                f.bindingId = staff.wechatBindingId;
            }
            String proof = Crypto.token();
            flows.scanned(f.ticketHash, Crypto.sha256(phone + proof), staff.id, f.bindingId, subject);
            String operation = !f.binding() ? "登录" : f.bindingId == null ? "绑定微信" : "更换微信";
            return new Approval(proof, f.workspace, operation, staff.name, staff.clubName, f.deviceLabel,
                site.replace("https://www.", "ops."));
        });
    }

    private void checkBinding(Flow f, Staff staff) {
        require(Objects.equals(f.bindingId, staff.wechatBindingId), 410, EXPIRED);
        checkSession(f.staffId, f.sessionHash);
    }

    @Transactional
    public Map<String,String> decide(String site, String phone, String proof, boolean approve) {
        Flow f = flows.phone(site, Crypto.sha256(phone + proof), "scanned", clock.millis());
        require(f != null, 410, EXPIRED);
        String pairing = approve && f.binding() ? Crypto.otp() : null;
        flows.decide(f.ticketHash, approve ? "approved" : "cancelled",
            pairing == null ? null : crypto.digest(f.ticketHash + pairing));
        return pairing == null ? Map.of() : Map.of("pairingCode", pairing);
    }

    // Lock the request before issuing a session or changing a binding. Never serialize Login to the phone.
    @Transactional
    public Result desktop(String site, String workspace, String ticket, String browser, Actor actor, boolean cancel, String pairing) {
        Flow f = flows.desktop(site, Crypto.sha256(ticket), Crypto.sha256(browser), clock.millis());
        require(f != null && workspace.equals(f.workspace), 410, EXPIRED);
        if (cancel || "cancelled".equals(f.phase)) {
            flows.consume(f.ticketHash, clock.millis());
            return new Result("cancelled", null);
        }
        if (f.binding()) {
            require(actor != null && actor.staff() && Crypto.equal(f.sessionHash, actor.tokenHash())
                && f.staffId.equals(actor.id()), 403, "请使用原管理会话完成绑定");
        } else {
            require(actor == null && pairing == null, 409, "请刷新页面重新登录");
        }
        if (!"approved".equals(f.phase)) return new Result(f.phase, null);
        Staff staff = accounts.lockStaff(f.staffId);
        checkRole(staff, f.workspace);
        if (!f.binding()) {
            require(Crypto.equal(f.bindingId, staff.wechatBindingId) && Crypto.equal(f.subjectHash, staff.wechatSubjectHash)
                && flows.consume(f.ticketHash, clock.millis()) == 1, 410, EXPIRED);
            return new Result("authenticated", auth.issueStaff(staff, "微信扫码确认登录"));
        }
        checkBinding(f, staff);
        if (pairing == null) return new Result("pairing", null);
        abuse.limit("staff-wx-pair", f.ticketHash, 5, TTL * 1000L);
        require(flows.pair(f.ticketHash, crypto.digest(f.ticketHash + pairing), clock.millis()) == 1, 400, "配对码错误或已失效");
        try {
            flows.change(staff.id, f.subjectHash, Crypto.id("wx_"));
        } catch (DuplicateKeyException duplicate) {
            throw new ApiException(409, TAKEN);
        }
        flows.revokeOthers(staff.id, actor.tokenHash());
        audit.record(staff.name, f.bindingId == null ? "绑定管理微信" : "换绑管理微信", staff.id, "微信扫码及配对验证成功");
        return new Result("bound", null);
    }
}
