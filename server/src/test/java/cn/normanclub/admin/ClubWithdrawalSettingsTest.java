package cn.normanclub.admin;

import cn.normanclub.common.ApiException;
import cn.normanclub.security.Actor;
import cn.normanclub.wallet.WithdrawalPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.NONE,properties={
    "spring.datasource.url=jdbc:h2:mem:withdrawal_settings;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa","spring.datasource.password=","club.development=true","club.jobs-enabled=false",
    "club.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "club.hash-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
})
@Transactional
class ClubWithdrawalSettingsTest {
    private static final Actor ADMIN=actor("admin","official");
    private static final Map<String,Object> DEFAULTS=Map.of("withdrawalDays",List.of(2,4),"freezeDays",7);
    private static final Map<String,Object> WEEKEND=Map.of("withdrawalDays",List.of(6,7),"freezeDays",30);
    private final MockHttpServletRequest request=new MockHttpServletRequest();
    @Autowired ClubAdminController api;
    @Autowired JdbcTemplate db;

    private static Actor actor(String role,String clubId){
        return new Actor("staff-test","测试",role,null,"","staff",false,clubId);
    }

    @Test void defaultsAndUpdatesAreScopedToTheSignedInClub(){
        db.update("""
            INSERT INTO operating_club(id,club_no,name,status,platform_bps,created_at,updated_at)
            VALUES('partner','000002','合作俱乐部','paused',500,1,1)
            """);
        var partner=actor("admin","partner");
        assertEquals(DEFAULTS,api.withdrawalSettings(ADMIN,request).data());
        assertEquals(DEFAULTS,api.withdrawalSettings(partner,request).data());
        var reversed=Map.<String,Object>of("withdrawalDays",List.of(7L,6),"freezeDays",30);
        assertEquals(WEEKEND,api.updateWithdrawalSettings(partner,reversed,request).data());
        assertEquals(WEEKEND,api.withdrawalSettings(partner,request).data());
        assertEquals(96,db.queryForObject("SELECT withdrawal_days_mask FROM operating_club WHERE id='partner'",Integer.class));
        assertEquals(DEFAULTS,api.withdrawalSettings(ADMIN,request).data());
        api.updateWithdrawalSettings(partner,WEEKEND,request);
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action='调整俱乐部提现设置' AND target='partner'",Integer.class));
        assertEquals(DEFAULTS,api.updateWithdrawalSettings(partner,DEFAULTS,request).data());
    }

    @Test void onlyAssignedAdminsOfApprovedClubsCanReadOrWrite(){
        db.update("""
            INSERT INTO operating_club(id,club_no,name,status,created_at,updated_at)
            VALUES('review','000003','申请俱乐部','pending',1,1)
            """);
        for(Actor actor:List.of(actor("finance","official"),actor("customer_service","official"),actor("viewer","official"),
                actor("admin",null),actor("admin","missing"),actor("admin","review"))){
            assertEquals(403,assertThrows(ApiException.class,()->api.withdrawalSettings(actor,request)).status);
            assertEquals(403,assertThrows(ApiException.class,()->api.updateWithdrawalSettings(actor,WEEKEND,request)).status);
        }
    }

    @Test void malformedPartialAndCrossClubUpdatesFailWithoutChangingSettings(){
        for(Object invalid:List.of("1",List.of(),List.of(1,1L),List.of(0),List.of(8),List.of(4294967297L),
                List.of(1.0),List.of("1"),List.of(true),List.of(1,2,3,4,5,6,7,1))){
            invalid(Map.of("withdrawalDays",invalid,"freezeDays",1));
        }
        for(Object invalid:List.of(-1,31,1.5,"5",true,4294967296L)){
            invalid(Map.of("withdrawalDays",List.of(1),"freezeDays",invalid));
        }
        invalid(Map.of("withdrawalDays",List.of(1)));
        invalid(Map.of("freezeDays",1));
        invalid(Map.of("withdrawalDays",List.of(1),"freezeDays",1,"clubId","partner"));
        assertEquals(DEFAULTS,api.withdrawalSettings(ADMIN,request).data());
    }

    private void invalid(Map<String,Object> input){
        var error=assertThrows(ApiException.class,()->api.updateWithdrawalSettings(ADMIN,input,request));
        assertEquals(400,error.status);
    }

    @Test void mondayStartsAtMidnightInBeijing(){
        long monday=Instant.parse("2026-12-27T16:00:00Z").toEpochMilli();
        var onlyMonday=new WithdrawalPolicy(1,0);
        var onlySunday=new WithdrawalPolicy(64,30);
        assertTrue(onlySunday.openAt(monday-1));
        assertFalse(onlySunday.openAt(monday));
        assertFalse(onlyMonday.openAt(monday-1));
        assertTrue(onlyMonday.openAt(monday));
        assertFalse(onlyMonday.openAt(monday+86_400_000L));
    }
}
