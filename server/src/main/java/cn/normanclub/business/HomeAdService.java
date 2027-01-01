package cn.normanclub.business;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import cn.normanclub.business.HomeAdStore.*;
import cn.normanclub.common.*;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import static cn.normanclub.common.ApiException.require;
import static cn.normanclub.business.Rows.map;

@Service
public class HomeAdService {
    private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    private static final long DAY=86_400_000L;
    private static final int WINDOW=15;
    private final HomeAdStore db;
    private final HomeAdMaterials materials;
    private final HomeAdPayments payments;
    private final AuditService audit;
    private final Clock clock;
    private final TransactionTemplate tx;
    public HomeAdService(HomeAdStore db,HomeAdMaterials materials,HomeAdPayments payments,AuditService audit,
                         Clock clock,PlatformTransactionManager manager){
        this.db=db;this.materials=materials;this.payments=payments;this.audit=audit;this.clock=clock;
        tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private void access(Actor a,String kind,boolean official){
        if(official)a.requireOfficialAdmin();
        else {
            a.roles("admin");
            require(a.official()||db.isOwner(a.clubId(),a.id())==1,403,"仅本俱乐部主理人可申请广告位");
        }
        require("products".equals(kind)||"clubs".equals(kind),400,"请选择商品或俱乐部坑位");
    }
    private static LocalDate businessDate(long now){return Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate();}
    // Today's remainder is a gift. Reserve it as well as the full paid period.
    private static long billFrom(LocalDate date,LocalDate today){
        return midnight(date.equals(today)?date.plusDays(1):date);
    }
    private static long midnight(LocalDate date){return date.atStartOfDay(ZONE).toInstant().toEpochMilli();}
    private static boolean open(List<Block> blocks,int slot,String target,long start,long end){
        return blocks.stream().noneMatch(b->(b.slotNo()==slot||b.targetId().equals(target))&&b.startsAt()<end&&b.endsAt()>start);
    }

    public List<Slot> settings(Actor a,String kind){
        access(a,kind,true);
        return db.slots(kind);
    }
    public List<Slot> configure(Actor a,String kind,int number,Map<String,Object> body){
        access(a,kind,true);a.roles("admin");
        var in=new Inputs(body,"dailyPrice","enabled","revision");
        var s=new Slot(number,in.integer("dailyPrice",1,Integer.MAX_VALUE/WINDOW),
                in.bool("enabled"),in.integer("revision",0,Integer.MAX_VALUE-1));
        require(number>=1&&number<=5,400,"请选择有效的坑位");
        return tx.execute(t->{
            db.lockKind(kind);
            require(db.configure(kind,s)==1,409,"坑位配置已变更，请刷新后重试");
            audit.record(a.name(),"调整首页广告位",kind+"-"+number,
                    (s.enabled()?"开放":"暂停")+" · 每日 "+s.dailyPrice()+" 分");
            return db.slots(kind);
        });
    }
    public record Range(String startDate,String firstEnd,String lastEnd) {}
    public record Offer(int slotNo,int dailyPrice,int revision,List<Range> ranges) {}
    public Map<String,Object> available(Actor a,String kind,String target){
        access(a,kind,false);
        var choices=materials.choices(kind,a.clubId());
        if(target!=null)require(choices.stream().anyMatch(c->c.id().equals(target)),404,"请选择本俱乐部可用的卡片");
        long now=clock.millis();
        var first=businessDate(now);
        var slots=db.slots(kind).stream().filter(Slot::enabled).toList();
        String selected=target==null&&choices.size()==1?choices.getFirst().id():target;
        var blocks=db.blocked(kind,midnight(first),midnight(first.plusDays(WINDOW)),now);
        var offers=new ArrayList<Offer>();
        for(var s:slots){
            var ranges=new ArrayList<Range>();
            for(int d=0;d<WINDOW;d++){
                var date=first.plusDays(d);
                long start=midnight(date),paid=billFrom(date,first);
                if(paid-now<=60_000)continue;
                // The first conflict limits the entire interval. Both endpoint dates are inclusive.
                long limit=midnight(first.plusDays(WINDOW));
                for(var block:blocks){
                    if(block.endsAt()>start&&(block.slotNo()==s.slotNo()||block.targetId().equals(selected)))
                        limit=Math.min(limit,block.startsAt());
                }
                if(limit>paid)ranges.add(new Range(date.toString(),businessDate(paid).toString(),businessDate(limit-1).toString()));
            }
            if(!ranges.isEmpty())offers.add(new Offer(s.slotNo(),s.dailyPrice(),s.revision(),ranges));
        }
        return map("today",first.toString(),"choices",choices,"offers",offers,"unavailable",payments.unavailable());
    }

    public Map<String,Object> checkout(Actor a,String kind,String origin,Map<String,Object> body){
        access(a,kind,false);
        var in=new Inputs(body,"requestKey","slotNo","revision","targetId","version","startDate","endDate","quoteDay");
        String key=Inputs.identifier(in.text("requestKey",8,80)),target=Inputs.identifier(in.text("targetId",1,48));
        String version=in.text("version",64,64);
        int number=in.integer("slotNo",1,5),revision=in.integer("revision",1,Integer.MAX_VALUE);
        LocalDate date,last;
        try{
            date=LocalDate.parse(in.text("startDate",10,10));
            last=LocalDate.parse(in.text("endDate",10,10));
        }catch(DateTimeParseException e){throw new ApiException(400,"请选择有效的起止日期");}
        String unavailable=payments.unavailable();
        require(unavailable==null,503,unavailable);
        long start=midnight(date),end=midnight(last.plusDays(1));
        var booking=tx.execute(t->{
            db.lockKind(kind);
            var existing=db.existing(a.clubId(),key);
            if(existing!=null){
                require(existing.kind.equals(kind)&&existing.slotNo==number&&existing.slotRevision==revision
                        &&existing.targetId.equals(target)&&existing.startsAt==start&&existing.endsAt==end&&existing.materialHash.equals(version),
                        409,"该请求已用于其他广告单");
                return existing;
            }
            long now=clock.millis();
            var first=businessDate(now);
            require(first.toString().equals(in.text("quoteDay",10,10)),409,"日期已变化，请刷新后重新选择");
            long paid=billFrom(date,first);
            require(!date.isBefore(first)&&date.isBefore(first.plusDays(WINDOW))&&paid>now+60_000,409,"可用日期已更新，请重新选择");
            var slot=db.slots(kind).get(number-1);
            require(slot.enabled()&&slot.revision()==revision,409,"坑位价格或开放状态已变更，请重新确认");
            var card=materials.find(kind,a.clubId(),target);
            require(card!=null,404,"请选择本俱乐部可用的卡片");
            require(version.equals(HomeAdMaterials.version(card)),409,"卡片内容已变更，请刷新后重新确认");
            require(last.isBefore(first.plusDays(WINDOW))&&end>paid,400,"起止日期须在 15 天内，并至少包含 1 个计费日");
            int days=(int)((end-paid)/DAY);
            require(open(db.blocked(kind,start,end,now),number,target,start,end),409,"该档期的坑位或卡片已被占用，请重新选择");
            var b=new Booking();
            b.id=Crypto.id("AD").substring(0,32);b.kind=kind;b.clubId=a.clubId();b.ownerId=a.id();b.requestKey=key;
            b.slotNo=number;b.slotRevision=revision;b.dailyPrice=slot.dailyPrice();b.periodDays=days;
            b.amount=slot.dailyPrice()*days;b.merchantId=payments.merchantId();b.siteOrigin=origin;
            b.startsAt=start;b.billFrom=paid;b.endsAt=end;b.createdAt=b.updatedAt=now;b.expiresAt=Math.min(paid,now+600_000);
            b.nextCheck=now+15_000;b.status="unpaid";
            materials.snapshot(card,b);db.insert(b);
            audit.record(a.name(),"预订首页广告位",b.id,kind+"-"+number+" · "+b.amount+" 分");
            return b;
        });
        // Never hold a database lock across a provider call.
        return payments.checkout(booking);
    }

    public Map<String,Object> history(Actor a,String kind,boolean official,String status,int page){
        access(a,kind,official);
        require(page>=1&&page<=1000000,400,"页码不正确");
        require(status==null||Set.of("unpaid","pending","approved","closed","refunding","refunded","refund_issue").contains(status),400,"状态不正确");
        String club=official?null:a.clubId();
        long now=clock.millis();
        var rows=db.history(kind,club,status,(page-1)*20).stream().map(b->{
            var view=HomeAdPayments.view(b,false);
            if(("pending".equals(b.status)||"approved".equals(b.status))&&b.endsAt>now&&!materials.matches(b))
                view.put("unavailable",true);
            return view;
        }).toList();
        return map("items",rows,"total",db.count(kind,club,status),"pending",db.count(kind,club,"pending"));
    }
    public Map<String,Object> payment(Actor a,String kind,String id){
        access(a,kind,false);
        var b=owned(kind,id);
        a.requireClub(b.clubId);
        return HomeAdPayments.view(b,true);
    }
    private Booking owned(String kind,String id){
        var b=db.get(Inputs.identifier(id));
        require(b!=null&&kind.equals(b.kind),404,"广告单不存在");
        return b;
    }
    public Booking preview(Actor a,String kind,String id){
        access(a,kind,true);
        var b=owned(kind,id);
        require(b.paidAt!=null&&b.coverKey!=null&&materials.matches(b),404,"该封面已失效");
        return b;
    }
    public Map<String,Object> review(Actor a,String kind,String id,Map<String,Object> body){
        access(a,kind,true);a.roles("admin");
        var in=new Inputs(body,"approve","reason");
        boolean approve=in.bool("approve");
        String reason=approve?"":in.optional("reason",120);
        var row=tx.execute(t->{
            db.lockKind(kind);
            var b=db.lock(Inputs.identifier(id));
            require(b!=null&&b.kind.equals(kind)&&b.paidAt!=null,404,"广告单不存在");
            require(b.status.equals("pending"),409,"申请已处理，请刷新列表");
            long now=clock.millis();
            if(b.billFrom<=now)HomeAdPayments.refunding(b,now,"已超过审核截止时间");
            else {
                b.reviewerId=a.id();b.reviewedAt=now;
                if(approve){
                    require(materials.matches(b),409,"卡片已修改、下架或俱乐部已暂停，请拒绝并退款");
                    b.status="approved";b.nextCheck=null;b.updatedAt=now;
                }else HomeAdPayments.refunding(b,now,reason.isBlank()?"审核未通过":reason);
            }
            db.save(b);
            audit.record(a.name(),b.status.equals("approved")?"通过广告申请":"广告原路退款",id,kind+"-"+b.slotNo);
            return b;
        });
        if(row.status.equals("refunding"))payments.sync(row.id);
        return HomeAdPayments.view(db.get(row.id),false);
    }
}
