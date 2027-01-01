package cn.normanclub.business;

import java.util.ArrayList;
import java.util.List;
import cn.normanclub.business.Rows.*;

/** Amounts in cents, rates in basis points. No floating point in booking or refunds. */
public final class CommissionAmounts {
    private static final int FULL = 10_000;
    private CommissionAmounts() { }

    public static boolean compatible(int platform, int club) {
        return platform >= 0 && platform <= FULL && club >= 0 && club <= FULL - platform;
    }

    public static boolean accepts(Order order, int club) {
        // A later rate reduction must not spend a previously promised referral twice.
        if (club < order.referralBps) return false;
        // Some historical orders predate the platform snapshot.
        if (order.platformBps == null) return !order.independentCommission;
        return order.independentCommission ? compatible(order.platformBps, club) : club >= order.platformBps;
    }

    private static int fee(int gross, int bps) { return (int)((long)gross * bps / FULL); }
    private static int net(int gross, int club) { return fee(gross, FULL - club); }

    public static int revenue(Order order) {
        return Math.max(0,order.amount-("refunded".equals(order.refundStatus)&&order.refundAmount!=null?order.refundAmount:0));
    }

    /** Additional channel funding required for a partner club payout. Null denotes an inconsistent or missing historical rate. */
    public static Integer clubReward(Order order,long memberCost){
        long surplus=(long)revenue(order)-memberCost;
        if(surplus<0)return null;
        if(order.selfOperated)return 0;
        if(order.platformBps==null)return null;
        int platform=fee(revenue(order),order.platformBps);
        return surplus>=platform?(int)(surplus-platform):null;
    }

    public static int estimate(Order order, int club) {
        return memberNet(order, 0, revenue(order), club);
    }

    private static int memberNet(Order order, int before, int gross, int club) {
        if (!order.independentCommission) return net(gross, club);
        if (!accepts(order, club)) throw new IllegalStateException("订单分佣比例异常");
        // Split the order-level platform fee by cumulative gross. This accounts for every
        // cent exactly once. Keep the club's original per-person rounding on the same gross.
        int platform = fee(before + gross, order.platformBps) - fee(before, order.platformBps);
        return Math.max(0, net(gross, club) - platform);
    }

    public static int share(Order order,List<Member> members,int index){
        int n=members.size();
        if(!order.memberCommission)return order.earnings/n+(index<order.earnings%n?1:0);
        int amount=revenue(order);
        int before=amount/n*index+Math.min(index,amount%n);
        int gross=amount/n+(index<amount%n?1:0);
        Member member=members.get(index);
        int net=memberNet(order,before,gross,member.commissionBps==null?order.commissionBps:member.commissionBps);
        // Only explicitly booked, order-specific fee adjustments reduce a member's income.
        // A full refund leaves no income or fee to distribute.
        return Math.max(0,net-member.channelFee);
    }

    /** One order-level reward, funded by the club. Never split it across the service team. */
    public static int referral(Order order) {
        if (order.referrerId == null || !"completed".equals(order.status)) return 0;
        return fee(revenue(order), order.referralBps);
    }

    public static void updateTotals(Order order,List<Member> members) {
        order.referralAmount = referral(order);
        order.earnings = Math.addExact(total(order,members), order.referralAmount);
    }

    /** Wallet payees are distinct from service membership and confer no order permissions.
     *  One income per (order, player). Keep the original payee on refunds down to zero. */
    public static List<Member> payees(Order order,List<Member> team) {
        int reward = referral(order);
        var payees = new ArrayList<Member>();
        boolean included = false;
        for (int n=0; n<team.size(); n++) {
            Member member = team.get(n);
            Member payee = new Member();
            payee.playerId = member.playerId;
            payee.name = member.name;
            payee.settlementId = member.settlementId;
            payee.earnings = share(order,team,n);
            if (member.playerId.equals(order.referrerId)) {
                included = true;
                payee.earnings += reward;
            }
            payees.add(payee);
        }
        if (!included && (reward>0 || order.referralIncomeId!=null)) {
            Member referral = new Member();
            referral.playerId = order.referrerId;
            referral.name = order.referrerName;
            referral.settlementId = order.referralIncomeId;
            referral.earnings = reward;
            payees.add(referral);
        }
        return payees;
    }

    public static int total(Order order,List<Member> members){
        if(!order.memberCommission)return net(revenue(order),order.commissionBps);
        if(members.isEmpty())return estimate(order,order.commissionBps);
        int total=0;
        for(int n=0;n<members.size();n++)total+=share(order,members,n);
        return total;
    }
}
