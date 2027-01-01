package cn.normanclub.business;

import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import cn.normanclub.business.Rows.*;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;

@Component
public class OrderViews {
    private final CatalogMapper catalog;private final OrderMapper orders;private final LedgerMapper ledger;private final JsonMapper json;private final Crypto crypto;
    public OrderViews(OrderMapper orders,LedgerMapper ledger,JsonMapper json,Crypto crypto,CatalogMapper catalog){this.catalog=catalog;this.orders=orders;this.ledger=ledger;this.json=json;this.crypto=crypto;}

    public List<Map<String,Object>> list(List<Order> batch,Actor actor,boolean offerOnly,Profile hallReceiver){
        if(batch.isEmpty())return List.of();
        List<String> ids=batch.stream().map(o->o.id).toList();
        Map<String,List<Member>> teams=orders.membersForOrders(ids).stream().collect(Collectors.groupingBy(m->m.orderId));
        Map<String,List<Event>> timelines=orders.eventsForOrders(ids).stream().collect(Collectors.groupingBy(e->e.orderId));
        List<String> settlements=batch.stream().filter(o->o.settlementId!=null).map(o->o.id).toList();
        Map<String,Set<String>> paidByOrder=settlements.isEmpty()?Map.of():ledger.paidSharesForOrders(settlements).stream()
            .collect(Collectors.groupingBy(i->i.orderId,Collectors.mapping(i->i.playerId,Collectors.toSet())));
        Profile receiver=!offerOnly&&batch.stream().anyMatch(o->estimateFor(o,actor))?catalog.profile(actor.playerId()):hallReceiver;
        var rates=receiver==null||batch.stream().allMatch(o->Actor.OFFICIAL.equals(o.clubId))?Map.<String,Integer>of():catalog.qualifications(receiver.id).stream()
            .collect(Collectors.toMap(q->q.clubId,q->q.commissionBps,(a,b)->a));
        return batch.stream().map(o->{
            List<Member> team=teams.getOrDefault(o.id,List.of());
            Set<String> paid=paidByOrder.getOrDefault(o.id,Set.of());
            boolean fullyPaid=team.stream().allMatch(m->paid.contains(m.playerId))&&(o.referralIncomeId==null||paid.contains(o.referrerId));
            return render(o,actor,team,timelines.getOrDefault(o.id,List.of()),fullyPaid,offerOnly,receiver==null?null:rates.getOrDefault(o.clubId,receiver.commissionBps));
        }).toList();
    }

    public Map<String,Object> view(Order o,Actor actor){
        List<Member> team=orders.members(o.id);
        boolean fullyPaid=o.settlementId!=null&&CommissionAmounts.payees(o,team).stream().allMatch(m->{
            Income income=ledger.income(o.id,m.playerId);
            return income!=null&&"paid".equals(income.status);
        });
        Profile receiver=estimateFor(o,actor)?catalog.profile(actor.playerId()):null;
        var cert=receiver==null?null:catalog.certificate(receiver.id,o.clubId,o.serviceType,o.gameId);
        return render(o,actor,team,orders.events(o.id),fullyPaid,false,cert==null?null:cert.commissionBps);
    }

    public Map<String,Object> view(Order o){
        return view(o,null);
    }

    private Map<String,Object> render(Order o,Actor actor,List<Member> team,List<Event> timeline,boolean fullyPaid,
                                      boolean offerOnly,Integer rate){
        Map<String,Object> result=json.convertValue(o,new TypeReference<LinkedHashMap<String,Object>>(){});
        result.values().removeIf(Objects::isNull);
        result.remove("contactPhoneEnc");result.remove("contactWechatEnc");result.remove("gameAccountEnc");
        for (int i=0;i<team.size();i++) team.get(i).earnings=CommissionAmounts.share(o,team,i);
        if(o.referrerId!=null&&!offerOnly&&actor!=null&&(actor.staff()||o.bossId.equals(actor.id()))){
            result.put("referrerId",o.referrerId);
            result.put("referrerName",o.referrerName);
            if(actor.staff()){
                result.put("referralBps",o.referralBps);
                result.put("referralAmount",o.referralAmount);
            }
        }
        result.put("team",team);result.put("timeline",timeline);
        if("confirming".equals(o.status))timeline.stream().filter(e->OrderMapper.COMPLETION_SUBMITTED_EVENT.equals(e.label))
            .mapToLong(e->e.at).max().ifPresent(submitted->result.put("autoConfirmAt",submitted+OrderService.AUTO_CONFIRM_DELAY_MS));
        if(o.settlementId!=null)result.put("settlementStatus",fullyPaid?"paid":"credited");
        if(rate!=null&&estimateFor(o,actor)&&(o.preferredPlayerId==null||o.preferredPlayerId.equals(actor.playerId()))){
            result.put("estimatedCommissionBps",rate);
            result.put("earnings",CommissionAmounts.accepts(o,rate)?CommissionAmounts.estimate(o,rate):0);
        }
        if(!offerOnly&&actor!=null&&(actor.staff()||o.bossId.equals(actor.id())||team.stream().anyMatch(m->m.playerId.equals(actor.playerId())))){
            if(o.gameAccountEnc!=null)result.put("gameAccount",crypto.decrypt(o.gameAccountEnc));
            if(o.contactPhoneEnc!=null)result.put("contactPhone",crypto.decrypt(o.contactPhoneEnc));
            if(o.contactWechatEnc!=null)result.put("contactWechat",crypto.decrypt(o.contactWechatEnc));
        }
        return result;
    }

    private boolean estimateFor(Order o,Actor actor){
        return actor!=null&&o.memberCommission&&o.playerId==null&&!actor.staff()&&!o.bossId.equals(actor.id())&&actor.playerId()!=null;
    }

    public static Map<String,Object> income(Income i){return Rows.map("id",i.id,"clubId",i.clubId,"playerId",i.playerId,"playerName",i.playerName,"orderIds",List.of(i.orderId),"amount",i.amount,"referralAmount",i.referralAmount,"status",i.status,"createdAt",i.createdAt,"paidAt",i.paidAt);}
}
