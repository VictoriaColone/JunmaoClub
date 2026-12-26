package cn.normanclub.auth;

import cn.normanclub.security.Crypto;
import cn.normanclub.admin.StaffService;
import cn.normanclub.common.ApiException;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:staff_wechat;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=", "club.development=true",
    "club.cookie-secure=true", "club.jobs-enabled=false",
    "club.allowed-origins=https://ops.veteranclub.icu,https://www.veteranclub.icu,https://ops.junmaoclub.com,https://www.junmaoclub.com,https://ops.junmaoclub.cn,https://www.junmaoclub.cn",
    "club.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "club.hash-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",
    "club.wechat-login.h5-enabled=true", "club.wechat-login.h5-app-id=wx2000000000000000",
    "club.wechat-login.h5-origin=https://www.veteranclub.icu",
    "club.h5-sites.com.icp-beian=测试ICP备00000000号-1","club.h5-sites.com.wechat=true",
    "club.h5-sites.cn.icp-beian=测试ICP备00000000号-2","club.h5-sites.cn.wechat=true",
    "logging.file.name=target/staff-wechat.log"})
class StaffWechatIntegrationTest {
    static final String DESK="/v1/auth/staff/wechat/", PHONE="/v1/auth/wechat/h5/staff/";
    static final String PASSWORD=Crypto.token();
    static Path secret;
    @DynamicPropertySource static void config(DynamicPropertyRegistry env) throws Exception {
        secret=Files.writeString(Files.createTempFile("test-staff-wx-", ".txt"), "a".repeat(32));
        env.add("club.wechat-login.h5-app-secret-file", secret::toString);
    }
    @AfterAll static void cleanup() throws Exception { Files.deleteIfExists(secret); }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired AuthMapper accounts;
    @Autowired AuthService auth;
    @Autowired StaffService administrators;
    @Autowired JsonMapper json;
    @MockitoBean WechatLoginProvider wechat;
    MockMvc mvc;
    String site="junmaoclub.com";
    AuthMapper.Staff staff;
    AuthService.Login owner;

    @BeforeEach void setup() {
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        db.update("DELETE FROM security_bucket");
        staff=account("official");
        owner=auth.staffLogin(staff.username, PASSWORD, "127.0.0.1");
        when(wechat.h5(anyString())).thenAnswer(i -> "openid_" + i.getArgument(0,String.class));
    }

    AuthMapper.Staff account(String club) {
        var s=new AuthMapper.Staff();
        s.id=Crypto.id("s_");s.clubId=club;s.username=s.id;s.name="管理员";s.role="admin";
        s.passwordHash=new BCryptPasswordEncoder(4).encode(PASSWORD);
        accounts.insertStaff(s);
        return s;
    }

    record Desk(String workspace,String ticket,Cookie cookie) {
        Map<String,String> body(){return Map.of("workspace",workspace,"ticket",ticket);}
    }
    record Scan(String state,Cookie cookie) {}
    record Phone(Cookie cookie,String proof) {}

    MockHttpServletRequestBuilder request(String path,Map<String,?> body) {
        boolean mobile=path.startsWith(PHONE);
        String host="https://"+(mobile?"www.":"ops.")+site;
        var req=body==null?get(host+path):post(host+path).contentType("application/json").content(json.writeValueAsString(body));
        return req.secure(true).header("Origin",host).header("X-Session-Audience", mobile?"user":"staff")
            .header("X-Client-Type","h5").header("User-Agent",mobile?"MicroMessenger/8.0":"Windows Chrome/120");
    }
    MockHttpServletRequestBuilder logged(MockHttpServletRequestBuilder req) {
        return req.cookie(new Cookie("norman-staff-session",owner.token())).header("X-CSRF-Token",owner.csrf());
    }
    MockHttpServletResponse send(MockHttpServletRequestBuilder req,int status) throws Exception {
        var r=mvc.perform(req).andReturn().getResponse();
        assertEquals(status,r.getStatus(),r.getContentAsString(StandardCharsets.UTF_8));
        return r;
    }
    JsonNode data(MockHttpServletResponse r) {
        return json.readTree(r.getContentAsByteArray()).path("data");
    }
    Cookie cookie(MockHttpServletResponse r,String name) {
        String raw=r.getHeaders("Set-Cookie").stream().filter(h->h.startsWith(name+"=")).findFirst().orElseThrow();
        assertTrue(raw.contains("HttpOnly")&&raw.contains("Secure"));
        return new Cookie(name,raw.split(";",2)[0].split("=",2)[1]);
    }
    Desk start(String workspace,boolean binding) throws Exception {
        var req=binding?logged(request(DESK+"bind",Map.of("workspace",workspace,"password",PASSWORD)))
            :request(DESK+"start",Map.of("workspace",workspace));
        var r=send(req,200);
        var ticket=data(r).path("ticket").asText();
        assertEquals(120,data(r).path("expiresIn").asInt());
        assertEquals("https://www."+site+StaffWechatService.PHONE_PAGE+"#"+ticket,data(r).path("url").asText());
        return new Desk(workspace,ticket,cookie(r,"__Host-jm-staff-"+workspace));
    }
    Scan scan(Desk d) throws Exception {
        var r=send(request(PHONE+"authorize",Map.of("ticket",d.ticket)),200);
        var url=URI.create(data(r).path("url").asText());
        assertEquals("open.weixin.qq.com",url.getHost());
        assertTrue(url.getQuery().contains("scope=snsapi_base"));
        assertTrue(URLDecoder.decode(url.getRawQuery(),StandardCharsets.UTF_8).contains("redirect_uri=https://www."+site+StaffWechatService.PHONE_PAGE+"&"));
        return new Scan(url.getQuery().split("state=")[1],cookie(r,"__Host-jm-wx-scan"));
    }
    MockHttpServletRequestBuilder identify(Scan s,String code) {
        return request(PHONE+"identify",Map.of("state",s.state,"code",code)).cookie(s.cookie);
    }
    Phone phone(Desk d,String code) throws Exception {
        Scan s=scan(d);
        var info=data(send(identify(s,code),200));
        assertEquals(d.workspace,info.path("workspace").asText());
        assertEquals("Windows · Chrome",info.path("device").asText());
        assertFalse(info.toString().contains("openid_"));
        return new Phone(s.cookie,info.path("proof").asText());
    }
    MockHttpServletRequestBuilder decision(Phone p,boolean approve) {
        return request(PHONE+"decision",Map.of("proof",p.proof,"approve",approve)).cookie(p.cookie);
    }
    MockHttpServletRequestBuilder poll(Desk d) {return request(DESK+"poll",d.body()).cookie(d.cookie);}
    MockHttpServletRequestBuilder pair(Desk d,String code) {
        return logged(request(DESK+"pair",Map.of("workspace",d.workspace,"ticket",d.ticket,"pairingCode",code)).cookie(d.cookie));
    }
    void bind(String wx) throws Exception {
        Desk d=start("club",true);
        Phone p=phone(d,wx);
        var code=data(send(decision(p,true),200)).path("pairingCode").asText();
        assertEquals(6,code.length());
        assertEquals("pairing",data(send(logged(poll(d)),200)).path("status").asText());
        send(pair(d,code.equals("000000")?"111111":"000000"),400);
        assertEquals("bound",data(send(pair(d,code),200)).path("status").asText());
        send(pair(d,code),410);
    }

    @Test void bothWorkspacesRequireApprovalAndOnlyOneBrowserCanConsume() throws Exception {
        assertFalse(data(send(logged(request(DESK+"status",null)),200)).path("bound").asBoolean());
        bind(staff.id);
        assertTrue(data(send(logged(request(DESK+"status",null)),200)).path("bound").asBoolean());
        assertFalse(accounts.staff(staff.id).wechatSubjectHash.contains("openid"));
        for(String workspace:new String[]{"official","club"}){
            var d=start(workspace,false);
            assertEquals("pending",data(send(poll(d),200)).path("status").asText());
            var p=phone(d,staff.id);
            assertEquals("scanned",data(send(poll(d),200)).path("status").asText());
            var approved=send(decision(p,true),200);
            assertTrue(approved.getHeaders("Set-Cookie").stream().noneMatch(v->v.contains("norman-staff-session")));
            send(decision(p,true),410);
            send(request(DESK+"poll",d.body()).cookie(new Cookie(d.cookie.getName(),Crypto.token())),410);
            String wrong=workspace.equals("club")?"official":"club";
            send(request(DESK+"poll",Map.of("workspace",wrong,"ticket",d.ticket))
                .cookie(new Cookie("__Host-jm-staff-"+wrong,d.cookie.getValue())),410);
            try(var pool=Executors.newFixedThreadPool(2)){
                var a=pool.submit(()->mvc.perform(poll(d)).andReturn().getResponse());
                var b=pool.submit(()->mvc.perform(poll(d)).andReturn().getResponse());
                var results=Stream.of(a.get(),b.get()).sorted(java.util.Comparator.comparingInt(MockHttpServletResponse::getStatus)).toList();
                var logged=results.getFirst();
                assertEquals(200,logged.getStatus());
                assertEquals(410,results.getLast().getStatus());
                assertEquals(staff.id,data(logged).at("/session/userId").asText());
                assertTrue(data(logged).at("/session/official").asBoolean());
                assertEquals("",data(logged).at("/session/token").asText());
                assertNotNull(auth.authenticate(cookie(logged,"norman-staff-session").getValue(),"staff",false));
                assertTrue(logged.getHeaders("Set-Cookie").stream().anyMatch(v->v.contains("norman-staff-csrf")));
            }
        }
    }

    @Test void domainIsolationOauthReplayExpiryAndCancellation() throws Exception {
        for(String domain:new String[]{"veteranclub.icu","junmaoclub.cn","junmaoclub.com"}){
            site=domain;
            var d=start("club",false);
            site=domain.equals("junmaoclub.com")?"junmaoclub.cn":"junmaoclub.com";
            send(request(PHONE+"authorize",Map.of("ticket",d.ticket)),410);
            send(poll(d),410);
            site=domain;
            var scan=scan(d);
            send(identify(new Scan(scan.state,new Cookie(scan.cookie.getName(),Crypto.token())),"unknown"),410);
            send(identify(scan,"unknown"),403);
            send(identify(scan,"unknown"),410);
            send(request(DESK+"cancel",d.body()).cookie(d.cookie),200);
            send(poll(d),410);
        }
        verify(wechat,times(3)).h5("unknown");
        var stale=start("club",false);
        db.update("UPDATE staff_wechat_request SET expires_at=0 WHERE ticket_hash=?",Crypto.sha256(stale.ticket));
        send(poll(stale),410);
        send(request(PHONE+"authorize",Map.of("ticket",stale.ticket)),410);
        var binding=start("club",true);
        var p=phone(binding,staff.id);
        send(decision(p,false),200);
        assertEquals("cancelled",data(send(logged(poll(binding)),200)).path("status").asText());
        assertNull(accounts.staff(staff.id).wechatSubjectHash);
    }

    @Test void authenticatedBindingPasswordCsrfAndSessionRevocation() throws Exception {
        var body=Map.of("workspace","official","password",PASSWORD);
        send(request(DESK+"bind",body),401);
        send(request(DESK+"bind",body).cookie(new Cookie("norman-staff-session",owner.token())),403);
        send(logged(request(DESK+"bind",Map.of("workspace","club","password","incorrect"))),403);
        var d=start("club",true);
        var p=phone(d,staff.id);
        var code=data(send(decision(p,true),200)).path("pairingCode").asText();
        var other=auth.staffLogin(staff.username,PASSWORD,"127.0.0.1");
        accounts.logout(Crypto.sha256(owner.token()));
        owner=other;
        send(pair(d,code),403);
        assertNull(accounts.staff(staff.id).wechatSubjectHash);
    }

    @Test void customerLoginDoesNotGrantStaffAccessOrInterfereWithScanning() throws Exception {
        var d=start("club",true);
        var login=auth.issue("wx_scan_user","普通用户","user",null,false);
        db.update("INSERT INTO club_user(id,name,created_at) VALUES('wx_scan_user','普通用户',0)");
        var user=new Cookie("norman-user-session",login.token());
        send(request(PHONE+"authorize",Map.of("ticket",d.ticket)).cookie(user),403);
        var r=send(request(PHONE+"authorize",Map.of("ticket",d.ticket)).cookie(user).header("X-CSRF-Token",login.csrf()),200);
        assertTrue(r.getHeaders("Set-Cookie").stream().noneMatch(v -> v.contains("norman-user-session")));
        assertFalse(auth.authenticate(login.token(),"user",false).staff());
        assertNull(auth.authenticate(login.token(),"staff",false));
        assertNull(accounts.staff(staff.id).wechatSubjectHash);
    }

    @Test void maintenancePasswordResetAlsoRevokesWechatLogin() throws Exception {
        bind(staff.id);
        var d=start("club",false);
        send(decision(phone(d,staff.id),true),200);
        accounts.resetStaff(staff.id,new BCryptPasswordEncoder(4).encode(Crypto.token()));
        send(poll(d),410);
        assertNull(accounts.staff(staff.id).wechatSubjectHash);
    }

    @Test void replacingAndUnbindingInvalidateApprovedRequests() throws Exception {
        bind(staff.id);
        var a=start("official",false);
        send(decision(phone(a,staff.id),true),200);
        bind("new_"+staff.id);
        send(poll(a),410);
        var b=start("club",false);
        send(identify(scan(b),staff.id),403);
        send(decision(phone(b,"new_"+staff.id),true),200);
        send(logged(request(DESK+"unbind",Map.of("password",PASSWORD))),200);
        send(poll(b),410);
        assertNull(accounts.staff(staff.id).wechatSubjectHash);
    }

    MockHttpServletRequestBuilder officialLogin(AuthMapper.Staff s) {
        return request("/v1/auth/staff/login",Map.of("username",s.username,"password",PASSWORD,"workspace","official"));
    }

    MockHttpServletRequestBuilder change(String id,Map<String,?> fields) {
        return logged(patch("https://ops."+site+"/v1/admin/staff/"+id).secure(true)
            .header("Origin","https://ops."+site).header("X-Session-Audience","staff")
            .contentType("application/json").content(json.writeValueAsString(fields)));
    }

    @Test void revokedOperatorCannotFinishAnAlreadyAuthenticatedAdminChange() throws Exception {
        var username=Crypto.id("manage_");
        var create=Map.of("username",username,"name","运营管理员","access","operate","password",PASSWORD);
        var created=data(send(logged(request("/v1/admin/staff",create)),200));
        assertEquals("operate",created.path("access").asText());
        var login=auth.staffLogin(username,PASSWORD,"127.0.0.1","official");
        var previous=auth.authenticate(login.token(),"staff",false);
        send(change(previous.id(),Map.of("access","view")),200);
        assertEquals(403,assertThrows(ApiException.class,
            ()->administrators.change(previous,staff.id,Map.of("disabled",true))).status);
        assertEquals(403,assertThrows(ApiException.class,()->administrators.create(previous,
            Map.of("username",Crypto.id("stale_"),"name","测试账号","access","operate","password",PASSWORD))).status);
        assertFalse(accounts.staff(staff.id).disabled);
    }

    @Test void onlyExplicitAdministratorsMayUseOfficialWorkspace() throws Exception {
        var manager=owner;
        var entry=staff;
        for(String role:new String[]{"viewer","customer_service","finance"}) {
            var legacy=account("official");
            db.update("UPDATE staff_account SET role=? WHERE id=?",role,legacy.id);
            assertNull(send(officialLogin(legacy),403).getHeader("Set-Cookie"));
            owner=auth.staffLogin(legacy.username,PASSWORD,"127.0.0.1");
            assertFalse((boolean)owner.session().get("officialAdmin"));
            send(logged(request("/v1/auth/session?workspace=official",null)),403);
            for(String endpoint:new String[]{"users","staff","clubs","clubs/reports/orders","games","switches","share","home-ranking/clubs","wallet/virtual-settlement"})
                send(logged(request("/v1/admin/"+endpoint,null)),403);
            send(logged(request(DESK+"bind",Map.of("workspace","official","password",PASSWORD))),403);
            owner=manager;
            send(change(legacy.id,Map.of("access","operate")),404);
            assertFalse(data(send(logged(request("/v1/admin/staff?adminsOnly=true",null)),200)).toString().contains(legacy.id));
            send(change(legacy.id,Map.of("disabled",true)),200);
            assertTrue(accounts.staff(legacy.id).disabled);
            assertEquals(role,accounts.staff(legacy.id).role);
        }
        send(change(entry.id,Map.of("access","view")),400);
        send(change(entry.id,Map.of("disabled",true)),400);
        send(change(entry.id,Map.of("access","operate","disabled",false)),400);
        var protectedAccount=account("official");
        db.update("UPDATE staff_account SET username='junmao_sm' WHERE id=?",protectedAccount.id);
        send(change(protectedAccount.id,Map.of("disabled",true)),403);
        send(change(protectedAccount.id,Map.of("access","view")),403);
    }

    @Test void officialReaderMayBrowseButNotWriteAndGrantsRevokeExistingSessionsAndScans() throws Exception {
        var manager=owner;
        var username=Crypto.id("read_");
        var create=Map.of("username",username,"name","浏览管理员","access","view","password",PASSWORD);
        var result=data(send(logged(request("/v1/admin/staff",create)),200));
        assertEquals("view",result.path("access").asText());
        assertFalse(result.toString().contains("password"));
        send(logged(request("/v1/admin/staff",create)),409);
        staff=accounts.staffByUsername(username);
        assertTrue(staff.officialViewer);
        assertEquals("viewer",staff.role);
        assertTrue(data(send(officialLogin(staff),200)).path("officialAdmin").asBoolean());
        owner=auth.staffLogin(username,PASSWORD,"127.0.0.1","official");
        var reader=owner;
        assertTrue(data(send(logged(request("/v1/auth/session?workspace=official",null)),200)).path("officialAdmin").asBoolean());
        for(String endpoint:new String[]{"users","staff","clubs","clubs/reports/players","clubs/reports/orders","clubs/reports/revenue","games","switches","share","home-ranking/clubs","wallet/virtual-settlement"})
            send(logged(request("/v1/admin/"+endpoint,null)),200);
        send(logged(request("/v1/admin/users/test/details",null)),403);
        send(logged(request("/v1/admin/clubs/official/payout",null)),403);
        send(change(staff.id,Map.of("access","operate")),403);
        send(logged(request("/v1/admin/staff",create)),403);
        send(logged(request("/v1/admin/clubs/reports/revenue/batch-settle",Map.of())),403);
        send(logged(request("/v1/admin/players/test",Map.of()).header("X-HTTP-Method-Override","PATCH")),403);
        bind(staff.id);
        Desk old=start("official",false);
        send(decision(phone(old,staff.id),true),200);
        var signed=data(send(poll(old),200)).path("session");
        assertTrue(signed.path("officialAdmin").asBoolean());
        assertEquals("viewer",signed.path("role").asText());
        Desk pending=start("official",false);
        send(decision(phone(pending,staff.id),true),200);
        owner=manager;
        send(change(staff.id,Map.of("access","other")),400);
        send(change(staff.id,Map.of("access","operate")),200);
        assertNull(auth.authenticate(reader.token(),"staff",false));
        send(poll(pending),410);
        var writer=auth.staffLogin(username,PASSWORD,"127.0.0.1","official");
        assertEquals("admin",writer.session().get("role"));
        send(change(staff.id,Map.of("access","view")),200);
        assertNull(auth.authenticate(writer.token(),"staff",false));
        var beforeDisable=auth.staffLogin(username,PASSWORD,"127.0.0.1","official");
        var beforeScan=start("official",false);
        send(decision(phone(beforeScan,staff.id),true),200);
        send(change(staff.id,Map.of("disabled",true)),200);
        send(officialLogin(staff),401);
        send(identify(scan(start("official",false)),staff.id),403);
        send(change(staff.id,Map.of("disabled",false)),200);
        assertNull(auth.authenticate(beforeDisable.token(),"staff",false));
        send(poll(beforeScan),410);
        assertEquals("viewer",data(send(officialLogin(staff),200)).path("role").asText());
        var next=start("official",false);
        send(decision(phone(next,staff.id),true),200);
        assertEquals("viewer",data(send(poll(next),200)).at("/session/role").asText());
    }

    @Test void clubCannotUseOfficialWorkspaceOrAcquireAnAlreadyBoundIdentity() throws Exception {
        String official=staff.id;
        bind(official);
        db.update("INSERT INTO operating_club(id,club_no,name,status,created_at,updated_at,platform_bps) VALUES ('qr_club','129076','测试俱乐部','active',0,0,500)");
        staff=account("qr_club");
        send(change(staff.id,Map.of("access","operate")),404);
        send(change(staff.id,Map.of("disabled",true)),404);
        assertFalse(data(send(logged(request("/v1/admin/staff",null)),200)).toString().contains(staff.id));
        assertNull(send(officialLogin(staff),403).getHeader("Set-Cookie"));
        owner=auth.staffLogin(staff.username,PASSWORD,"127.0.0.1");
        send(logged(request("/v1/auth/session?workspace=official",null)),403);
        send(logged(request("/v1/admin/staff",null)),403);
        send(logged(request("/v1/admin/staff",Map.of())),403);
        send(change(official,Map.of("disabled",true)),403);
        send(identify(scan(start("club",true)),official),409);
        bind(staff.id);
        send(identify(scan(start("official",false)),staff.id),403);
        var d=start("club",false);
        send(decision(phone(d,staff.id),true),200);
        assertEquals("qr_club",data(send(poll(d),200)).at("/session/clubId").asText());
        d=start("club",false);
        send(decision(phone(d,staff.id),true),200);
        accounts.disableStaff(staff.id,true);
        send(poll(d),403);
    }
}
