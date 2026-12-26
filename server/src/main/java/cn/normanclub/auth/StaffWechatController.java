package cn.normanclub.auth;

import cn.normanclub.common.ApiException;
import cn.normanclub.common.ApiResponse;
import cn.normanclub.common.Inputs;
import cn.normanclub.config.ClubConfig;
import cn.normanclub.config.H5Site;
import cn.normanclub.security.AbuseService;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import static cn.normanclub.common.ApiException.require;

@RestController
@RequestMapping("/v1/auth")
class StaffWechatController {
    private static final String DESKTOP = "__Host-jm-staff-";
    private static final String PHONE = "__Host-jm-wx-scan";
    private final StaffWechatService service;
    private final ClubConfig config;
    private final WechatLoginConfig wechat;
    private final AuthController cookies;
    private final AbuseService abuse;

    StaffWechatController(StaffWechatService service, ClubConfig config, WechatLoginConfig wechat,
            AuthController cookies, AbuseService abuse) {
        this.service = service;
        this.config = config;
        this.wechat = wechat;
        this.cookies = cookies;
        this.abuse = abuse;
    }

    private static void sameOrigin(HttpServletRequest r) {
        String site = r.getHeader("Sec-Fetch-Site");
        require(("https://" + r.getServerName()).equals(r.getHeader("Origin"))
            && (site == null || "same-origin".equals(site)) && "h5".equals(r.getHeader("X-Client-Type"))
            && r.getHeader("Authorization") == null, 403, "请在原页面操作");
    }

    private String ops(HttpServletRequest r) {
        sameOrigin(r);
        String site = config.staffWechatSite(r.getServerName(), wechat.h5Origin);
        require("staff".equals(r.getHeader("X-Session-Audience")) && site != null, 403, "仅限管理后台操作");
        require(wechat.h5.enabled(), 503, "暂未开放扫码，请使用账号密码登录");
        return site;
    }

    private String mobile(HttpServletRequest r) {
        sameOrigin(r);
        H5Site site = H5Site.current(r);
        String origin = site.originOr(wechat.h5Origin);
        String agent = r.getHeader("User-Agent");
        require(wechat.h5.enabled() && site.wechat() && origin.equals(r.getHeader("Origin"))
            && "user".equals(r.getHeader("X-Session-Audience")) && agent != null
            && agent.toLowerCase(Locale.ROOT).contains("micromessenger"), 403, "请使用微信扫一扫");
        abuse.limit("staff-wx-mobile", abuse.ip(r), 90, 60_000);
        return origin;
    }

    private static void cookie(HttpServletResponse response, String name, String value) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value).httpOnly(true)
            .secure(true).sameSite(name.equals(PHONE) ? "Lax" : "Strict").path("/")
            .maxAge(value.isEmpty() ? 0 : StaffWechatService.TTL).build().toString());
    }

    private static String browser(HttpServletRequest r, String name) {
        if (r.getCookies() != null) for (Cookie c : r.getCookies())
            if (name.equals(c.getName()) && c.getValue().matches("[A-Za-z0-9_-]{43}")) return c.getValue();
        throw new ApiException(410, "二维码已失效，请在电脑上刷新后重试");
    }

    private static String workspace(Inputs in) {
        String value = in.text("workspace", 4, 8);
        require(Set.of("official","club").contains(value), 400, "管理后台无效");
        return value;
    }

    private static String device(String agent) {
        if (agent == null) return "浏览器";
        String os = agent.contains("Windows") ? "Windows" : agent.contains("Android") ? "Android" :
            agent.contains("iPhone") || agent.contains("iPad") ? "iOS" : agent.contains("Macintosh") ? "macOS" :
            agent.contains("Linux") ? "Linux" : "其他设备";
        String app = agent.contains("Edg/") ? "Edge" : agent.contains("Chrome/") ? "Chrome" :
            agent.contains("Firefox/") ? "Firefox" : agent.contains("Safari/") ? "Safari" : "浏览器";
        return os + " · " + app;
    }

    @GetMapping("/staff/wechat/status")
    ApiResponse<?> status(@AuthenticationPrincipal Actor actor, HttpServletRequest r) {
        boolean enabled = wechat.h5.enabled() && "staff".equals(r.getHeader("X-Session-Audience"))
            && config.staffWechatSite(r.getServerName(), wechat.h5Origin) != null;
        return ApiResponse.ok(Map.of("enabled", enabled, "bound", enabled && service.bound(actor)), r);
    }

    @PostMapping({"/staff/wechat/start", "/staff/wechat/bind"})
    ApiResponse<?> start(@AuthenticationPrincipal Actor actor, @RequestBody Map<String,Object> body,
            HttpServletRequest r, HttpServletResponse response) {
        String site = ops(r);
        boolean binding = r.getRequestURI().endsWith("/bind");
        Inputs in = binding ? new Inputs(body, "workspace", "password") : new Inputs(body, "workspace");
        String workspace = workspace(in);
        String secret = Crypto.token();
        var result = service.start(site, workspace, device(r.getHeader("User-Agent")), secret, actor,
            binding ? in.secret("password", 1, 72) : null, abuse.ip(r));
        cookie(response, DESKTOP + workspace, secret);
        return ApiResponse.ok(result, r);
    }

    @PostMapping("/staff/wechat/unbind")
    ApiResponse<?> unbind(@AuthenticationPrincipal Actor actor, @RequestBody Map<String,Object> body, HttpServletRequest r) {
        ops(r);
        service.unbind(actor, new Inputs(body,"password").secret("password",1,72), abuse.ip(r));
        return ApiResponse.ok(null, r);
    }

    @PostMapping({"/staff/wechat/poll", "/staff/wechat/pair", "/staff/wechat/cancel"})
    ApiResponse<?> desktop(@AuthenticationPrincipal Actor actor, @RequestBody Map<String,Object> body,
            HttpServletRequest r, HttpServletResponse response) {
        String site = ops(r);
        boolean pair = r.getRequestURI().endsWith("/pair");
        Inputs in = pair ? new Inputs(body,"workspace","ticket","pairingCode") : new Inputs(body,"workspace","ticket");
        String workspace = workspace(in);
        var result = service.desktop(site, workspace, in.text("ticket",43,43), browser(r, DESKTOP + workspace), actor,
            r.getRequestURI().endsWith("/cancel"), pair ? in.text("pairingCode",6,6) : null);
        if (result.login() != null) {
            cookies.cookies(result.login(), response);
            return ApiResponse.ok(Map.of("status",result.status(),"session",result.login().session()),r);
        }
        return ApiResponse.ok(Map.of("status",result.status()),r);
    }

    @PostMapping("/wechat/h5/staff/authorize")
    ApiResponse<?> authorize(@RequestBody Map<String,Object> body, HttpServletRequest r, HttpServletResponse response) {
        String site = mobile(r);
        String secret = Crypto.token();
        String url = service.authorize(site, new Inputs(body,"ticket").text("ticket",43,43), secret);
        cookie(response, PHONE, secret);
        return ApiResponse.ok(Map.of("url",url),r);
    }

    @PostMapping("/wechat/h5/staff/identify")
    ApiResponse<?> identify(@RequestBody Map<String,Object> body, HttpServletRequest r) {
        String site = mobile(r);
        Inputs in = new Inputs(body,"state","code");
        return ApiResponse.ok(service.identify(site, browser(r,PHONE), in.text("state",32,32), in.text("code",1,256)),r);
    }

    @PostMapping("/wechat/h5/staff/decision")
    ApiResponse<?> decision(@RequestBody Map<String,Object> body, HttpServletRequest r, HttpServletResponse response) {
        String site = mobile(r);
        Inputs in = new Inputs(body,"proof","approve");
        var result = service.decide(site, browser(r,PHONE), in.text("proof",43,43), in.bool("approve"));
        cookie(response, PHONE, "");
        return ApiResponse.ok(result,r);
    }
}
