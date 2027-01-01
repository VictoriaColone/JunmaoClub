package cn.normanclub.business;

import java.time.Clock;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import cn.normanclub.business.HomeAdStore.Booking;
import cn.normanclub.common.ApiException;
import cn.normanclub.payment.PaymentGateway;
import static cn.normanclub.common.ApiException.require;
import static cn.normanclub.business.Rows.map;

/** Only verified Native receipts can enter the review queue. All channel calls are outside row locks. */
@Service
public class HomeAdPayments {
    private static final Logger LOG=LoggerFactory.getLogger(HomeAdPayments.class);
    private static final String NATIVE="wechat_native";
    private final HomeAdStore db;
    private final HomeAdMaterials materials;
    private final PaymentGateway gateway;
    private final AuditService audit;
    private final Clock clock;
    private final TransactionTemplate tx;

    public HomeAdPayments(HomeAdStore db,HomeAdMaterials materials,@Qualifier("wechatGateway") PaymentGateway gateway,
                          AuditService audit,Clock clock,PlatformTransactionManager manager){
        this.db=db;this.materials=materials;this.gateway=gateway;this.audit=audit;this.clock=clock;
        tx=new TransactionTemplate(manager);
    }
    public static String refundId(String id){return "ad_refund_"+id;}
    public static boolean isAd(String id){return id!=null&&id.matches("AD[0-9a-f]{30}");}
    String unavailable(){return gateway.checkoutUnavailableReason(NATIVE);}
    String merchantId(){return gateway.merchantId();}
    private static Rows.Payment payment(Booking b){
        var p=new Rows.Payment();
        p.id=b.id;p.channel=NATIVE;p.merchantId=b.merchantId;p.transactionId=b.transactionId;
        p.amount=b.amount;p.currency="CNY";
        return p;
    }
    static Map<String,Object> view(Booking b,boolean checkout){
        return map("id",b.id,"kind",b.kind,"slotNo",b.slotNo,"targetId",b.targetId,"title",b.title,
                "detail",b.itemDetail,"hasCover",b.coverKey!=null,"clubName",b.clubName,"clubNo",b.clubNo,
                "dailyPrice",b.dailyPrice,"periodDays",b.periodDays,"amount",b.amount,"startsAt",b.startsAt,"billFrom",b.billFrom,"endsAt",b.endsAt,
                "status",b.status,"expiresAt",b.expiresAt,"createdAt",b.createdAt,"paidAt",b.paidAt,"reviewedAt",b.reviewedAt,
                "refundedAt",b.refundedAt,"reason",b.reason,"syncError",b.syncError,
                "codeUrl",checkout&&"unpaid".equals(b.status)?b.codeUrl:null);
    }
    Map<String,Object> checkout(Booking b){
        if(!"unpaid".equals(b.status)||b.codeUrl!=null)return view(b,true);
        require(b.expiresAt>clock.millis()+60_000,409,"付款时间不足，请等待关单后重新选择");
        try{
            String url=gateway.createAdQr(payment(b),b.expiresAt,b.siteOrigin);
            require(url!=null&&url.startsWith("weixin://wxpay/")&&url.length()<=512,502,"微信二维码无效");
            db.qr(b.id,url);
        }catch(RuntimeException e){
            // An ambiguous response is never treated as a failed payment. Keep the original trade number.
            throw new ApiException(503,"微信二维码暂未生成，请重试原单或在申请记录中查看结果");
        }
        return view(db.get(b.id),true);
    }

    static void refunding(Booking b,long now,String reason){
        b.status="refunding";b.reason=reason;b.attempts=0;b.syncError=false;
        b.updatedAt=now;b.nextCheck=now;
    }
    public void accept(String expected,PaymentGateway.VerifiedPayment v){
        require(v!=null&&isAd(expected)&&expected.equals(v.paymentId())&&NATIVE.equals(v.channel())
                &&"CNY".equals(v.currency())&&v.transactionId()!=null&&!v.transactionId().isBlank()
                &&v.transactionId().length()<=120&&Objects.equals(v.merchantId(),merchantId()),400,"广告支付结果不匹配");
        tx.executeWithoutResult(t->{
            var snapshot=db.get(expected);
            require(snapshot!=null,400,"广告单不存在");
            // Same lock order as checkout and review, including a payment racing its hold deadline.
            db.lockKind(snapshot.kind);
            var b=db.lock(expected);
            require(b!=null&&b.merchantId.equals(v.merchantId())&&v.amount()==b.amount,400,"广告单归属或金额不符");
            if(b.paidAt!=null){
                require(v.transactionId().equals(b.transactionId),409,"广告单交易号不一致");
                return;
            }
            long now=clock.millis();
            b.paidAt=now;b.transactionId=v.transactionId();b.updatedAt=now;b.attempts=0;b.syncError=false;
            if(!"unpaid".equals(b.status)||now>=b.expiresAt)refunding(b,now,"付款确认时档期预留已过期");
            else if(!materials.matches(b))refunding(b,now,"卡片内容已变更或不可用");
            else {b.status="pending";b.nextCheck=b.billFrom;}
            db.save(b);
            audit.record("微信支付","广告款已核实",b.id,b.amount+" 分 · "+b.status);
        });
    }

    // A durable lease makes polling safe across restarts and multiple service instances.
    public void sync(String id){
        long now=clock.millis();
        if(db.claim(id,now,now+120_000)!=1)return;
        var b=db.get(id);
        if("pending".equals(b.status)){
            tx.executeWithoutResult(t->{
                var locked=db.lock(id);
                if(!"pending".equals(locked.status)||locked.billFrom>clock.millis())return;
                refunding(locked,clock.millis(),"已超过审核截止时间");
                db.save(locked);
                audit.record("系统","广告审核超时退款",id,locked.kind+"-"+locked.slotNo);
            });
            now=clock.millis();
            if(db.claim(id,now,now+120_000)!=1)return;
            b=db.get(id);
        }
        if(!Set.of("unpaid","refunding").contains(b.status))return;
        try{
            require(gateway.configured()&&b.merchantId.equals(merchantId()),503,"广告收款商户不可用");
            if("unpaid".equals(b.status))checkPayment(b);
            else checkRefund(b);
        }catch(RuntimeException e){
            // Never log channel payloads, QR links or credentials.
            LOG.warn("广告单渠道核验待重试 id={} status={} error={}",b.id,b.status,e.getClass().getSimpleName());
            db.later(b,clock.millis()+backoff(b.attempts),true);
        }
    }
    private long backoff(int attempts){return attempts<5?60_000:Math.min(1_800_000L,300_000L<<(Math.min(3,attempts-5)));}
    private void checkPayment(Booking b){
        var p=payment(b);
        var result=gateway.query(p);
        if("pending".equals(result.state())&&b.expiresAt<=clock.millis())result=gateway.close(p);
        switch(result.state()){
            case "paid" -> accept(b.id,result.payment());
            case "closed" -> tx.executeWithoutResult(t->{
                var locked=db.lock(b.id);
                if(!"unpaid".equals(locked.status))return;
                locked.status="closed";locked.nextCheck=null;locked.syncError=false;locked.updatedAt=clock.millis();
                db.save(locked);
            });
            case "pending" -> db.later(b,Math.min(b.expiresAt,clock.millis()+(b.attempts<4?15_000:60_000)),false);
            default -> throw new ApiException(502,"广告支付状态待确认");
        }
    }
    private void checkRefund(Booking b){
        var r=new Rows.Refund();
        r.id=refundId(b.id);r.paymentId=b.id;r.amount=b.amount;
        // WechatGateway queries the same merchant refund number before every create/retry.
        var result=gateway.refundAd(r,payment(b),b.siteOrigin);
        require(r.id.equals(result.refundId())&&b.amount==result.amount()&&result.channelRefundId()!=null
                &&!result.channelRefundId().isBlank()&&(b.channelRefundId==null||b.channelRefundId.equals(result.channelRefundId()))
                &&Set.of("refunded","processing","refund_issue").contains(result.state()),409,"广告退款结果不匹配");
        tx.executeWithoutResult(t->{
            var locked=db.lock(b.id);
            if(!"refunding".equals(locked.status)||!Objects.equals(b.nextCheck,locked.nextCheck))return;
            recordRefund(locked,result.channelRefundId(),result.state());
        });
    }

    public void acceptRefund(PaymentGateway.VerifiedRefund event){
        tx.executeWithoutResult(t->{
            var b=db.lock(event.paymentId());
            require(b!=null&&b.paidAt!=null&&b.amount==event.amount()&&b.merchantId.equals(event.merchantId())
                    &&b.transactionId.equals(event.transactionId())&&(b.channelRefundId==null||b.channelRefundId.equals(event.channelRefundId()))
                    &&Set.of("refunding","refund_issue","refunded").contains(b.status),400,"广告退款与原单不符");
            if(!b.status.equals("refunded")&&!b.status.equals(event.status()))recordRefund(b,event.channelRefundId(),event.status());
        });
    }
    private void recordRefund(Booking b,String channelId,String status){
        b.channelRefundId=channelId;b.updatedAt=clock.millis();b.syncError=false;
        if("processing".equals(status))b.nextCheck=b.updatedAt+backoff(b.attempts++);
        else {
            b.status=status;b.nextCheck=null;
            if(status.equals("refunded"))b.refundedAt=b.updatedAt;
            audit.record("微信支付",status.equals("refunded")?"广告退款已确认":"广告退款需核对",b.id,b.amount+" 分");
        }
        db.save(b);
    }
}
