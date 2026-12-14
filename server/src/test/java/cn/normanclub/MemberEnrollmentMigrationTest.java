package cn.normanclub;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class MemberEnrollmentMigrationTest {
    @Test void v28MigratesExistingMembersWithUniqueImmutableNamesAndLeavesBuyersAlone() throws Exception {
        String url="jdbc:h2:mem:enroll_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(var connection=DriverManager.getConnection(url,"sa","");var sql=connection.createStatement()){
            var source=new SingleConnectionDataSource(connection,true);
            Flyway.configure().dataSource(source).target("27").load().migrate();
            sql.execute("INSERT INTO club_user(id,name,created_at) VALUES('a','昵称一',1),('b','昵称二',2),('c','用户三',3)");
            sql.execute("INSERT INTO login_identity(id,user_id,provider,subject_hash,subject_cipher,masked_value,created_at) VALUES('login-a','a','phone','test-subject','test-cipher','****',1)");
            sql.execute("""
                INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,color,avatar,approved,bio,created_at) VALUES
                  ('pa','a','飞鹰A','','[]','[]','#fff','',TRUE,'',1),
                  ('pb','b','飞鹰ａ','','[]','[]','#fff','',TRUE,'',2),
                  ('pc','c','飞鹰A','','[]','[]','#fff','',FALSE,'',3)
                """);
            sql.execute("ALTER TABLE club_order ADD COLUMN game_account_enc VARCHAR(512)");
            var flyway=Flyway.configure().dataSource(source).target("28").load();
            assertEquals(1,flyway.migrate().migrationsExecuted);
            assertEquals(0,flyway.migrate().migrationsExecuted);
            try(var rows=sql.executeQuery("""
                    SELECT p.name,u.name AS account_name,e.phone_cipher,e.nickname_key FROM service_profile p
                    JOIN club_user u ON p.user_id=u.id LEFT JOIN member_enrollment e ON e.player_id=p.id
                    WHERE p.id IN ('pa','pb','pc') ORDER BY p.id
                    """)){
                assertTrue(rows.next());
                assertEquals("飞鹰A",rows.getString("name"));
                assertEquals("test-cipher",rows.getString("phone_cipher"));
                String key=rows.getString("nickname_key");
                assertNotNull(key);
                assertTrue(rows.next());
                assertEquals("飞鹰ａ·2",rows.getString("name"));
                assertEquals("昵称二",rows.getString("account_name"));
                assertNotEquals(key,rows.getString("nickname_key"));
                assertNull(rows.getString("phone_cipher"));
                assertTrue(rows.next());
                assertNull(rows.getString("nickname_key"));
            }
        }
    }
}
