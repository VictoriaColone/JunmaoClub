package cn.normanclub.wallet;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class ClubWithdrawalMigrationTest {
    @Test void upgradePreservesReleaseTimeAndConstrainsBothSettings() throws Exception {
        String url="jdbc:h2:mem:withdrawal_upgrade_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(var db=DriverManager.getConnection(url,"sa","");var s=db.createStatement()){
            var source=new SingleConnectionDataSource(db,true);
            Flyway.configure().dataSource(source).target("50").load().migrate();
            s.executeUpdate("""
                INSERT INTO wallet_income(income_id,order_id,player_id,fund_mode,amount,release_at)
                VALUES ('prior','prior-order','member','real',1000,123456)
                """);
            var flyway=Flyway.configure().dataSource(source).target("51").load();
            assertEquals(1,flyway.migrate().migrationsExecuted);
            assertEquals(0,flyway.migrate().migrationsExecuted);
            try(var rs=s.executeQuery("SELECT withdrawal_days_mask,freeze_days FROM operating_club WHERE id='official'")){
                assertTrue(rs.next());
                assertEquals(10,rs.getInt(1));
                assertEquals(7,rs.getInt(2));
            }
            for(String bad:new String[]{"withdrawal_days_mask=0","withdrawal_days_mask=128","freeze_days=-1","freeze_days=31"}){
                assertThrows(SQLException.class,()->s.executeUpdate("UPDATE operating_club SET "+bad+" WHERE id='official'"));
            }
            assertEquals(1,s.executeUpdate("UPDATE operating_club SET withdrawal_days_mask=64,freeze_days=30 WHERE id='official'"));
            try(var rs=s.executeQuery("SELECT release_at FROM wallet_income WHERE income_id='prior'")){
                assertTrue(rs.next());
                assertEquals(123456,rs.getLong(1));
            }
        }
    }
}
