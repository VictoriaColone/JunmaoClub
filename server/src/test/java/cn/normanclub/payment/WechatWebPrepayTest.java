package cn.normanclub.payment;

import cn.normanclub.config.H5Site;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import com.wechat.pay.java.service.payments.h5.H5Service;
import com.wechat.pay.java.service.payments.h5.model.PrepayRequest;
import com.wechat.pay.java.service.payments.h5.model.PrepayResponse;
import com.wechat.pay.java.service.payments.nativepay.NativePayService;
import cn.normanclub.business.Rows;
import cn.normanclub.common.ApiException;
import cn.normanclub.config.ClubConfig;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WechatWebPrepayTest {
    private final H5Service h5 = mock(H5Service.class);
    private final NativePayService nativePay = mock(NativePayService.class);
    private final WechatWebPrepay prepay;
    private final Rows.Payment payment = new Rows.Payment();
    private final Rows.Order order = new Rows.Order();

    private final MockEnvironment env = new MockEnvironment().withProperty("club.encryption-key","AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
                .withProperty("club.hash-key","AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=")
                .withProperty("club.allowed-origins","https://club.example").withProperty("club.wechat.origin", "https://club.example").withProperty("club.wechat.merchant-id", "1234567890")
                .withProperty("club.wechat.app-id", "wx1234567890123456")
                .withProperty("club.wechat.native-app-id", "wx9876543210987654");

    WechatWebPrepayTest() {
        payment.id = "fixturepayment"; payment.amount = 199; payment.createdAt = 1_800_000_000_000L;
        var clock = java.time.Clock.fixed(java.time.Instant.ofEpochMilli(payment.createdAt), java.time.ZoneOffset.UTC);
        prepay = new WechatWebPrepay(new WechatConfig(env, new ClubConfig(env)), clock, h5, nativePay);
        order.id = "order_fixture"; order.gameName = "测试商品"; order.expiresAt = payment.createdAt + 600_000;
    }

    @Test void notificationDomainDoesNotChangeBrowserRedirectsOrGrantCors() {
        env.withProperty("club.wechat.notify-origin", "https://notify.club.example");
        var club = new ClubConfig(env);
        var config = new WechatConfig(env, club);
        assertEquals("https://notify.club.example/api/v1/payments/notify/wechat", config.notifyUrl());
        assertEquals("https://notify.junmaoclub.com/api/v1/payments/notify/wechat", config.notifyUrl("https://www.junmaoclub.com"));
        assertEquals("https://notify.junmaoclub.cn/api/v1/payments/notify/wechat", config.notifyUrl("https://www.junmaoclub.cn"));
        assertEquals("https://notify.club.example/api/v1/payments/notify/wechat", config.notifyUrl("https://unrecognized.example"));
        assertEquals("https://club.example/api/v1/payments/wechat/oauth/callback", config.callback(H5Site.DEFAULT));
        assertFalse(club.allowedOrigins.contains("https://notify.club.example"));
    }

    @Test void notificationDomainRejectsNonHttpsOrNonOriginValues() {
        for (String invalid : new String[]{"http://notify.example", "https://notify.example/path",
                "https://notify.example?x=1", "https://notify.example:443", "https://notify.example#x",
                "https://user@notify.example", "https://*.example", "https://", " "}) {
            env.withProperty("club.wechat.notify-origin", invalid);
            assertThrows(IllegalStateException.class, () -> new WechatConfig(env, new ClubConfig(env)));
        }
    }

    @Test void h5UsesTrustedIpAndOrderAmountAndOnlyAppendsSameOriginReturnUrl() {
        payment.channel = "wechat_h5";
        String providerUrl = "https://wx.tenpay.com/cgi-bin/mmpayweb-bin/checkmweb?prepay_id=fixture&sign=opaque%2Bvalue";
        var response = new PrepayResponse(); response.setH5Url(providerUrl);
        when(h5.prepay(any())).thenReturn(response);
        var action = prepay.h5(payment, order, "192.0.2.1");
        var captured = ArgumentCaptor.forClass(PrepayRequest.class);
        verify(h5).prepay(captured.capture());
        var request = captured.getValue();
        assertEquals("wx1234567890123456", request.getAppid());
        assertEquals("192.0.2.1", request.getSceneInfo().getPayerClientIp());
        assertEquals("Wap", request.getSceneInfo().getH5Info().getType());
        assertEquals(payment.amount, request.getAmount().getTotal());
        assertEquals(payment.id, request.getOutTradeNo());
        assertEquals("https://club.example/api/v1/payments/notify/wechat", request.getNotifyUrl());
        assertEquals(WechatWebPrepay.expireTime(order.expiresAt), request.getTimeExpire());
        assertEquals(payment.createdAt + 300_000, action.get("expiresAt"));
        String link = (String)action.get("h5Url");
        assertTrue(link.startsWith(providerUrl + "&redirect_url="));
        assertEquals("https://club.example/#/pages/account/wechat-pay?orderId=order_fixture",
                URLDecoder.decode(link.split("&redirect_url=")[1], StandardCharsets.UTF_8));
    }

    @Test void nativeCodeUsesLocalDeadlineAndDoesNotRequirePayerIdentity() {
        payment.channel = "wechat_native";
        var response = new com.wechat.pay.java.service.payments.nativepay.model.PrepayResponse();
        response.setCodeUrl("weixin://wxpay/bizpayurl/up?pr=fixture");
        when(nativePay.prepay(any())).thenReturn(response);
        var action = prepay.nativePay(payment, order);
        var captured = ArgumentCaptor.forClass(com.wechat.pay.java.service.payments.nativepay.model.PrepayRequest.class);
        verify(nativePay).prepay(captured.capture());
        assertEquals("wx9876543210987654", captured.getValue().getAppid());
        assertEquals(payment.id, captured.getValue().getOutTradeNo());
        assertEquals(payment.amount, captured.getValue().getAmount().getTotal());
        assertEquals("CNY", captured.getValue().getAmount().getCurrency());
        assertEquals(response.getCodeUrl(), action.get("codeUrl"));
        assertEquals(order.expiresAt, action.get("expiresAt"));
        verifyNoInteractions(h5);
    }

    @Test void adsUseTheSameNativeAppAndNotifyOriginWithAnIndependentDeadline(){
        payment.id="AD"+"b".repeat(30);
        var response=new com.wechat.pay.java.service.payments.nativepay.model.PrepayResponse();
        response.setCodeUrl("weixin://wxpay/bizpayurl/up?pr=fixture");
        when(nativePay.prepay(any())).thenReturn(response);
        long deadline=order.expiresAt-60_000;
        prepay.nativePay(payment,"首页广告位",deadline,"https://www.junmaoclub.cn");
        var captured=ArgumentCaptor.forClass(com.wechat.pay.java.service.payments.nativepay.model.PrepayRequest.class);
        verify(nativePay).prepay(captured.capture());
        var actual=captured.getValue();
        assertEquals("https://notify.junmaoclub.cn/api/v1/payments/notify/wechat",actual.getNotifyUrl());
        assertEquals("wx9876543210987654",actual.getAppid());
        assertEquals(payment.id,actual.getOutTradeNo());
        assertEquals(payment.amount,actual.getAmount().getTotal());
        assertEquals(WechatWebPrepay.expireTime(deadline),actual.getTimeExpire());
    }

    @Test void malformedSdkActionsAndHostNamesCannotBeReturnedToUsers() {
        payment.channel = "wechat_h5";
        var response = new PrepayResponse(); response.setH5Url("https://outside.example/pay");
        when(h5.prepay(any())).thenReturn(response);
        assertThrows(ApiException.class, () -> prepay.h5(payment, order, "127.0.0.1"));
        assertThrows(ApiException.class, () -> prepay.h5(payment, order, "bad.invalid"));
        payment.channel = "wechat_native";
        var scan = new com.wechat.pay.java.service.payments.nativepay.model.PrepayResponse();
        scan.setCodeUrl("https://outside.example/qr"); when(nativePay.prepay(any())).thenReturn(scan);
        assertThrows(ApiException.class, () -> prepay.nativePay(payment, order));
    }
}
