package cn.normanclub.business;

import java.text.Normalizer;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import cn.normanclub.common.ApiException;
import cn.normanclub.common.Inputs;
import cn.normanclub.common.ServiceText;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import cn.normanclub.wallet.PayeeQrImage;
import cn.normanclub.wallet.WalletMapper;
import static cn.normanclub.common.ApiException.require;

@Service
public class MemberEnrollmentService {
    private final CatalogMapper catalog;
    private final WalletMapper wallet;
    private final Crypto crypto;
    private final Clock clock;
    private final AuditService audit;

    public MemberEnrollmentService(CatalogMapper catalog, WalletMapper wallet, Crypto crypto, Clock clock, AuditService audit) {
        this.catalog = catalog;
        this.wallet = wallet;
        this.crypto = crypto;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional(readOnly=true)
    public Map<String,Object> get(Actor actor) {
        actor.user();
        var profile = catalog.byUser(actor.id());
        require(profile != null,404,"用户档案不存在");
        var enrollment = catalog.enrollment(profile.id);
        return Rows.map("clubs",catalog.activeClubs(),"userId",actor.id(),"memberNickname",enrollment == null ? null : profile.name,
                "memberPhone",enrollment == null || enrollment.phoneCipher == null ? null : crypto.decrypt(enrollment.phoneCipher),
                "qrConfigured",walletEligible(profile) && wallet.hasWechatPayeeQr(profile.id));
    }

    // Called inside the application transaction, after taking the service_profile lock.
    void register(Actor actor, Rows.Profile profile, Inputs input) {
        var prior = catalog.enrollment(profile.id);
        if (prior == null) {
            String gender = input.has("gender") ? input.text("gender",1,8) : "male";
            require(gender.equals("male") || gender.equals("female"),400,"请选择有效性别");
            String name = input.optional("memberNickname",32).strip();
            ServiceText.check(name);
            require(!name.isBlank() && name.codePoints().noneMatch(Character::isISOControl),400,"请填写入驻昵称");
            String key = Crypto.sha256(Normalizer.normalize(name, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT));
            String phone = encryptedPhone(input);
            try {
                catalog.enroll(profile.id,key,phone);
            } catch (DuplicateKeyException conflict) {
                throw new ApiException(409,"入驻昵称已被占用");
            }
            profile.name = name;
            profile.gender = gender;
            catalog.setInitialMemberProfile(profile.id,name,gender);
        } else {
            require(!input.has("gender") || input.text("gender",1,8).equals(profile.gender),409,"后续申请沿用公开资料中的性别");
            require(!input.has("memberNickname") || profile.name.equals(input.text("memberNickname",1,60)),409,"入驻昵称提交后不可修改");
            if (prior.phoneCipher == null) catalog.completeEnrollmentPhone(profile.id, encryptedPhone(input));
            else require(!input.has("memberPhone") || crypto.decrypt(prior.phoneCipher).equals(input.optional("memberPhone",11)),
                    409,"后续申请请复用入驻手机号");
        }
    }

    private String encryptedPhone(Inputs input) {
        String phone = input.optional("memberPhone",11);
        require(phone.matches("1[3-9][0-9]{9}"),400,"请填写正确的入驻手机号");
        return crypto.encrypt(phone);
    }

    @Transactional
    public Map<String,Object> saveQr(Actor actor, Map<String,Object> body) {
        actor.user();
        var input = new Inputs(body,"expectedUserId","qrCode");
        require(actor.id().equals(input.text("expectedUserId",1,48)),409,"登录账号已变化，请重新打开钱包");
        var profile = catalog.lockProfile(actor.playerId());
        require(profile != null && actor.id().equals(profile.userId) && catalog.activeAccount(actor.id()) > 0,403,"当前账号不可用");
        require(walletEligible(profile),403,"仅通过考核或仍有待结算报酬的成员可以维护收款码");
        replaceQr(actor,profile,input);
        return get(actor);
    }

    private boolean qualified(Rows.Profile profile) {
        return profile.approved && !catalog.qualifications(profile.id).isEmpty();
    }

    private boolean walletEligible(Rows.Profile profile) {
        return qualified(profile) || wallet.hasWalletObligations(profile.id);
    }

    private void replaceQr(Actor actor, Rows.Profile profile, Inputs input) {
        byte[] image = PayeeQrImage.decode(input.text("qrCode",0,PayeeQrImage.MAX_TEXT));
        wallet.replacePayeeQr(profile.id,image,actor.id(),clock.millis());
        audit.record(actor.name(),image == null ? "移除本人收款码" : "更新本人收款码",profile.id,"我的钱包");
    }
}
