package cn.normanclub.admin;

import cn.normanclub.business.AuditService;
import cn.normanclub.business.LedgerMapper;
import cn.normanclub.business.OrderMapper;
import cn.normanclub.common.ApiException;
import cn.normanclub.common.ReportDateRange;
import cn.normanclub.security.Actor;
import cn.normanclub.wallet.WalletMapper;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class ClubFundingScopeTest {
    private static final long NOW=100;

    @Test void v54AdjustsStandardRatesAndOfficialZeroRateWithoutRepricingOrders() throws Exception {
        String url="jdbc:h2:mem:referral_rates_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(Connection db=DriverManager.getConnection(url,"sa","")){
            var ds=new SingleConnectionDataSource(db,true);
            Flyway.configure().dataSource(ds).target("53").load().migrate();
            sql(db,"INSERT INTO club_user(id,name,created_at) VALUES('buyer','用户',1),('member-user','成员',1),('second-user','成员二',1),('third-user','成员三',1)");
            sql(db,"""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,bio,created_at,commission_bps)
                VALUES('member','member-user','成员','','[]','[]','blue','M','',1,2000),
                      ('second','second-user','成员二','','[]','[]','blue','M','',1,1750),
                      ('third','third-user','成员三','','[]','[]','blue','M','',1,0),
                      ('ordinary','buyer','用户','','[]','[]','blue','M','',1,0)
                """);
            sql(db,"INSERT INTO operating_club(id,club_no,name,status,default_commission_bps,platform_bps,created_at,updated_at) VALUES('partner','000002','合作俱乐部','active',1600,500,1,1)");
            sql(db,"INSERT INTO club_member_setting(club_id,player_id,commission_bps) VALUES('partner','member',75),('partner','second',2000)");
            sql(db,"INSERT INTO service_qualification(club_id,player_id,service_type,game_id,granted_at) VALUES('official','member','escort','delta',1),('official','third','escort','delta',1),('partner','member','escort','delta',1)");
            order(db,"old-order","official",0,"old-income");
            Flyway.configure().dataSource(ds).target("54").load().migrate();
            try(var stmt=db.createStatement();var rows=stmt.executeQuery("""
                SELECT o.commission_bps,o.earnings,o.referral_bps,o.referrer_id,m.commission_bps,p.commission_bps,
                       c.default_commission_bps,c.referral_bps
                FROM club_order o JOIN order_member m ON m.order_id=o.id JOIN service_profile p ON m.player_id=p.id
                JOIN operating_club c ON c.id=o.club_id WHERE o.id='old-order'
                """)){
                assertTrue(rows.next());
                assertEquals(2000,rows.getInt(1));assertEquals(8000,rows.getInt(2));
                assertEquals(0,rows.getInt(3));assertNull(rows.getString(4));
                assertEquals(2000,rows.getInt(5));assertEquals(1500,rows.getInt(6));
                assertEquals(1500,rows.getInt(7));assertEquals(200,rows.getInt(8));
            }
            try(var stmt=db.createStatement();var rows=stmt.executeQuery("""
                SELECT c.default_commission_bps,c.referral_bps,m.commission_bps,s.commission_bps,p.commission_bps
                FROM operating_club c JOIN club_member_setting m ON m.club_id=c.id AND m.player_id='member'
                JOIN club_member_setting s ON s.club_id=c.id AND s.player_id='second'
                JOIN service_profile p ON p.id=s.player_id WHERE c.id='partner'
                """)){
                assertTrue(rows.next());
                assertEquals(1600,rows.getInt(1));assertEquals(75,rows.getInt(2));
                assertEquals(75,rows.getInt(3));assertEquals(1500,rows.getInt(4));assertEquals(1750,rows.getInt(5));
            }
            try(var stmt=db.createStatement();var rows=stmt.executeQuery(
                "SELECT commission_bps FROM service_profile WHERE id IN ('ordinary','third') ORDER BY id")){
                assertTrue(rows.next());assertEquals(0,rows.getInt(1));
                assertTrue(rows.next());assertEquals(200,rows.getInt(1));
            }
            assertThrows(java.sql.SQLException.class,()->sql(db,"UPDATE operating_club SET referral_bps=1501 WHERE id='official'"));
        }
    }

    @Test void v45KeepsExistingOrdersAndReplacesTheOldDefaultRateConstraint() throws Exception {
        String url="jdbc:h2:mem:independent_rates_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(Connection db=DriverManager.getConnection(url,"sa","")){
            var dataSource=new SingleConnectionDataSource(db,true);
            Flyway.configure().dataSource(dataSource).target("44").load().migrate();
            sql(db,"INSERT INTO club_user(id,name,created_at) VALUES('buyer','用户',1),('member-user','成员',1)");
            sql(db,"""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,bio,created_at)
                VALUES('member','member-user','成员','','[]','[]','blue','M','',1)
                """);
            sql(db,"UPDATE operating_club SET platform_bps=500,default_commission_bps=2000 WHERE id='official'");
            order(db,"before-change","official",500,"prior-income");
            String independent="UPDATE operating_club SET platform_bps=500,default_commission_bps=0 WHERE id='official'";
            assertThrows(java.sql.SQLException.class,()->sql(db,independent));
            assertEquals(1,Flyway.configure().dataSource(dataSource).target("45").load().migrate().migrationsExecuted);
            sql(db,independent);
            sql(db,"UPDATE operating_club SET default_commission_bps=9500 WHERE id='official'");
            assertThrows(java.sql.SQLException.class,()->sql(db,"UPDATE operating_club SET default_commission_bps=9501 WHERE id='official'"));
            try (var statement=db.createStatement();var result=statement.executeQuery("""
                SELECT independent_commission,commission_bps,platform_bps,earnings
                FROM club_order WHERE id='before-change'
                """)){
                assertTrue(result.next());
                assertFalse(result.getBoolean("independent_commission"));
                assertFalse(result.wasNull());
                assertEquals(500,result.getInt("platform_bps"));
                assertEquals(2000,result.getInt("commission_bps"));
                assertEquals(8000,result.getInt("earnings"));
            }
        }
    }

    @Test void selfOperatedSettlementUsesVerifiedFactsAndInitializesOldRate() throws Exception {
        String url="jdbc:h2:mem:self_funding_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try(Connection db=DriverManager.getConnection(url,"sa","")){
            var dataSource=new SingleConnectionDataSource(db,true);
            Flyway.configure().dataSource(dataSource).target("41").load().migrate();
            sql(db,"INSERT INTO operating_club(id,club_no,name,status,platform_bps,created_at,updated_at) VALUES('partner','000002','合作俱乐部','active',500,1,1),('applicant','000003','待审核俱乐部','pending',NULL,1,1)");
            sql(db,"INSERT INTO club_user(id,name,created_at) VALUES('buyer','用户',1),('member-user','成员',1)");
            sql(db,"""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,bio,created_at)
                VALUES('member','member-user','成员','','[]','[]','blue','M','',1)
                """);
            order(db,"historical","official",null,"old-income");
            order(db,"new-h5","official",500,"h5-income");
            order(db,"new-mini","official",500,"mini-income");
            order(db,"zero","official",10000,"zero-income");
            sql(db,"UPDATE club_order SET earnings=0,commission_bps=10000 WHERE id='zero'");
            sql(db,"UPDATE income_entry SET amount=0,status='paid' WHERE id='zero-income'");
            for(var id:java.util.List.of("historical","new-h5","new-mini","zero")){
                var channel=id.equals("new-mini")?"wechat_virtual":"wechat_native";
                sql(db,"""
                    INSERT INTO payment_attempt(id,order_id,user_id,channel,request_key,amount,currency,status,transaction_id,merchant_id,created_at,updated_at)
                    VALUES('%s-payment','%s','buyer','%s','%s-request',10000,'CNY','paid','xpay:%s-payment','offer',1,2)
                    """.formatted(id,id,channel,id,id));
                sql(db,"UPDATE club_order SET payment_id='"+id+"-payment' WHERE id='"+id+"'");
            }
            sql(db,"""
                INSERT INTO wallet_income(income_id,order_id,player_id,fund_mode,amount,release_at,club_id) VALUES
                ('old-income','historical','member','real',8000,4,'official'),('h5-income','new-h5','member','real',8000,4,'official'),
                ('mini-income','new-mini','member','virtual_pending',8000,4,'official'),('zero-income','zero','member','real',0,4,'official')
                """);
            sql(db,"INSERT INTO wechat_virtual_payment_context(payment_id,app_id,offer_id,openid_cipher) VALUES('new-mini-payment','app','offer','test')");
            sql(db,"""
                INSERT INTO wechat_virtual_recharge(id,payment_id,amount,target_coins,status,channel_order_id,created_at)
                VALUES('mini-cash','new-mini-payment',10000,100,'credited','WX-MINI',1)
                """);
            sql(db,"""
                INSERT INTO wechat_virtual_settlement_receipt(id,source_id,reference,app_id,offer_id,payer_scope,amount,allocated,paid_at,settled_at,recorded_by,recorded_at)
                VALUES('mini-receipt','mini-cash','WX-MINI','app','offer','payer',9500,0,1,3,'SYSTEM',3)
                """);
            assertEquals(1,Flyway.configure().dataSource(dataSource).target("42").load().migrate().migrationsExecuted);
            try(var stmt=db.createStatement();var rows=stmt.executeQuery("SELECT id,platform_bps FROM operating_club WHERE id IN ('official','partner','applicant') ORDER BY id")){
                assertTrue(rows.next());assertEquals("applicant",rows.getString(1));assertNull(rows.getObject(2));
                assertTrue(rows.next());assertEquals("official",rows.getString(1));assertEquals(0,rows.getInt(2));
                assertTrue(rows.next());assertEquals("partner",rows.getString(1));assertEquals(500,rows.getInt(2));
            }
            Flyway.configure().dataSource(dataSource).load().migrate();
            var config=new Configuration(new Environment("self-funding",new JdbcTransactionFactory(),dataSource));
            config.setMapUnderscoreToCamelCase(true);
            config.addMapper(OrderMapper.class);config.addMapper(LedgerMapper.class);config.addMapper(WalletMapper.class);
            config.addMapper(ClubReportMapper.class);config.addMapper(AuditService.Store.class);
            try(var session=new SqlSessionFactoryBuilder().build(config).openSession()){
                var orders=session.getMapper(OrderMapper.class);
                var ledger=session.getMapper(LedgerMapper.class);
                var wallets=session.getMapper(WalletMapper.class);
                var reports=session.getMapper(ClubReportMapper.class);
                assertEquals(0,orders.order("historical").platformBps);
                assertEquals(500,orders.order("new-h5").platformBps);
                sql(db,"UPDATE operating_club SET status='paused',self_operated=FALSE,platform_bps=1000 WHERE id='official'");
                assertTrue(orders.order("new-h5").selfOperated);
                var filter=new ClubReportMapper.Filter();filter.clubId="official";filter.term="%";filter.source="all";filter.now=NOW;
                filter.orderId="historical";
                assertAutomatic(reports.settlementCandidate(filter),0,2000,10000);
                filter.orderId="new-h5";
                assertAutomatic(reports.settlementCandidate(filter),500,1500,9500);
                filter.orderId="zero";
                assertAutomatic(reports.settlementCandidate(filter),10000,0,0);
                filter.orderId="new-mini";
                // The internal club can book its receipt while members still await actual channel funds.
                assertAutomatic(reports.settlementCandidate(filter),500,1500,9500);
                assertEquals(8000,wallets.clubBalance("member","official",NOW).virtualPending);
                assertEquals(8000,wallets.pendingVirtualSettlementOrders().stream().filter(o->o.orderId.equals("new-mini")).findFirst().orElseThrow().requiredAmount);
                sql(db,"UPDATE wallet_income SET fund_mode='real',paid=1000 WHERE income_id='mini-income'");
                sql(db,"UPDATE wechat_virtual_settlement_receipt SET allocated=8000 WHERE id='mini-receipt'");
                sql(db,"INSERT INTO wechat_virtual_settlement_allocation(order_id,receipt_id,amount,released_by,released_at) VALUES('new-mini','mini-receipt',8000,'SYSTEM',4)");
                session.clearCache();
                assertAutomatic(reports.settlementCandidate(filter),500,1500,9500);
                assertEquals(23000,wallets.clubBalance("member","official",NOW).available);
                assertFalse(wallets.pendingVirtualSettlementOrders().stream().anyMatch(o->o.orderId.equals("new-mini")));

                filter.orderId=null;
                var totals=reports.totals(filter);
                var sources=wallets.platformSources("official",ReportDateRange.ALL);
                assertEquals(5000,totals.clubProfit);
                assertEquals(29000,totals.clubReceivable);
                assertEquals(totals.clubReceivable,totals.clubSettled);
                assertEquals(totals.clubProfit,sources.stream().mapToLong(s->s.profit).sum());
                assertEquals(totals.clubSettled,sources.stream().mapToLong(s->s.clubSettled).sum());
                assertEquals(0,totals.settlementEligibleCount);

                var clock=Clock.fixed(Instant.ofEpochMilli(NOW),ZoneOffset.UTC);
                var controller=new ClubReportController(reports,orders,ledger,new AuditService(session.getMapper(AuditService.Store.class),clock),clock);
                var admin=new Actor("administrator","平台管理员","admin",null,"","staff",false);
                var request=new MockHttpServletRequest();
                assertEquals(409,assertThrows(ApiException.class,()->controller.settle(admin,"new-h5",Map.of("amount",9500),request)).status);
                assertEquals(409,assertThrows(ApiException.class,()->controller.batchSettle(admin,
                    Map.of("clubId","official","cutoffDate","1970-01-01","orders",java.util.List.of(Map.of("orderId","new-h5","amount",9500)),"requestId","auto-forbidden"),request)).status);
                assertNull(ledger.clubSettlement("historical"));assertNull(ledger.clubSettlement("new-h5"));assertNull(ledger.clubSettlement("new-mini"));

                filter.orderId="new-h5";
                sql(db,"UPDATE club_order SET refund_status='pending' WHERE id='new-h5'");session.clearCache();
                assertEquals("pending",reports.settlementCandidate(filter).settlementStatus);
                sql(db,"UPDATE club_order SET refund_status='refunded',refund_amount=1000,earnings=7200 WHERE id='new-h5'");
                sql(db,"UPDATE wallet_income SET amount=7200 WHERE income_id='h5-income'");
                sql(db,"UPDATE income_entry SET amount=7200 WHERE id='h5-income'");session.clearCache();
                assertAutomatic(reports.settlementCandidate(filter),450,1350,8550);
                filter.orderId="new-mini";
                sql(db,"UPDATE wechat_virtual_recharge SET status='refunded',cash_refund_id='WX-MINI-REFUND' WHERE id='mini-cash'");session.clearCache();
                // A recharge receipt does not undo the verified coin-debit order's internal booking.
                assertAutomatic(reports.settlementCandidate(filter),500,1500,9500);
                sql(db,"UPDATE club_order SET refund_status='processing' WHERE id='new-mini'");session.clearCache();
                assertEquals("pending",reports.settlementCandidate(filter).settlementStatus);
                assertEquals(0,reports.settlementCandidate(filter).clubSettled);
            }
        }
    }

    private static void assertAutomatic(ClubReportMapper.RevenueRow row,long platform,long profit,long receivable){
        assertTrue(row.selfOperated);assertEquals(platform,row.platformProfit);assertEquals(profit,row.clubProfit);
        assertEquals(receivable,row.clubReceivable);assertEquals(receivable,row.clubSettled);assertEquals(0,row.clubUnsettled);
        assertEquals("settled",row.settlementStatus);assertEquals("已自动结算",row.settlementBlockReason);assertFalse(row.settlementEligible);
    }

    @Test void verifiedMemberIncomeAndClubReceivableAreIndependentWithinTheirOwnScope() throws Exception {
        String url="jdbc:h2:mem:club_funding_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try(Connection db=DriverManager.getConnection(url,"sa","")){
            var dataSource=new SingleConnectionDataSource(db,true);
            Flyway.configure().dataSource(dataSource).target("39").load().migrate();
            sql(db,"INSERT INTO operating_club(id,club_no,name,status,platform_bps,created_at,updated_at) VALUES('partner','000002','合作俱乐部','active',500,1,1)");
            sql(db,"INSERT INTO club_user(id,name,created_at) VALUES('buyer','用户',1),('member-user','成员',1)");
            sql(db,"""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,bio,created_at)
                VALUES('member','member-user','成员','','[]','[]','blue','M','',1)
                """);
            order(db,"official-order","official",null,"official-income");
            order(db,"partner-order","partner",500,"partner-income");
            sql(db,"""
                INSERT INTO wallet_income(income_id,order_id,player_id,fund_mode,amount,release_at)
                VALUES('official-income','official-order','member','real',8000,4)
                """);
            Flyway.configure().dataSource(dataSource).target("41").load().migrate();
            Flyway.configure().dataSource(dataSource).load().migrate();
            var config=new Configuration(new Environment("club-funding",new JdbcTransactionFactory(),dataSource));
            config.setMapUnderscoreToCamelCase(true);
            config.addMapper(OrderMapper.class);config.addMapper(LedgerMapper.class);config.addMapper(WalletMapper.class);
            config.addMapper(ClubReportMapper.class);config.addMapper(AuditService.Store.class);
            try(var session=new SqlSessionFactoryBuilder().build(config).openSession()){
                exerciseFundingScope(session,db);
            }
        }
    }

    private void exerciseFundingScope(SqlSession session,Connection db)throws Exception{
        var orderMapper=session.getMapper(OrderMapper.class);
        var ledger=session.getMapper(LedgerMapper.class);
        var wallets=session.getMapper(WalletMapper.class);
        var reports=session.getMapper(ClubReportMapper.class);
        assertTrue(orderMapper.order("official-order").selfOperated);
        assertFalse(orderMapper.order("partner-order").selfOperated);
        sql(db,"UPDATE operating_club SET self_operated=TRUE,platform_bps=1000,bank_name='测试银行',bank_holder='holder-fixture',bank_card='card-fixture' WHERE id='partner'");
        sql(db,"""
            INSERT INTO payment_attempt(id,order_id,user_id,channel,request_key,amount,currency,status,transaction_id,merchant_id,created_at,updated_at)
            VALUES('partner-payment','partner-order','buyer','wechat_virtual','request',10000,'CNY','paid','xpay:partner-payment','offer',1,2)
            """);
        sql(db,"UPDATE club_order SET payment_id='partner-payment' WHERE id='partner-order'");
        sql(db,"INSERT INTO wechat_virtual_payment_context(payment_id,app_id,offer_id,openid_cipher) VALUES('partner-payment','app','offer','test')");
        sql(db,"""
            INSERT INTO wechat_virtual_recharge(id,payment_id,amount,target_coins,status,channel_order_id,created_at)
            VALUES('cash-source','partner-payment',10000,100,'credited','WX-CASH',1)
            """);
        sql(db,"""
            INSERT INTO wallet_income(income_id,order_id,player_id,club_id,fund_mode,amount,release_at)
            VALUES('partner-income','partner-order','member','partner','real',8000,4)
            """);
        sql(db,"""
            INSERT INTO wechat_virtual_settlement_receipt(id,source_id,reference,app_id,offer_id,payer_scope,amount,allocated,paid_at,settled_at,recorded_by,recorded_at)
            VALUES('receipt','cash-source','WX-CASH','app','offer','payer',8000,8000,1,3,'SYSTEM',3)
            """);
        sql(db,"""
            INSERT INTO wechat_virtual_settlement_allocation(order_id,receipt_id,amount,released_by,released_at)
            VALUES('partner-order','receipt',8000,'SYSTEM',4)
            """);
        session.clearCache();

        var filter=new ClubReportMapper.Filter();filter.orderId="partner-order";filter.term="%";filter.source="all";filter.now=NOW;
        var pending=reports.settlementCandidate(filter);
        assertFalse(pending.selfOperated);
        assertEquals(500L,pending.platformProfit);
        assertEquals(9500L,pending.clubReceivable);
        assertEquals(1500L,pending.clubProfit);
        assertEquals(9500,pending.clubUnsettled);
        assertFalse(pending.settlementEligible);
        assertEquals(0,wallets.clubBalance("member","partner",NOW).pending);
        assertEquals(8000,wallets.clubBalance("member","partner",NOW).available);
        assertEquals(8000,wallets.clubBalance("member","official",NOW).available);
        assertEquals("partner-income",wallets.available("member","partner",NOW).getFirst().incomeId);

        var clock=Clock.fixed(Instant.ofEpochMilli(NOW),ZoneOffset.UTC);
        var controller=new ClubReportController(reports,orderMapper,ledger,new AuditService(session.getMapper(AuditService.Store.class),clock),clock);
        var admin=new Actor("administrator","平台管理员","admin",null,"","staff",false);
        var clubAdmin=new Actor("club-admin","俱乐部管理员","admin",null,"","staff",false,"partner");
        var request=new MockHttpServletRequest();
        var payment=Map.<String,Object>of("amount",9500,"reference","TEST-TRANSFER");
        assertEquals(409,assertThrows(ApiException.class,()->controller.settle(admin,"partner-order",payment,request)).status);
        assertEquals(403,assertThrows(ApiException.class,()->controller.settle(clubAdmin,"partner-order",payment,request)).status);

        sql(db,"UPDATE wallet_income SET paid=1000 WHERE income_id='partner-income'");
        session.clearCache();
        assertEquals(7000,wallets.clubBalance("member","partner",NOW).available);
        assertEquals(9500,reports.settlementCandidate(filter).clubUnsettled);

        sql(db,"UPDATE wechat_virtual_settlement_receipt SET amount=9500,allocated=9500 WHERE id='receipt'");
        sql(db,"UPDATE wechat_virtual_settlement_allocation SET amount=9500 WHERE order_id='partner-order'");
        session.clearCache();
        assertTrue(reports.settlementCandidate(filter).settlementEligible);
        sql(db,"UPDATE operating_club SET bank_name=NULL,bank_holder=NULL,bank_card=NULL WHERE id='partner'");
        session.clearCache();
        assertTrue(reports.settlementCandidate(filter).settlementBlockReason.contains("收款资料"));
        assertEquals(409,assertThrows(ApiException.class,()->controller.settle(admin,"partner-order",payment,request)).status);
        sql(db,"UPDATE operating_club SET bank_name='测试银行',bank_holder='holder-fixture',bank_card='card-fixture' WHERE id='partner'");
        session.clearCache();
        assertEquals(409,assertThrows(ApiException.class,()->controller.settle(admin,"partner-order",Map.of("amount",1500),request)).status);
        assertEquals(controller.settle(admin,"partner-order",payment,request).data(),controller.settle(admin,"partner-order",payment,request).data());
        var settled=reports.settlementCandidate(filter);
        assertEquals(9500,settled.clubSettled);
        assertEquals(0,settled.clubUnsettled);
        assertFalse(settled.settlementEligible);
        assertEquals(7000,wallets.clubBalance("member","partner",NOW).available);
        assertEquals(8000,wallets.clubBalance("member","official",NOW).available);
        assertEquals("partner-income",wallets.available("member","partner",NOW).getFirst().incomeId);
        assertEquals("official-income",wallets.available("member","official",NOW).getFirst().incomeId);
        assertEquals(0,wallets.entries("member").stream().filter(entry->entry.clubId.equals("partner")&&entry.kind.equals("club_release")).count());

        sql(db,"UPDATE wechat_virtual_recharge SET status='refunded',cash_refund_id='WX-REFUND' WHERE id='cash-source'");
        session.clearCache();
        assertTrue(reports.settlementCandidate(filter).settlementBlockReason.contains("人工核对"));
    }

    private static void order(Connection db,String id,String club,Integer bps,String income)throws Exception{
        try(var stmt=db.prepareStatement("""
            INSERT INTO club_order(id,club_id,platform_bps,boss_id,boss_name,game_id,game_name,region,service_type,task,
              unit_price,quantity,amount,commission_bps,earnings,status,note,created_at,expires_at,paid_at,finished_at,settlement_id)
            VALUES(?,?,?,'buyer','用户','delta','三角洲','国服','escort','',10000,1,10000,2000,8000,'completed','',1,20,2,4,?)
            """)){
            stmt.setString(1,id);stmt.setString(2,club);stmt.setObject(3,bps);stmt.setString(4,income);stmt.executeUpdate();
        }
        sql(db,"INSERT INTO order_member(order_id,player_id,name,position,settlement_id,commission_bps) VALUES('"+id+"','member','成员',0,'"+income+"',2000)");
        sql(db,"INSERT INTO income_entry(id,order_id,player_id,player_name,amount,status,created_at) VALUES('"+income+"','"+id+"','member','成员',8000,'credited',4)");
    }

    private static void sql(Connection db,String query)throws Exception{
        try(var statement=db.createStatement()){statement.execute(query);}
    }
}
