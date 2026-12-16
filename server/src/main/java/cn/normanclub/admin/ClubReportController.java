package cn.normanclub.admin;

import cn.normanclub.common.ApiResponse;
import cn.normanclub.common.Inputs;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static cn.normanclub.business.Rows.map;
import static cn.normanclub.common.ApiException.require;

@RestController
@RequestMapping("/v1/admin")
@Transactional(readOnly=true)
public class ClubReportController {
    private final ClubReportMapper db;
    public ClubReportController(ClubReportMapper db){this.db=db;}

    @GetMapping("/clubs/reports/{section}")
    ApiResponse<?> platform(@AuthenticationPrincipal Actor actor,@PathVariable String section,
            @RequestParam(required=false) String clubId,@RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="all") String source,@RequestParam(defaultValue="1") int page,
            HttpServletRequest request){
        actor.requireOfficial();
        actor.roles("admin");
        require(Set.of("players","orders","revenue").contains(section),404,"报表不存在");
        var scope=clubId==null||clubId.isBlank()?null:Inputs.identifier(clubId);
        return ApiResponse.ok(report(section,scope,q,source,page,true),request);
    }

    @GetMapping("/wallet/revenue")
    ApiResponse<?> ownRevenue(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="all") String source,@RequestParam(defaultValue="1") int page,
            HttpServletRequest request){
        actor.roles("admin","finance","viewer");
        // This route never accepts a client-provided scope, even on the official club account.
        require(actor.clubId()!=null&&!actor.clubId().isBlank(),403,"当前账号未关联俱乐部");
        return ApiResponse.ok(report("revenue",actor.clubId(),q,source,page,actor.official()),request);
    }

    private Map<String,Object> report(String section,String clubId,String q,String source,int page,boolean showPlatformProfit){
        require(page>0 && Set.of("all","h5","mini").contains(source),400,"请检查页码和收益来源");
        require(!section.equals("players")||source.equals("all"),400,"打手列表不支持收益来源筛选");
        var filter=new ClubReportMapper.Filter();
        filter.clubId=clubId;
        filter.term=Inputs.like(q);
        filter.source=source;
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
                        "orderNet",totals.orderNet,"memberCost",totals.memberCost,"clubProfit",totals.clubProfit,
                        "unpricedCount",totals.unpricedCount));
                    result.put("items",items.stream().map(r->map("clubId",r.clubId,"clubNo",r.clubNo,
                        "clubName",r.clubName,"orderId",r.orderId,"productTitle",r.productTitle,
                        "source",r.source,"finishedAt",r.finishedAt,"amount",r.amount,"orderNet",r.orderNet,
                        "memberCost",r.memberCost,"clubProfit",r.clubProfit)).toList());
                }
            }
            default -> throw new IllegalArgumentException("报表类型无效");
        }
        return result;
    }
}
