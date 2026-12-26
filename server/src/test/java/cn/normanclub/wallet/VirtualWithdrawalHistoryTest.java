package cn.normanclub.wallet;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.junit.jupiter.api.Assertions.*;

class VirtualWithdrawalHistoryTest {
    private final DriverManagerDataSource source = new DriverManagerDataSource(
        "jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
    private final JdbcTemplate db = new JdbcTemplate(source);

    @BeforeEach void init() {
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V34__virtual_payment_withdrawal.sql")).execute(source);
        insertDay(0);
    }

    private void insertDay(int day) {
        db.update("""
            INSERT INTO wechat_virtual_withdrawal
            (withdraw_no,app_id,offer_id,business_day,amount_fen,state,wx_withdraw_no,created_at,updated_at)
            VALUES(?,'app','offer',?,135,'succeeded',?,?,?)
            ""","record"+day,LocalDate.of(2025,1,1).plusDays(day),"ref"+day,day,day);
    }

    @Test void missingAccountsAndUnmaskedNumbersDoNotHideOrLeakThroughWithdrawals() {
        for (String config : new String[]{"","record0:1000000001:1234567890123456"}) {
            var row = new VirtualWithdrawalHistory(source,config).recent().getFirst();
            assertEquals("record0",row.withdrawNo());
            assertEquals(135,row.amount());
            assertNull(row.destinationAccount());
            assertNull(row.sourceAccount());
        }
        assertEquals("1000000001",new VirtualWithdrawalHistory(source,"record0:1000000001:").recent().getFirst().sourceAccount());
        assertEquals("62************01",new VirtualWithdrawalHistory(source,"record0::62************01").recent().getFirst().destinationAccount());
    }

    @Test void originalAccountCanPrecedeRecentRows() {
        for(int day=1;day<=200;day++)insertDay(day);
        var rows=new VirtualWithdrawalHistory(source,"record0:1000000001:62************01").recent();
        assertEquals(200,rows.size());
        assertEquals("record200",rows.getFirst().withdrawNo());
        assertEquals("record1",rows.getLast().withdrawNo());
        assertTrue(rows.stream().allMatch(row->"62************01".equals(row.destinationAccount())));
    }
}
