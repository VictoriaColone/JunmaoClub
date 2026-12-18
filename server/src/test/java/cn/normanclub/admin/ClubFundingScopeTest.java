package cn.normanclub.admin;

import cn.normanclub.business.AuditService;
import cn.normanclub.business.LedgerMapper;
import cn.normanclub.business.OrderMapper;
import cn.normanclub.common.ApiException;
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
