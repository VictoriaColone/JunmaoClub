package cn.normanclub;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class ConcurrentMemberOrdersMigrationTest {
    @Test void preservesActiveOrdersAndAllowsOnlyDistinctParticipations() throws Exception {
        String url="jdbc:h2:mem:slots_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(var connection=DriverManager.getConnection(url,"sa","");var sql=connection.createStatement()){
            var source=new SingleConnectionDataSource(connection,true);
            Flyway.configure().dataSource(source).target("28").load().migrate();
            sql.execute("INSERT INTO club_user(id,name,created_at) VALUES('a','成员',1),('b','用户',1)");
            sql.execute("""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,approved,bio,created_at)
                VALUES('p','a','成员','','[]','[]','#fff','',TRUE,'',1)
                """);
            for(String id:new String[]{"one","two"})sql.execute("""
                INSERT INTO club_order(id,boss_id,boss_name,game_id,game_name,region,service_type,task,unit_price,
                    quantity,copies,amount,commission_bps,earnings,status,refund_status,note,created_at,expires_at)
                VALUES('%s','b','用户','delta','三角洲','国服','hourly','',6800,1,1,6800,2000,5440,'accepted','none','',1,600001)
                """.formatted(id));
            sql.execute("INSERT INTO busy_slot VALUES('p','one')");
            var flyway=Flyway.configure().dataSource(source).target("29").load();
            assertEquals(1,flyway.migrate().migrationsExecuted);
            assertEquals(0,flyway.migrate().migrationsExecuted);
            sql.execute("INSERT INTO busy_slot VALUES('p','two')");
            assertThrows(SQLException.class,()->sql.execute("INSERT INTO busy_slot VALUES('p','one')"));
            assertThrows(SQLException.class,()->sql.execute("INSERT INTO busy_slot VALUES('p','missing')"));
            assertThrows(SQLException.class,()->sql.execute("INSERT INTO busy_slot VALUES('missing','two')"));
            assertEquals(1,sql.executeUpdate("DELETE FROM busy_slot WHERE order_id='one'"));
            try(var rows=sql.executeQuery("SELECT order_id FROM busy_slot WHERE player_id='p'")){
                assertTrue(rows.next());
                assertEquals("two",rows.getString(1));
                assertFalse(rows.next());
            }
        }
    }
}
