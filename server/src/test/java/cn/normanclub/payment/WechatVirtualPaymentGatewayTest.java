package cn.normanclub.payment;

import cn.normanclub.auth.WechatLoginService.MiniPaymentIdentity;
import cn.normanclub.business.Rows.Payment;
import cn.normanclub.common.ApiException;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WechatVirtualPaymentGatewayTest {
    private static final String APP = "wx0000000000000001";
    private static final String OPEN_ID = "synthetic_open_id_01";
    private static final String PAYMENT = "abcdefabcdefabcdefabcdefabcdefab";
    private static final String RECHARGE = "C1234567890123456789012345678901";
    private static final String OFFER = "test-offer";
    private static final String IP = "192.0.2.10";
    private final WechatVirtualPaymentProvider provider = mock(WechatVirtualPaymentProvider.class);
    private final WechatVirtualPaymentMapper db = mock(WechatVirtualPaymentMapper.class);
    private final Crypto crypto = mock(Crypto.class);
    private final WechatVirtualPaymentGateway gateway = new WechatVirtualPaymentGateway(provider,db,crypto,Clock.systemUTC());
    private final Actor owner = new Actor("user-fixture","","user",null,"session","user",true);

    @Test void testBuyerUsesWeChatForTheExactShortageAndNeverAnUnverifiedPayer() {
        var buyer=new Actor(Crypto.id("u_mt_"),"测试","user",null,"test-session","user",true);
        var payment=payment();
        payment.userId=buyer.id();
        configure(payment);
        var identity=new MiniPaymentIdentity(OPEN_ID,"fresh session key");
        when(provider.verifyTestOrderCode(buyer,"fresh")).thenReturn(identity);
        when(crypto.encrypt(OPEN_ID)).thenReturn("fixture cipher");
        when(provider.queryBalance(identity,IP)).thenReturn(1L,2L);
        when(provider.signRecharge(anyString(),eq(100),eq(identity))).thenReturn(Map.of("mode","short_series_coin"));
        var params=gateway.prepare(payment,buyer,"fresh",IP,true);
        assertEquals("recharge",params.get("kind"));
        assertEquals("short_series_coin",params.get("mode"));
        assertEquals(1,params.get("rechargeCoins"));
        verify(db).insert(argThat(c->PAYMENT.equals(c.paymentId)&&"fixture cipher".equals(c.openidCipher)));
        assertEquals("debit",gateway.prepare(payment,buyer,"fresh",IP,false).get("kind"));
        verify(provider,times(1)).signRecharge(anyString(),eq(100),eq(identity));
        verify(provider,never()).verifyCode(any(),anyString());
    }

    @Test void uncertainRechargeIsNotReplacedAndConfirmedUncreatedReusesTheExactReservedRecharge() {
        var payment=payment();
        configure(payment);
        var recharge=new WechatVirtualPaymentMapper.Recharge();
        recharge.id=RECHARGE;recharge.status="pending";recharge.amount=200;recharge.targetCoins=2;recharge.paymentId=PAYMENT;
        when(db.pendingRecharge(owner.id())).thenReturn(recharge);
        var identity=new MiniPaymentIdentity(OPEN_ID,"fresh session key");
        when(provider.verifyCode(owner,"freshWx")).thenReturn(identity);
        when(provider.queryBalance(identity,IP)).thenReturn(0L);
        when(provider.queryRecharge(RECHARGE,OPEN_ID,200)).thenReturn(
            new WechatVirtualPaymentProvider.Query("pending",null,-1,false,false,-1),
            new WechatVirtualPaymentProvider.Query("not_created",null,0,false,false,-1));
        when(provider.signRecharge(RECHARGE,200,identity)).thenReturn(Map.of("mode","short_series_coin"));

        var uncertain=gateway.prepare(payment,owner,"freshWx",IP,false);
        assertEquals("recharge_pending",uncertain.get("kind"));
        assertEquals(RECHARGE,uncertain.get("rechargeId"));
        var restored=gateway.prepare(payment,owner,"freshWx",IP,false);
        assertEquals("recharge",restored.get("kind"));
        assertEquals(RECHARGE,restored.get("rechargeId"));
        assertEquals(2,restored.get("rechargeCoins"));
        verify(db,never()).insertRecharge(any());
    }

    @Test void unpaidPriorRechargeNeverBlocksNewOrderRegardlessOfCancellationOrAge() {
        var payment=payment();
        configure(payment);
        var old=new WechatVirtualPaymentMapper.Recharge();
        old.id=RECHARGE;old.status="pending";old.amount=500;old.targetCoins=5;old.paymentId="prior";
        old.createdAt=System.currentTimeMillis() - 5_000;
        when(db.pendingRecharge(owner.id())).thenReturn(old);
        var originalContext=db.context(payment.id);
        when(db.context("prior")).thenReturn(originalContext);
        var identity=new MiniPaymentIdentity(OPEN_ID,"fresh session key");
        when(provider.verifyCode(owner,"freshWx")).thenReturn(identity);
        when(provider.queryBalance(identity,IP)).thenReturn(1L);
        when(provider.queryRecharge(RECHARGE,OPEN_ID,500)).thenReturn(
            new WechatVirtualPaymentProvider.Query("not_found",null,-1,false,false,-1),
            new WechatVirtualPaymentProvider.Query("pending",null,7,false,false,-1));
        for (int i = 0; i < 2; i++) {
            var next=gateway.prepare(payment,owner,"freshWx",IP,false);
            assertEquals("recharge",next.get("kind"));
            assertNotEquals(RECHARGE,next.get("rechargeId"));
            assertEquals(1,next.get("rechargeCoins"));
        }
        verify(db,times(2)).insertRecharge(argThat(row -> PAYMENT.equals(row.paymentId) && row.amount==100));
        verify(db,never()).resolveRecharge(anyString(),anyString(),any());
        assertEquals("pending",old.status);
    }

    @Test void dismissedIosSheetOnSamePaymentCreatesFreshRechargeWhileDataGeneratingWaits() {
        var payment=payment();
        configure(payment);
        var old=new WechatVirtualPaymentMapper.Recharge();
        old.id=RECHARGE;old.status="pending";old.amount=200;old.targetCoins=2;old.paymentId=PAYMENT;
        when(db.pendingRecharge(owner.id())).thenReturn(old);
        var identity=new MiniPaymentIdentity(OPEN_ID,"fresh session key");
        when(provider.verifyCode(owner,"freshWx")).thenReturn(identity);
        when(provider.queryBalance(identity,IP)).thenReturn(0L);
        when(provider.queryRecharge(RECHARGE,OPEN_ID,200)).thenReturn(
            new WechatVirtualPaymentProvider.Query("pending",null,-1,false,false,-1),
            new WechatVirtualPaymentProvider.Query("pending",null,7,false,false,-1));
        assertEquals("recharge_pending",gateway.prepare(payment,owner,"freshWx",IP,false).get("kind"));
        verify(db,never()).insertRecharge(any());
        var next=gateway.prepare(payment,owner,"freshWx",IP,false);
        assertEquals("recharge",next.get("kind"));
        assertNotEquals(RECHARGE,next.get("rechargeId"));
        assertEquals(2,next.get("rechargeCoins"));
        verify(db).insertRecharge(argThat(row -> PAYMENT.equals(row.paymentId) && row.amount==200));
    }

    @Test void missingCurrentRechargeCanOnlyReuseItsExactIdAndCannotAuthorizeDebitOnReturn() {
        var payment=payment();
        configure(payment);
        var row=new WechatVirtualPaymentMapper.Recharge();
        row.id=RECHARGE;row.paymentId=payment.id;row.status="pending";row.amount=200;row.targetCoins=2;
        when(db.pendingRecharge(owner.id())).thenReturn(row);
        when(db.recharge(row.id)).thenReturn(row);
        var identity=new MiniPaymentIdentity(OPEN_ID,"fresh session key");
        when(provider.verifyCode(owner,"freshWx")).thenReturn(identity);
        when(provider.queryBalance(identity,IP)).thenReturn(0L,2L);
        when(provider.queryRecharge(RECHARGE,OPEN_ID,200)).thenReturn(
            new WechatVirtualPaymentProvider.Query("not_found",null,-1,false,false,-1));
        assertEquals(RECHARGE,gateway.prepare(payment,owner,"freshWx",IP,false).get("rechargeId"));
        assertEquals("recharge_pending",gateway.checkCredit(payment,owner,"freshWx",IP,RECHARGE).get("kind"));
        verify(provider,times(1)).signRecharge(RECHARGE,200,identity);
        verify(db,never()).insertRecharge(any());
        verify(db,never()).resolveRecharge(anyString(),anyString(),any());
        verify(db,never()).observeCredit(anyString());
    }

    @Test void recomputeShortageWhenAnUncreatedReservationWouldChargeTooManyCoins() {
        var payment=payment();
        configure(payment);
        var old=new WechatVirtualPaymentMapper.Recharge();
        old.id=RECHARGE;old.status="pending";old.amount=200;old.targetCoins=2;old.paymentId=PAYMENT;
        when(db.pendingRecharge(owner.id())).thenReturn(old);
        var identity=new MiniPaymentIdentity(OPEN_ID,"fresh session key");
        when(provider.verifyCode(owner,"freshWx")).thenReturn(identity);
        when(provider.queryBalance(identity,IP)).thenReturn(1L);
        when(provider.queryRecharge(RECHARGE,OPEN_ID,200)).thenReturn(
            new WechatVirtualPaymentProvider.Query("not_created",null,0,false,false,-1));
        var next=gateway.prepare(payment,owner,"freshWx",IP,false);
        assertEquals("recharge",next.get("kind"));
        assertNotEquals(RECHARGE,next.get("rechargeId"));
        assertEquals(1,next.get("rechargeCoins"));
        verify(provider).signRecharge((String)next.get("rechargeId"),100,identity);
        verify(provider,never()).signRecharge(eq(RECHARGE),anyInt(),any());
        verify(db).insertRecharge(argThat(row -> PAYMENT.equals(row.paymentId) && row.amount==100 && row.targetCoins==2));
    }

    @Test void rechargeConfirmationCannotReturnServiceDebitProofAndRebindingCannotReuseAnExistingAttempt() {
        var payment=payment();
        configure(payment);
        when(provider.verifyCode(owner,"differentWx")).thenReturn(new MiniPaymentIdentity("different_openid_02","key"));
        assertEquals(403,assertThrows(ApiException.class,()->gateway.prepare(payment,owner,"differentWx",IP,false)).status);
        assertNull(gateway.query(payment).payment());
        assertEquals(502,assertThrows(ApiException.class,()->gateway.verifiedDebit(payment,RECHARGE)).status);
        assertEquals("xpay:"+PAYMENT,gateway.verifiedDebit(payment,PAYMENT).transactionId());
        assertEquals(409,assertThrows(ApiException.class,()->WechatVirtualPaymentGateway.coins(199)).status);
        verify(provider,never()).queryBalance(any(),anyString());
    }

    @Test void returnedRechargeRequiresBothItsChannelReceiptAndSpendableCoinsWithoutCreatingAnotherTicket() {
        var payment=payment();
        configure(payment);
        var recharge=new WechatVirtualPaymentMapper.Recharge();
        recharge.id=RECHARGE;recharge.status="pending";recharge.amount=100;recharge.targetCoins=2;recharge.paymentId=PAYMENT;
        var identity=new MiniPaymentIdentity(OPEN_ID,"fresh session key");
        when(db.recharge(RECHARGE)).thenReturn(recharge);
        when(provider.verifyCode(owner,"freshWx")).thenReturn(identity);
        when(provider.queryBalance(identity,IP)).thenReturn(2L,1L,2L);
        when(provider.queryRecharge(RECHARGE,OPEN_ID,100)).thenReturn(
            new WechatVirtualPaymentProvider.Query("pending",null,-1,false,false,-1),
            new WechatVirtualPaymentProvider.Query("paid","channel-receipt",1,true,false,100));
        when(db.resolveRecharge(RECHARGE,"paid","channel-receipt")).thenReturn(1);
        when(db.observeCredit(RECHARGE)).thenReturn(1);
        for(int i=0;i<2;i++) {
            var waiting=gateway.checkCredit(payment,owner,"freshWx",IP,RECHARGE);
            assertEquals("recharge_pending",waiting.get("kind"));
            assertEquals(RECHARGE,waiting.get("rechargeId"));
        }
        assertEquals("debit",gateway.checkCredit(payment,owner,"freshWx",IP,RECHARGE).get("kind"));
        recharge.status="refunded";
        assertEquals(409,assertThrows(ApiException.class,()->gateway.checkCredit(payment,owner,"freshWx",IP,RECHARGE)).status);
        recharge.paymentId="other";
        assertEquals(409,assertThrows(ApiException.class,()->gateway.checkCredit(payment,owner,"freshWx",IP,RECHARGE)).status);
        verify(provider,never()).signRecharge(anyString(),anyInt(),any());
        verify(db,never()).insertRecharge(any());
    }

    private Payment payment() {
        var payment=new Payment();payment.id=PAYMENT;payment.userId=owner.id();payment.amount=200;payment.status="pending";
        return payment;
    }

    private void configure(Payment payment) {
        var context=new WechatVirtualPaymentMapper.Context();
        context.paymentId=payment.id;context.appId=APP;context.offerId=OFFER;context.openidCipher="fixture cipher";
        when(provider.enabled()).thenReturn(true);
        when(provider.appId()).thenReturn(APP);
        when(provider.offerId()).thenReturn(OFFER);
        when(db.context(payment.id)).thenReturn(context);
        when(crypto.decrypt(context.openidCipher)).thenReturn(OPEN_ID);
    }
}
