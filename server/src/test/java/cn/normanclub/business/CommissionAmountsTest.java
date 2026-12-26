package cn.normanclub.business;

import cn.normanclub.business.Rows.Member;
import cn.normanclub.business.Rows.Order;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommissionAmountsTest {
    private static Order order(int amount, int platform) {
        Order o=new Order();
        o.independentCommission=true;
        o.memberCommission=true;
        o.selfOperated=false;
        o.amount=amount;
        o.platformBps=platform;
        o.commissionBps=2000;
        return o;
    }
    private static Member member(int rate) {
        Member m=new Member();
        m.commissionBps=rate;
        return m;
    }

    @Test void newAndHistoricalOrdersKeepDifferentContractsAfterRefund() {
        var o=order(10000,500);
        var team=List.of(member(2000));
        assertEquals(7500,CommissionAmounts.total(o,team));
        assertEquals(2000,CommissionAmounts.clubReward(o,7500));
        o.refundStatus="refunded";
        o.refundAmount=2000;
        assertEquals(6000,CommissionAmounts.total(o,team));
        assertEquals(1600,CommissionAmounts.clubReward(o,6000));
        o.independentCommission=false;
        assertEquals(6400,CommissionAmounts.total(o,team));
        assertEquals(1200,CommissionAmounts.clubReward(o,6400));
        assertFalse(CommissionAmounts.accepts(o,0));
        o.refundAmount=10000;
        assertEquals(0,CommissionAmounts.total(o,team));
    }

    @Test void separateRatesOnlyShareAnUpperBound() {
        var o=order(10000,7500);
        assertEquals(2500,CommissionAmounts.estimate(o,0));
        assertEquals(0,CommissionAmounts.estimate(o,2500));
        assertFalse(CommissionAmounts.accepts(o,2501));
        assertThrows(IllegalStateException.class,()->CommissionAmounts.estimate(o,2501));
        assertFalse(CommissionAmounts.compatible(-1,1000));
        assertFalse(CommissionAmounts.compatible(1000,-1));
        assertTrue(CommissionAmounts.compatible(10000,0));
        o.platformBps=null;
        assertFalse(CommissionAmounts.accepts(o,0));
    }

    @Test void splitGrossBeforeClubRatesAndAllocatePlatformRemainderOnce() {
        var o=order(10001,500);
        var team=List.of(member(1000),member(3000));
        assertEquals(4250,CommissionAmounts.share(o,team,0));
        assertEquals(3250,CommissionAmounts.share(o,team,1));
        assertEquals(2001,CommissionAmounts.clubReward(o,CommissionAmounts.total(o,team)));
        o.refundStatus="refunded";
        o.refundAmount=1;
        assertEquals(7500,CommissionAmounts.total(o,team));
        assertEquals(2000,CommissionAmounts.clubReward(o,7500));
        for (int cents=1;cents<=200;cents++) {
            o.refundAmount=o.amount-cents;
            assertEquals(cents-cents*500/10000,CommissionAmounts.total(o,List.of(member(0),member(0),member(0))));
            assertEquals(0,CommissionAmounts.total(o,List.of(member(9500),member(9500),member(9500))));
        }
    }

    @Test void onlyPostedFeeAdjustmentsReduceSelfOperatedIncome() {
        var o=order(10000,0);
        o.selfOperated=true;
        o.independentCommission=false;
        var team=List.of(member(0),member(0));
        team.getFirst().channelFee=50;
        assertEquals(4950,CommissionAmounts.share(o,team,0));
        assertEquals(5000,CommissionAmounts.share(o,team,1));
        assertEquals(9950,CommissionAmounts.total(o,team));
        assertEquals(0,CommissionAmounts.clubReward(o,9950));
        o.refundAmount=10000;
        o.refundStatus="refunded";
        assertEquals(0,CommissionAmounts.total(o,team));
    }
}
