package cn.normanclub.admin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class ClubSettlementBatchMigrationTest {
    @Test void preservesSingleSettlementAndReservesItsReferenceAcrossBatchPayments() throws Exception {
        String url="jdbc:h2:mem:club_batch_upgrade_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try(Connection db=DriverManager.getConnection(url,"sa","")){
            var source=new SingleConnectionDataSource(db,true);
            Flyway.configure().dataSource(source).target("40").load().migrate();
            sql(db,"INSERT INTO operating_club(id,club_no,name,status,platform_bps,created_at,updated_at) VALUES('old-partner','711003','合作旧店','active',500,1,1)");
            sql(db,"INSERT INTO club_user(id,name,created_at) VALUES('buyer','测试买家',1)");
            order(db,"old-order");order(db,"no-ref-order");order(db,"new-order");
            sql(db,"""
                INSERT INTO club_service_settlement(order_id,club_id,amount,payment_reference,settled_by,settled_at)
                VALUES('old-order','old-partner',9500,'old-reference','staff',20),('no-ref-order','old-partner',9500,NULL,'staff',21)
                """);
            assertEquals(1,Flyway.configure().dataSource(source).target("41").load().migrate().migrationsExecuted);
            assertEquals(2,count(db,"SELECT COUNT(*) FROM club_service_settlement WHERE batch_id IS NULL AND amount=9500"));
            assertEquals(1,count(db,"SELECT COUNT(*) FROM club_service_settlement WHERE order_id='old-order' AND payment_reference='old-reference' AND settled_at=20"));
            assertEquals(1,count(db,"SELECT COUNT(*) FROM club_service_payment_reference WHERE order_id='old-order' AND payment_reference='old-reference' AND batch_id IS NULL"));
            assertEquals(1,count(db,"SELECT COUNT(*) FROM club_service_payment_reference"));
            sql(db,"""
                INSERT INTO club_service_settlement_batch(id,club_id,cutoff_date,request_id,request_hash,amount,order_count,payment_reference,settled_by,settled_at)
                VALUES('new-batch','old-partner','2026-12-18','batch-request',REPEAT('a',64),9500,1,'new-reference','staff',30)
                """);
            assertThrows(SQLException.class,()->sql(db,"INSERT INTO club_service_payment_reference(payment_reference,batch_id) VALUES('old-reference','new-batch')"));
            sql(db,"INSERT INTO club_service_payment_reference(payment_reference,batch_id) VALUES('new-reference','new-batch')");
            assertThrows(SQLException.class,()->sql(db,"INSERT INTO club_service_payment_reference(payment_reference) VALUES('missing-target')"));
            assertThrows(SQLException.class,()->sql(db,"""
                INSERT INTO club_service_settlement(order_id,club_id,batch_id,amount,payment_reference,settled_by,settled_at)
                VALUES('new-order','old-partner','new-batch',9500,'incorrect-per-order-reference','staff',30)
                """));
            sql(db,"""
                INSERT INTO club_service_settlement(order_id,club_id,batch_id,amount,settled_by,settled_at)
                VALUES('new-order','old-partner','new-batch',9500,'staff',30)
                """);
            assertEquals(1,count(db,"SELECT COUNT(*) FROM club_service_settlement WHERE batch_id='new-batch' AND payment_reference IS NULL"));
        }
    }

    private static void order(Connection db,String id)throws SQLException{
        try(var statement=db.prepareStatement("""
            INSERT INTO club_order(id,club_id,self_operated,platform_bps,boss_id,boss_name,game_id,game_name,region,service_type,task,
              unit_price,quantity,amount,commission_bps,earnings,status,note,created_at,expires_at,paid_at,finished_at)
            VALUES(?,'old-partner',FALSE,500,'buyer','测试买家','delta','三角洲','国服','escort','',10000,1,10000,2000,8000,'completed','',1,30,2,3)
            """)){
            statement.setString(1,id);statement.executeUpdate();
        }
    }

    private static void sql(Connection db,String sql)throws SQLException{
        try(var statement=db.createStatement()){statement.execute(sql);}
    }

    private static int count(Connection db,String sql)throws SQLException{
        try(var statement=db.createStatement();var rows=statement.executeQuery(sql)){
            assertTrue(rows.next());return rows.getInt(1);
        }
    }
}
