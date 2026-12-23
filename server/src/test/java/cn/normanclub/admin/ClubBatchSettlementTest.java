package cn.normanclub.admin;

import cn.normanclub.business.LedgerMapper;
import cn.normanclub.business.OrderService;
import cn.normanclub.common.ApiException;
import cn.normanclub.common.ReportDateRange;
import cn.normanclub.wallet.WalletService;
import cn.normanclub.security.Actor;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.NONE,properties={
    "spring.datasource.url=jdbc:h2:mem:club_batch_settlement;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa","spring.datasource.password=","club.development=true","club.jobs-enabled=false",
    "club.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "club.hash-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
})
class ClubBatchSettlementTest {
    private static final String CLUB="batch-partner",OTHER="batch-other",DATE="2026-12-18";
    private static final long END=LocalDate.parse(DATE).plusDays(1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
    private static final Actor ADMIN=new Actor("batch-admin","平台管理员","admin",null,"","staff",false);
    private static final Actor CLUB_ADMIN=new Actor("partner-admin","俱乐部管理员","admin",null,"","staff",false,CLUB);
    @Autowired ClubReportController reports;
    @Autowired OrderService orders;
    @Autowired WalletService wallets;
    @Autowired LedgerMapper ledger;
    @Autowired JdbcTemplate db;

    @Test void orderManagementPagesTheEntireClubAndFindsHistoryBeyondTheRecentFeed(){
        String scope="long-history";
        club(scope,"711004");
        var manager=new Actor("history-admin","主管","admin",null,"","staff",false,scope);
        order("history-first",scope,END-1);
        db.update("""
            INSERT INTO club_order(id,club_id,self_operated,platform_bps,boss_id,boss_name,game_id,game_name,region,
                service_type,task,unit_price,quantity,amount,commission_bps,earnings,status,note,created_at,expires_at)
            SELECT CONCAT('history-',gen.n),?,FALSE,500,'buyer-history-first','买家','delta','三角洲','国服','escort','',
                   10000,1,10000,2000,8000,'unpaid','',?,? FROM SYSTEM_RANGE(1,500) AS gen(n)
            """,scope,END,END+600000);
        var last=orders.adminPage(manager,6,100,null,null,null,"",ReportDateRange.ALL);
        assertEquals(501L,last.get("totalCount"));
        assertEquals("history-first",((Map<?,?>)((List<?>)last.get("items")).getFirst()).get("id"));
        var history=orders.adminPage(manager,1,8,null,null,null,"",ReportDateRange.parse(DATE,DATE));
        assertEquals(1L,history.get("totalCount"));
        assertEquals(1L,((Map<?,?>)history.get("counts")).get("completed"));
        assertNull(((Map<?,?>)history.get("counts")).get("unpaid"));
        assertEquals(400,assertThrows(ApiException.class,()->orders.adminPage(manager,1,201,null,null,null,"",ReportDateRange.ALL)).status);
    }

    @Test void reportsUseShanghaiCreationOrCompletionDaysBeforeCountingAndPaging(){
        String scope="dated-partner";
        club(scope,"711003");
        var manager=new Actor("dates-admin","主管","admin",null,"","staff",false,scope);
        var request=new MockHttpServletRequest();
        var dates=ReportDateRange.parse(DATE,DATE);
        // Each fixture is placed two seconds before completion.
        order("dated-before",scope,END-86_400_001);
        order("dated-first",scope,END-86_400_000);
        order("dated-last",scope,END-1);
        order("dated-next",scope,END);
        db.update("UPDATE payment_attempt SET channel='wechat_virtual' WHERE order_id='dated-last'");

        var placed=(Map<?,?>)reports.platform(ADMIN,"orders",scope,"","all",1,DATE,DATE,null,request).data();
        assertEquals(2L,placed.get("totalCount"));
        assertEquals(List.of("dated-next","dated-last"),((List<?>)placed.get("items")).stream()
            .map(ClubReportMapper.OrderRow.class::cast).map(o->o.orderId).toList());
        var page=orders.adminPage(manager,2,1,"completed","escort","delta","DATED",dates);
        assertEquals(2L,page.get("totalCount"));
        assertEquals(2L,((Map<?,?>)page.get("counts")).get("all"));
        assertEquals("dated-last",((Map<?,?>)((List<?>)page.get("items")).getFirst()).get("id"));
        assertEquals(0L,orders.adminPage(manager,1,8,"waiting",null,null,"",dates).get("totalCount"));

        var revenue=(Map<?,?>)reports.platform(ADMIN,"revenue",scope,"","all",1,DATE,DATE,null,request).data();
        var totals=(ClubReportMapper.Totals)revenue.get("totals");
        assertEquals(2L,totals.totalCount);
        assertEquals(3000,totals.clubProfit);
        var own=(Map<?,?>)reports.ownRevenue(manager,"","mini",1,DATE,DATE,null,request).data();
        assertEquals(1L,own.get("totalCount"));
        assertEquals("dated-last",((Map<?,?>)((List<?>)own.get("items")).getFirst()).get("orderId"));
        assertFalse(((Map<?,?>)own.get("totals")).containsKey("platformProfit"));
        var summary=wallets.financeOverview(manager,1,dates);
        var platform=(Map<?,?>)summary.get("platform");
        var members=(Map<?,?>)summary.get("members");
        assertEquals(totals.clubProfit,platform.get("profit"));
        assertEquals(20000L,platform.get("amount"));
        assertEquals(2L,members.get("totalCount"));
        assertEquals(16000L,members.get("balance"));
        assertEquals(2,((List<?>)members.get("sources")).size());
        assertEquals(2,((List<?>)members.get("items")).size());
        assertEquals(4L,orders.adminPage(manager,1,8,null,null,null,"",ReportDateRange.ALL).get("totalCount"));
        var throughDate=(Map<?,?>)reports.platform(ADMIN,"revenue",scope,"","all",1,null,DATE,null,request).data();
        assertEquals(3L,throughDate.get("totalCount"));
        assertEquals(2L,orders.adminPage(manager,1,8,null,null,null,"",ReportDateRange.parse(DATE,null)).get("totalCount"));
        assertEquals(400,assertThrows(ApiException.class,()->ReportDateRange.parse("2026-12-19",DATE)).status);
        assertEquals(400,assertThrows(ApiException.class,()->ReportDateRange.parse("2026-02-29",null)).status);
        assertEquals(400,assertThrows(ApiException.class,()->reports.platform(ADMIN,"revenue",scope,"","all",1,DATE,DATE,DATE,request)).status);
    }

    @Test void cutoffScopeAndAtomicBatchReceiptAreEnforcedAndRetriesAreIdempotent() throws Exception {
        club(CLUB,"711001");club(OTHER,"711002");
        order("early",CLUB,END-86_400_000);
        order("last",CLUB,END-1);
        order("next-day",CLUB,END);
        order("refund-pending",CLUB,END-1000);
        order("virtual-pending",CLUB,END-2000);
        order("single",CLUB,END-3000);
        order("other-club",OTHER,END-4000);
        db.update("UPDATE club_order SET refund_status='pending' WHERE id='refund-pending'");
        db.update("UPDATE payment_attempt SET channel='wechat_virtual' WHERE order_id='virtual-pending'");

        var request=new MockHttpServletRequest();
        assertEquals(403,assertThrows(ApiException.class,()->reports.platform(CLUB_ADMIN,"revenue",CLUB,"","all",1,null,null,DATE,request)).status);
        assertEquals(400,assertThrows(ApiException.class,()->reports.ownRevenue(CLUB_ADMIN,"","all",1,null,null,DATE,request)).status);
        assertEquals(400,assertThrows(ApiException.class,()->reports.platform(ADMIN,"orders",CLUB,"","all",1,null,null,DATE,request)).status);
        assertEquals(400,assertThrows(ApiException.class,()->reports.platform(ADMIN,"revenue",CLUB,"","all",1,null,null,"2026-02-30",request)).status);
        var filtered=platform(CLUB,DATE);
        assertEquals(5L,filtered.get("totalCount"));
        var items=(List<?>)filtered.get("items");
        assertFalse(items.stream().map(ClubReportMapper.RevenueRow.class::cast).anyMatch(row->row.orderId.equals("next-day")||row.orderId.equals("other-club")));
        assertEquals(3,((ClubReportMapper.Totals)filtered.get("totals")).settlementEligibleCount);
        assertEquals(6L,platform(CLUB,null).get("totalCount"));

        var mixed=batch(CLUB,DATE,"invalid-date-batch","fixture-invalid",item("early"),item("next-day"));
        assertEquals(409,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,mixed,request)).status);
        assertNull(ledger.clubSettlement("early"));
        assertNull(ledger.clubSettlementBatch("invalid-date-batch"));
        assertEquals(409,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,batch(CLUB,DATE,"invalid-scope-batch",null,item("early"),item("other-club")),request)).status);
        assertEquals(400,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,batch(CLUB,DATE,"duplicate-order-batch",null,item("early"),item("early")),request)).status);
        assertEquals(409,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,batch(CLUB,DATE,"refund-guard-batch",null,item("early"),item("refund-pending")),request)).status);
        assertEquals(409,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,batch(CLUB,DATE,"channel-guard-batch",null,item("early"),item("virtual-pending")),request)).status);
        assertEquals(409,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,batch(CLUB,DATE,"amount-guard-batch",null,item("early"),Map.of("orderId","last","amount",9499)),request)).status);
        assertNull(ledger.clubSettlement("early"));
        assertNull(ledger.clubSettlement("last"));

        reports.settle(ADMIN,"single",Map.of("amount",9500,"reference","already-single"),request);
        var referenceCollision=batch(CLUB,DATE,"actual-batch-request","already-single",item("early"),item("last"));
        assertEquals(409,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,referenceCollision,request)).status);
        assertNull(ledger.clubSettlementBatch("actual-batch-request"));
        assertNull(ledger.clubSettlement("early"));
        assertNull(ledger.clubSettlement("last"));

        var valid=batch(CLUB,DATE,"actual-batch-request","actual-batch-reference",item("last"),item("early"));
        assertEquals(403,assertThrows(ApiException.class,()->reports.batchSettle(CLUB_ADMIN,valid,request)).status);
        var gate=new CountDownLatch(1);
        Object result;
        try(var workers=Executors.newFixedThreadPool(2)){
            Callable<Object> sameRequest=()->{gate.await();return reports.batchSettle(ADMIN,valid,new MockHttpServletRequest()).data();};
            var first=workers.submit(sameRequest);var second=workers.submit(sameRequest);gate.countDown();
            result=first.get(20,TimeUnit.SECONDS);
            assertEquals(result,second.get(20,TimeUnit.SECONDS));
        }
        var receipt=(Map<?,?>)result;
        String batchId=(String)receipt.get("batchId");
        assertEquals(19000L,receipt.get("amount"));
        assertEquals(2,receipt.get("orderCount"));
        assertEquals(CLUB,receipt.get("clubId"));
        assertEquals("actual-batch-reference",receipt.get("reference"));
        assertEquals(receipt,reports.batchSettle(ADMIN,batch(CLUB,DATE,"actual-batch-request","actual-batch-reference",item("early"),item("last")),request).data());
        assertEquals(409,assertThrows(ApiException.class,()->reports.batchSettle(ADMIN,batch(CLUB,"2026-12-19","actual-batch-request","actual-batch-reference",item("early"),item("last")),request)).status);
        assertEquals(batchId,ledger.clubSettlement("early").batchId);
        assertEquals(batchId,ledger.clubSettlement("last").batchId);
        assertNull(ledger.clubSettlement("early").paymentReference);
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM club_service_payment_reference WHERE batch_id=?",Integer.class,batchId));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM club_service_settlement WHERE batch_id=?",Integer.class,batchId));

        assertEquals(409,assertThrows(ApiException.class,()->reports.settle(ADMIN,"early",Map.of("amount",9500),request)).status);
        assertEquals(409,assertThrows(ApiException.class,()->reports.settle(ADMIN,"other-club",Map.of("amount",9500,"reference","actual-batch-reference"),request)).status);
        assertNull(ledger.clubSettlement("other-club"));
        assertEquals(28500L,((ClubReportMapper.Totals)platform(CLUB,DATE).get("totals")).clubSettled);
        assertEquals(0,((ClubReportMapper.Totals)platform(CLUB,DATE).get("totals")).settlementEligibleCount);
    }

    private Map<?,?> platform(String club,String date){
        return (Map<?,?>)reports.platform(ADMIN,"revenue",club,"","all",1,null,null,date,new MockHttpServletRequest()).data();
    }

    private static Map<String,Object> item(String id){return Map.of("orderId",id,"amount",9500);}
    @SafeVarargs private static Map<String,Object> batch(String club,String date,String key,String reference,Map<String,Object>... items){
        var result=new java.util.LinkedHashMap<String,Object>();
        result.put("clubId",club);result.put("cutoffDate",date);result.put("requestId",key);result.put("orders",List.of(items));
        if(reference!=null)result.put("reference",reference);
        return result;
    }

    private void club(String id,String number){
        db.update("""
            INSERT INTO operating_club(id,club_no,name,status,platform_bps,bank_name,bank_holder,bank_card,created_at,updated_at)
            VALUES(?,?,?,'active',500,'测试银行','holder-fixture','card-fixture',1,1)
            """,id,number,id);
    }

    private void order(String id,String club,long finishedAt){
        String buyer="buyer-"+id,member="member-"+id,player="player-"+id,payment="payment-"+id,income="income-"+id;
        long paidAt=finishedAt-1000;
        db.update("INSERT INTO club_user(id,name,created_at) VALUES(?,'买家',1),(?,'成员',1)",buyer,member);
        db.update("""
            INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,bio,created_at)
            VALUES(?,?,'成员','','[]','[]','blue','M','',1)
            """,player,member);
        db.update("""
            INSERT INTO club_order(id,club_id,self_operated,platform_bps,boss_id,boss_name,game_id,game_name,region,service_type,task,
                unit_price,quantity,amount,commission_bps,earnings,status,note,created_at,expires_at,paid_at,finished_at,payment_id,settlement_id)
            VALUES(?,?,FALSE,500,?,'买家','delta','三角洲','国服','escort','',10000,1,10000,2000,8000,'completed','',?,?,?,?,?,?)
            """,id,club,buyer,paidAt-1000,paidAt+600000,paidAt,finishedAt,payment,income);
        db.update("""
            INSERT INTO payment_attempt(id,order_id,user_id,channel,request_key,amount,currency,status,transaction_id,merchant_id,created_at,updated_at)
            VALUES(?,?,?,'wechat_h5',?,10000,'CNY','paid',?,'merchant-fixture',?,?)
            """,payment,id,buyer,"req-"+id,"txn-"+id,paidAt,paidAt);
        db.update("INSERT INTO order_member(order_id,player_id,name,position,settlement_id,commission_bps) VALUES(?,?,'成员',0,?,2000)",id,player,income);
        db.update("INSERT INTO income_entry(id,order_id,player_id,player_name,amount,status,created_at) VALUES(?,?,?,'成员',8000,'credited',?)",income,id,player,finishedAt);
        db.update("INSERT INTO wallet_income(income_id,order_id,player_id,club_id,fund_mode,amount,release_at) VALUES(?,?,?,?,'real',8000,?)",income,id,player,club,finishedAt);
    }
}
