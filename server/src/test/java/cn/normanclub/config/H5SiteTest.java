package cn.normanclub.config;

import cn.normanclub.common.ApiException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class H5SiteTest {
    static final String COM = "www.junmaoclub.com", CN = "www.junmaoclub.cn";

    private MockEnvironment settings() {
        return new MockEnvironment()
            .withProperty("club.h5-sites.com.icp-beian", "测试ICP备00000000号-1")
            .withProperty("club.h5-sites.com.wechat", "true")
            .withProperty("club.h5-sites.com.jsapi", "true")
            .withProperty("club.h5-sites.com.phone-scene", "fixture-com")
            .withProperty("club.h5-sites.cn.icp-beian", "测试ICP备00000000号-2");
    }

    private MockHttpServletRequest request(String host, String origin) {
        var request = new MockHttpServletRequest();
        request.setServerName(host);
        request.addHeader("X-Forwarded-Host", "other.example");
        if (origin != null) request.addHeader("Origin", "https://" + origin);
        return request;
    }

    @Test void optionalProvidersAndFilingArePerHost() {
        var sites = H5Site.load(settings(), List.of("https://" + COM,"https://" + CN), true);
        var req = request(COM, COM);
        H5Site.select(req, sites);
        var a = H5Site.current(req);
        assertEquals("https://" + COM, a.originOr("https://original.example"));
        assertEquals("fixture-com", a.phoneScene());
        assertTrue(a.wechat() && a.phoneEnabled() && a.allowsPayment("wechat"));
        assertFalse(a.allowsPayment("wechat_h5") || a.allowsPayment("wechat_native"));
        var callback = request(CN, null);
        H5Site.select(callback, sites);
        var b = H5Site.current(callback);
        assertFalse(b.phoneEnabled() || b.wechat() || b.allowsPayment("wechat"));
        assertFalse(b.allowsPayment("wechat_virtual"));
        assertNotEquals(a.filing(), b.filing());
        assertNotEquals(a.stateKey("fixture"), b.stateKey("fixture"));
        var original = request("www.veteranclub.icu",null);
        H5Site.select(original, sites);
        assertEquals(H5Site.DEFAULT, H5Site.current(original));
        assertEquals("fixture", H5Site.current(original).stateKey("fixture"));
    }

    @Test void rejectsUnconfiguredOrCrossSiteRequestsEvenWithAnAllowedOrigin() {
        var allowed = List.of("https://" + COM, "https://" + CN);
        var sites = H5Site.load(settings(), allowed, true);
        assertThrows(ApiException.class, () -> H5Site.select(request(CN, null), java.util.Map.of()));
        assertThrows(ApiException.class, () -> H5Site.select(request(CN, COM), sites));
        assertThrows(ApiException.class, () -> H5Site.select(request("ops.veteranclub.icu", COM), sites));
        var staff = request(COM, COM);
        staff.addHeader("X-Session-Audience", "staff");
        assertThrows(ApiException.class, () -> H5Site.select(staff, sites));
        assertThrows(IllegalStateException.class, () -> H5Site.load(settings(), List.of(), true));
        assertThrows(IllegalStateException.class, () -> H5Site.load(settings(), allowed, false));
        assertThrows(IllegalStateException.class, () -> H5Site.load(
            settings().withProperty("club.h5-sites.com.icp-beian", ""), allowed, true));
        assertThrows(IllegalStateException.class, () -> H5Site.load(
            settings().withProperty("club.h5-sites.cn.jsapi", "true"), allowed, true));
    }

    @Test void servingASecondSiteDoesNotChangeThePrimaryFilingOrNotificationHost() {
        var env = settings()
            .withProperty("club.allowed-origins","https://" + COM + ",https://" + CN + ",https://www.veteranclub.icu")
            .withProperty("club.encryption-key","AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
            .withProperty("club.hash-key","AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=")
            .withProperty("club.icp-beian","测试ICP备00000000号-3");
        assertThrows(IllegalStateException.class, () -> new ClubConfig(env));
        var club = new ClubConfig(env.withProperty("club.wechat.notify-origin","https://notify.veteranclub.icu"));
        var a = request(COM, COM);
        club.selectH5Site(a);
        assertEquals("测试ICP备00000000号-1", H5Site.current(a).filing());
        assertEquals("测试ICP备00000000号-3", club.icpBeian);
    }
}
