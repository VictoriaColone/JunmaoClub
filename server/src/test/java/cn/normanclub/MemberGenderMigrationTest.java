package cn.normanclub;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class MemberGenderMigrationTest {
    @Test void initializesQualifiedMembersOnceAndSkipsCustomersAndClosedAccounts() throws Exception {
        String url="jdbc:h2:mem:gender_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(var connection=DriverManager.getConnection(url,"sa","");var sql=connection.createStatement()){
            var source=new SingleConnectionDataSource(connection,true);
            Flyway.configure().dataSource(source).target("37").load().migrate();
            sql.execute("INSERT INTO club_user(id,name,created_at,closed_at) VALUES('a','成员',1,NULL),('b','用户',1,NULL),('c','已注销',1,2)");
            sql.execute("""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,approved,bio,created_at)
                VALUES('pa','a','成员','','[]','[]','#fff','',TRUE,'',1),
                      ('pb','b','用户','','[]','[]','#fff','',FALSE,'',1),
                      ('pc','c','已注销','','[]','[]','#fff','',FALSE,'',1)
                """);
            sql.execute("""
                INSERT INTO service_qualification(club_id,player_id,game_id,service_type,granted_at)
                VALUES('official','pa','delta','hourly',1),('official','pc','delta','hourly',1)
                """);
            var migration=Flyway.configure().dataSource(source).target("38").load();
            assertEquals(1,migration.migrate().migrationsExecuted);
            try(var rows=sql.executeQuery("SELECT gender FROM service_profile WHERE id IN ('pa','pb','pc') ORDER BY id")){
                for(String expected:new String[]{"male","unknown","unknown"}){
                    assertTrue(rows.next());
                    assertEquals(expected,rows.getString(1));
                }
            }
            assertEquals(1,sql.executeUpdate("UPDATE service_profile SET gender='female' WHERE id='pa'"));
            assertEquals(0,migration.migrate().migrationsExecuted);
            try(var rows=sql.executeQuery("SELECT gender FROM service_profile WHERE id='pa'")){
                assertTrue(rows.next());
                assertEquals("female",rows.getString(1));
            }
        }
    }
}
