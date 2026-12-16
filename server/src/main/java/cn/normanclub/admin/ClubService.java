package cn.normanclub.admin;

import cn.normanclub.business.AuditService;
import cn.normanclub.business.PresenceUpdates;
import cn.normanclub.common.ApiException;
import cn.normanclub.common.Inputs;
import cn.normanclub.common.ServiceText;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import java.time.Clock;
import java.text.Normalizer;
import java.util.Locale;
import java.util.List;
import java.util.Map;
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

    public ClubService(ClubMapper clubs, StaffService staff, Clock clock, AuditService audit, PresenceUpdates presence) {
        this.clubs=clubs;this.staff=staff;this.clock=clock;this.audit=audit;this.presence=presence;
    }

    private void platform(Actor actor) { actor.requireOfficial(); actor.roles("admin"); }

    public List<ClubMapper.Club> list(Actor actor) {
        platform(actor);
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
        Inputs in=new Inputs(body,"name","ownerName","username","password","merchantId");
        String merchant=in.optional("merchantId",32);
        require(merchant.isEmpty()||merchant.matches("[0-9]{6,20}"),400,"请检查微信支付商户号");
        String name=Normalizer.normalize(in.text("name",2,40),Normalizer.Form.NFKC).strip().replaceAll("\\p{Zs}+"," ");
        ServiceText.check(name);
        String reservedName=name.toLowerCase(Locale.ROOT);
        require(name.length()>=2 && name.length()<=40 && reservedName.length()<=60
                && name.codePoints().noneMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT),400,"请填写有效俱乐部名称");
        String id=Crypto.id("c_"),receipt=Crypto.token();
        clubs.lockNumberSeries();
        String number=nextOrdinaryNumber(clubs.lastOrdinaryNumber());
        try {
            clubs.insert(id,number,name,reservedName,Crypto.sha256(receipt),merchant.isEmpty()?null:merchant,clock.millis());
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
        require(!Actor.OFFICIAL.equalsIgnoreCase(id),403,"不能变更官方俱乐部的状态或抽佣比例");
        Inputs input=new Inputs(body,"status","platformBps","expectedPlatformBps");
        var club=clubs.lock(Inputs.identifier(id));
        require(club!=null && id.equals(club.id),404,"俱乐部不存在");
        long now=clock.millis();
        if(!input.has("status")){
            require("active".equals(club.status)||"paused".equals(club.status),409,"仅可调整已入驻俱乐部的抽佣比例");
            int bps=input.integer("platformBps",0,10000);
            int expected=input.integer("expectedPlatformBps",0,10000);
            require(club.platformBps!=null && club.platformBps==expected,409,"抽佣比例已变化，请刷新后重试");
            if(bps!=expected){
                clubs.terms(id,bps,now);
                audit.record(actor.name(),"调整俱乐部抽佣比例",id,expected+" → "+bps+" 基点");
            }
            return;
        }
        require(!input.has("expectedPlatformBps"),400,"请单独调整抽佣比例");
        String next=input.text("status",1,16);
        boolean allowed=switch(next) {
            case "paused" -> club.status.equals("active");
            case "active" -> club.status.equals("paused")||club.status.equals("pending");
            case "rejected" -> club.status.equals("pending");
            case "removed" -> club.status.equals("active")||club.status.equals("paused");
            default -> false;
        };
        require(allowed,409,"俱乐部状态已变化，请刷新后重试");
        if(next.equals("active")&&club.status.equals("pending")){
            clubs.terms(id,input.integer("platformBps",0,10000),now);
            require(clubs.enable(id,club.ownerId)==1,409,"主理人账号不可用");
        }else require(!input.has("platformBps"),400,"仅审核入驻时填写约定比例");
        if(next.equals("rejected")){
            // Credentials reserved during review were never enabled. Allow a corrected application.
            require(clubs.releaseName(id)==1&&clubs.discardPendingOwner(id,club.ownerId)==1,409,"申请状态已变化");
        }
        if (next.equals("removed")) {
            require(clubs.outstanding(id)==0,409,"仍有未完结订单或售后，请先暂停营业并处理完毕");
            clubs.disable(id);
            clubs.revoke(id);
            clubs.closeApplications(id,now);
        }
        require(clubs.change(id,next,now)==1,409,"状态未更新");
        audit.record(actor.name(),"俱乐部营业状态变更",id,club.status+" → "+next);
        presence.changed();
    }
}
