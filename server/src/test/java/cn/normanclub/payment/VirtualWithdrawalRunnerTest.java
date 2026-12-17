package cn.normanclub.payment;

import cn.normanclub.config.ClubConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VirtualWithdrawalRunnerTest {
    private static final String APP="wx1234567890abcdef", SECRET="1234567890abcdefghijklmnopqrstuv", KEY="fixture-platform-key";
    private static final String ENABLE="club.wechat-virtual.auto-withdraw-enabled";
    private static final Instant EIGHT=Instant.parse("2026-12-17T00:00:00Z");
    private final JsonMapper json=JsonMapper.builder().build();
    private final WechatVirtualSandboxClient client=mock(WechatVirtualSandboxClient.class);
    private final DriverManagerDataSource source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()
        +";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
    private final JdbcTemplate db=new JdbcTemplate(source);
    private MockEnvironment env;

    @BeforeEach void init(@TempDir Path temp) throws Exception {
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V34__virtual_payment_withdrawal.sql")).execute(source);
        env=new MockEnvironment()
            .withProperty("club.allowed-origins","https://club.example.com")
            .withProperty("club.encryption-key","AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
            .withProperty("club.hash-key","AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=")
            .withProperty("club.wechat-login.mini-enabled","true")
            .withProperty("club.wechat-login.mini-app-id",APP)
            .withProperty("club.wechat-login.mini-app-secret-file",Files.writeString(temp.resolve("mini"),SECRET).toString())
            .withProperty("club.wechat-virtual.enabled","true")
            .withProperty("club.wechat-virtual.offer-id","fixture-offer")
            .withProperty("club.wechat-virtual.app-key-file",Files.writeString(temp.resolve("key"),KEY).toString())
            .withProperty(ENABLE,"true");
    }

    private VirtualWithdrawalRunner at(long seconds) {
        return new VirtualWithdrawalRunner(new WechatVirtualPaymentConfig(env,new ClubConfig(env)),client,
            new VirtualWithdrawalStore(source),Clock.fixed(EIGHT.plusSeconds(seconds),ZoneOffset.UTC));
    }

    private JsonNode balance(String amount) {
        var result=json.createObjectNode().put("errcode",0);
        result.putObject("balance_available").put("currency_code","CNY").put("amount",amount);
        return result;
    }
    private JsonNode receipt(String number,int status) {
        return json.createObjectNode().put("errcode",0).put("withdraw_no",number).put("wx_withdraw_no","wx_test")
            .put("withdraw_amount","17.05").put("status",status);
    }
    private String field(String name) {
        return db.queryForMap("SELECT * FROM wechat_virtual_withdrawal").get(name).toString();
    }

    @Test void nextScheduledRunIsEightInShanghaiEvenOnUtcHosts() throws Exception {
        var job=VirtualWithdrawalRunner.class.getDeclaredMethod("daily").getAnnotation(Scheduled.class);
        var cron=CronExpression.parse(job.cron());
        var day=EIGHT.atZone(ZoneId.of(job.zone()));
        assertEquals("Asia/Shanghai", job.zone());
        assertEquals(day, cron.next(day.minusSeconds(1)));
        assertEquals(day.plusDays(1), cron.next(day));
    }

    @Test void databaseRejectsInconsistentWithdrawalRecords() {
        when(client.queryBizBalance(APP,SECRET,KEY)).thenReturn(balance("0"));
        at(0).daily();
        for(String change : new String[]{"state='succeeded'", "state='bogus',amount_fen=1", "amount_fen=1",
                "next_check_at=1", "wx_withdraw_no='unexpected'"}) {
            assertThrows(DataIntegrityViolationException.class,
                () -> db.update("UPDATE wechat_virtual_withdrawal SET "+change));
        }
        assertEquals("empty",field("state"));
    }

    @Test void noTransfersOutsideWindowOrWhenProductionOrTasksDisabled(){
        at(-1).daily();
        at(3600).reconcile();
        env.setProperty(ENABLE,"false");at(0).daily();at(0).reconcile();
        env.setProperty(ENABLE,"true");env.setProperty("club.jobs-enabled","false");at(0).daily();
        env.setProperty("club.jobs-enabled","true");env.setProperty("club.wechat-virtual.enabled","false");at(0).daily();
        verifyNoInteractions(client);
    }

    @Test void onlyUsesConfirmedCnyFundsAndSkipsEmptyDay(){
        when(client.queryBizBalance(APP,SECRET,KEY)).thenReturn(
            json.readTree("{\"errcode\":0,\"balance_available\":{\"amount\":\"10\",\"currency_code\":\"USD\"}}"),
            balance("-1.00"),balance("0.001"),balance("4e9"),json.readTree("{\"errcode\":-1}"),balance("0.00"),balance("0.01"));
        for(int i=0;i<6;i++)at(i*300).reconcile();
        assertEquals("empty",field("state"));
        at(2100).daily();
        verify(client,times(6)).queryBizBalance(APP,SECRET,KEY);
        verify(client,never()).createWithdrawal(any(),any(),any(),any(),anyLong());
        at(86400).daily();
        verify(client).createWithdrawal(eq(APP),eq(SECRET),eq(KEY),startsWith("JM20261218"),eq(1L));
    }

    @Test void racingInstancesSubmitOnceAndWaitForMatchingQuery() throws Exception {
        var barrier=new CyclicBarrier(2);
        when(client.queryBizBalance(APP,SECRET,KEY)).thenAnswer(call->{barrier.await(5,TimeUnit.SECONDS);return balance("17.05");});
        when(client.createWithdrawal(eq(APP),eq(SECRET),eq(KEY),anyString(),eq(1705L)))
            .thenAnswer(call->receipt(call.getArgument(3),2));
        try(var pool=Executors.newFixedThreadPool(2)){
            var left=pool.submit(at(0)::daily);
            var right=pool.submit(at(0)::daily);
            left.get(10,TimeUnit.SECONDS);right.get(10,TimeUnit.SECONDS);
        }
        var number=field("withdraw_no");
        assertTrue(number.matches("JM20261217[0-9a-f]{20}"));
        assertEquals("processing",field("state"));
        assertEquals("1705",field("amount_fen"));
        var wrongAmount=(tools.jackson.databind.node.ObjectNode)receipt(number,2);
        var wrongReference=(tools.jackson.databind.node.ObjectNode)receipt(number,2);
        when(client.queryWithdrawal(APP,SECRET,KEY,number)).thenReturn(receipt("wrong",2),
            wrongAmount.put("withdraw_amount","17.06"),wrongReference.put("wx_withdraw_no","wx_other"),
            receipt(number,4),receipt(number,1),receipt(number,2));
        for(int i=1;i<=5;i++){
            at(i*300).reconcile();
            assertEquals("processing",field("state"));
        }
        at(1800).reconcile();
        assertEquals("succeeded",field("state"));
        at(2100).reconcile();
        verify(client,times(6)).queryWithdrawal(APP,SECRET,KEY,number);
        verify(client,times(1)).createWithdrawal(APP,SECRET,KEY,number,1705L);
    }

    @Test void lostCreateReplyIsReconciledByOriginalNumberEvenAcrossRestart(){
        when(client.queryBizBalance(APP,SECRET,KEY)).thenReturn(balance("17.05"));
        when(client.createWithdrawal(eq(APP),eq(SECRET),eq(KEY),anyString(),eq(1705L)))
            .thenThrow(new IllegalStateException("timeout"));
        at(0).daily();
        String number=field("withdraw_no");
        assertEquals("submitted",field("state"));
        when(client.queryWithdrawal(APP,SECRET,KEY,number)).thenReturn(json.readTree("{\"errcode\":268490002}"),receipt(number,3));
        at(300).reconcile();
        assertEquals("submitted",field("state"));
        at(600).reconcile();
        assertEquals("failed",field("state"));
        at(900).reconcile();
        verify(client,times(1)).createWithdrawal(APP,SECRET,KEY,number,1705L);
        verify(client,times(2)).queryWithdrawal(APP,SECRET,KEY,number);
    }
}
