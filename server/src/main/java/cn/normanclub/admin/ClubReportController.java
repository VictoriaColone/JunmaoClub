package cn.normanclub.admin;

import cn.normanclub.business.AuditService;
import cn.normanclub.business.LedgerMapper;
import cn.normanclub.business.OrderMapper;
import cn.normanclub.business.Rows.ClubSettlement;
import cn.normanclub.business.Rows.ClubSettlementBatch;
import cn.normanclub.business.Rows.Order;
import cn.normanclub.common.ApiResponse;
import cn.normanclub.common.ApiException;
import cn.normanclub.common.Inputs;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static cn.normanclub.business.Rows.map;
import static cn.normanclub.common.ApiException.require;

@RestController
@RequestMapping("/v1/admin")
@Transactional(readOnly=true)
public class ClubReportController {
    private static final int MAX_BATCH_ORDERS=100;
    private static final ZoneId REPORT_ZONE=ZoneId.of("Asia/Shanghai");
    private final ClubReportMapper db;
    private final OrderMapper orders;
    private final LedgerMapper ledger;
    private final AuditService audit;
    private final Clock clock;
    public ClubReportController(ClubReportMapper db,OrderMapper orders,LedgerMapper ledger,AuditService audit,Clock clock){
        this.db=db;this.orders=orders;this.ledger=ledger;this.audit=audit;this.clock=clock;
    }

    @GetMapping("/clubs/reports/{section}")
    ApiResponse<?> platform(@AuthenticationPrincipal Actor actor,@PathVariable String section,
            @RequestParam(required=false) String clubId,@RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="all") String source,@RequestParam(defaultValue="1") int page,
            @RequestParam(required=false) String cutoffDate,
            HttpServletRequest request){
        actor.requireOfficial();
        actor.roles("admin");
        require(Set.of("players","orders","revenue").contains(section),404,"报表不存在");
        var scope=clubId==null||clubId.isBlank()?null:Inputs.identifier(clubId);
        require(cutoffDate==null||section.equals("revenue"),400,"仅收益报表支持结算截止日期");
        Long finishedBefore=cutoffDate==null||cutoffDate.isBlank()?null:finishedBefore(cutoffDate);
        return ApiResponse.ok(report(section,scope,q,source,page,true,finishedBefore),request);
    }

    @GetMapping("/wallet/revenue")
    ApiResponse<?> ownRevenue(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="all") String source,@RequestParam(defaultValue="1") int page,
            @RequestParam(required=false) String cutoffDate,
            HttpServletRequest request){
        actor.roles("admin","finance","viewer");
        // This route never accepts a client-provided scope, even on the official club account.
        require(actor.clubId()!=null&&!actor.clubId().isBlank(),403,"当前账号未关联俱乐部");
        require(cutoffDate==null,400,"仅平台收益报表支持结算截止日期");
        return ApiResponse.ok(report("revenue",actor.clubId(),q,source,page,false,null),request);
    }

    @RequestMapping(path="/clubs/reports/revenue/{orderId}/settle",method={RequestMethod.POST,RequestMethod.PUT})
    @Transactional(isolation=Isolation.READ_COMMITTED)
    ApiResponse<?> settle(@AuthenticationPrincipal Actor actor,@PathVariable String orderId,
            @RequestBody Map<String,Object> body,HttpServletRequest request){
        actor.requireOfficial();actor.roles("admin");
        var in=new Inputs(body,"amount","reference");
        int amount=in.integer("amount",1,Integer.MAX_VALUE);
        String reference=paymentReference(in);
        var order=orders.lock(Inputs.identifier(orderId));
        require(order!=null,404,"订单不存在");
        require(!order.selfOperated,409,"自营订单由系统自动结算，请勿人工办理");
        ClubSettlement previous=ledger.clubSettlement(order.id);
        if(previous!=null){
            require(previous.batchId==null&&previous.amount==amount&&Objects.equals(previous.paymentReference,reference),409,"该订单已有不同的付款确认记录");
            return ApiResponse.ok(settlementView(previous),request);
        }
        require(Boolean.TRUE.equals(db.lockPayoutConfigured(order.clubId)),409,"俱乐部缺少有效收款资料");
        long now=clock.millis();
        verifySettlement(order,amount,now,null);
        var row=settlement(order,amount,actor.id(),now);
        row.paymentReference=reference;
        try{
            ledger.insertClubSettlement(row);
            if(reference!=null)ledger.insertClubSettlementReference(reference,row.orderId,null);
        }catch(DuplicateKeyException e){throw new ApiException(409,"付款流水已用于其他俱乐部结算");}
        audit.record(actor.name(),"确认合作俱乐部报酬已付款",order.id,order.clubId+" · "+amount+" 分");
        return ApiResponse.ok(settlementView(row),request);
    }

    @PostMapping("/clubs/reports/revenue/batch-settle")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    ApiResponse<?> batchSettle(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,HttpServletRequest request){
        actor.requireOfficial();actor.roles("admin");
        var in=new Inputs(body,"clubId","cutoffDate","orders","reference","requestId");
        String clubId=Inputs.identifier(in.text("clubId",1,48));
        String cutoffDate=in.text("cutoffDate",10,10);
        long cutoff=finishedBefore(cutoffDate);
        String requestId=in.text("requestId",8,80);
        require(requestId.matches("[A-Za-z0-9_-]{8,80}"),400,"批次请求编号无效");
        String reference=paymentReference(in);
        var selected=selectedOrders(body.get("orders"));
        String requestHash=settlementRequestHash(clubId,cutoffDate,reference,selected);
        var previous=ledger.clubSettlementBatch(requestId);
        if(previous!=null)return ApiResponse.ok(replayBatch(previous,requestHash),request);

        // All order mutations take the order lock before the club lock. A deterministic order
        // prevents two batches with overlapping orders from locking each other in reverse order.
        List<Order> locked=new ArrayList<>();
        for(String id:selected.keySet()){
            var order=orders.lock(id);
            require(order!=null,404,"订单不存在："+id);
            require(clubId.equals(order.clubId),409,"订单不属于所选俱乐部："+id);
            require(!order.selfOperated,409,"自营订单由系统自动结算，请勿人工办理："+id);
            require(order.finishedAt!=null&&order.finishedAt<cutoff,409,"订单未完成或超出结算截止日期："+id);
            locked.add(order);
        }
        previous=ledger.clubSettlementBatch(requestId);
        if(previous!=null)return ApiResponse.ok(replayBatch(previous,requestHash),request);
        require(Boolean.TRUE.equals(db.lockPayoutConfigured(clubId)),409,"俱乐部缺少有效收款资料");
        long now=clock.millis();
        for(var order:locked){
            require(ledger.clubSettlement(order.id)==null,409,"订单已办理结算："+order.id);
            verifySettlement(order,selected.get(order.id),now,cutoff);
        }

        var batch=new ClubSettlementBatch();
        batch.id=Crypto.id("CB_");batch.clubId=clubId;batch.cutoffDate=cutoffDate;
        batch.requestId=requestId;batch.requestHash=requestHash;batch.paymentReference=reference;
        batch.orderCount=selected.size();batch.amount=selected.values().stream().mapToLong(Integer::longValue).sum();
        batch.settledBy=actor.id();batch.settledAt=now;
        try{ledger.insertClubSettlementBatch(batch);}
        catch(DuplicateKeyException e){
            // Disjoint requests may race for the same request ID. No order has been settled yet.
            var existing=ledger.clubSettlementBatch(requestId);
            require(existing!=null,409,"批次编号重复，请刷新后重试");
            return ApiResponse.ok(replayBatch(existing,requestHash),request);
        }
        try{
            if(reference!=null)ledger.insertClubSettlementReference(reference,null,batch.id);
            for(var order:locked){
                var row=settlement(order,selected.get(order.id),actor.id(),now);
                row.batchId=batch.id;
                ledger.insertClubSettlement(row);
            }
        }catch(DuplicateKeyException e){throw new ApiException(409,"订单或付款流水已经办理结算");}
        audit.record(actor.name(),"确认合作俱乐部批量报酬已付款",batch.id,
            clubId+" · 截止 "+cutoffDate+" · "+batch.orderCount+" 单 · "+batch.amount+" 分");
        return ApiResponse.ok(batchView(batch),request);
    }

    private static String paymentReference(Inputs in){
        String ref=in.optional("reference",100);
        require(ref.codePoints().noneMatch(Character::isISOControl),400,"付款流水包含无效字符");
        return ref.isEmpty()?null:ref;
    }

    private static long finishedBefore(String cutoffDate){
        require(cutoffDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"),400,"结算截止日期须为 YYYY-MM-DD");
        try{
            var date=LocalDate.parse(cutoffDate);
            require(date.getYear()>0,400,"结算截止日期无效");
            return date.plusDays(1).atStartOfDay(REPORT_ZONE).toInstant().toEpochMilli();
        }catch(DateTimeException e){throw new ApiException(400,"结算截止日期无效");}
    }

    private static TreeMap<String,Integer> selectedOrders(Object value){
        require(value instanceof List<?> list&&!list.isEmpty()&&list.size()<=MAX_BATCH_ORDERS,400,"每批请选择 1 至 "+MAX_BATCH_ORDERS+" 笔订单");
        var selected=new TreeMap<String,Integer>();
        for(Object item:(List<?>)value){
            require(item instanceof Map<?,?>,400,"批次订单格式无效");
            var fields=(Map<?,?>)item;
            require(fields.keySet().equals(Set.of("orderId","amount"))&&fields.get("orderId")!=null&&fields.get("amount")!=null,400,"批次订单须提供订单号及待结金额");
            var in=new Inputs(Map.of("orderId",fields.get("orderId"),"amount",fields.get("amount")),"orderId","amount");
            String id=Inputs.identifier(in.text("orderId",1,48));
            int amount=in.integer("amount",1,Integer.MAX_VALUE);
            require(selected.putIfAbsent(id,amount)==null,400,"同一订单不能重复选择");
        }
        return selected;
    }

    private static String settlementRequestHash(String clubId,String cutoffDate,String reference,TreeMap<String,Integer> selected){
        // Identifiers and payment references cannot contain line separators, and order IDs are sorted.
        var text=new StringBuilder(clubId).append('\n').append(cutoffDate).append('\n').append(reference==null?"":reference);
        selected.forEach((id,amount)->text.append('\n').append(id).append(':').append(amount));
        return Crypto.sha256(text.toString());
    }

    private void verifySettlement(Order order,int amount,long now,Long cutoff){
        var filter=new ClubReportMapper.Filter();
        filter.clubId=order.clubId;filter.orderId=order.id;filter.term="%";filter.source="all";filter.now=now;filter.finishedBefore=cutoff;
        var candidate=db.settlementCandidate(filter);
        require(candidate!=null,409,"订单尚未完成或原付款未核验："+order.id);
        require(candidate.settlementEligible,409,candidate.settlementBlockReason+"："+order.id);
        require(candidate.clubUnsettled==amount,409,"请确认当前订单的全部待结报酬金额："+order.id);
    }

    private static ClubSettlement settlement(Order order,int amount,String actorId,long now){
        var row=new ClubSettlement();
        row.orderId=order.id;row.clubId=order.clubId;row.amount=amount;
        row.settledBy=actorId;row.settledAt=now;
        return row;
    }

    private static Map<String,Object> settlementView(ClubSettlement row){
        return map("orderId",row.orderId,"amount",row.amount,"reference",row.paymentReference,"settledAt",row.settledAt);
    }

    private static Map<String,Object> batchView(ClubSettlementBatch batch){
        return map("batchId",batch.id,"clubId",batch.clubId,"amount",batch.amount,"orderCount",batch.orderCount,
            "settledAt",batch.settledAt,"reference",batch.paymentReference);
    }

    private static Map<String,Object> replayBatch(ClubSettlementBatch batch,String requestHash){
        require(batch.requestHash.equals(requestHash),409,"同一批次请求编号不能重复用于不同结算内容");
        return batchView(batch);
    }

    private Map<String,Object> report(String section,String clubId,String q,String source,int page,boolean showPlatformProfit,Long finishedBefore){
        require(page>0 && Set.of("all","h5","mini").contains(source),400,"请检查页码和收益来源");
        require(!section.equals("players")||source.equals("all"),400,"打手列表不支持收益来源筛选");
        var filter=new ClubReportMapper.Filter();
        filter.clubId=clubId;
        filter.term=Inputs.like(q);
        filter.source=source;
        filter.now=clock.millis();
        filter.finishedBefore=finishedBefore;
        filter.size=20;
        filter.offset=(page-1L)*filter.size;
        var result=map("page",page,"pageSize",filter.size);
        switch(section){
            case "players" -> {result.put("totalCount",db.playerCount(filter));result.put("items",db.players(filter));}
            case "orders" -> {result.put("totalCount",db.orderCount(filter));result.put("items",db.orders(filter));}
            case "revenue" -> {
                var totals=db.totals(filter);
                var items=db.revenue(filter);
                result.put("totalCount",totals.totalCount);
                if(showPlatformProfit){
                    result.put("totals",totals);
                    result.put("items",items);
                }else{
                    // Only expose club-facing fields. The platform split remains part of the SQL calculation.
                    result.put("totals",map("totalCount",totals.totalCount,"amount",totals.amount,
                        "orderNet",totals.orderNet,"memberCost",totals.memberCost,"clubProfit",totals.clubProfit,"clubReceivable",totals.clubReceivable,
                        "unpricedCount",totals.unpricedCount,"clubUnsettled",totals.clubUnsettled,"clubSettled",totals.clubSettled,
                        "settlementEligibleCount",totals.settlementEligibleCount,"settlementEligibleAmount",totals.settlementEligibleAmount));
                    result.put("items",items.stream().map(r->map("clubId",r.clubId,"clubNo",r.clubNo,
                        "clubName",r.clubName,"orderId",r.orderId,"productTitle",r.productTitle,
                        "source",r.source,"finishedAt",r.finishedAt,"amount",r.amount,"orderNet",r.orderNet,
                        "memberCost",r.memberCost,"clubProfit",r.clubProfit,"selfOperated",r.selfOperated,
                        "clubReceivable",r.clubReceivable,"clubUnsettled",r.clubUnsettled,
                        "clubSettled",r.clubSettled,"settlementEligible",r.settlementEligible,"settlementStatus",r.settlementStatus,"settlementBlockReason",r.settlementBlockReason)).toList());
                }
            }
            default -> throw new IllegalArgumentException("报表类型无效");
        }
        return result;
    }
}
