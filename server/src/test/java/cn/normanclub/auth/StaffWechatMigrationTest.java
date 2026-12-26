package cn.normanclub.auth;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class StaffWechatMigrationTest {
    @Test void oldAccountsAreUnboundAndAnIdentityCanOnlyBeAssignedOnce() throws Exception {
        String url="jdbc:h2:mem:staff_wechat_upgrade_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(var connection=DriverManager.getConnection(url,"sa",""); var stmt=connection.createStatement()){
            var source=new SingleConnectionDataSource(connection,true);
            Flyway.configure().dataSource(source).target("45").load().migrate();
            stmt.executeUpdate("""
                INSERT INTO staff_account(id,username,name,role,password_hash,created_at)
                VALUES ('old1','old1','旧账号一','admin','fixture',1),('old2','old2','旧账号二','viewer','fixture',2)
                """);
            assertEquals(1,Flyway.configure().dataSource(source).target("46").load().migrate().migrationsExecuted);
            try(var rs=stmt.executeQuery("""
                SELECT COUNT(*) FROM staff_account WHERE password_hash='fixture' AND club_id='official'
                AND wechat_subject_hash IS NULL AND wechat_binding_id IS NULL
                """)){
                assertTrue(rs.next());
                assertEquals(2,rs.getInt(1));
            }
            assertEquals(1,Flyway.configure().dataSource(source).target("47").load().migrate().migrationsExecuted);
            try(var rs=stmt.executeQuery("SELECT COUNT(*) FROM staff_account WHERE official_viewer=FALSE")){
                assertTrue(rs.next());
                assertEquals(2,rs.getInt(1));
            }
            assertThrows(SQLException.class,()->stmt.executeUpdate("UPDATE staff_account SET official_viewer=TRUE WHERE id='old1'"));
            stmt.executeUpdate("UPDATE staff_account SET wechat_subject_hash='test' WHERE id='old1'");
            assertThrows(SQLException.class,()->stmt.executeUpdate("UPDATE staff_account SET wechat_subject_hash='test' WHERE id='old2'"));
        }
    }
}
