package cn.normanclub.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.env.Environment;
import static cn.normanclub.common.ApiException.require;

/** Per-request overrides for independently filed H5 sites. Never construct URLs from headers. */
public record H5Site(String origin, String filing, String phoneScene,
                     boolean wechat, boolean jsapi, boolean nativePay) {
    private static final Map<String, String> HOSTS = Map.of(
        "www.junmaoclub.com", "com", "www.junmaoclub.cn", "cn");
    private static final Map<String, String> NOTIFY_ORIGINS = Map.of(
        "https://www.junmaoclub.com", "https://notify.junmaoclub.com",
        "https://www.junmaoclub.cn", "https://notify.junmaoclub.cn");
    private static final String ATTRIBUTE = H5Site.class.getName();
    public static final H5Site DEFAULT = new H5Site("", "", "", true, true, true);

    static Map<String, H5Site> load(Environment env, List<String> allowed, boolean secure) {
        Map<String, H5Site> sites = new HashMap<>();
        HOSTS.forEach((host, key) -> {
            String prefix = "club.h5-sites." + key + ".";
            String origin = "https://" + host;
            String filing = env.getProperty(prefix + "icp-beian", "").strip();
            String phone = env.getProperty(prefix + "phone-scene", "").strip();
            boolean wechat = env.getProperty(prefix + "wechat", Boolean.class, false);
            boolean jsapi = env.getProperty(prefix + "jsapi", Boolean.class, false);
            boolean nativePay = env.getProperty(prefix + "native-pay", Boolean.class, false);
            if (filing.isEmpty() && phone.isEmpty() && !wechat && !jsapi && !nativePay) return;
            if (!secure || !allowed.contains(origin) || filing.length() > 80
                    || !filing.matches("[\\p{IsHan}]+ICP备[0-9]+号-[0-9]+")
                    || !phone.matches("[A-Za-z0-9_-]{0,128}") || (jsapi && !wechat)) {
                throw new IllegalStateException(host + " 需要安全 Cookie、精确来源、备案号和有效的渠道配置");
            }
            sites.put(host, new H5Site(origin, filing, phone, wechat, jsapi, nativePay));
        });
        return Map.copyOf(sites);
    }

    static void select(HttpServletRequest request, Map<String, H5Site> sites) {
        String host = request.getServerName().toLowerCase(Locale.ROOT);
        String origin = request.getHeader("Origin");
        if (!HOSTS.containsKey(host)) {
            require(origin == null || HOSTS.keySet().stream().noneMatch(h -> origin.equals("https://" + h)),
                403, "请求来源与站点不匹配");
            return;
        }
        H5Site site = sites.get(host);
        require(site != null, 403, "该站点尚未开放");
        require(origin == null || site.origin.equals(origin), 403, "请求来源与站点不匹配");
        require(!"mini-program".equals(request.getHeader("X-Client-Type"))
            && !"staff".equals(request.getHeader("X-Session-Audience")), 403, "仅限用户网页访问");
        request.setAttribute(ATTRIBUTE, site);
    }

    public static H5Site current(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof H5Site site ? site : DEFAULT;
    }

    public String originOr(String original) { return origin.isEmpty() ? original : origin; }
    public static String notifyOriginFor(String siteOrigin, String fallback) {
        return siteOrigin == null ? fallback : NOTIFY_ORIGINS.getOrDefault(siteOrigin, fallback);
    }
    public boolean phoneEnabled() { return origin.isEmpty() || !phoneScene.isEmpty(); }
    // Keep in-flight authorizations for the original site valid across a deploy.
    public String stateKey(String value) { return origin.isEmpty() ? value : origin + "\n" + value; }
    public boolean allowsPayment(String channel) {
        if (origin.isEmpty()) return true;
        return switch (channel) {
            case "wechat" -> jsapi;
            case "wechat_native" -> nativePay;
            // The external-browser gateway uses the original merchant site for its return URL.
            default -> false;
        };
    }
}
