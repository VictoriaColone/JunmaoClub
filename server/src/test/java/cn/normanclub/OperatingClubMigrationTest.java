package cn.normanclub;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.junit.jupiter.api.Assertions.*;

class OperatingClubMigrationTest {
    @Test void v29DataBecomesOfficialAndSameGameCanBeCertifiedInAnotherClub() throws Exception {
        String url="jdbc:h2:mem:clubs_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try (var db=DriverManager.getConnection(url,"sa","");var sql=db.createStatement()) {
            var source=new SingleConnectionDataSource(db,true);
            var jdbc=new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("29").load().migrate();
            sql.execute("INSERT INTO club_user(id,name,created_at) VALUES ('member','Player',1),('buyer','Buyer',1)");
            sql.execute("""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,bio,approved,available,created_at)
                VALUES ('p','member','Player','','[]','[]','#aaa','P','',TRUE,TRUE,1)
                """);
            sql.execute("INSERT INTO service_qualification VALUES ('p','escort','delta',1)");
            sql.execute("""
                INSERT INTO qualification_application(id,user_id,player_id,name,service_type,game_ids,introduction,status,created_at)
                VALUES('a','member','p','Player','hourly','["delta"]','','pending',1)
                """);
            sql.execute("""
                INSERT INTO club_order(id,boss_id,boss_name,game_id,game_name,region,service_type,task,unit_price,quantity,amount,commission_bps,earnings,status,note,created_at,expires_at)
                VALUES ('legacy','buyer','Buyer','delta','Delta','CN','escort','historical',2500,1,2500,2000,2000,'completed','',1,2)
                """);
            sql.execute("""
                INSERT INTO staff_account(id,username,name,password_hash,role,disabled,created_at)
                VALUES('staff','manager','Manager','disabled','admin',TRUE,1)
                """);
            Flyway.configure().dataSource(source).target("30").load().migrate();
            for(String table:new String[]{"staff_account","service_qualification","qualification_application","product","club_order"}){
                assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE club_id='official'",Integer.class)>0,table);
            }
            assertEquals("君茂电竞",jdbc.queryForObject("SELECT club_name FROM club_order WHERE id='legacy' AND amount=2500 AND earnings=2000 AND task='historical'",String.class));
            sql.execute("INSERT INTO operating_club(id,name,reserved_name,status,created_at,updated_at) VALUES('other','Other','Other','active',1,1)");
            String grant="INSERT INTO service_qualification(player_id,service_type,game_id,granted_at,club_id) VALUES ('p','escort','delta',2,'other')";
            sql.execute(grant);
            assertThrows(SQLException.class,()->sql.execute(grant));
            assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM service_qualification WHERE player_id='p'",Integer.class));
            Flyway.configure().dataSource(source).target("31").load().migrate();
            assertEquals("000001",jdbc.queryForObject("SELECT club_no FROM operating_club WHERE id='official'",String.class));
            assertEquals("000002",jdbc.queryForObject("SELECT club_no FROM operating_club WHERE id='other' AND reserved_name='other'",String.class));
            assertEquals("official",jdbc.queryForObject("SELECT club_id FROM club_order WHERE id='legacy'",String.class));
            assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM service_qualification WHERE player_id='p'",Integer.class));
            Flyway.configure().dataSource(source).target("32").load().migrate();
            assertNull(jdbc.queryForObject("SELECT platform_bps FROM club_order WHERE id='legacy'",Integer.class));
            assertThrows(SQLException.class,()->sql.execute("UPDATE club_order SET platform_bps=10001 WHERE id='legacy'"));
            for(String invalid:new String[]{"000000","000001","99999","ABC123","1000000"})
                assertThrows(SQLException.class,()->sql.execute("UPDATE operating_club SET club_no='"+invalid+"' WHERE id='other'"));
        }
    }
}
