package cn.normanclub.admin;

import cn.normanclub.business.AuditService;
import cn.normanclub.business.CommissionAmounts;
import cn.normanclub.business.PresenceUpdates;
import cn.normanclub.common.ApiException;
import cn.normanclub.common.Inputs;
import cn.normanclub.common.ServiceText;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import cn.normanclub.wallet.PayeeQrImage;
import cn.normanclub.wallet.WithdrawalPolicy;
import java.time.Clock;
import java.text.Normalizer;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.normanclub.common.ApiException.require;

@Service
public class ClubService {
    private final ClubMapper clubs;
    private final StaffService staff;
    private final Clock clock;
    private final AuditService audit;
    private final PresenceUpdates presence;
    private final Crypto crypto;

    public ClubService(ClubMapper clubs, StaffService staff, Clock clock, AuditService audit, PresenceUpdates presence, Crypto crypto) {
        this.clubs=clubs;this.staff=staff;this.clock=clock;this.audit=audit;this.presence=presence;this.crypto=crypto;
    }

    private void platform(Actor actor) { actor.requireOfficial(); actor.roles("admin"); }

    public List<ClubMapper.Club> list(Actor actor) {
        actor.requireOfficialAdmin();
        return clubs.list();
    }

    public Map<String,String> progress(Map<String,Object> body) {
        String receipt=new Inputs(body,"receipt").secret("receipt",43,43);
        String status=clubs.status(Crypto.sha256(receipt));
        require(status!=null,404,"未找到这份申请，请核对后重试");
        return Map.of("status",status);
    }

    static String nextOrdinaryNumber(String last){
        int number=Integer.parseInt(last)+1;
        if(number%111111==0)number++; // 111111, 222222, ... are reserved for custom allocation.
        require(number<1000000,409,"俱乐部编号已用完");
        return String.format(Locale.ROOT,"%06d",number);
    }

    @Transactional
    public Map<String,String> register(Map<String,Object> body) {
        Inputs in=new Inputs(body,"name","ownerName","username","password","defaultCommissionBps",
            "bankName","bankHolder","bankCard","wechatQr","alipayQr");
        int defaultCommissionBps=in.integer("defaultCommissionBps",0,10000);
        var payout=readPayout(in,null);
        String name=Normalizer.normalize(in.text("name",2,40),Normalizer.Form.NFKC).strip().replaceAll("\\p{Zs}+"," ");
        ServiceText.check(name);
        String reservedName=name.toLowerCase(Locale.ROOT);
        require(name.length()>=2 && name.length()<=40 && reservedName.length()<=60
                && name.codePoints().noneMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT),400,"请填写有效俱乐部名称");
        String id=Crypto.id("c_"),receipt=Crypto.token();
        clubs.lockNumberSeries();
        String number=nextOrdinaryNumber(clubs.lastOrdinaryNumber());
        try {
            clubs.insert(id,number,name,reservedName,Crypto.sha256(receipt),defaultCommissionBps,payout,clock.millis());
        } catch (DuplicateKeyException error) {
            throw new ApiException(409,"俱乐部名称已被占用");
        }
        try {
            String owner=staff.createOwner(id,in);
            require(clubs.owner(id,owner)==1,409,"主理人账号已关联");
        } catch (DuplicateKeyException error) {
            throw new ApiException(409,"主理人账号已被占用");
        }
        audit.record("俱乐部入驻","提交俱乐部入驻申请",id,name);
        return Map.of("status","pending","receipt",receipt);
    }

    @Transactional
    public void change(Actor actor, String id, Map<String,Object> body) {
        platform(actor);
        Inputs input=new Inputs(body,"status","platformBps","expectedPlatformBps","selfOperated");
        var club=clubs.lock(Inputs.identifier(id));
        require(club!=null && id.equals(club.id),404,"俱乐部不存在");
        long now=clock.millis();
        if(input.has("selfOperated")){
            require(!input.has("status")&&!input.has("platformBps")&&!input.has("expectedPlatformBps"),
                400,"请单独调整自营状态");
            require("active".equals(club.status)||"paused".equals(club.status),409,"仅可调整已入驻俱乐部的自营状态");
            boolean selfOperated=input.bool("selfOperated");
            if(selfOperated!=club.selfOperated){
                clubs.selfOperated(id,selfOperated,now);
                audit.record(actor.name(),"调整俱乐部自营状态",id,selfOperated?"自营":"合作");
                presence.changed();
            }
            return;
        }
        if(!input.has("status")){
            require("active".equals(club.status)||"paused".equals(club.status),409,"仅可调整已入驻俱乐部的抽佣比例");
            int bps=input.integer("platformBps",0,10000);
            int expected=input.integer("expectedPlatformBps",0,10000);
            require(club.platformBps!=null && club.platformBps==expected,409,"抽佣比例已变化，请刷新后重试");
            validatePlatformCommission(club,bps);
            if(bps!=expected){
                clubs.terms(id,bps,now);
                audit.record(actor.name(),"调整平台抽佣比例",id,expected+" → "+bps+" 基点");
            }
            return;
        }
        require(!input.has("expectedPlatformBps"),400,"请单独调整抽佣比例");
        String next=input.text("status",1,16);
        require(!Actor.OFFICIAL.equals(club.id)||Set.of("active","paused").contains(next),403,"官方俱乐部仅可停止或恢复运营");
        boolean allowed=switch(next) {
            case "paused" -> club.status.equals("active");
            case "active" -> club.status.equals("paused")||club.status.equals("pending");
            case "rejected" -> club.status.equals("pending");
            case "removed" -> club.status.equals("active")||club.status.equals("paused");
            default -> false;
        };
        require(allowed,409,"俱乐部状态已变化，请刷新后重试");
        if(next.equals("active")&&club.status.equals("pending")){
            int bps=input.integer("platformBps",0,10000);
            validatePlatformCommission(club,bps);
            clubs.terms(id,bps,now);
            require(clubs.enable(id,club.ownerId)==1,409,"主理人账号不可用");
        }else require(!input.has("platformBps"),400,"仅审核入驻时填写约定比例");
        if(next.equals("rejected")){
            // Credentials reserved during review were never enabled. Allow a corrected application.
            require(clubs.releaseName(id)==1&&clubs.discardPendingOwner(id,club.ownerId)==1,409,"申请状态已变化");
        }
        if (next.equals("removed")) {
            require(clubs.outstanding(id)==0,409,"仍有未完结订单或售后，请先暂停营业并处理完毕");
            require(!clubs.financialObligations(id),409,"仍有待结算俱乐部报酬或成员钱包余额，请先完成结算及付款");
            clubs.disable(id);
            clubs.revoke(id);
            clubs.closeApplications(id,now);
        }
        require(clubs.change(id,next,now)==1,409,"状态未更新");
        audit.record(actor.name(),"俱乐部营业状态变更",id,club.status+" → "+next);
        presence.changed();
    }

    private void validatePlatformCommission(ClubMapper.Club club,int bps){
        require(CommissionAmounts.compatible(bps,club.defaultCommissionBps),409,"平台抽佣与俱乐部默认抽佣合计不能超过 100%");
        Integer max=clubs.maxMemberCommission(club.id);
        require(max==null||CommissionAmounts.compatible(bps,max),409,"平台抽佣与现有成员的俱乐部抽佣合计不能超过 100%");
    }

    private ClubMapper.Payout readPayout(Inputs in,ClubMapper.Payout existing){
        var payout=new ClubMapper.Payout();
        String bankName=in.optional("bankName",80), holder=in.optional("bankHolder",80), card=in.optional("bankCard",32);
        boolean anyBank=!bankName.isEmpty()||!holder.isEmpty()||!card.isEmpty();
        if(anyBank){
            require(bankName.length()>=2&&holder.length()>=2&&card.matches("[0-9]{6,32}"),400,"请完整填写银行名称、开户户名和银行账号");
            require(bankName.codePoints().noneMatch(Character::isISOControl)&&holder.codePoints().noneMatch(Character::isISOControl),
                400,"银行名称或开户户名格式有误");
            payout.bankName=bankName;
            payout.bankHolder=crypto.encrypt(holder);
            payout.bankCard=crypto.encrypt(card);
        }
        payout.wechatQr=readQr(in,"wechatQr",existing==null?null:existing.wechatQr);
        payout.alipayQr=readQr(in,"alipayQr",existing==null?null:existing.alipayQr);
        require(anyBank||payout.wechatQr!=null||payout.alipayQr!=null,400,"请至少设置一种收款方式");
        return payout;
    }

    private byte[] readQr(Inputs in,String field,byte[] existing){
        String image=in.optional(field,PayeeQrImage.MAX_TEXT);
        // Preserve the already validated image when only another payout field was changed.
        return image.equals(PayeeQrImage.view(existing))?existing:PayeeQrImage.decodeEditable(image);
    }

    public record PayoutDetails(String bankName,String bankHolder,String bankCard,String wechatQr,String alipayQr) {
        @Override public String toString(){return "PayoutDetails[redacted]";}
    }

    @Transactional
    public PayoutDetails payout(Actor actor,String id){
        platform(actor);
        var payout=clubs.payout(Inputs.identifier(id));
        require(payout!=null&&id.equals(payout.id),404,"俱乐部不存在");
        audit.record(actor.name(),"查看俱乐部收款资料",id,"查看收款银行账户与收款二维码");
        return new PayoutDetails(payout.bankName,payout.bankHolder==null?null:crypto.decrypt(payout.bankHolder),
            payout.bankCard==null?null:crypto.decrypt(payout.bankCard),PayeeQrImage.view(payout.wechatQr),PayeeQrImage.view(payout.alipayQr));
    }

    @Transactional
    public void updatePayout(Actor actor,String id,Map<String,Object> body){
        platform(actor);
        var club=clubs.lock(Inputs.identifier(id));
        require(club!=null&&id.equals(club.id),404,"俱乐部不存在");
        var payout=readPayout(new Inputs(body,"bankName","bankHolder","bankCard","wechatQr","alipayQr"),clubs.payout(id));
        clubs.updatePayout(id,payout,clock.millis());
        audit.record(actor.name(),"更新俱乐部收款资料",id,"保存收款银行账户与收款二维码设置");
        presence.changed();
    }

    private ClubMapper.Club editableClub(Actor actor,boolean lock){
        actor.roles("admin");
        require(actor.clubId()!=null,403,"当前账号未关联俱乐部");
        var club=lock?clubs.lock(actor.clubId()):clubs.find(actor.clubId());
        require(club!=null&&Set.of("active","paused").contains(club.status),403,"俱乐部未入驻或已停用");
        return club;
    }

    public Map<String,Integer> defaultCommission(Actor actor){
        var club=editableClub(actor,false);
        return Map.of("defaultCommissionBps",club.defaultCommissionBps,"referralBps",club.referralBps);
    }

    @Transactional
    public Map<String,Integer> updateDefaultCommission(Actor actor,Map<String,Object> body){
        var club=editableClub(actor,true);
        Inputs input=new Inputs(body,"defaultCommissionBps","referralBps");
        int bps=input.integer("defaultCommissionBps",0,10000);
        int referral=input.has("referralBps")?input.integer("referralBps",0,10000):club.referralBps;
        require(referral<=bps,409,"推荐返点不能超过默认佣金");
        Integer minimum=clubs.minMemberCommission(club.id);
        require(minimum==null||referral<=minimum,409,"推荐返点不能超过本俱乐部现有成员的最低抽佣比例");
        require(club.platformBps==null||CommissionAmounts.compatible(club.platformBps,bps),409,"俱乐部默认抽佣与平台抽佣合计不能超过 100%");
        if(bps!=club.defaultCommissionBps||referral!=club.referralBps){
            clubs.defaultCommission(club.id,bps,referral,clock.millis());
            audit.record(actor.name(),"调整俱乐部默认抽佣与推荐返点",club.id,"抽佣 "+club.defaultCommissionBps+" → "+bps+" 基点，返点 "+club.referralBps+" → "+referral+" 基点");
        }
        return Map.of("defaultCommissionBps",bps,"referralBps",referral);
    }

    private Map<String,Object> withdrawalView(WithdrawalPolicy policy){
        return Map.of("withdrawalDays",policy.withdrawalDays(),"freezeDays",policy.freezeDays());
    }

    public Map<String,Object> withdrawalSettings(Actor actor){
        return withdrawalView(editableClub(actor,false).withdrawalPolicy());
    }

    @Transactional
    public Map<String,Object> updateWithdrawalSettings(Actor actor,Map<String,Object> body){
        var club=editableClub(actor,true);
        var input=new Inputs(body,"withdrawalDays","freezeDays");
        int freezeDays=input.integer("freezeDays",0,30);
        require(body.get("withdrawalDays") instanceof List<?>,400,"请选择提现开放日");
        var next=WithdrawalPolicy.fromDays((List<?>)body.get("withdrawalDays"),freezeDays);
        var previous=club.withdrawalPolicy();
        if(!next.equals(previous)){
            require(clubs.updateWithdrawalSettings(club.id,next.withdrawalDaysMask(),next.freezeDays(),clock.millis())==1,
                409,"提现设置未更新，请刷新后重试");
            audit.record(actor.name(),"调整俱乐部提现设置",club.id,
                "每周开放日 "+previous.withdrawalDays()+" → "+next.withdrawalDays()+
                "，冻结期 "+previous.freezeDays()+" → "+next.freezeDays()+" 天");
        }
        return withdrawalView(next);
    }
}
