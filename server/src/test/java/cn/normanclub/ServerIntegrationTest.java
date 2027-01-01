package cn.normanclub;

import java.net.URI;
import java.net.http.*;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.test.context.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import cn.normanclub.auth.*;
import cn.normanclub.admin.*;
import cn.normanclub.business.*;
import cn.normanclub.business.Rows.*;
import cn.normanclub.business.Rows.Order;
import cn.normanclub.business.Rows.Profile;
import cn.normanclub.common.ApiException;
import cn.normanclub.common.ClubBrand;
import cn.normanclub.config.ClubConfig;
import cn.normanclub.jobs.*;
import cn.normanclub.payment.*;
import cn.normanclub.security.*;
import static org.junit.jupiter.api.Assertions.*;
import static cn.normanclub.business.Rows.map;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "club.development=true","club.cookie-secure=false","club.jobs-enabled=false","club.allowed-origins=http://127.0.0.1:4180",
    "club.wechat-login.mini-app-id=wx0000000000000001",
    "club.wechat-virtual.withdraw-accounts=test-new:1000000002:62************02,test-first:1000000001:62************01",
    "club.sms-daily-limit=2000","club.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=","club.hash-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",
    "logging.file.name=target/integration.log"})
@Import(ServerIntegrationTest.Fixtures.class)
class ServerIntegrationTest {
    static final AtomicInteger SEQUENCE=new AtomicInteger(new java.security.SecureRandom().nextInt(90_000_000));
    static final String PASSWORD="TestOnly_42LongPassword";
    @DynamicPropertySource static void database(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",()->System.getenv().getOrDefault("TEST_DB_URL","jdbc:h2:mem:norman;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"));
        r.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_DB_USERNAME","sa"));
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_DB_PASSWORD",""));
    }
    @TestConfiguration static class Fixtures {
        @Bean @Primary TestClock testClock(){return new TestClock();}
        @Bean @Primary RecordingSms sms(){return new RecordingSms();}
        @Bean StubGateway stubGateway(){return new StubGateway();}
    }
    static class TestClock extends Clock {
        final AtomicLong now=new AtomicLong(Instant.parse("2026-10-25T01:00:00Z").toEpochMilli());
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return Instant.ofEpochMilli(now.get());}void advance(long millis){now.addAndGet(millis);}
    }
    static class RecordingSms implements SmsSender {final Map<String,String> codes=new ConcurrentHashMap<>();public void send(String phone,String code,String purpose){codes.put(phone,code);}}
    static class StubGateway implements PaymentGateway {
        final Map<String,Status> queryResults=new ConcurrentHashMap<>(),closeResults=new ConcurrentHashMap<>();
        VerifiedPayment notification;
        public String channel(){return "test";}public boolean configured(){return true;}public String merchantId(){return "test-merchant";}
        public Map<String,Object> create(Payment p){return Map.of("testOnly",true);}
        public VerifiedPayment verify(Map<String,String> headers,byte[] body){if(notification!=null)return notification;throw new UnsupportedOperationException("no public test callback");}
        public Status query(Payment p){return queryResults.getOrDefault(p.id,new Status("pending",null));}public Status close(Payment p){return closeResults.getOrDefault(p.id,new Status("closed",null));}
        public RefundStatus refund(Refund r,Payment p){return new RefundStatus("refunded",r.id,"stub-refund-"+r.id,r.amount);}
    }
    @Autowired AuthService auth;@Autowired AuthMapper authDb;@Autowired CatalogService catalog;@Autowired CatalogMapper profiles;
    @Autowired UserIdentityService identities;@Autowired UserIdentityMapper identityDb;
    @Autowired AuditService identityAudit;@Autowired AccountClosureService closure;
    @Autowired OrderService orders;@Autowired OrderMapper orderDb;@Autowired LedgerMapper ledgerDb;@Autowired LedgerService ledger;
    @Autowired PresenceUpdates presence;
    @Autowired PaymentService payments;@Autowired TaskService tasks;@Autowired TaskMapper taskDb;@Autowired TaskRunner runner;
    @Autowired StaffService staff;@Autowired AdminService admin;@Autowired RecordingSms sms;@Autowired TestClock clock;
    @Autowired AbuseService abuse;@Autowired ClubConfig config;@Autowired Crypto crypto;@Autowired JsonMapper json;@Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired cn.normanclub.wallet.WalletService wallets;
    @Autowired cn.normanclub.wallet.WalletMapper walletDb;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    cn.normanclub.wallet.BankVerificationProvider bankVerification;
    @Autowired StubGateway gateway;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean(name="wechatGateway")
    PaymentGateway webGateway;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    cn.normanclub.payment.WechatVirtualPaymentGateway virtualGateway;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    WechatVirtualSettlementVerifier settlementVerifier;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    WechatVirtualSettlementHistory settlementHistory;
    @LocalServerPort int port;
    final Actor operator=new Actor("integration-operator","测试管理员","admin",null,"","staff",false);
    record User(Actor actor,String token,String phone) { }
    String phone(){return "139"+String.format(Locale.ROOT,"%08d",SEQUENCE.incrementAndGet());}
    String unique(){return UUID.randomUUID().toString().replace("-","");}
    User rawUser(){String phone=phone(),ip="198.51.100."+(SEQUENCE.get()%200+1);auth.sendCode(phone,ip,"register");var login=auth.smsRegister(phone,sms.codes.get(phone),PASSWORD,ip,true);return new User(auth.authenticate(login.token(),"user",true),login.token(),phone);}
    User user(){User value=rawUser();identities.submit(value.actor,identityInput(syntheticIdentity("19900101")));return value;}
    User qualified(String type){User u=user();var application=catalog.apply(u.actor,map("clubId","000001","clubName","君茂电竞","memberNickname","成员"+u.phone,"memberPhone",u.phone,"serviceType",type,"gameIds",List.of("delta"),"introduction","这是独立考核测试申请，有丰富的协作经验。"));String id=(String)application.get("id");catalog.review(operator,id,map("status","assessment","note","资料核验通过，安排考核"));catalog.review(operator,id,map("status","approved","score",88,"note","专项考核记录核实通过"));catalog.updateProfile(operator,u.actor.playerId(),map("available",true));return u;}
    Actor webActor(Actor a){return new Actor(a.id(),a.name(),a.role(),a.playerId(),a.tokenHash(),a.audience(),false);}
    Order create(User u,String type,int amount){
        return create(u,type,amount,null);
    }
    Order create(User u,String type,int amount,String referrerId){
        Product item=new Product();item.id="fixture-"+unique();item.sellerType="club";item.sellerName="诺曼部落";item.gameId="delta";item.serviceType=type;item.title="测试商品";item.description="集成测试专用定价商品";item.price=type.equals("escort")?amount:6800;item.task=type.equals("escort")?"100w纯带出":"";item.active=true;item.createdAt=clock.millis();profiles.insertProduct(item);
        var body=map("productId",item.id,"gameId","delta","serviceType",type,"region","国服","contactPhone","13800000000","quantity",1,"note","集成测试服务需求");
        if(referrerId!=null)body.put("referrerId",referrerId);
        return orderDb.order((String)orders.create(webActor(u.actor),body,unique()).get("id"));
    }
    Payment paid(User u,Order order){String id=(String)payments.create(u.actor,order.id,map("channel","test"),unique()).get("id");payments.prepare(id);Payment p=ledgerDb.payment(id);payments.acceptVerified(new PaymentGateway.VerifiedPayment("test",p.id,"txn-"+p.id,"test-merchant",p.amount,"CNY","event-"+p.id));return ledgerDb.payment(id);}
    String staffAccount(String role){
        if(authDb.staff(operator.id())==null){
            var admin=new AuthMapper.Staff();
            admin.id=operator.id();admin.username=operator.id();admin.name=operator.name();admin.role="admin";
            admin.passwordHash="fixture";authDb.insertStaff(admin);
        }
        String username="staff_"+unique().substring(0,12);
        staff.create(operator,map("username",username,"name","测试员工","role",role,"password",PASSWORD));
        return username;
    }
    HttpResponse<String> request(String method,String path,Object body,Map<String,String> headers)throws Exception{
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(15)).header("Content-Type","application/json");headers.forEach(builder::header);
        builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));return HttpClient.newHttpClient().send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
    JsonNode data(HttpResponse<String> response){return json.readTree(response.body()).path("data");}
    Map<String,String> bearer(User user){return Map.of("Authorization","Bearer "+user.token,"X-Session-Audience","user","X-Client-Type","mini-program");}
    @Test @Timeout(15) void authenticatedPresenceCompletesAsyncWithoutCreatingAnHttpSession()throws Exception{
        String path="/v1/players/events";
        assertEquals(401,request("GET",path,null,Map.of("Accept","text/event-stream")).statusCode());
        var account=rawUser();
        var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path))
            .header("Accept","text/event-stream")
            .header("Cookie","norman-user-session="+auth.passwordLogin(account.phone(),PASSWORD,"192.0.2.42",false).token())
            .GET().build();
        try{
            var response=HttpClient.newHttpClient().send(req,HttpResponse.BodyHandlers.ofInputStream());
            try(var stream=new BufferedReader(new InputStreamReader(response.body(),StandardCharsets.UTF_8))){
                assertEquals(200,response.statusCode());
                assertTrue(response.headers().allValues("Set-Cookie").isEmpty());
                assertEquals("event:presence",stream.readLine());
                assertEquals("data:refresh",stream.readLine());
                assertEquals("retry:1500",stream.readLine());
                assertEquals("",stream.readLine());
                presence.close();
                // A committed stream must end cleanly, without another authorization response or a broken chunk.
                assertNull(stream.readLine());
            }
        }finally{
            presence.close();
        }
        assertEquals(401,request("GET",path,null,Map.of("Accept","text/event-stream")).statusCode());
    }
    Map<String,String> cookieHeaders(HttpResponse<String> login,boolean csrf){
        Map<String,String> headers=new HashMap<>();headers.put("X-Session-Audience","staff");StringJoiner cookies=new StringJoiner("; ");for(String value:login.headers().allValues("set-cookie")){String pair=value.split(";",2)[0];cookies.add(pair);if(csrf&&pair.startsWith("norman-staff-csrf="))headers.put("X-CSRF-Token",pair.substring("norman-staff-csrf=".length()));}headers.put("Cookie",cookies.toString());return headers;
    }
    @Test void switchingWebProductsRequiresConfirmedClosureAndCannotExposePrivatePrepayData() {
        var buyer = user();
        var a = buyer.actor;
        var web = new Actor(a.id(),a.name(),a.role(),a.playerId(),a.tokenHash(),a.audience(),false);
        var order = create(buyer,"escort",235);
        org.mockito.Mockito.doReturn(true).when(webGateway).configured();
        org.mockito.Mockito.doReturn(null).when(webGateway).checkoutUnavailableReason(org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.doReturn(Map.of("h5Url","https://wx.tenpay.com/test","expiresAt",order.expiresAt))
                .when(webGateway).create(org.mockito.ArgumentMatchers.any());
        var first = payments.create(web,order.id,map("channel","wechat_h5"),unique(),"192.0.2.7");
        String id = (String)first.get("id");
        assertFalse(first.containsKey("clientParams"));
        assertFalse(payments.get(web,id).containsKey("clientParams"));
        assertTrue(ledgerDb.payment(id).clientParams.contains("192.0.2.7"));
        assertThrows(ApiException.class, () -> payments.closeAttempt(web,id));
        payments.prepare(id);
        assertFalse(ledgerDb.payment(id).clientParams.contains("192.0.2.7"));
        assertFalse(payments.get(operator,id).containsKey("clientParams"));
        assertThrows(ApiException.class, () -> payments.create(web,order.id,map("channel","wechat_native"),unique()));
        org.mockito.Mockito.doReturn(new PaymentGateway.Status("pending",null)).when(webGateway).query(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doThrow(new ApiException(503,"待确认")).when(webGateway).close(org.mockito.ArgumentMatchers.any());
        assertThrows(ApiException.class, () -> payments.closeAttempt(web,id));
        assertEquals("pending",ledgerDb.payment(id).status);
        org.mockito.Mockito.doReturn(new PaymentGateway.Status("closed",null)).when(webGateway).close(org.mockito.ArgumentMatchers.any());
        assertEquals("closed",payments.closeAttempt(web,id).get("status"));
        assertNull(ledgerDb.payment(id).clientParams);
        String next = (String)payments.create(web,order.id,map("channel","wechat_native"),unique()).get("id");
        org.mockito.Mockito.doReturn("fixture-merchant").when(webGateway).merchantId();
        var wrong = new PaymentGateway.VerifiedPayment("wechat_h5",next,"fixture-"+next,"fixture-merchant",235,"CNY","wrong-"+next);
        assertThrows(ApiException.class, () -> payments.acceptVerified(wrong));
        var success = new PaymentGateway.VerifiedPayment("wechat_native",next,"fixture-"+next,"fixture-merchant",235,"CNY","paid-"+next);
        org.mockito.Mockito.doReturn(success).when(webGateway).verify(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        payments.notify("wechat",Map.of(),new byte[]{1});
        payments.notify("wechat",Map.of(),new byte[]{1});
        assertEquals(next,orderDb.order(order.id).paymentId);
        assertEquals("paid",ledgerDb.payment(next).status);
        assertNull(ledgerDb.payment(next).clientParams);
    }
    @Test void adminEditsAndDelistsOfficialProductWithoutChangingExistingOrder() throws Exception {
        User buyer=user();
        Order original=create(buyer,"escort",2500);
        String id=original.productId, list="/v1/admin/products", route=list+"/"+id;
        assertEquals(401,request("GET",list,null,Map.of()).statusCode());
        assertEquals(403,request("GET",list,null,bearer(buyer)).statusCode());
        for(String role:List.of("finance","customer_service")){
            var restricted=new Actor("staff-"+role,"员工",role,null,"","staff",false);
            assertEquals(403,assertThrows(ApiException.class,()->catalog.adminProducts(restricted)).status);
            assertEquals(403,assertThrows(ApiException.class,()->catalog.updateProduct(restricted,id,map("active",false))).status);
        }
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var headers=cookieHeaders(login,true);
        assertEquals(403,request("PATCH",route,map("active",false),cookieHeaders(login,false)).statusCode());
        var change=map("title","新的护航服务","description","当期可预订","price",3500,"active",false);
        assertEquals(200,request("PATCH",route,change,headers).statusCode());
        assertEquals(200,request("PATCH",route,change,headers).statusCode());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target=? AND action='更新俱乐部商品'",Integer.class,id));
        assertFalse(profiles.product(id).active);
        assertTrue(catalog.products().stream().noneMatch(p->p.id.equals(id)));
        assertTrue(data(request("GET",list,null,headers)).toString().contains(id));
        var input=map("productId",id,"serviceType","escort","gameId","delta","region","国服","quantity",1,"contactPhone","13800000000");
        assertEquals(409,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),input,unique())).status);
        assertEquals(400,request("PATCH",route,map("price",99,"active",true),headers).statusCode());
        assertEquals(400,request("PATCH",route,map("task"," "),headers).statusCode());
        assertEquals(400,request("PATCH",route,map("gameId","lol"),headers).statusCode());
        assertFalse(profiles.product(id).active);
        assertEquals(200,request("PATCH",route,map("active",true),headers).statusCode());
        Order updated=orderDb.order((String)orders.create(webActor(buyer.actor),input,unique()).get("id"));
        assertEquals(3500,updated.unitPrice);assertEquals("新的护航服务",updated.productTitle);assertEquals("",updated.task);
        Order history=orderDb.order(original.id);
        assertEquals(2500,history.amount);assertEquals(original.productTitle,history.productTitle);assertEquals(original.task,history.task);
    }

    @Test void adminCreatesUnlistedOfficialProductsAndCanPublishThem() throws Exception {
        String list="/v1/admin/products";
        var escort=map("gameId","lol","serviceType","escort","playCategory","娱乐陪玩区","title","测试新增护航","description","使用独立的商品说明",
                "price",18000,"requestId",unique());
        assertEquals(401,request("POST",list,escort,Map.of()).statusCode());
        assertEquals(403,request("POST",list,escort,bearer(user())).statusCode());
        for(String role:List.of("finance","customer_service")){
            var employee=new Actor("staff-"+role,"员工",role,null,"","staff",false);
            assertEquals(403,assertThrows(ApiException.class,()->catalog.createProduct(employee,escort)).status);
        }
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var headers=cookieHeaders(login,true);
        assertEquals(403,request("POST",list,escort,cookieHeaders(login,false)).statusCode());
        assertEquals(400,request("POST",list,map("playCategory","技术陪玩区","gameId","lol","serviceType","escort","title","禁止伪造归属","clubId","other","price",18000),headers).statusCode());
        assertEquals(400,request("POST",list,map("playCategory","技术陪玩区","gameId","lol","serviceType","hourly","title","附有任务的组队","price",18000,"task","多余任务"),headers).statusCode());
        for(int invalidPrice:List.of(0,18001,100100)){
            assertEquals(400,request("POST",list,map("playCategory","技术陪玩区","gameId","lol","serviceType","hourly","title","无效单价","price",invalidPrice),headers).statusCode());
        }
        var missing=new HashMap<>(escort);
        missing.remove("playCategory");
        assertEquals(400,request("POST",list,missing,headers).statusCode());
        var output=new java.io.ByteArrayOutputStream();
        assertTrue(javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(32,32,1),"JPEG",output));
        escort.put("cover","data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(output.toByteArray()));
        var fabricated=new HashMap<>(escort);
        fabricated.put("heat",129);
        assertEquals(400,request("POST",list,fabricated,headers).statusCode());
        var created=request("POST",list,escort,headers);
        assertEquals(200,created.statusCode());
        var product=data(created);
        String id=product.path("id").asText();
        assertFalse(id.isEmpty());
        assertFalse(product.path("active").asBoolean(true));
        assertEquals("club",product.path("sellerType").asText());
        assertEquals("lol",product.path("gameId").asText());
        assertEquals("escort",product.path("serviceType").asText());
        assertFalse(product.has("task"));
        assertEquals(18000,product.path("price").asInt());
        assertEquals("娱乐陪玩区",product.required("playCategory").asText());
        assertFalse(product.has("coverKey"));
        String cover=product.required("coverUrl").asText();
        assertEquals(404,request("GET",cover,null,Map.of()).statusCode());
        var preview=request("GET",cover.replace("/catalog/","/admin/"),null,headers);
        assertEquals(200,preview.statusCode(),preview.body());
        assertTrue(data(preview).asText().startsWith("data:image/jpeg;base64,"));
        for(var invalid:List.of(map("playCategory"," "),map("playCategory","全部"),map("playCategory","代练"),
                map("heat",120),map("heat",1.5),map("cover","https://example.org/test.jpg"))){
            assertEquals(400,request("PATCH",list+"/"+id,invalid,headers).statusCode());
        }
        assertEquals(id,data(request("POST",list,escort,headers)).path("id").asText());
        var conflicting=new HashMap<>(escort);
        conflicting.put("price",18500);
        assertEquals(409,request("POST",list,conflicting,headers).statusCode());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target=? AND action='新增俱乐部商品'",Integer.class,id));
        assertTrue(data(request("GET",list,null,headers)).toString().contains(id));
        assertFalse(data(request("GET","/v1/products",null,Map.of())).toString().contains(id));
        try{
            assertEquals(200,request("PATCH",list+"/"+id,map("active",true),headers).statusCode());
            assertTrue(data(request("GET","/v1/products",null,Map.of())).toString().contains(id));
            assertEquals("image/jpeg",request("GET",cover,null,Map.of()).headers().firstValue("Content-Type").orElse(""));
            var changed=data(request("PATCH",list+"/"+id,map("playCategory","新玩法","cover",""),headers));
            assertEquals("新玩法",changed.path("playCategory").asText());
            assertEquals(404,request("GET",cover,null,Map.of()).statusCode());
        }finally{
            assertEquals(200,request("PATCH",list+"/"+id,map("active",false),headers).statusCode());
        }
        var hourly=request("POST",list,map("playCategory","技术陪玩区","gameId","lol","serviceType","hourly","title","测试新增组队","price",100),headers);
        assertEquals(200,hourly.statusCode());
        assertFalse(data(hourly).has("task"));
    }

    @Test void smsCreatesUnqualifiedUserAndCodeIsSingleUse(){
        User u=user();Profile p=profiles.byUser(u.actor.id());assertFalse(p.approved);assertTrue(profiles.qualifications(p.id).isEmpty());assertThrows(ApiException.class,()->auth.smsLogin(u.phone,sms.codes.get(u.phone),"192.0.2.1",true));
        AuthMapper.Identity id=authDb.phone(crypto.digest("phone:"+u.phone));assertFalse(id.subjectCipher.contains(u.phone));assertEquals(u.phone,crypto.decrypt(id.subjectCipher));assertEquals(u.phone.substring(0,3)+"****"+u.phone.substring(7),id.maskedValue);
    }
    @Test void smsRegistrationCodeRejectsOtherPurposesAndOnlyOneConcurrentRegistrationSucceeds() throws Exception {
        String phone = phone(), ip = "192.0.2.189";
        auth.sendCode(phone, ip, "register");
        String code = sms.codes.get(phone);
        assertEquals(401, assertThrows(ApiException.class, () -> auth.verifyPhoneLoginSms(phone, code, ip)).status);

        var start = new CountDownLatch(1);
        Callable<Integer> register = () -> {
            start.await();
            try {
                auth.smsRegister(phone, code, PASSWORD, ip, false);
                return 200;
            } catch (ApiException ex) {
                return ex.status;
            }
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(register);
            var second = workers.submit(register);
            start.countDown();
            var results = new ArrayList<>(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)));
            Collections.sort(results);
            assertEquals(List.of(200, 401), results);
        }
    }
    Map<String,Object> identityInput(String number){return map("name","测试身份","idNumber",number,"consent",true,"consentVersion",UserIdentityService.CONSENT_VERSION);}
    String syntheticIdentity(String birth){return ResidentIdentityTest.number(birth,SEQUENCE.incrementAndGet());}
    @Test void registrationRejectsExistingPhoneAndLoginDoesNotSilentlyRegister(){
        User existing=user();clock.advance(60_001);auth.sendCode(existing.phone,"192.0.2.180","register");String code=sms.codes.get(existing.phone);
        assertEquals(409,assertThrows(ApiException.class,()->auth.smsRegister(existing.phone,code,PASSWORD,"192.0.2.180",true)).status);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM login_identity WHERE subject_hash=?",Integer.class,crypto.digest("phone:"+existing.phone)));
        clock.advance(60_001);auth.sendCode(existing.phone,"192.0.2.180");
        assertEquals(existing.actor.id(),auth.smsLogin(existing.phone,sms.codes.get(existing.phone),"192.0.2.180",true).session().get("userId"));
        String fresh=phone();auth.sendCode(fresh,"192.0.2.181");
        assertEquals(404,assertThrows(ApiException.class,()->auth.smsLogin(fresh,sms.codes.get(fresh),"192.0.2.181",true)).status);
        assertNull(authDb.phone(crypto.digest("phone:"+fresh)));
    }
    @Test void identityIsEncryptedMaskedImmutableAndOnlyVisibleToItsOwner()throws Exception{
        User one=rawUser(),two=rawUser();String number=syntheticIdentity("19900101");
        assertEquals(401,request("GET","/v1/account/identity",null,Map.of()).statusCode());
        assertEquals("missing",identities.current(one.actor).get("status"));
        var saved=request("POST","/v1/account/identity",identityInput(number),bearer(one));assertEquals(200,saved.statusCode());
        assertEquals("self_declared",data(saved).path("status").asText());assertTrue(data(saved).path("adult").asBoolean());assertEquals("not_verified",data(saved).path("verification").asText());
        assertEquals(one.actor.id(),data(saved).path("userId").asText());
        assertFalse(saved.body().contains(number));assertFalse(saved.body().contains("测试身份"));
        var row=identityDb.get(one.actor.id());assertNotEquals(number,row.idNumberCipher);assertEquals(number,crypto.decrypt(row.idNumberCipher));assertEquals("测试身份",crypto.decrypt(row.realNameCipher));
        assertNull(jdbc.queryForObject("SELECT id_number_hash FROM club_user WHERE id=?",String.class,one.actor.id()));
        var otherView=data(request("GET","/v1/account/identity?userId="+one.actor.id(),null,bearer(two)));
        assertEquals("missing",otherView.path("status").asText());assertEquals(two.actor.id(),otherView.path("userId").asText());
        assertEquals(409,assertThrows(ApiException.class,()->identities.submit(one.actor,identityInput(syntheticIdentity("19800101")))).status);
        assertEquals(403,assertThrows(ApiException.class,()->identities.current(operator)).status);
        assertFalse(auth.current(one.actor).containsKey("idNumber"));assertFalse(auth.current(one.actor).containsKey("realName"));
    }
    @Test void identityValidationRequiresConsentAndRejectsForgedAgeFlagsAndUnderFourteen(){
        User user=rawUser();String number=syntheticIdentity("19900101");Map<String,Object> input=identityInput(number);input.put("consent",false);
        assertEquals(400,assertThrows(ApiException.class,()->identities.submit(user.actor,input)).status);
        Map<String,Object> oldConsent=identityInput(number);oldConsent.put("consentVersion","2026-10-31");
        assertEquals(400,assertThrows(ApiException.class,()->identities.submit(user.actor,oldConsent)).status);
        Map<String,Object> forged=identityInput(number);forged.put("adult",true);assertEquals(400,assertThrows(ApiException.class,()->identities.submit(user.actor,forged)).status);
        assertEquals(400,assertThrows(ApiException.class,()->identities.submit(user.actor,identityInput(number.substring(0,17)+"!"))).status);
        assertEquals(403,assertThrows(ApiException.class,()->identities.submit(user.actor,identityInput(syntheticIdentity("20200101")))).status);
        assertNull(identityDb.get(user.actor.id()).identitySubmittedAt);
        assertEquals(false,identities.submit(user.actor,identityInput(syntheticIdentity("20100101"))).get("adult"));
    }
    @Test void differentAccountsCanSubmitSameIdentityConcurrentlyAndReadOnlyTheirOwnEntry()throws Exception{
        User legacy=rawUser(),first=rawUser(),second=rawUser();String number=syntheticIdentity("19900101");
        String legacyHash=crypto.digest("resident-id:"+number);
        String legacyNumberCipher=crypto.encrypt(number);
        jdbc.update("""
                UPDATE club_user SET real_name_cipher=?, id_number_cipher=?, id_number_hash=?,
                identity_submitted_at=?, identity_consent_version=? WHERE id=?
                """,crypto.encrypt("历史填写"),legacyNumberCipher,legacyHash,clock.millis(),"2026-10-31",legacy.actor.id());
        var firstInput=identityInput(number);firstInput.put("name","甲方填写");
        var secondInput=identityInput(number);secondInput.put("name","乙方填写");
        assertEquals(List.of(200,200),submitConcurrently(first,firstInput,second,secondInput));
        var own=data(request("GET","/v1/account/identity?userId="+second.actor.id(),null,bearer(first)));
        var other=data(request("GET","/v1/account/identity?userId="+first.actor.id(),null,bearer(second)));
        assertEquals(first.actor.id(),own.path("userId").asText());assertEquals(second.actor.id(),other.path("userId").asText());
        assertEquals(ResidentIdentity.maskedName("甲方填写"),own.path("maskedName").asText());
        assertEquals(ResidentIdentity.maskedName("乙方填写"),other.path("maskedName").asText());
        assertEquals(own.path("maskedIdNumber").asText(),other.path("maskedIdNumber").asText());
        assertEquals(number,crypto.decrypt(identityDb.get(first.actor.id()).idNumberCipher));
        assertEquals(number,crypto.decrypt(identityDb.get(second.actor.id()).idNumberCipher));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM club_user WHERE id IN (?,?) AND id_number_hash IS NULL",Integer.class,first.actor.id(),second.actor.id()));
        assertEquals(legacyHash,jdbc.queryForObject("SELECT id_number_hash FROM club_user WHERE id=?",String.class,legacy.actor.id()));
        var legacyIdentity=identityDb.get(legacy.actor.id());
        assertEquals("2026-10-31",legacyIdentity.identityConsentVersion);
        assertEquals(legacyNumberCipher,legacyIdentity.idNumberCipher);
    }
    @Test void sameAccountCanSubmitOnlyOnceIncludingConcurrentSubmissions()throws Exception{
        User user=rawUser();
        var results=submitConcurrently(user,identityInput(syntheticIdentity("19900101")),user,identityInput(syntheticIdentity("19800101")));
        assertEquals(List.of(200,409),results);
        assertNotNull(identityDb.get(user.actor.id()).identitySubmittedAt);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target=? AND action='提交身份信息'",Integer.class,user.actor.id()));
    }
    private List<Integer> submitConcurrently(User first,Map<String,Object> firstInput,User second,Map<String,Object> secondInput)throws Exception{
        CountDownLatch start=new CountDownLatch(1);ExecutorService executor=Executors.newFixedThreadPool(2);
        try{
            var firstResult=executor.submit(()->{start.await();return request("POST","/v1/account/identity",firstInput,bearer(first)).statusCode();});
            var secondResult=executor.submit(()->{start.await();return request("POST","/v1/account/identity",secondInput,bearer(second)).statusCode();});
            start.countDown();
            return java.util.stream.Stream.of(firstResult.get(15,TimeUnit.SECONDS),secondResult.get(15,TimeUnit.SECONDS)).sorted().toList();
        }finally{executor.shutdownNow();}
    }
    @Test void identitySubmissionRejectsExpectedAccountIfTheAuthenticatedSessionChanged()throws Exception{
        User first=rawUser(),second=rawUser();var input=identityInput(syntheticIdentity("19900101"));
        input.put("expectedUserId",first.actor.id());
        var stale=request("POST","/v1/account/identity",input,bearer(second));
        assertEquals(409,stale.statusCode());
        assertEquals("登录账号已变化，请重新打开实名认证",json.readTree(stale.body()).path("message").asText());
        assertNull(identityDb.get(first.actor.id()).identitySubmittedAt);assertNull(identityDb.get(second.actor.id()).identitySubmittedAt);
        var saved=request("POST","/v1/account/identity",input,bearer(first));
        assertEquals(200,saved.statusCode());assertEquals(first.actor.id(),data(saved).path("userId").asText());
        assertNull(identityDb.get(second.actor.id()).identitySubmittedAt);
    }
    @Test void onboardingDoesNotGrantOrderingPermissionOrPreventAMinorFromAcceptingWork(){
        User missing=rawUser(),minor=rawUser(),adult=user();
        identities.submit(minor.actor,identityInput(syntheticIdentity("20100101")));
        for(User restricted:List.of(missing,minor)){
            assertEquals(false,identities.current(restricted.actor).get("canOrder"));
            assertEquals(403,assertThrows(ApiException.class,()->create(restricted,"hourly",6800)).status);
            approveGame(applyGame(restricted,"hourly","delta"));
            var identity=identities.current(restricted.actor);
            assertEquals(true,identity.get("onboarded"));
            assertEquals(false,identity.get("canOrder"));
            assertEquals(403,assertThrows(ApiException.class,()->create(restricted,"hourly",6800)).status);
        }
        assertEquals(true,identities.current(adult.actor).get("canOrder"));
        var order=create(adult,"hourly",6800);
        paid(adult,order);
        catalog.updateProfile(operator,minor.actor.playerId(),map("available",true));
        assertEquals("accepted",orders.act(minor.actor,order.id,"accept",Map.of()).get("status"));
    }
    @Test void historicalOrdersCannotIssueNewCheckoutButCanReconcileAndRefund(){
        User buyer=user();
        approveGame(applyGame(buyer,"hourly","delta"));
        var pending=create(buyer,"hourly",6800);
        var queued=create(buyer,"hourly",6800);
        String prepared=(String)payments.create(buyer.actor,pending.id,map("channel","test"),unique()).get("id");
        String waiting=(String)payments.create(buyer.actor,queued.id,map("channel","test"),unique()).get("id");
        payments.prepare(prepared);
        assertTrue(payments.get(buyer.actor,prepared).containsKey("clientParams"));

        // These attempts predate the age restriction. Only this isolated fixture changes its recorded age.
        jdbc.update("UPDATE club_user SET id_number_cipher=? WHERE id=?",crypto.encrypt(syntheticIdentity("20100101")),buyer.actor.id());
        assertEquals(403,assertThrows(ApiException.class,()->payments.create(buyer.actor,pending.id,map("channel","test"),unique())).status);
        assertFalse(payments.get(buyer.actor,prepared).containsKey("clientParams"));
        assertFalse(payments.attempts(buyer.actor,pending.id).getFirst().containsKey("clientParams"));
        payments.prepare(waiting);
        assertEquals("creating",ledgerDb.payment(waiting).status);
        assertNull(ledgerDb.payment(waiting).clientParams);
        var success=new PaymentGateway.VerifiedPayment("test",prepared,"txn-"+prepared,"test-merchant",pending.amount,"CNY","event-"+prepared);
        payments.acceptVerified(success);
        assertEquals("paid",payments.get(buyer.actor,prepared).get("status"));
        orders.act(buyer.actor,pending.id,"refund",map("amount",pending.amount,"reason","历史支付测试退款"));
        orders.act(operator,pending.id,"review-refund",map("approve",true,"note","历史支付测试退款核实"));
        assertTrue(payments.processRefund(orderDb.order(pending.id).refundId));
        assertEquals("refunded",orderDb.order(pending.id).refundStatus);

        jdbc.update("UPDATE club_user SET identity_submitted_at=NULL,real_name_cipher=NULL,id_number_cipher=NULL WHERE id=?",buyer.actor.id());
        assertEquals(403,assertThrows(ApiException.class,()->payments.create(buyer.actor,queued.id,map("channel","test"),unique())).status);
        gateway.queryResults.put(waiting,new PaymentGateway.Status("closed",null));
        assertTrue(payments.query(waiting));
        assertEquals("closed",payments.get(buyer.actor,waiting).get("status"));
    }
    @Test void userPasswordsAreHashedResetRevokesSessionsAndSmsPurposesCannotBeMixed(){
        User user=user();assertTrue(authDb.userPassword(user.actor.id()).startsWith("$2a$12$"));assertNotEquals(PASSWORD,authDb.userPassword(user.actor.id()));
        assertEquals(user.actor.id(),auth.passwordLogin(user.phone,PASSWORD,"192.0.2.185",true).session().get("userId"));
        assertEquals("手机号或密码不正确",assertThrows(ApiException.class,()->auth.passwordLogin(user.phone,"incorrect","192.0.2.185",true)).getMessage());
        assertEquals("手机号或密码不正确",assertThrows(ApiException.class,()->auth.passwordLogin(phone(),"incorrect","192.0.2.185",true)).getMessage());
        clock.advance(60_001);auth.sendCode(user.phone,"192.0.2.185","login");String loginCode=sms.codes.get(user.phone);
        assertEquals(401,assertThrows(ApiException.class,()->auth.resetPassword(user.phone,loginCode,"NewPassword_43","192.0.2.185")).status);
        clock.advance(60_001);auth.sendCode(user.phone,"192.0.2.185","reset");String resetCode=sms.codes.get(user.phone);
        auth.resetPassword(user.phone,resetCode,"NewPassword_43","192.0.2.185");assertNull(auth.authenticate(user.token,"user",true));
        assertThrows(ApiException.class,()->auth.passwordLogin(user.phone,PASSWORD,"192.0.2.185",true));assertNotNull(auth.passwordLogin(user.phone,"NewPassword_43","192.0.2.185",true));
        assertThrows(ApiException.class,()->auth.resetPassword(user.phone,resetCode,"OtherPassword_44","192.0.2.185"));
    }
    @Test void userPasswordLoginIsThrottledPerAccountAcrossFailedRequests(){
        User user=user();for(int i=0;i<10;i++)assertEquals(401,assertThrows(ApiException.class,()->auth.passwordLogin(user.phone,"incorrect",unique(),true)).status);
        assertEquals(429,assertThrows(ApiException.class,()->auth.passwordLogin(user.phone,PASSWORD,"192.0.2.186",true)).status);
        for(String weak:List.of("12345678","abcdefgh","short1","a1".repeat(40)))assertThrows(ApiException.class,()->AuthService.validateUserPassword(weak));
    }
    @Test void passwordResetDuringLoginCannotIssueASessionWithTheOldPassword()throws Exception{
        User user=user();clock.advance(60_001);auth.sendCode(user.phone,"192.0.2.189","reset");String code=sms.codes.get(user.phone);
        CountDownLatch verified=new CountDownLatch(1),resume=new CountDownLatch(1);
        var delegate=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12);
        var paused=new org.springframework.security.crypto.password.PasswordEncoder(){
            public String encode(CharSequence raw){return delegate.encode(raw);}
            public boolean matches(CharSequence raw,String hash){boolean result=delegate.matches(raw,hash);verified.countDown();try{if(!resume.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test timeout");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}return result;}
        };
        AuthService concurrent=new AuthService(authDb,profiles,crypto,clock,sms,abuse,paused,identityAudit,config,transactions);ExecutorService executor=Executors.newSingleThreadExecutor();
        try{
            Future<Integer> result=executor.submit(()->{try{new TransactionTemplate(transactions).execute(s->concurrent.passwordLogin(user.phone,PASSWORD,"192.0.2.189",true));return 200;}catch(ApiException e){return e.status;}});
            assertTrue(verified.await(10,TimeUnit.SECONDS));auth.resetPassword(user.phone,code,"NewPassword_45","192.0.2.189");resume.countDown();assertEquals(401,result.get(10,TimeUnit.SECONDS));
        }finally{resume.countDown();executor.shutdownNow();}
    }
    @Test void accountClosureRequiresFreshOwnedSmsBlocksOpenOrdersAndClearsOnlyItsOwnIdentity(){
        User user=user(),other=rawUser();String number=crypto.decrypt(identityDb.get(user.actor.id()).idNumberCipher);
        identities.submit(other.actor,identityInput(number));var otherIdentity=identityDb.get(other.actor.id());
        jdbc.update("UPDATE club_user SET id_number_hash=? WHERE id=?","synthetic-legacy-hash",user.actor.id());
        assertThrows(ApiException.class,()->closure.close(user.actor,map("code","000000","confirm",true),"192.0.2.187"));
        var order=create(user,"hourly",6800);clock.advance(60_001);auth.sendCode(user.phone,"192.0.2.187","close");
        assertEquals(409,assertThrows(ApiException.class,()->closure.close(user.actor,map("code",sms.codes.get(user.phone),"confirm",true),"192.0.2.187")).status);assertNotNull(auth.authenticate(user.token,"user",true));
        orders.act(user.actor,order.id,"cancel",Map.of());clock.advance(60_001);auth.sendCode(user.phone,"192.0.2.187","close");
        closure.close(user.actor,map("code",sms.codes.get(user.phone),"confirm",true),"192.0.2.187");assertNull(auth.authenticate(user.token,"user",true));
        assertNull(authDb.phone(crypto.digest("phone:"+user.phone)));assertNull(identityDb.get(user.actor.id()).idNumberCipher);assertNull(authDb.userPassword(user.actor.id()));
        assertNull(jdbc.queryForObject("SELECT id_number_hash FROM club_user WHERE id=?",String.class,user.actor.id()));
        assertEquals(otherIdentity.idNumberCipher,identityDb.get(other.actor.id()).idNumberCipher);
        assertEquals(otherIdentity.identitySubmittedAt,identityDb.get(other.actor.id()).identitySubmittedAt);
        assertNotNull(orderDb.order(order.id));assertThrows(ApiException.class,()->admin.disableUser(operator,user.actor.id(),false));
        clock.advance(60_001);auth.sendCode(user.phone,"192.0.2.187","register");var again=auth.smsRegister(user.phone,sms.codes.get(user.phone),PASSWORD,"192.0.2.187",true);
        assertNotEquals(user.actor.id(),again.session().get("userId"));var actor=auth.authenticate(again.token(),"user",true);assertDoesNotThrow(()->identities.submit(actor,identityInput(number)));
    }
    @Test void adminDeleteRetiresDisabledUserOnlyAfterFundsAndOrdersAreResolved()throws Exception{
        User target=user();
        Order historical=create(target,"escort",100);
        String id=target.actor.id(),path="/v1/admin/users/"+id;
        var confirm=map("confirm",true);
        String adminName=staffAccount("admin"), financeName=staffAccount("finance");
        var adminLogin=request("POST","/v1/auth/staff/login",map("username",adminName,"password",PASSWORD),Map.of());
        var financeLogin=request("POST","/v1/auth/staff/login",map("username",financeName,"password",PASSWORD),Map.of());
        var adminHeaders=cookieHeaders(adminLogin,true);
        assertEquals(401,request("DELETE",path,confirm,Map.of()).statusCode());
        assertEquals(403,request("DELETE",path,confirm,bearer(target)).statusCode());
        assertEquals(403,request("DELETE",path,confirm,cookieHeaders(financeLogin,true)).statusCode());
        assertEquals(403,request("DELETE",path,confirm,cookieHeaders(adminLogin,false)).statusCode());
        assertEquals(400,request("DELETE",path,map("confirm",false),adminHeaders).statusCode());
        assertEquals(404,request("DELETE","/v1/admin/users/"+authDb.staffByUsername(financeName).id,confirm,adminHeaders).statusCode());
        assertEquals(409,request("DELETE",path,confirm,adminHeaders).statusCode());
        assertNotNull(auth.authenticate(target.token,"user",true));
        orders.act(target.actor,historical.id,"cancel",Map.of());
        String topup="W"+unique().substring(1);
        jdbc.update("INSERT INTO wechat_coin_wallet_recharge(id,user_id,request_hash,app_id,offer_id,openid_cipher,coins,status,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                topup,id,"a".repeat(64),"wx0000000000000001","fixture",crypto.encrypt("fake-open-id"),1,"pending",clock.millis());
        assertEquals(409,request("DELETE",path,confirm,adminHeaders).statusCode());
        jdbc.update("UPDATE wechat_coin_wallet_recharge SET status='review' WHERE id=?",topup);
        assertEquals(409,request("DELETE",path,confirm,adminHeaders).statusCode());
        jdbc.update("UPDATE wechat_coin_wallet_recharge SET status='closed' WHERE id=?",topup);
        admin.disableUser(operator,id,true);
        assertEquals(200,request("DELETE",path,confirm,adminHeaders).statusCode());
        assertEquals(200,request("DELETE",path,confirm,adminHeaders).statusCode());
        assertNotNull(authDb.user(id).closedAt);
        assertNull(auth.authenticate(target.token,"user",true));
        assertNull(authDb.phone(crypto.digest("phone:"+target.phone)));
        assertNull(identityDb.get(id).idNumberCipher);
        assertEquals("cancelled",orderDb.order(historical.id).status);
        assertEquals("closed",jdbc.queryForObject("SELECT status FROM wechat_coin_wallet_recharge WHERE id=?",String.class,topup));
        assertFalse(admin.users(operator).stream().anyMatch(u->u.id.equals(id)));
        assertFalse(catalog.profiles(operator,null).stream().anyMatch(p->id.equals(p.get("userId"))));
        assertThrows(ApiException.class,()->admin.disableUser(operator,id,false));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target=? AND action='删除用户账号'",Integer.class,id));
    }
    @Test void accountDeleteAndOrderCreationSerializeOnTheBuyerRow()throws Exception{
        User buyer=user();var created=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)){
            Future<Order> first=executor.submit(()->new TransactionTemplate(transactions).execute(status->{
                Order order=create(buyer,"escort",100);
                created.countDown();
                try{assertTrue(release.await(10,TimeUnit.SECONDS));}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                return order;
            }));
            assertTrue(created.await(10,TimeUnit.SECONDS));
            var second=executor.submit(()->assertThrows(ApiException.class,
                    ()->closure.deleteUser(operator,buyer.actor.id(),map("confirm",true))).status);
            try{
                release.countDown();
                assertEquals(409,second.get(10,TimeUnit.SECONDS));
                Order order=first.get(10,TimeUnit.SECONDS);
                orders.act(buyer.actor,order.id,"cancel",Map.of());
                closure.deleteUser(operator,buyer.actor.id(),map("confirm",true));
                assertEquals(403,assertThrows(ApiException.class,()->create(buyer,"escort",100)).status);
            }finally{release.countDown();}
        }
    }
    @Test void accountDeleteAndBuyerRefundSerializeOnTheBuyerRow()throws Exception{
        var fixture=completedWallet(true,100);
        var refund=map("amount",1,"reason","测试退款");
        var prepared=new CountDownLatch(1);var commit=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)){
            var first=executor.submit(()->new TransactionTemplate(transactions).executeWithoutResult(status->{
                orders.act(fixture.buyer.actor,fixture.order.id,"refund",refund);
                prepared.countDown();
                try{assertTrue(commit.await(10,TimeUnit.SECONDS));}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
            }));
            try{
                assertTrue(prepared.await(10,TimeUnit.SECONDS));
                var second=executor.submit(()->{
                    try{closure.deleteUser(operator,fixture.buyer.actor.id(),map("confirm",true));return 200;}
                    catch(ApiException error){return error.status;}
                });
                assertThrows(TimeoutException.class,()->second.get(250,TimeUnit.MILLISECONDS));
                commit.countDown();
                first.get(10,TimeUnit.SECONDS);
                assertEquals(409,second.get(10,TimeUnit.SECONDS));
                assertEquals("pending",orderDb.order(fixture.order.id).refundStatus);
            }finally{commit.countDown();}
        }
        var deleted=completedWallet(true,100);
        closure.deleteUser(operator,deleted.buyer.actor.id(),map("confirm",true));
        assertEquals(403,assertThrows(ApiException.class,()->orders.act(deleted.buyer.actor,deleted.order.id,"refund",refund)).status);
        assertEquals("none",orderDb.order(deleted.order.id).refundStatus);
    }
    @Test void registrationContactUsesAuthenticatedSmsIdentityWithoutPuttingPhoneInSession()throws Exception{
        User one=user(),two=user();
        assertEquals(401,request("GET","/v1/auth/contact",null,Map.of()).statusCode());
        var first=request("GET","/v1/auth/contact?userId="+two.actor.id(),null,bearer(one));
        assertEquals(200,first.statusCode());assertEquals(one.phone,data(first).path("phone").asText());assertEquals(one.actor.id(),data(first).path("userId").asText());assertFalse(first.body().contains(two.phone));
        assertTrue(first.headers().firstValue("cache-control").orElse("").contains("no-store"));
        var restored=auth.authenticate(one.token,"user",true);assertEquals(one.phone,auth.registrationContact(restored).get("phone"));
        assertFalse(auth.current(restored).containsKey("phone"));assertFalse(request("GET","/v1/auth/session",null,bearer(one)).body().contains(one.phone));
        assertEquals(403,assertThrows(ApiException.class,()->auth.registrationContact(operator)).status);
        String username=staffAccount("admin");var staffLogin=request("POST","/v1/auth/staff/login",map("username",username,"password",PASSWORD),Map.of("X-Session-Audience","staff"));
        assertEquals(403,request("GET","/v1/auth/contact",null,cookieHeaders(staffLogin,true)).statusCode());
    }
    @Test void wrongSmsAttemptsPersistAndExpiryIsEnforced(){
        String phone=phone(),ip="192.0.2.11";auth.sendCode(phone,ip);String correct=sms.codes.get(phone),wrong=correct.equals("000000")?"111111":"000000";
        for(int n=0;n<5;n++)assertThrows(ApiException.class,()->auth.smsLogin(phone,wrong,ip,true));assertThrows(ApiException.class,()->auth.smsLogin(phone,correct,ip,true));assertEquals(6,authDb.sms(crypto.digest("phone:"+phone)).attempts);
        String expired=phone();auth.sendCode(expired,"192.0.2.12");clock.advance(300_001);assertThrows(ApiException.class,()->auth.smsLogin(expired,sms.codes.get(expired),"192.0.2.12",true));
    }
    @Test void smsSendRateLimitIsPersistentAcrossServiceCalls(){String phone=phone();auth.sendCode(phone,"192.0.2.13");ApiException error=assertThrows(ApiException.class,()->auth.sendCode(phone,"192.0.2.14"));assertEquals(429,error.status);}
    @Test void totpUsesRfc6238VectorAndRejectsReplay(){
        String secret="GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";assertEquals("287082",Totp.code(secret,59/30));long step=Totp.verify(secret,"287082",59_000,-1);assertEquals(1,step);assertEquals(-1,Totp.verify(secret,"287082",59_000,step));
    }
    @Test void staffPasswordLoginUsesCookieCsrfAndRevocableSession()throws Exception{
        String username=staffAccount("admin");
        var wrong=request("POST","/v1/auth/staff/login",map("username",username,"password","wrong-password"),Map.of());
        var missing=request("POST","/v1/auth/staff/login",map("username","missing_"+unique(),"password","wrong-password"),Map.of());
        assertEquals(401,wrong.statusCode());assertEquals(401,missing.statusCode());assertEquals(json.readTree(wrong.body()).path("message"),json.readTree(missing.body()).path("message"));
        var login=request("POST","/v1/auth/staff/login",map("username",username,"password",PASSWORD),Map.of("X-Session-Audience","staff"));assertEquals(200,login.statusCode());
        assertEquals("admin",data(login).path("role").asText());assertEquals("",data(login).path("token").asText());assertFalse(login.body().contains("passwordHash"));assertFalse(login.body().contains("secret"));
        assertTrue(login.headers().allValues("set-cookie").stream().anyMatch(c->c.contains("HttpOnly")&&c.contains("SameSite=Strict")));
        assertNotEquals(PASSWORD,authDb.staffByUsername(username).passwordHash);assertTrue(authDb.staffByUsername(username).passwordHash.startsWith("$2a$12$"));
        assertEquals(401,request("GET","/v1/admin/users",null,Map.of("X-Session-Audience","staff")).statusCode());
        Map<String,String> headers=cookieHeaders(login,true),without=cookieHeaders(login,false);
        assertEquals(200,request("GET","/v1/admin/users",null,headers).statusCode());assertEquals(403,request("POST","/v1/admin/staff",Map.of(),without).statusCode());
        assertEquals(200,request("POST","/v1/auth/logout",null,headers).statusCode());assertEquals(401,request("GET","/v1/auth/session",null,headers).statusCode());
        assertEquals(401,request("GET","/v1/admin/users",null,headers).statusCode());
    }
    @Test void staffSessionsExpireAndDisabledAccountsCannotLogin(){
        String username=staffAccount("admin");var login=auth.staffLogin(username,PASSWORD,"192.0.2.101");assertNotNull(auth.authenticate(login.token(),"staff",false));
        clock.advance(1_800_001);assertNull(auth.authenticate(login.token(),"staff",false));
        var again=auth.staffLogin(username,PASSWORD,"192.0.2.101");var manager=auth.staffLogin(staffAccount("admin"),PASSWORD,"192.0.2.103");
        staff.change(auth.authenticate(manager.token(),"staff",false),authDb.staffByUsername(username).id,map("disabled",true));
        assertNull(auth.authenticate(again.token(),"staff",false));assertThrows(ApiException.class,()->auth.staffLogin(username,PASSWORD,"192.0.2.101"));
    }
    @Test void staffLoginThrottlesPersistAfterFailedTransactions(){
        String username=staffAccount("admin");
        for(int attempt=0;attempt<10;attempt++){int index=attempt;assertEquals(401,assertThrows(ApiException.class,()->auth.staffLogin(username,"bad-password","198.51.100."+(index+1))).status);}
        assertEquals(429,assertThrows(ApiException.class,()->auth.staffLogin(username,PASSWORD,"198.51.100.22")).status);
    }
    @Test @org.springframework.transaction.annotation.Transactional
    void managerProvisioningIsIdempotentAndAcceptsConfiguredPasswordPolicy(){
        String hash=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12).encode(PASSWORD);
        staff.provisionManager(hash);
        var manager=authDb.staffByUsername("junmao_sm");
        assertEquals("君茂超管",manager.name);assertEquals(Actor.OFFICIAL,manager.clubId);
        assertEquals("admin",manager.role);assertFalse(manager.disabled);
        assertNull(authDb.staffByUsername("norman_app_manager"));
        staff.provisionManager(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12).encode("OtherPassword_42"));
        assertEquals(hash,authDb.staffByUsername("junmao_sm").passwordHash);
        assertThrows(ApiException.class,()->staff.provisionManager("plaintext-is-not-a-hash"));
        assertDoesNotThrow(()->StaffService.validatePassword("Example_42"));assertThrows(ApiException.class,()->StaffService.validatePassword("short1"));
    }
    @Test @org.springframework.transaction.annotation.Transactional
    void legacyManagerIsNotDuplicatedOrResetByProvisioning(){
        String hash=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12).encode(PASSWORD);
        var original=new AuthMapper.Staff();
        original.id=Crypto.id("s_");original.username="norman_app_manager";original.name="平台管理员";
        original.role="admin";original.passwordHash=hash;original.createdAt=clock.millis();
        authDb.insertStaff(original);
        staff.provisionManager(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12).encode("OtherPassword_42"));
        assertNull(authDb.staffByUsername("junmao_sm"));
        var retained=authDb.staffByUsername("norman_app_manager");
        assertEquals(original.id,retained.id);assertEquals(hash,retained.passwordHash);
    }
    @Test void clubOwnersCannotClaimManagerLogins(){
        for(String account:List.of("Junmao_SM","Norman_App_Manager")){
            var error=assertThrows(ApiException.class,()->registerClub(map("username",account,"ownerName","主理人","password",PASSWORD,"name","保留名测试"+unique())));
            assertEquals(400,error.status);assertEquals("请更换登录名",error.getMessage());
        }
    }
    @Test void legacyViewerCanBrowseClubPagesButCannotAccessOfficialMembersOrMutate() throws Exception {
        String viewerName = staffAccount("viewer");
        var login = request("POST", "/v1/auth/staff/login", map("username", viewerName, "password", PASSWORD), Map.of());
        assertEquals(200, login.statusCode(), login::body);
        var headers = cookieHeaders(login, true);
        assertEquals(200, request("GET", "/v1/admin/dashboard", null, headers).statusCode());
        assertEquals(200, request("GET", "/v1/orders?scope=all", null, headers).statusCode());
        assertEquals(200, request("GET", "/v1/admin/products", null, headers).statusCode());
        assertEquals(403, request("GET", "/v1/admin/users", null, headers).statusCode());
        assertEquals(200, request("GET", "/v1/applications", null, headers).statusCode());
        assertEquals(200, request("GET", "/v1/admin/wallet/overview", null, headers).statusCode());
        assertEquals(403, request("GET", "/v1/admin/wallet/virtual-settlement", null, headers).statusCode());
        assertEquals(200, request("GET", "/v1/admin/withdrawals", null, headers).statusCode());

        User target = qualified("escort");
        Order order = create(user(), "escort", 10000);
        assertEquals(403, request("GET", "/v1/admin/users/" + target.actor.id() + "/details", null, headers).statusCode());
        assertEquals(403, request("POST", "/v1/orders/" + order.id + "/assign", map("playerId", target.actor.playerId()), headers).statusCode());
        assertEquals(403, request("POST", "/v1/orders/" + order.id + "/refund", map("amount", 10000), headers).statusCode());
        assertEquals(403, request("POST", "/v1/admin/products", map("gameId", "delta", "serviceType", "hourly", "title", "测试商品", "description", "d", "price", 1000, "requestId", unique()), headers).statusCode());
        assertEquals(403, request("PATCH", "/v1/admin/players/" + target.actor.playerId(), map("available", false), headers).statusCode());
        assertEquals(403, request("DELETE", "/v1/admin/users/" + target.actor.id(), map("confirm", true), headers).statusCode());
        assertEquals(403, request("POST", "/v1/admin/withdrawals/WD_TEST/bank", Map.of(), headers).statusCode());
        assertEquals(403, request("POST", "/v1/admin/withdrawals/WD_TEST/paid", Map.of(), headers).statusCode());
        assertEquals(403, request("POST", "/v1/admin/staff", map("username", "v_" + unique().substring(0, 8), "name", "测试", "role", "viewer", "password", PASSWORD), headers).statusCode());
    }

    @Test void userCannotCallAdminApisOrSwitchAudience()throws Exception{User u=user();assertEquals(403,request("GET","/v1/admin/users",null,bearer(u)).statusCode());Map<String,String> h=new HashMap<>(bearer(u));h.put("X-Session-Audience","staff");assertEquals(401,request("GET","/v1/admin/users",null,h).statusCode());}
    @Test void disablingAccountRevokesExistingSessions()throws Exception{User u=user();admin.disableUser(operator,u.actor.id(),true);assertNull(auth.authenticate(u.token,"user",true));assertEquals(401,request("GET","/v1/orders",null,bearer(u)).statusCode());}
    @Test void qualificationTypesRemainIndependentAndRegisteredUsersAreListed(){
        User u=qualified("hourly");assertEquals(1,profiles.qualifications(u.actor.playerId()).size());assertTrue(servicesQualified(u,"hourly"));assertFalse(servicesQualified(u,"escort"));assertTrue(admin.users(operator).stream().anyMatch(v->v.id.equals(u.actor.id())));
    }
    boolean servicesQualified(User u,String type){return catalog.qualified(profiles.profile(u.actor.playerId()),type,"delta");}
    String applyGame(User u,String type,String game){return (String)catalog.apply(u.actor,map("clubId","000001","clubName","君茂电竞","memberNickname","成员"+u.phone,"memberPhone",u.phone,"serviceType",type,"gameIds",List.of(game),"introduction","单个游戏单种服务独立申请，参与专项考核。")).get("id");}
    void approveGame(String id){catalog.review(operator,id,map("status","assessment","note","该项资料审核通过"));catalog.review(operator,id,map("status","approved","score",90,"note","该游戏该服务专项考核通过"));}
    @Test void assessmentSchedulingAndApprovalAllowMissingOrBlankNote(){
        User member=user();
        String hourly=applyGame(member,"hourly","delta"),escort=applyGame(member,"escort","delta"),rejectedApp=applyGame(user(),"escort","delta");
        assertEquals(409,assertThrows(ApiException.class,()->catalog.review(operator,hourly,map("status","approved","score",90))).status);
        var rejected=catalog.review(operator,rejectedApp,map("status","rejected"));
        assertEquals("rejected",rejected.get("status"));assertEquals("",rejected.get("reviewNote"));
        var scheduled=catalog.review(operator,hourly,map("status","assessment"));
        assertEquals("assessment",scheduled.get("status"));assertEquals("",scheduled.get("reviewNote"));
        assertEquals(409,assertThrows(ApiException.class,()->catalog.review(operator,hourly,map("status","assessment"))).status);
        var scheduledEscort=catalog.review(operator,escort,map("status","assessment","note","  "));
        assertEquals("",scheduledEscort.get("reviewNote"));
        assertEquals(400,assertThrows(ApiException.class,()->catalog.review(operator,hourly,map("status","approved","score",59))).status);
        var approved=catalog.review(operator,hourly,map("status","approved","score",60));
        assertEquals("approved",approved.get("status"));assertEquals(60,approved.get("score"));assertEquals("",approved.get("reviewNote"));
        assertTrue(servicesQualified(member,"hourly"));assertFalse(servicesQualified(member,"escort"));
        var approvedEscort=catalog.review(operator,escort,map("status","approved","score",100,"note","  "));
        assertEquals("",approvedEscort.get("reviewNote"));assertTrue(servicesQualified(member,"escort"));
    }
    @Test void gameAndServiceAreIndependentAcrossApplicationHallAcceptAndAssignment(){
        User member=user(),buyer=user();String hourlyDelta=applyGame(member,"hourly","delta"),escortDelta=applyGame(member,"escort","delta"),hourlyValorant=applyGame(member,"hourly","valorant");
        assertThrows(ApiException.class,()->applyGame(member,"hourly","delta"));approveGame(hourlyDelta);approveGame(escortDelta);catalog.updateProfile(operator,member.actor.playerId(),map("available",true));
        assertThrows(ApiException.class,()->applyGame(member,"hourly","delta"));
        assertThrows(ApiException.class,()->catalog.apply(member.actor,map("clubId","000001","clubName","君茂电竞","serviceType","escort","gameIds",List.of("valorant","lol"),"introduction","不能将多个游戏合在同一次考核中")));
        for(String game:List.of("delta","valorant","lol"))for(String type:List.of("hourly","escort")){
            boolean allowed=game.equals("delta");assertEquals(allowed,catalog.qualified(profiles.profile(member.actor.playerId()),type,game));
            String region=((List<String>)CatalogService.game(game).get("regions")).getFirst();
            String id=(String)orders.create(webActor(buyer.actor),map("productId","club-"+type+"-"+game,"gameId",game,"serviceType",type,"region",region,"contactPhone","13800000000","quantity",1),unique()).get("id");paid(buyer,orderDb.order(id));
            assertEquals(allowed,orders.list(member.actor,Map.of("scope","hall")).stream().anyMatch(o->id.equals(o.get("id"))));
            if(allowed)assertEquals("accepted",orders.act(member.actor,id,"accept",Map.of()).get("status"));
            else {
                assertThrows(ApiException.class,()->orders.act(member.actor,id,"accept",Map.of()));
                assertThrows(ApiException.class,()->orders.act(operator,id,"assign",map("playerId",member.actor.playerId(),"reason","校验跨游戏派单限制")));
            }
            orders.act(buyer.actor,id,"refund",map("amount",orderDb.order(id).amount,"reason","结束独立资格测试"));
            orders.act(operator,id,"review-refund",map("approve",true,"note","测试结束，模拟退回款项"));payments.processRefund(orderDb.order(id).refundId);
        }
        approveGame(hourlyValorant);assertTrue(catalog.qualified(profiles.profile(member.actor.playerId()),"hourly","valorant"));assertFalse(catalog.qualified(profiles.profile(member.actor.playerId()),"escort","valorant"));assertTrue(catalog.qualified(profiles.profile(member.actor.playerId()),"escort","delta"));
        assertNotNull(applyGame(member,"hourly","lol"));assertNotNull(applyGame(member,"escort","valorant"));
        var view=catalog.profileView(profiles.profile(member.actor.playerId()));assertEquals(List.of("delta"),((Map<?,?>)view.get("qualificationGames")).get("escort"));
    }
    @Autowired PublicOrderPool publicPool;
    @Test void officialCatalogPriceAndPoolRecoverFromDatabaseAndRefundWithoutReason(){
        User buyer=user(),member=qualified("escort");
        var official=catalog.products().stream().filter(p->p.id.equals("club-escort-delta")).findFirst().orElseThrow();
        assertEquals("club",official.sellerType);assertNull(official.playerId);assertEquals("君茂电竞",official.sellerName);
        assertEquals("君茂竞技 · 任务护航",official.title);
        assertEquals("诺曼部落 · 任务护航",profiles.product(official.id).title);
        assertEquals("欢迎加入君茂竞技",profiles.profile(buyer.actor.playerId()).subtitle);
        var input=map("productId",official.id,"gameId","delta","serviceType","escort","region","国服","contactPhone","13800000000","quantity",1,"taskPrice",1,"task","试图修改任务");
        Order o=orderDb.order((String)orders.create(webActor(buyer.actor),input,unique()).get("id"));assertEquals(12800,o.amount);assertEquals("",o.task);assertNull(o.preferredPlayerId);
        assertEquals("君茂竞技 · 任务护航",o.productTitle);
        assertTrue(orderDb.publicPoolByIds(List.of(o.id)).isEmpty());
        assertFalse(publicPool.orders().stream().anyMatch(v->v.id.equals(o.id)));paid(buyer,o);
        assertEquals(List.of(o.id),orderDb.publicPoolByIds(List.of(o.id)).stream().map(v->v.id).toList());
        assertTrue(orders.list(member.actor,Map.of("scope","hall")).stream().anyMatch(v->v.get("id").equals(o.id)));
        var rebuilt=new PublicOrderPool(orderDb);assertTrue(rebuilt.orders().stream().anyMatch(v->v.id.equals(o.id)));
        orders.act(buyer.actor,o.id,"refund",map("amount",o.amount));assertEquals("用户申请售后",orderDb.order(o.id).refundReason);
        assertFalse(publicPool.orders().stream().anyMatch(v->v.id.equals(o.id)));
        orders.act(operator,o.id,"review-refund",map("approve",false,"note","核实后恢复订单"));
        assertTrue(publicPool.orders().stream().anyMatch(v->v.id.equals(o.id)));
        orders.act(member.actor,o.id,"accept",Map.of());assertFalse(publicPool.orders().stream().anyMatch(v->v.id.equals(o.id)));
        assertTrue(orderDb.publicPoolByIds(List.of(o.id)).isEmpty());
        var invitation=orders.create(webActor(buyer.actor),map("productId",official.id,"gameId","delta","serviceType","escort","region","国服","contactPhone","13800000000","quantity",1,"playerId",member.actor.playerId()),unique());
        Order directed=orderDb.order((String)invitation.get("id"));
        assertEquals(member.actor.playerId(),directed.preferredPlayerId);
        paid(buyer,directed);
        assertFalse(publicPool.orders().stream().anyMatch(item->item.id.equals(directed.id)));
        assertTrue(orders.list(member.actor,Map.of()).stream().anyMatch(item->directed.id.equals(item.get("id"))));
    }
    @Test void rebrandAdaptsOldCatalogAndProfileDefaultsWhileKeepingOrderSnapshots() throws Exception {
        assertEquals("君茂竞技",data(request("GET","/v1/club",null,Map.of())).path("name").asText());
        for(String oldName:List.of("诺曼部落","君茂部落","君茂电竞")) {
            assertEquals("君茂竞技",ClubBrand.catalogSeller(oldName));
            assertEquals("君茂竞技 · 时长组队",ClubBrand.catalogTitle(oldName+" · 时长组队"));
            assertEquals("欢迎加入君茂竞技",ClubBrand.profileSubtitle("欢迎加入"+oldName));
        }
        assertEquals("自定义商家",ClubBrand.catalogSeller("自定义商家"));
        assertEquals("节日活动 · 君茂部落",ClubBrand.catalogTitle("节日活动 · 君茂部落"));
        assertEquals("君茂部落纪念成员",ClubBrand.profileSubtitle("君茂部落纪念成员"));
        User buyer=user();Order historic=create(buyer,"escort",12800);
        String titleBeforeRename="君茂电竞 · 历史护航";
        jdbc.update("UPDATE club_order SET product_title=? WHERE id=?",titleBeforeRename,historic.id);
        assertEquals(titleBeforeRename,orders.get(buyer.actor,historic.id).get("productTitle"));
    }
    @Test void accountAvatarsAndEscortDirectoryRespectOwnershipAndQualification() throws Exception {
        User member=qualified("hourly"),buyer=user();
        String accountPath="/v1/account/profile";
        String directory="/v1/catalog/escorts";
        String memberPath=directory+"/"+member.actor.playerId();
        assertEquals(401,request("GET",accountPath,null,Map.of()).statusCode());
        assertEquals(403,request("PATCH",accountPath,map("expectedUserId",buyer.actor.id(),"escort",map("bio","不应公开")),bearer(buyer)).statusCode());
        assertEquals(409,request("PATCH",accountPath,map("expectedUserId",member.actor.id(),"nickname","越权修改"),bearer(buyer)).statusCode());
        assertEquals(400,request("PATCH",accountPath,map("expectedUserId",member.actor.id(),"avatar","data:image/jpeg;base64,AAAA"),bearer(member)).statusCode());
        var image=new java.awt.image.BufferedImage(24,24,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var output=new java.io.ByteArrayOutputStream();
        assertTrue(javax.imageio.ImageIO.write(image,"JPEG",output));
        String jpeg="data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(output.toByteArray());
        var update=map("expectedUserId",member.actor.id(),"nickname","验收护航",
                "avatar",jpeg,"defaultWechat","Escort_Default_WX","escort",map("avatar",jpeg,"bio","介绍和头像公开展示"));
        var updated=request("PATCH",accountPath,update,bearer(member));
        assertEquals(200,updated.statusCode(),updated.body());
        assertEquals("验收护航",data(updated).path("nickname").asText());
        assertEquals("Escort_Default_WX",data(updated).path("defaultWechat").asText());
        assertTrue(data(updated).path("avatar").asText().startsWith("data:image/jpeg;base64,"));
        assertEquals("验收护航",data(request("GET","/v1/auth/session",null,bearer(member))).path("name").asText());
        var publicProfile=data(request("GET",memberPath,null,Map.of()));
        assertEquals("成员"+member.phone,publicProfile.path("name").asText());
        assertEquals("介绍和头像公开展示",publicProfile.path("bio").asText());
        assertFalse(publicProfile.has("userId"));
        assertFalse(publicProfile.has("avatar"));
        assertFalse(publicProfile.has("defaultWechat"));
        var matched=data(request("GET",directory+"?gameId=delta&serviceType=hourly&query="+
                java.net.URLEncoder.encode("成员"+member.phone,java.nio.charset.StandardCharsets.UTF_8),null,Map.of()));
        assertEquals(member.actor.playerId(),matched.get(0).path("id").asText());
        assertEquals(0,data(request("GET",directory+"?query=%25",null,Map.of())).size());
        var avatar=request("GET",memberPath+"/avatar",null,Map.of());
        assertEquals(200,avatar.statusCode(),()->avatar.statusCode()!=200?avatar.body():"");
        assertEquals("image/jpeg",avatar.headers().firstValue("Content-Type").orElseThrow());
        var wrongGame=data(request("GET",directory+"?gameId=lol&serviceType=hourly",null,Map.of()));
        for (var entry : wrongGame) assertNotEquals(member.actor.playerId(),entry.path("id").asText());
        catalog.updateProfile(operator,member.actor.playerId(),map("approved",false));
        assertEquals(404,request("GET",memberPath+"/avatar",null,Map.of()).statusCode());
        assertTrue(data(request("GET",accountPath,null,bearer(member))).path("escort").isNull());
    }
    @Test void oldClientsCannotPublishManageListOrBuyMemberProducts()throws Exception{
        User member=qualified("escort"),buyer=user();
        var publish=map("gameId","delta","serviceType","escort","title","私人商品","description","旧客户端尝试发布商品","price",101,"task","100w纯带出");
        assertEquals(405,request("POST","/v1/products",publish,bearer(member)).statusCode());
        assertEquals(404,request("PATCH","/v1/products/retired-product",map("active",true),bearer(member)).statusCode());
        assertEquals(400,request("GET","/v1/products?scope=mine",null,bearer(member)).statusCode());
        assertEquals(200,request("GET","/v1/products?scope=public",null,bearer(member)).statusCode());
        assertEquals(200,request("GET","/v1/products",null,Map.of()).statusCode());
        var body=map("productId","retired-product","gameId","delta","serviceType","escort","region","国服","contactPhone","13800000000","quantity",1);
        assertEquals(409,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),body,unique())).status);
        body.remove("productId");body.put("playerId",member.actor.playerId());
        assertEquals(400,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),body,unique())).status);
        body.put("productId","club-escort-delta");
        body.put("playerId",buyer.actor.playerId());
        assertEquals(409,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),body,unique())).status);
    }
    void retainLegacyInvitation(Order order,User member){
        jdbc.update("UPDATE club_order SET product_id=?, product_title=?, preferred_player_id=?, preferred_player_name=? WHERE id=?",
            "retired-"+unique(),"历史定向服务快照",member.actor.playerId(),member.actor.name(),order.id);
        publicPool.invalidate();
    }
    @Test void legacyInvitationBlocksNewPaymentsButReconcilesAnExistingAttemptAndAllowsRefund(){
        User buyer=user(),member=qualified("hourly");
        Order order=create(buyer,"hourly",6800);
        String requestKey=unique();
        String paymentId=(String)payments.create(buyer.actor,order.id,map("channel","test"),requestKey).get("id");
        payments.prepare(paymentId);
        retainLegacyInvitation(order,member);

        assertEquals(409,assertThrows(ApiException.class,()->payments.create(buyer.actor,order.id,map("channel","test"),unique())).status);
        assertEquals(paymentId,payments.create(buyer.actor,order.id,map("channel","test"),requestKey).get("id"));
        payments.acceptVerified(new PaymentGateway.VerifiedPayment("test",paymentId,"txn-"+paymentId,"test-merchant",order.amount,"CNY","event-"+paymentId));
        Order paidOrder=orderDb.order(order.id);
        assertEquals("waiting",paidOrder.status);
        assertEquals("历史定向服务快照",paidOrder.productTitle);
        assertEquals(member.actor.playerId(),paidOrder.preferredPlayerId);
        assertEquals(order.amount,paidOrder.amount);
        assertFalse(publicPool.orders().stream().anyMatch(item->item.id.equals(order.id)));
        orders.act(buyer.actor,order.id,"refund",map("amount",100,"reason","退"));
        assertEquals("pending",orderDb.order(order.id).refundStatus);
    }
    @Test void memberCannotChangeOwnPlatformControlledStatus(){
        User member=qualified("escort");
        for(boolean value:List.of(false,true)){
            assertEquals(403,assertThrows(ApiException.class,()->catalog.availability(member.actor,map("available",value))).status);
            assertTrue(profiles.profile(member.actor.playerId()).available);
            assertThrows(ApiException.class,()->catalog.updateProfile(member.actor,member.actor.playerId(),map("available",value)));
        }
        catalog.updateProfile(operator,member.actor.playerId(),map("available",false));
        assertEquals(403,assertThrows(ApiException.class,()->catalog.availability(member.actor,map("available",true))).status);
        assertFalse(profiles.profile(member.actor.playerId()).available);
        User buyer=user(),allowed=qualified("escort");
        Order order=create(buyer,"escort",100);paid(buyer,order);
        assertEquals(409,assertThrows(ApiException.class,()->orders.grab(member.actor,map("serviceType","escort","gameId","delta"))).status);
        assertEquals(403,assertThrows(ApiException.class,()->orders.act(member.actor,order.id,"accept",Map.of())).status);
        assertEquals(403,assertThrows(ApiException.class,()->orders.act(operator,order.id,"assign",map("playerId",member.actor.playerId()))).status);
        orders.act(allowed.actor,order.id,"accept",Map.of());
        assertEquals(403,assertThrows(ApiException.class,()->orders.act(allowed.actor,order.id,"add-assistant",map("playerId",member.actor.playerId()))).status);
        catalog.updateProfile(operator,member.actor.playerId(),map("available",true));assertTrue(profiles.profile(member.actor.playerId()).available);
        assertDoesNotThrow(()->orders.act(allowed.actor,order.id,"add-assistant",map("playerId",member.actor.playerId())));
    }
    @Test void acceptingPublicOrPrivateOrderUpdatesReadOnlyStatusUntilServiceCompletes(){
        for(boolean invited:List.of(false,true)){
            User member=qualified("escort"),buyer=user();Order order=create(buyer,"escort",12800);
            paid(buyer,order);
            if(invited)retainLegacyInvitation(order,member);
            orders.act(member.actor,order.id,"accept",Map.of());
            assertEquals(true,catalog.profileView(profiles.profile(member.actor.playerId())).get("busy"));
            assertEquals(403,assertThrows(ApiException.class,()->catalog.availability(member.actor,map("available",true))).status);
            orders.act(member.actor,order.id,"start",Map.of());orders.act(member.actor,order.id,"finish",map("taskCompleted",true,"note","本次任务已经达成"));orders.act(buyer.actor,order.id,"confirm",Map.of());
            var idle=catalog.profileView(profiles.profile(member.actor.playerId()));assertEquals(false,idle.get("busy"));assertEquals(true,idle.get("available"));
        }
    }
    @Test void presenceStreamRequiresAuthenticationAndDeliversCommittedChanges()throws Exception{
        assertEquals(401,request("GET","/v1/players/events",null,Map.of()).statusCode());
        User watcher=user(),member=qualified("escort");
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/v1/players/events")).GET();bearer(watcher).forEach(builder::header);
        var response=HttpClient.newHttpClient().send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());assertEquals(200,response.statusCode());assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream"));
        try(var input=new java.io.BufferedReader(new java.io.InputStreamReader(response.body()));var executor=Executors.newSingleThreadExecutor()){
            assertEquals("event:presence",input.readLine());while(!input.readLine().isEmpty()){}
            catalog.updateProfile(operator,member.actor.playerId(),map("available",false));
            var received=executor.submit(()->{String line;while((line=input.readLine())!=null)if(line.equals("event:presence"))return true;return false;});assertTrue(received.get(5,TimeUnit.SECONDS));
        }
    }
    @Test void orderCreationIsIdempotentAndRejectsRequestKeyReuse(){
        qualified("hourly");User u=user();Map<String,Object> body=map("gameId","delta","serviceType","hourly","region","国服","contactPhone","13800000000","quantity",1);String key=unique();var one=orders.create(webActor(u.actor),body,key);var two=orders.create(webActor(u.actor),body,key);assertEquals(one.get("id"),two.get("id"));Map<String,Object> altered=new HashMap<>(body);altered.put("quantity",2);assertThrows(ApiException.class,()->orders.create(webActor(u.actor),altered,key));
    }
    @Test void multipleCopiesCreateOneOrderWithTotalIncomeAndNoTimer(){
        for(String type:List.of("hourly","escort")){
            User buyer=user(),member=qualified(type);int hours=type.equals("hourly")?6:1;int copies=type.equals("hourly")?1:3;
            Map<String,Object> body=map("productId","club-"+type+"-delta","gameId","delta","serviceType",type,"region","国服","contactPhone","13800000000","quantity",hours,"copies",copies,"taskPrice",1);
            String key=unique();var created=orders.create(webActor(buyer.actor),body,key);String id=(String)created.get("id");assertEquals(id,orders.create(webActor(buyer.actor),body,key).get("id"));
            Map<String,Object> changed=new HashMap<>(body);changed.put("copies",4);assertEquals(409,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),changed,key)).status);
            Order order=orderDb.order(id);assertEquals(copies,order.copies);assertEquals(order.unitPrice*hours*copies,order.amount);assertEquals((int)((long)order.amount*85/100),order.earnings);
            paid(buyer,order);assertEquals(1,orders.list(member.actor,Map.of("scope","hall")).stream().filter(o->o.get("id").equals(id)).count());
            orders.act(member.actor,id,"accept",Map.of());orders.act(member.actor,id,"start",Map.of());
            orders.act(member.actor,id,"finish",Map.of());orders.act(buyer.actor,id,"confirm",Map.of());assertEquals(order.earnings,ledgerDb.income(id,member.actor.playerId()).amount);
        }
    }
    @Test void copyCountIsStrictlyValidatedAndOmittedCountRemainsOne(){
        User buyer=user();Map<String,Object> body=map("productId","club-escort-delta","gameId","delta","serviceType","escort","region","国服","contactPhone","13800000000","quantity",1);
        String old=(String)orders.create(webActor(buyer.actor),body,unique()).get("id");assertEquals(1,orderDb.order(old).copies);
        for(Object invalid:new Object[]{0,-1,100,1.5,"3","1 OR 1=1",true,null}){Map<String,Object> input=new HashMap<>(body);input.put("copies",invalid);assertEquals(400,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),input,unique())).status);}
        body.put("copies",99);String max=(String)orders.create(webActor(buyer.actor),body,unique()).get("id");assertEquals(12800*99,orderDb.order(max).amount);
    }
    @Test void orderContactsAreRequiredEncryptedAndVisibleOnlyToAuthorizedParticipants(){
        User buyer=user(),member=qualified("escort");
        Map<String,Object> body=map("productId","club-escort-delta","gameId","delta","serviceType","escort","region","国服","quantity",1,"contactPhone","13800000000","contactWechat","test_wechat");
        for(Object value:new Object[]{"",123,"abc","123","1".repeat(25)}){
            var invalid=new HashMap<>(body);invalid.put("contactPhone",value);assertEquals(400,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),invalid,unique())).status);
        }
        var absent=new HashMap<>(body);absent.remove("contactPhone");assertEquals(400,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),absent,unique())).status);
        var created=orders.create(webActor(buyer.actor),body,unique());String id=(String)created.get("id");Order stored=orderDb.order(id);
        assertEquals("13800000000",created.get("contactPhone"));assertEquals("test_wechat",created.get("contactWechat"));
        assertTrue(stored.contactPhoneEnc.startsWith("v1:"));assertFalse(stored.contactPhoneEnc.contains("13800000000"));assertFalse(created.containsKey("contactPhoneEnc"));
        paid(buyer,stored);
        var publicView=orders.list(member.actor,Map.of("scope","hall")).stream().filter(o->id.equals(o.get("id"))).findFirst().orElseThrow();
        assertFalse(publicView.containsKey("contactPhone"));assertFalse(publicView.containsKey("contactWechat"));assertFalse(publicView.containsKey("contactPhoneEnc"));
        assertEquals("13800000000",orders.act(member.actor,id,"accept",Map.of()).get("contactPhone"));
        assertEquals("test_wechat",orders.get(operator,id).get("contactWechat"));
        var hourly=new HashMap<>(body);hourly.put("productId","club-hourly-delta");hourly.put("serviceType","hourly");hourly.put("copies",2);
        assertEquals(400,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),hourly,unique())).status);
    }
    @Test void concurrentAcceptAllowsOnlyOneWinner()throws Exception{
        User buyer=user();Order order=create(buyer,"escort",103);paid(buyer,order);List<User> members=List.of(qualified("escort"),qualified("escort"),qualified("escort"));CountDownLatch start=new CountDownLatch(1);AtomicInteger winners=new AtomicInteger();
        try(ExecutorService pool=Executors.newFixedThreadPool(3)){List<Future<?>> futures=new ArrayList<>();for(User u:members)futures.add(pool.submit(()->{try{start.await();orders.act(u.actor,order.id,"accept",Map.of());winners.incrementAndGet();}catch(Exception expected){}}));start.countDown();for(Future<?> f:futures)f.get(15,TimeUnit.SECONDS);}
        assertEquals(1,winners.get());assertEquals(1,orderDb.members(order.id).size());
    }
    @Test void cachedPublicPoolConcurrentGrabSkipsOrdersAlreadyClaimed()throws Exception{
        User buyer=user();List<User> members=List.of(qualified("escort"),qualified("escort"),qualified("escort"));
        for(User u:members){Qualification q=new Qualification();q.playerId=u.actor.playerId();q.serviceType="escort";q.gameId="lol";q.grantedAt=clock.millis();profiles.grant(q);}
        Set<String> expected=new HashSet<>();for(int n=0;n<2;n++){String id=(String)orders.create(webActor(buyer.actor),map("productId","club-escort-lol","gameId","lol","serviceType","escort","region","艾欧尼亚","contactPhone","13800000000","quantity",1),unique()).get("id");expected.add(id);paid(buyer,orderDb.order(id));}
        publicPool.orders();Set<String> taken=java.util.concurrent.ConcurrentHashMap.newKeySet();CountDownLatch start=new CountDownLatch(1);
        try(ExecutorService workers=Executors.newFixedThreadPool(3)){List<Future<?>> futures=new ArrayList<>();for(User u:members)futures.add(workers.submit(()->{try{start.await();taken.add((String)orders.grab(u.actor,map("serviceType","escort","gameId","lol")).get("id"));}catch(ApiException unavailable){assertEquals(404,unavailable.status);}catch(InterruptedException e){throw new RuntimeException(e);}}));start.countDown();for(Future<?> f:futures)f.get(15,TimeUnit.SECONDS);}
        assertEquals(expected,taken);for(String id:expected)assertEquals(1,orderDb.members(id).size());
    }
    @Test void sameMemberCanAcceptDifferentOrdersConcurrentlyAndReleaseOnlyOne() throws Exception {
        User buyer=user(),member=qualified("escort");
        Order a=create(buyer,"escort",105),b=create(buyer,"escort",107);
        paid(buyer,a);paid(buyer,b);
        retainLegacyInvitation(b,member);
        CountDownLatch start=new CountDownLatch(1);
        try(ExecutorService pool=Executors.newFixedThreadPool(2)){
            List<Future<?>> work=new ArrayList<>();
            for(Order o:List.of(a,b))work.add(pool.submit(()->{
                start.await();
                return orders.act(member.actor,o.id,"accept",Map.of());
            }));
            start.countDown();
            for(Future<?> f:work)f.get(15,TimeUnit.SECONDS);
        }
        String player=member.actor.playerId();
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM busy_slot WHERE player_id=?",Integer.class,player));
        assertEquals(true,catalog.profileView(profiles.profile(player)).get("busy"));
        assertThrows(ApiException.class,()->orders.act(member.actor,a.id,"accept",Map.of()));
        orders.act(member.actor,a.id,"release",map("version",(int)orderDb.order(a.id).version));
        assertEquals(b.id,orderDb.busy(player));
        assertEquals("waiting",orderDb.order(a.id).status);
        orders.act(member.actor,b.id,"start",Map.of());
        orders.act(member.actor,a.id,"accept",Map.of());
        orders.act(member.actor,b.id,"finish",map("taskCompleted",true));
        orders.act(buyer.actor,b.id,"confirm",Map.of());
        assertEquals(a.id,orderDb.busy(player));
        assertEquals("accepted",orderDb.order(a.id).status);

        Order c=create(buyer,"escort",109);
        paid(buyer,c);
        publicPool.orders();
        var next=orders.grab(member.actor,map("serviceType","escort","gameId",c.gameId));
        assertNotEquals(a.id,next.get("id"));
        assertEquals(player,orderDb.order((String)next.get("id")).playerId);
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM busy_slot WHERE player_id=?",Integer.class,player));
    }
    @Test void assignmentAndAssistanceAreIndependentAcrossOrders(){
        User buyer=user(),member=qualified("escort"),lead=qualified("escort");
        Order a=create(buyer,"escort",107),b=create(buyer,"escort",111);
        paid(buyer,a);paid(buyer,b);
        String player=member.actor.playerId();
        orders.act(lead.actor,b.id,"accept",Map.of());
        orders.act(lead.actor,b.id,"add-assistant",map("playerId",player));
        orders.act(operator,a.id,"assign",map("playerId",player));
        assertEquals(player,orderDb.order(a.id).playerId);
        assertThrows(ApiException.class,()->orders.act(lead.actor,b.id,"add-assistant",map("playerId",player)));
        orders.act(lead.actor,b.id,"remove-assistant",map("playerId",player));
        assertEquals(a.id,orderDb.busy(player));
        orders.act(lead.actor,b.id,"add-assistant",map("playerId",player));
        orders.act(operator,a.id,"assign",Map.of());
        assertEquals(b.id,orderDb.busy(player));
        assertEquals(2,orderDb.members(b.id).size());
    }
    @Test void collaborationSplitsPenniesOnceAndDoesNotClaimTransfersWerePaid(){
        User buyer=user(),lead=qualified("escort"),assistant=qualified("escort");Order o=create(buyer,"escort",104);paid(buyer,o);orders.act(lead.actor,o.id,"accept",Map.of());orders.act(lead.actor,o.id,"add-assistant",map("playerId",assistant.actor.playerId()));orders.act(lead.actor,o.id,"start",Map.of());assertThrows(ApiException.class,()->orders.act(lead.actor,o.id,"remove-assistant",map("playerId",assistant.actor.playerId())));orders.act(lead.actor,o.id,"finish",map("taskCompleted",true));orders.act(buyer.actor,o.id,"confirm",Map.of());orders.act(buyer.actor,o.id,"confirm",Map.of());
        Income a=ledgerDb.income(o.id,lead.actor.playerId()),b=ledgerDb.income(o.id,assistant.actor.playerId());assertEquals(88,a.amount+b.amount);assertTrue(Math.abs(a.amount-b.amount)<=1);assertEquals("credited",a.status);assertNull(a.paidAt);assertNull(orderDb.busy(lead.actor.playerId()));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM income_entry WHERE order_id=?",Integer.class,o.id));assertEquals(0L,ledger.wallet(lead.actor).get("settled"));
    }
    @Test void partialRefundRemainsFrozenUntilVerifiedChannelResult(){
        User buyer=user(),lead=qualified("escort");Order o=create(buyer,"escort",101);paid(buyer,o);orders.act(lead.actor,o.id,"accept",Map.of());orders.act(lead.actor,o.id,"start",Map.of());orders.act(lead.actor,o.id,"finish",map("taskCompleted",true,"note","等待用户验收"));orders.act(buyer.actor,o.id,"refund",map("amount",50,"reason","申请退还未达成的部分"));assertThrows(ApiException.class,()->orders.act(buyer.actor,o.id,"confirm",Map.of()));
        orders.act(operator,o.id,"review-refund",map("approve",true,"note","核实后批准部分退款"));assertEquals("processing",orderDb.order(o.id).refundStatus);assertNull(ledgerDb.income(o.id,lead.actor.playerId()));payments.processRefund(orderDb.order(o.id).refundId);orders.act(buyer.actor,o.id,"confirm",Map.of());assertEquals(43,ledgerDb.income(o.id,lead.actor.playerId()).amount);assertThrows(ApiException.class,()->orders.act(buyer.actor,o.id,"refund",map("amount",1,"reason","再次申请退款测试")));
    }
    @Test void automaticConfirmationAtDeadlineCompetesWithManualAndCreditsEachAllocationOnce()throws Exception{
        User buyer=user(),lead=qualified("escort"),assistant=qualified("escort");
        catalog.updateProfile(operator,assistant.actor.playerId(),map("commissionBps",10_000));
        Order order=create(buyer,"escort",100);
        paid(buyer,order);
        orders.act(lead.actor,order.id,"accept",Map.of());
        orders.act(lead.actor,order.id,"add-assistant",map("playerId",assistant.actor.playerId()));
        orders.act(lead.actor,order.id,"start",Map.of());
        long due=clock.millis()+OrderService.AUTO_CONFIRM_DELAY_MS;
        assertEquals(due,orders.act(lead.actor,order.id,"finish",map("taskCompleted",true)).get("autoConfirmAt"));
        assertEquals(due,jdbc.queryForObject("SELECT run_at FROM background_task WHERE type='AUTO_CONFIRM_ORDER' AND aggregate_id=?",Long.class,order.id));
        clock.advance(OrderService.AUTO_CONFIRM_DELAY_MS-1);
        assertFalse(orders.autoConfirm(order.id));
        assertEquals("confirming",orderDb.order(order.id).status);
        assertNull(ledgerDb.income(order.id,lead.actor.playerId()));
        clock.advance(1);
        var start=new CountDownLatch(1);
        try(var workers=Executors.newFixedThreadPool(2)){
            var automatic=workers.submit(()->{start.await();return orders.autoConfirm(order.id);});
            var manual=workers.submit(()->{start.await();return orders.act(buyer.actor,order.id,"confirm",Map.of());});
            start.countDown();
            assertTrue(automatic.get(10,TimeUnit.SECONDS));
            assertEquals("completed",manual.get(10,TimeUnit.SECONDS).get("status"));
        }
        var completed=orderDb.order(order.id);
        assertEquals(due,completed.finishedAt);
        assertEquals(42,ledgerDb.income(order.id,lead.actor.playerId()).amount);
        var zero=ledgerDb.income(order.id,assistant.actor.playerId());
        assertEquals(0,zero.amount);
        assertEquals("paid",zero.status);
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM income_entry WHERE order_id=?",Integer.class,order.id));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM wallet_income WHERE order_id=?",Integer.class,order.id));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM order_member WHERE order_id=? AND settlement_id IS NOT NULL",Integer.class,order.id));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM busy_slot WHERE order_id=?",Integer.class,order.id));
        assertFalse(orders.get(buyer.actor,order.id).containsKey("autoConfirmAt"));
    }
    @Test void automaticConfirmationRecoversLegacySubmissionAndResumesAfterVerifiedPartialRefund(){
        User buyer=user(),lead=qualified("hourly");Order order=create(buyer,"hourly",0);
        paid(buyer,order);
        orders.act(lead.actor,order.id,"accept",Map.of());
        orders.act(lead.actor,order.id,"start",Map.of());
        clock.advance(3_600_000L);
        var submitted=orders.act(lead.actor,order.id,"finish",Map.of());
        jdbc.update("DELETE FROM background_task WHERE type='AUTO_CONFIRM_ORDER' AND aggregate_id=?",order.id);
        clock.advance(OrderService.AUTO_CONFIRM_DELAY_MS);
        assertTrue(orderDb.dueAutoConfirmations(clock.millis()-OrderService.AUTO_CONFIRM_DELAY_MS).contains(order.id));
        tasks.ensureDueAutoConfirmation(order.id,clock.millis());
        orders.act(buyer.actor,order.id,"refund",map("amount",1000,"reason","等待平台部分退款"));
        var job=new Rows.Task();
        job.id=jdbc.queryForObject("SELECT id FROM background_task WHERE type='AUTO_CONFIRM_ORDER' AND aggregate_id=?",String.class,order.id);
        job.type="AUTO_CONFIRM_ORDER";job.aggregateId=order.id;
        runner.execute(job);
        assertEquals("done",jdbc.queryForObject("SELECT state FROM background_task WHERE id=?",String.class,job.id));
        assertFalse(orderDb.dueAutoConfirmations(clock.millis()-OrderService.AUTO_CONFIRM_DELAY_MS).contains(order.id));
        orders.act(operator,order.id,"review-refund",map("approve",true,"note","同意部分退款"));
        assertFalse(orderDb.dueAutoConfirmations(clock.millis()-OrderService.AUTO_CONFIRM_DELAY_MS).contains(order.id));
        assertEquals(submitted.get("autoConfirmAt"),orders.get(buyer.actor,order.id).get("autoConfirmAt"));
        assertNull(ledgerDb.income(order.id,lead.actor.playerId()));
        assertTrue(payments.processRefund(orderDb.order(order.id).refundId));
        assertTrue(orderDb.dueAutoConfirmations(clock.millis()-OrderService.AUTO_CONFIRM_DELAY_MS).contains(order.id));
        tasks.ensureDueAutoConfirmation(order.id,clock.millis());
        assertEquals("pending",jdbc.queryForObject("SELECT state FROM background_task WHERE id=?",String.class,job.id));
        runner.execute(job);
        assertEquals("completed",orderDb.order(order.id).status);
        assertEquals(4930,ledgerDb.income(order.id,lead.actor.playerId()).amount);
        assertTrue(orderDb.events(order.id).stream().anyMatch(e->"超时自动确认完成".equals(e.label)));
    }
    @Test void automaticConfirmationDoesNotGuessMissingSubmissionTimeAndRecoversRejectedRefund(){
        User buyer=user(),lead=qualified("escort");Order order=create(buyer,"escort",100);
        paid(buyer,order);
        orders.act(lead.actor,order.id,"accept",Map.of());
        orders.act(lead.actor,order.id,"start",Map.of());
        orders.act(lead.actor,order.id,"finish",map("taskCompleted",true));
        Long submittedAt=orderDb.completionSubmittedAt(order.id);
        jdbc.update("DELETE FROM order_event WHERE order_id=? AND label=?",order.id,OrderMapper.COMPLETION_SUBMITTED_EVENT);
        clock.advance(OrderService.AUTO_CONFIRM_DELAY_MS);
        assertTrue(orders.autoConfirm(order.id));
        assertEquals("confirming",orderDb.order(order.id).status);
        assertFalse(orders.get(buyer.actor,order.id).containsKey("autoConfirmAt"));
        jdbc.update("INSERT INTO order_event(id,order_id,at,actor,label) VALUES(?,?,?,?,?)",
            unique(),order.id,submittedAt,lead.actor.name(),OrderMapper.COMPLETION_SUBMITTED_EVENT);
        orders.act(buyer.actor,order.id,"refund",map("amount",100,"reason","退款处理时暂停确认"));
        assertTrue(orders.autoConfirm(order.id));
        assertNull(ledgerDb.income(order.id,lead.actor.playerId()));
        orders.act(operator,order.id,"review-refund",map("approve",false,"note","退款未通过"));
        assertTrue(orders.autoConfirm(order.id));
        assertEquals("completed",orderDb.order(order.id).status);
        assertEquals(85,ledgerDb.income(order.id,lead.actor.playerId()).amount);
    }
    @Test void hourlyCompletionRequiresLeadAndBuyerButNoElapsedServiceTime() {
        User member=qualified("hourly"),buyer=user();
        Order o=create(buyer,"hourly",0);
        paid(buyer,o);
        orders.act(member.actor,o.id,"accept",Map.of());
        orders.act(member.actor,o.id,"start",Map.of());
        assertThrows(ApiException.class,()->orders.act(member.actor,o.id,"release",Map.of()));
        assertThrows(ApiException.class,()->orders.act(buyer.actor,o.id,"finish",Map.of()));
        orders.act(member.actor,o.id,"finish",Map.of());
        assertEquals("confirming",orderDb.order(o.id).status);
        assertThrows(ApiException.class,()->orders.act(member.actor,o.id,"confirm",Map.of()));
        orders.act(buyer.actor,o.id,"confirm",Map.of());
        assertEquals("completed",orderDb.order(o.id).status);
    }

    @Test void releasedInvitationClearsTeamAndContactsAndCanBeReassigned() {
        User buyer=user(),lead=qualified("escort"),assistant=qualified("escort");
        String id=(String)orders.create(webActor(buyer.actor),map("productId","club-escort-delta","gameId","delta",
            "serviceType","escort","region","国服","quantity",1,"contactPhone",buyer.phone,
            "gameAccount","ID-A #42","playerId",lead.actor.playerId()),unique()).get("id");
        paid(buyer,orderDb.order(id));
        orders.act(lead.actor,id,"accept",Map.of());
        assertEquals("ID-A #42", orders.get(lead.actor,id).get("gameAccount"));
        orders.act(lead.actor,id,"add-assistant",map("playerId",assistant.actor.playerId()));
        assertThrows(ApiException.class,()->orders.act(assistant.actor,id,"release",Map.of()));
        long version=orderDb.order(id).version;
        var released=orders.act(lead.actor,id,"release",map("version", (int)version));
        assertEquals("waiting",released.get("status"));
        assertFalse(released.containsKey("contactPhone"));
        assertFalse(released.containsKey("gameAccount"));
        assertFalse(released.containsKey("gameAccountEnc"));
        assertNull(orderDb.order(id).preferredPlayerId);
        assertNull(orderDb.busy(lead.actor.playerId()));
        assertNull(orderDb.busy(assistant.actor.playerId()));
        assertTrue(orderDb.members(id).isEmpty());
        assertTrue(orders.list(assistant.actor,Map.of("scope","hall")).stream().anyMatch(row->id.equals(row.get("id"))));
        orders.act(assistant.actor,id,"accept",Map.of());
        assertThrows(ApiException.class,()->orders.act(operator,id,"assign",map("version",(int)version)));
        assertEquals("waiting",orders.act(operator,id,"assign",Map.of()).get("status"));
        assertNull(orderDb.busy(assistant.actor.playerId()));
    }

    @Test void enrollmentAndVoiceAreScopedToTheMember() throws Exception {
        User member=user(),other=user();
        String name="队长"+unique().substring(0,10);
        var base=map("clubId","000001","clubName","君茂电竞","serviceType","hourly","gameIds",List.of("delta"));
        assertThrows(ApiException.class,()->catalog.apply(member.actor,base));
        var complete=new HashMap<>(base);
        complete.put("memberNickname",name);
        complete.put("memberPhone",other.phone);
        var image=new java.awt.image.BufferedImage(64,96,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var out=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"PNG",out);
        String qr="data:image/png;base64,"+Base64.getEncoder().encodeToString(out.toByteArray());
        complete.put("qrCode",qr);
        assertEquals(400,assertThrows(ApiException.class,()->catalog.apply(member.actor,complete)).status);
        complete.remove("qrCode");
        String id=(String)catalog.apply(member.actor,complete).get("id");
        assertEquals("入驻昵称已被占用",assertThrows(ApiException.class,()->catalog.apply(other.actor,complete)).getMessage());
        var upload=map("expectedUserId",member.actor.id(),"qrCode",qr);
        assertEquals(403,request("POST","/v1/account/enrollment/qr",upload,bearer(member)).statusCode());
        assertFalse(admin.userDetails(operator,member.actor.id()).isPlayer());
        approveGame(id);
        var uploaded=data(request("POST","/v1/account/enrollment/qr",upload,bearer(member)));
        assertTrue(uploaded.path("qrConfigured").asBoolean());
        assertFalse(uploaded.has("qrCode"));
        assertTrue(data(request("GET","/v1/wallet",null,bearer(member))).path("wechatQrConfigured").asBoolean());
        base.put("serviceType","escort");
        assertEquals(name,catalog.apply(member.actor,base).get("name"));
        var saved=data(request("GET","/v1/account/enrollment",null,bearer(member)));
        assertEquals(other.phone,saved.path("memberPhone").asText());
        assertTrue(saved.path("qrConfigured").asBoolean());
        assertFalse(saved.has("qrCode"));
        assertEquals(409,request("POST","/v1/account/enrollment/qr",map("expectedUserId",other.actor.id(),"qrCode",""),bearer(member)).statusCode());
        assertEquals(200,request("POST","/v1/account/enrollment/qr",map("expectedUserId",member.actor.id(),"qrCode",""),bearer(member)).statusCode());
        assertFalse(data(request("GET","/v1/account/enrollment",null,bearer(member))).path("qrConfigured").asBoolean());
        assertEquals(200,request("PATCH","/v1/account/profile",map("expectedUserId",member.actor.id(),"nickname","新用户昵称"),bearer(member)).statusCode());
        assertEquals(name,data(request("GET","/v1/account/enrollment",null,bearer(member))).path("memberNickname").asText());
        String url="/v1/catalog/escorts/"+member.actor.playerId()+"/voice";
        var patch=map("expectedUserId",member.actor.id(),"escort",map("voicePcm",Base64.getEncoder().encodeToString(new byte[480000])));
        var update=request("PATCH","/v1/account/profile",patch,bearer(member));
        assertEquals(200,update.statusCode(),update.body());
        assertEquals(15000,data(update).path("escort").path("voiceDurationMs").asInt());
        var directory=data(request("GET","/v1/catalog/escorts/"+member.actor.playerId(),null,Map.of()));
        assertEquals(url,directory.path("voiceUrl").asText());
        assertEquals(15000,directory.path("voiceDurationMs").asInt());
        var memberDetails=admin.userDetails(operator,member.actor.id());
        assertTrue(memberDetails.isPlayer());
        assertEquals(url,memberDetails.voiceUrl());
        assertEquals(15000,memberDetails.voiceDurationMs());
        assertFalse(directory.has("memberPhone")||directory.has("qrCode"));
        var partial=request("GET",url,null,Map.of("Range","bytes=0-3"));
        assertEquals(206,partial.statusCode());
        assertEquals("RIFF",partial.body());
        var playback=request("GET",url,null,Map.of());
        assertEquals(200,playback.statusCode());
        assertTrue(playback.body().startsWith("RIFF"));
        patch.put("escort",map("voicePcm",Base64.getEncoder().encodeToString(new byte[480002])));
        assertEquals(400,request("PATCH","/v1/account/profile",patch,bearer(member)).statusCode());
        patch.put("escort",map("voicePcm",""));
        assertEquals(200,request("PATCH","/v1/account/profile",patch,bearer(member)).statusCode());
        assertEquals(404,request("GET",url,null,Map.of()).statusCode());
    }

    @Test void paymentVerificationRejectsTamperingAndRepeatedCallbacksAreIdempotent(){
        User buyer=user();Order o=create(buyer,"escort",100);String id=(String)payments.create(buyer.actor,o.id,map("channel","test"),unique()).get("id");Payment p=ledgerDb.payment(id);
        assertThrows(ApiException.class,()->payments.acceptVerified(new PaymentGateway.VerifiedPayment("test",id,"transaction_"+id,"wrong-merchant",100,"CNY",unique())));assertThrows(ApiException.class,()->payments.acceptVerified(new PaymentGateway.VerifiedPayment("test",id,"transaction_"+id,"test-merchant",1,"CNY",unique())));assertEquals("unpaid",orderDb.order(o.id).status);
        var event=new PaymentGateway.VerifiedPayment("test",id,"transaction_"+id,"test-merchant",100,"CNY",unique());payments.acceptVerified(event);payments.acceptVerified(event);assertEquals("waiting",orderDb.order(o.id).status);assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM payment_notification WHERE payment_id=?",Integer.class,id));
    }
    @Test void disabledPaymentPortsCannotBeUsedToFakePaidOrders()throws Exception{
        User buyer=user();Order o=create(buyer,"escort",100);assertThrows(ApiException.class,()->orders.act(buyer.actor,o.id,"pay",Map.of()));assertThrows(ApiException.class,()->payments.create(buyer.actor,o.id,map("channel","wechat"),unique()));assertEquals(503,request("POST","/v1/payments/notify/wechat",Map.of(),Map.of()).statusCode());assertEquals("unpaid",orderDb.order(o.id).status);assertTrue(ledgerDb.payments(o.id).isEmpty());
    }
    @Test void confirmedCoinsStayOutOfWithdrawableWalletAndUncertainDebitPreventsExpiry() {
        org.mockito.Mockito.doReturn(true).when(virtualGateway).configured();
        org.mockito.Mockito.doReturn("virtual-offer-fixture").when(virtualGateway).merchantId();
        User buyer=user(),member=qualified("escort");
        Order order=create(buyer,"escort",100), uncertain=create(buyer,"escort",100), rechargeOnly=create(buyer,"escort",100);
        Payment accepted=insertVirtualAttempt(order,"unknown"), unresolved=insertVirtualAttempt(uncertain,"unknown"),
            recharge=insertVirtualAttempt(rechargeOnly,"pending");
        assertThrows(ApiException.class,()->payments.acceptVerified(virtualAuthorization(recharge)));
        payments.acceptVerified(virtualAuthorization(accepted));
        payments.acceptVerified(virtualAuthorization(accepted));
        assertEquals("waiting",orderDb.order(order.id).status);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM payment_notification WHERE payment_id=?",Integer.class,accepted.id));
        assertThrows(ApiException.class,()->orders.act(buyer.actor,order.id,"refund",map("amount",99,"reason","优惠积分不能部分撤销")));
        orders.act(member.actor,order.id,"accept",Map.of());
        orders.act(member.actor,order.id,"start",Map.of());
        orders.act(member.actor,order.id,"finish",map("taskCompleted",true,"note","小程序订单已履约"));
        orders.act(buyer.actor,order.id,"confirm",Map.of());
        assertEquals(85,ledgerDb.income(order.id,member.actor.playerId()).amount);
        var credited=wallets.summary(member.actor);
        assertEquals(85L,credited.get("virtualPending"));
        assertEquals(0L,credited.get("balance"));
        assertEquals(0L,credited.get("pending"));
        assertEquals("virtual_pending",memberSettlement(member.actor).get("fundMode"));
        clock.advance(172_800_000L);
        var wallet=wallets.summary(member.actor);
        assertEquals(85L,wallet.get("virtualPending"));
        assertEquals(0L,wallet.get("available"));
        assertEquals(0L,wallet.get("simulation"));

        assertFalse(orders.closeExpired(uncertain.id));
        assertEquals("unpaid",orderDb.order(uncertain.id).status);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM background_task WHERE type='VIRTUAL_DEBIT_REVIEW' AND state='blocked' AND aggregate_id=?",Integer.class,unresolved.id));
        assertTrue(orders.closeExpired(rechargeOnly.id));
        assertEquals("cancelled",orderDb.order(rechargeOnly.id).status);
    }

    @Test void missingCashRechargeGuardChecksCancelledOrderAndNoReceipt(
            @org.springframework.beans.factory.annotation.Autowired WechatVirtualPaymentMapper mapper) {
        User buyer=user();
        Order old=create(buyer,"escort",500);
        Payment attempt=insertVirtualAttempt(old,"pending");
        var recharge=new WechatVirtualPaymentMapper.Recharge();
        recharge.id="C"+unique().substring(1);
        recharge.paymentId=attempt.id;recharge.amount=500;recharge.targetCoins=5;recharge.createdAt=clock.millis();
        mapper.insertRecharge(recharge);
        assertEquals(0,mapper.cancelledUnpaidRecharge(recharge.id));
        clock.advance(Duration.ofMinutes(11).toMillis());
        assertTrue(orders.closeExpired(old.id));
        assertEquals(1,mapper.cancelledUnpaidRecharge(recharge.id));
        assertEquals("pending",mapper.recharge(recharge.id).status);
        assertEquals(1,mapper.resolveRecharge(recharge.id,"paid","late-receipt"));
        assertEquals(0,mapper.cancelledUnpaidRecharge(recharge.id));
    }

    private Payment insertVirtualAttempt(Order order,String status) {
        var payment=new Payment();
        payment.id=unique();payment.channel="wechat_virtual";payment.orderId=order.id;payment.userId=order.bossId;
        payment.requestKey=unique();payment.amount=order.amount;payment.currency="CNY";payment.status=status;
        payment.createdAt=clock.millis();payment.updatedAt=payment.createdAt;
        ledgerDb.insertPayment(payment);
        return payment;
    }

    private PaymentGateway.VerifiedPayment virtualAuthorization(Payment payment) {
        String reference="xpay:"+payment.id;
        return new PaymentGateway.VerifiedPayment("wechat_virtual",payment.id,reference,"virtual-offer-fixture",payment.amount,"CNY",reference);
    }
    @Test void callbackEventsCannotBeReusedForAnotherPaymentOrAlterAnExistingTransaction(){
        User buyer=user();Order one=create(buyer,"escort",100),two=create(buyer,"escort",100);
        String a=(String)payments.create(buyer.actor,one.id,map("channel","test"),unique()).get("id"),b=(String)payments.create(buyer.actor,two.id,map("channel","test"),unique()).get("id"),event=unique();
        var first=new PaymentGateway.VerifiedPayment("test",a,"txn-"+a,"test-merchant",100,"CNY",event);payments.acceptVerified(first);
        assertEquals(409,assertThrows(ApiException.class,()->payments.acceptVerified(new PaymentGateway.VerifiedPayment("test",b,"txn-"+b,"test-merchant",100,"CNY",event))).status);
        assertEquals(409,assertThrows(ApiException.class,()->payments.acceptVerified(new PaymentGateway.VerifiedPayment("test",a,"changed-transaction","test-merchant",100,"CNY",event))).status);
        payments.acceptVerified(first);assertEquals("unpaid",orderDb.order(two.id).status);assertNull(ledgerDb.payment(b).transactionId);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM payment_notification WHERE event_key=?",Integer.class,"test:"+event));
    }
    @Test void queryAndCloseCannotConfirmADifferentPayment(){
        User buyer=user();Order one=create(buyer,"escort",100),two=create(buyer,"escort",100);
        String a=(String)payments.create(buyer.actor,one.id,map("channel","test"),unique()).get("id"),b=(String)payments.create(buyer.actor,two.id,map("channel","test"),unique()).get("id");
        var wrong=new PaymentGateway.Status("paid",new PaymentGateway.VerifiedPayment("test",b,"txn-"+b,"test-merchant",100,"CNY",unique()));
        try{
            gateway.queryResults.put(a,wrong);assertEquals(400,assertThrows(ApiException.class,()->payments.query(a)).status);
            gateway.queryResults.remove(a);gateway.closeResults.put(a,wrong);clock.advance(600_000);assertEquals(400,assertThrows(ApiException.class,()->payments.query(a)).status);
            assertEquals("unpaid",orderDb.order(one.id).status);assertEquals("unpaid",orderDb.order(two.id).status);assertNull(ledgerDb.payment(b).transactionId);
        }finally{gateway.queryResults.remove(a);gateway.closeResults.remove(a);}
    }
    @Test void notificationRouteBindsChannelAndRejectsMalformedVerifiedResults(){
        User buyer=user();Order o=create(buyer,"escort",100);String id=(String)payments.create(buyer.actor,o.id,map("channel","test"),unique()).get("id");
        try{
            gateway.notification=new PaymentGateway.VerifiedPayment("wechat",id,"txn-"+id,"test-merchant",100,"CNY",unique());
            var rejected=assertThrows(ApiException.class,()->payments.notify("test",Map.of(),new byte[0]));assertEquals(400,rejected.status);assertTrue(rejected.getMessage().contains("本次渠道"));
            for(var invalid:List.of(
                new PaymentGateway.VerifiedPayment("test",id," ","test-merchant",100,"CNY",unique()),
                new PaymentGateway.VerifiedPayment("test",id,"txn-"+id,"test-merchant",100,null,unique()),
                new PaymentGateway.VerifiedPayment("test",id,"txn-"+id,"test-merchant",100,"USD",unique()),
                new PaymentGateway.VerifiedPayment("test",id,"txn-"+id,"test-merchant",100,"CNY","bad\nevent")))assertEquals(400,assertThrows(ApiException.class,()->payments.acceptVerified(invalid)).status);
            assertEquals("unpaid",orderDb.order(o.id).status);assertNull(ledgerDb.payment(id).transactionId);
        }finally{gateway.notification=null;}
    }
    @Test void timeoutTaskSurvivesWithoutClientRequestsAndLatePaymentCannotReopenOrder(){
        User buyer=user();Order plain=create(buyer,"escort",100),paidLate=create(buyer,"escort",100);String id=(String)payments.create(buyer.actor,paidLate.id,map("channel","test"),unique()).get("id");payments.prepare(id);clock.advance(600_000);
        assertFalse(orders.closeExpired(paidLate.id));assertTrue(payments.query(id));assertTrue(orders.closeExpired(paidLate.id));
        var recreated=new TaskService(taskDb,clock);for(int n=0;n<200;n++){Task task=recreated.claim();if(task==null)break;runner.execute(task);}assertEquals("cancelled",orderDb.order(plain.id).status);
        payments.acceptVerified(new PaymentGateway.VerifiedPayment("test",id,"late-"+id,"test-merchant",100,"CNY",unique()));assertEquals("cancelled",orderDb.order(paidLate.id).status);assertEquals("late_paid",ledgerDb.payment(id).status);
    }
    @Test void allBusinessMappersUsePreparedStatementsAndBoundValues(
            @Autowired org.apache.ibatis.session.SqlSessionFactory factory) throws Exception {
        var configuration = factory.getConfiguration();
        var mappers = configuration.getMapperRegistry().getMappers();
        assertFalse(mappers.isEmpty());
        for (var mapper : mappers) {
            for (var method : mapper.getDeclaredMethods()) {
                for (var annotation : method.getDeclaredAnnotations()) {
                    var type = annotation.annotationType();
                    if (!type.getPackageName().equals("org.apache.ibatis.annotations")) continue;
                    assertFalse(type.getSimpleName().endsWith("Provider"), method::toString);
                    if (!Set.of("Select","Insert","Update","Delete").contains(type.getSimpleName())) continue;
                    String sql = String.join(" ", (String[])type.getMethod("value").invoke(annotation));
                    assertFalse(sql.contains("${"), method::toString);
                }
            }
        }
        for (String name : configuration.getMappedStatementNames()) {
            if (!name.startsWith("cn.normanclub.")) continue;
            var statement = configuration.getMappedStatement(name);
            assertEquals(org.apache.ibatis.mapping.StatementType.PREPARED, statement.getStatementType(), name);
        }
        assertEquals("%a!%b!_c!!%", cn.normanclub.common.Inputs.like(" a%b_c! "));
    }
    @Test void sqlInjectionUnknownFieldsAndOtherUsersOrdersAreRejected()throws Exception{
        User owner=user(),other=user();Order o=create(owner,"escort",100);assertEquals(403,request("GET","/v1/orders/"+o.id,null,bearer(other)).statusCode());String query=java.net.URLEncoder.encode("' OR 1=1 --",java.nio.charset.StandardCharsets.UTF_8);var result=request("GET","/v1/orders?query="+query,null,bearer(other));assertEquals(200,result.statusCode());assertEquals(0,data(result).size());
        Map<String,Object> body=map("gameId","delta","serviceType","escort","region","国服","contactPhone","13800000000","quantity",1,"task","测试任务","taskPrice",100,"commissionBps",0);Map<String,String> headers=new HashMap<>(bearer(owner));headers.put("Idempotency-Key",unique());assertEquals(400,request("POST","/v1/orders",body,headers).statusCode());assertEquals(1500,orderDb.order(o.id).commissionBps);assertEquals(401,request("POST","/v1/auth/staff/login",map("username","' OR 1=1 --","password","anything"),Map.of()).statusCode());
    }
    @Test void csrfOriginLimitsAndSpoofedIpCannotBypassBan()throws Exception{
        assertEquals(403,request("POST","/v1/auth/sms/send",map("phone",phone()),Map.of("Origin","https://attacker.example")).statusCode());
        String ip="203.0.113.9";abuse.ban(ip,"集成测试临时封禁",clock.millis()+60000,"测试");MockHttpServletRequest req=new MockHttpServletRequest("GET","/v1/club");req.setRemoteAddr(ip);req.addHeader("X-Real-IP","198.51.100.99");req.addHeader("X-Forwarded-For","198.51.100.99");MockHttpServletResponse res=new MockHttpServletResponse();AtomicBoolean passed=new AtomicBoolean();new ApiSecurityFilter(auth,abuse,config,json).doFilter(req,res,(r,s)->passed.set(true));assertEquals(403,res.getStatus());assertFalse(passed.get());
        String key=unique();for(int n=0;n<5;n++)assertTrue(abuse.allow("atomic-test",key,5,60000));assertFalse(abuse.allow("atomic-test",key,5,60000));
    }
    @Test void browserLoginRequiresTrustedOriginAndCrossSiteRequestsCannotOmitIt()throws Exception{
        assertEquals(403,request("POST","/v1/auth/staff/login",map("username","missing","password","wrong"),Map.of("X-Client-Type","h5")).statusCode());
        assertEquals(403,request("POST","/v1/auth/sms/send",map("phone",phone()),Map.of("Sec-Fetch-Site","cross-site")).statusCode());
        assertEquals(403,request("GET","/v1/club",null,Map.of("Sec-Fetch-Site","cross-site","Origin","null")).statusCode());
        assertEquals(200,request("GET","/v1/club",null,Map.of("Sec-Fetch-Site","same-origin")).statusCode());
        assertEquals(400,request("POST","/v1/auth/sms/send",map("phone","invalid"),Map.of("X-Client-Type","h5","Origin","http://127.0.0.1:4180","Sec-Fetch-Site","same-origin")).statusCode());
        User nativeUser=user();assertEquals(200,request("GET","/v1/auth/session",null,bearer(nativeUser)).statusCode());
    }
    Map<String,String> miniRuntimeHeaders(){
        return new HashMap<>(Map.of("X-Client-Type","mini-program","X-Session-Audience","user","Sec-Fetch-Site","cross-site",
            "Referer","https://servicewechat.com/wx0000000000000001/devtools/page-frame.html"));
    }
    @Test void provisionedMiniBuyerCanOrderButHasNoBrowserOrMemberPrivileges()throws Exception{
        var template=rawUser();
        String number=phone();
        var user=new AuthMapper.User();
        user.id=Crypto.id("u_mt_");user.name="模拟实名测试";user.createdAt=clock.millis();
        authDb.insertUser(user);
        authDb.userPasswordUpdate(user.id,authDb.userPassword(template.actor.id()));
        var credential=authDb.phoneByUser(template.actor.id());
        credential.id=Crypto.id("id_");credential.userId=user.id;credential.provider="mini-test";
        credential.subjectHash=crypto.digest("phone:"+number);credential.subjectCipher=crypto.encrypt(number);
        authDb.insertIdentity(credential);
        var profile=profiles.byUser(template.actor.id());
        profile.id=Crypto.id("p_");profile.userId=user.id;profile.name=user.name;profiles.insertProfile(profile);
        String route="/v1/auth/password/login";
        var credentials=map("phone",number,"password",PASSWORD);
        var browser=Map.of("Origin","http://127.0.0.1:4180","X-Client-Type","h5");
        assertEquals(401,request("POST",route,credentials,browser).statusCode());
        assertEquals(401,request("POST",route,credentials,Map.of("X-Client-Type","mini-program")).statusCode());
        var headers=miniRuntimeHeaders();
        assertEquals(401,request("POST",route,map("phone",number,"password","wrong"),headers).statusCode());
        var login=request("POST",route,credentials,headers);
        assertEquals(200,login.statusCode());
        assertEquals("user",data(login).path("role").asText());
        String token=data(login).path("token").asText();
        headers.put("Authorization","Bearer "+token);
        var actor=auth.authenticate(token,"user",true);
        assertTrue(actor.miniTest());assertNull(auth.authenticate(token,"staff",true));
        assertNull(authDb.phoneByUser(user.id));assertNull(authDb.staff(user.id));
        assertNull(identityDb.get(user.id).identitySubmittedAt);
        assertEquals(403,request("GET","/v1/auth/session",null,Map.of("Authorization","Bearer "+token)).statusCode());
        var status=data(request("GET","/v1/account/identity",null,headers));
        assertEquals("simulated",status.path("status").asText());
        assertEquals("not_verified",status.path("verification").asText());
        assertTrue(status.path("canOrder").asBoolean());
        assertFalse(status.path("adult").asBoolean());assertFalse(status.path("onboarded").asBoolean());
        assertThrows(ApiException.class,()->identities.requireOrdering(webActor(actor)));
        assertThrows(ApiException.class,()->identities.requireOrdering(template.actor));
        for(String path:List.of("/v1/applications","/v1/player/availability","/v1/orders/grab","/v1/orders/example/accept",
            "/v1/account/identity","/v1/account/profile","/v1/auth/wechat/mini-program/bind","/v1/wallet/withdrawals",
            "/v1/wallet/wechat-coins/recharges","/v1/admin/applications/example/review")){
            assertEquals(403,request("POST",path,Map.of(),headers).statusCode(),path);
        }
        Order sample=create(user(),"escort",1400);
        headers.put("Idempotency-Key",unique());
        var order=request("POST","/v1/orders",map("productId",sample.productId,"gameId","delta","serviceType","escort",
            "region","国服","contactPhone",number,"quantity",1),headers);
        assertEquals(200,order.statusCode(),order.body());
        String id=data(order).path("id").asText();
        assertEquals(user.id,orderDb.order(id).bossId);
        assertEquals("unpaid",orderDb.order(id).status);
        assertEquals(403,request("POST","/v1/orders/"+id+"/payment-attempts",map("channel","test"),headers).statusCode());
        assertEquals(200,request("POST","/v1/orders/"+id+"/cancel",Map.of(),headers).statusCode());
        assertEquals(200,request("POST","/v1/auth/logout",Map.of(),headers).statusCode());
        assertEquals(401,request("GET","/v1/auth/session",null,headers).statusCode());
    }
    @Test void trustedMiniRuntimeSupportsPublicReadsAndBearerSessions()throws Exception{
        Map<String,String> mini=miniRuntimeHeaders();
        assertEquals(200,request("GET","/v1/catalog/games",null,mini).statusCode());
        assertEquals(200,request("GET","/v1/auth/phone/channels",null,mini).statusCode());
        assertEquals(401,request("GET","/v1/auth/session",null,mini).statusCode());
        mini.put("Referer","https://servicewechat.com/wx0000000000000001/0/page-frame.html");
        User account=rawUser();
        var login=request("POST","/v1/auth/password/login",map("phone",account.phone,"password",PASSWORD),mini);
        assertEquals(200,login.statusCode());
        assertTrue(login.headers().allValues("Set-Cookie").isEmpty());
        mini.put("Authorization","Bearer "+data(login).path("token").asText());
        var session=request("GET","/v1/auth/session",null,mini);
        assertEquals(200,session.statusCode());
        assertEquals(account.actor.id(),data(session).path("userId").asText());
    }
    @Test void miniRuntimeRejectsUntrustedMetadataAndStaffRoutes()throws Exception{
        for(var overrides:List.of(
            Map.of("Origin","https://other.example"),Map.of("Origin","null"),
            Map.of("X-Client-Type","h5"),Map.of("X-Session-Audience","staff"),
            Map.of("Referer","https://servicewechat.com/wx0000000000000002/devtools/page-frame.html"),
            Map.of("Referer","https://servicewechat.com.other.example/wx0000000000000001/devtools/page-frame.html"),
            Map.of("Referer","https://servicewechat.com/wx0000000000000001/unknown/page-frame.html"))){
            Map<String,String> mini=miniRuntimeHeaders();mini.putAll(overrides);
            assertEquals(403,request("GET","/v1/catalog/games",null,mini).statusCode(),overrides.toString());
        }
        for(String required:List.of("Referer","X-Client-Type","X-Session-Audience")){
            Map<String,String> mini=miniRuntimeHeaders();mini.remove(required);
            assertEquals(403,request("GET","/v1/catalog/games",null,mini).statusCode(),required);
        }
        assertEquals(403,request("GET","/v1/admin/users",null,miniRuntimeHeaders()).statusCode());
        assertEquals(403,request("POST","/v1/auth/staff/login",Map.of(),miniRuntimeHeaders()).statusCode());
    }
    @Test void miniRuntimeIgnoresCookieSessionsWhileSameOriginBrowserKeepsCsrf()throws Exception{
        User account=rawUser();
        Map<String,String> browser=new HashMap<>(Map.of("X-Client-Type","h5","X-Session-Audience","user",
            "Sec-Fetch-Site","same-origin","Origin","http://127.0.0.1:4180"));
        var login=request("POST","/v1/auth/password/login",map("phone",account.phone,"password",PASSWORD),browser);
        assertEquals(200,login.statusCode());
        String sessionCookie=login.headers().allValues("Set-Cookie").stream().map(value->value.split(";",2)[0])
            .filter(value->value.startsWith("norman-user-session=")).findFirst().orElseThrow();
        browser.put("Cookie",sessionCookie);
        assertEquals(200,request("GET","/v1/auth/session",null,browser).statusCode());
        assertEquals(403,request("POST","/v1/auth/logout",Map.of(),browser).statusCode());

        Map<String,String> mini=miniRuntimeHeaders();mini.put("Cookie",sessionCookie);
        assertEquals(401,request("GET","/v1/auth/session",null,mini).statusCode());
        assertEquals(401,request("POST","/v1/auth/logout",Map.of(),mini).statusCode());
        assertEquals(200,request("GET","/v1/auth/session",null,browser).statusCode());
    }
    @Test void automaticIpBanSurvivesFailedBusinessTransaction(){
        String ip="192.0.2.242";for(int i=0;i<20;i++)abuse.loginFailed(ip);
        assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(s->{abuse.loginFailed(ip);throw new IllegalStateException("rollback simulated business");}));
        assertEquals(403,assertThrows(ApiException.class,()->abuse.check(ip)).status);
        assertThrows(ApiException.class,()->AbuseService.literal("deadbeef"));assertThrows(ApiException.class,()->AbuseService.literal("127.0.0.1.attacker.example"));
    }
    @Test void concurrencyDoesNotBypassPersistentRateLimit()throws Exception{
        String key=unique();CountDownLatch start=new CountDownLatch(1);AtomicInteger accepted=new AtomicInteger();
        try(ExecutorService pool=Executors.newFixedThreadPool(6)){
            List<Future<?>> work=new ArrayList<>();for(int i=0;i<12;i++)work.add(pool.submit(()->{try{start.await();if(abuse.allow("parallel-rate",key,5,60000))accepted.incrementAndGet();}catch(InterruptedException e){Thread.currentThread().interrupt();}}));
            start.countDown();for(Future<?> f:work)f.get(15,TimeUnit.SECONDS);
        }
        assertEquals(5,accepted.get());
    }
    @Test void staffRoleBoundariesAndBlankMoneyCannotBeBypassed(){
        User buyer=user(),member=qualified("escort");Order o=create(buyer,"escort",100);paid(buyer,o);
        Actor customerService=new Actor("service-test","客服","customer_service",null,"","staff",false);
        orders.act(customerService,o.id,"assign",map("playerId",member.actor.playerId()));orders.act(buyer.actor,o.id,"refund",map("amount",1,"reason","申请核实退款内容"));
        assertEquals(403,assertThrows(ApiException.class,()->orders.act(customerService,o.id,"review-refund",map("approve",true,"note","越权审批测试"))).status);
        assertEquals(403,assertThrows(ApiException.class,()->catalog.updateProfile(customerService,member.actor.playerId(),map("price",100))).status);
        assertThrows(ApiException.class,()->catalog.updateProfile(operator,member.actor.playerId(),map("price",0)));
        assertThrows(ApiException.class,()->catalog.updateProfile(operator,member.actor.playerId(),map("approved",true)));
    }
    @Test void streamingBodyLimitAndMethodOverrideAreEnforced()throws Exception{
        User u=user();Map<String,String> headers=new HashMap<>(bearer(u));headers.put("X-HTTP-Method-Override","DELETE");assertEquals(400,request("POST","/v1/admin/players/p1",Map.of(),headers).statusCode());
        String large="x".repeat(66_000);assertEquals(413,request("POST","/v1/auth/sms/send",map("phone",large),Map.of()).statusCode());
        String unusedPhone=phone();byte[] chunked=(" ".repeat(66000)+json.writeValueAsString(map("phone",unusedPhone))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var chunkedRequest=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/v1/auth/sms/send")).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofInputStream(()->new java.io.ByteArrayInputStream(chunked))).build();
        int rejected=HttpClient.newHttpClient().send(chunkedRequest,HttpResponse.BodyHandlers.ofString()).statusCode();assertTrue(rejected==400||rejected==413);assertFalse(sms.codes.containsKey(unusedPhone));
        assertThrows(ApiException.class,()->orders.create(webActor(u.actor),map("gameId","delta","serviceType","escort","region","国服","contactPhone","13800000000","quantity",1,"task",List.of("注入对象"),"taskPrice",100),unique()));
    }
    @Autowired cn.normanclub.admin.ClubService clubs;
    @Autowired cn.normanclub.admin.ClubMapper clubDb;
    @Autowired cn.normanclub.business.PublicOrderPool publicOrders;

    private Map<String,Object> clubApplication(Map<String,Object> fields){
        var input=map("defaultCommissionBps",2000,"bankName","测试银行","bankHolder","测试收款人","bankCard","6222020000000000");
        input.putAll(fields);
        return input;
    }
    private Map<String,String> registerClub(Map<String,Object> fields){
        return clubs.register(clubApplication(fields));
    }

    private static final String APPLY_CLUB="/v1/auth/staff/club-applications";
    private static final Map<String,String> GUEST=Map.of("Origin","http://127.0.0.1:4180",
        "X-Session-Audience","staff","X-Client-Type","h5");

    @Autowired HomeAdService ads;
    @Autowired HomeAdStore adDb;
    @Autowired HomeAdPayments adPayments;
    @Autowired HomeRankingService ranking;

    void adChannel(){
        org.mockito.Mockito.doReturn(true).when(webGateway).configured();
        org.mockito.Mockito.doReturn("fixture-merchant").when(webGateway).merchantId();
        org.mockito.Mockito.doReturn(null).when(webGateway).checkoutUnavailableReason("wechat_native");
        org.mockito.Mockito.doReturn("weixin://wxpay/bizpayurl?pr=fixture").when(webGateway)
                .createAdQr(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyString());
    }
    private PaymentGateway.VerifiedPayment adReceipt(HomeAdStore.Booking b){
        return new PaymentGateway.VerifiedPayment("wechat_native",b.id,"tx"+b.id,b.merchantId,b.amount,"CNY","ev"+b.id);
    }
    private Map<String,Object> adInput(String date,JsonNode choice){
        LocalDate today=LocalDate.ofInstant(clock.instant(),ZoneId.of("Asia/Shanghai"));
        LocalDate start=LocalDate.parse(date);
        return map("requestKey",unique(),"startDate",date,"endDate",start.plusDays(start.equals(today)?2:1).toString(),
            "quoteDay",today.toString(),"slotNo",1,"revision",1,"targetId",choice.path("id").asText(),
            "version",choice.path("version").asText());
    }
    private void resetAds(long now){
        jdbc.update("DELETE FROM home_ad_booking");
        jdbc.update("UPDATE home_ad_slot SET daily_price=0,enabled=FALSE,revision=0");
        clock.now.set(now);
    }
    @Test void homeAdOwnerPaysBeforeReviewAndGetsTodayFree() throws Exception {
        long before=clock.millis();
        String name="ads_"+unique(),root="/v1/admin/home-ads/clubs";
        registerClub(map("username",name,"ownerName","主理人","password",PASSWORD,"name","测试广告"+unique()));
        var owner=authDb.staffByUsername(name);
        clubs.change(operator,owner.clubId,map("status","active","platformBps",500));
        var partner=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",name,"password",PASSWORD),Map.of()),true);
        var platform=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of()),true);
        adChannel();
        try {
            var config=map("enabled",true,"dailyPrice",350,"revision",0);
            var viewer=new Actor("ads-view","只读管理员","viewer",null,"","staff",false,"official",true);
            assertEquals(5,ads.settings(viewer,"clubs").size());
            assertEquals(403,assertThrows(ApiException.class,()->ads.configure(viewer,"clubs",1,config)).status);
            assertEquals(400,request("PATCH",root+"/slots/1",map("enabled",true,"dailyPrice",350,"revision",0,"periodDays",1),platform).statusCode());
            assertEquals(403,request("PATCH",root+"/slots/1",config,partner).statusCode());
            assertEquals(403,request("GET",root+"/reviews",null,partner).statusCode());
            assertEquals(400,request("GET","/v1/admin/home-ads/members/slots",null,platform).statusCode());
            assertEquals(0,data(request("GET",root+"/available",null,partner)).required("offers").size());
            var saved=request("PATCH",root+"/slots/1",config,platform);
            assertEquals(200,saved.statusCode(),saved.body());
            assertEquals(5,data(saved).size());
            assertEquals(409,request("PATCH",root+"/slots/1",config,platform).statusCode());
            var inventory=data(request("GET",root+"/available",null,partner));
            assertEquals(15,inventory.at("/offers/0/ranges").size());
            assertEquals(1,inventory.required("choices").size());
            assertEquals(350,inventory.at("/offers/0/dailyPrice").asInt());
            assertFalse(inventory.at("/offers/0").has("periodDays"));
            assertEquals(inventory.at("/offers/0/ranges/1/startDate").asText(),inventory.at("/offers/0/ranges/0/firstEnd").asText());
            var input=adInput(inventory.path("today").asText(),inventory.at("/choices/0"));
            String validEnd=(String)input.put("endDate",inventory.path("today").asText());
            assertEquals(400,request("POST",root+"/checkout",input,partner).statusCode());
            input.put("endDate",validEnd);
            input.put("periodDays",3);
            assertEquals(400,request("POST",root+"/checkout",input,partner).statusCode());
            input.remove("periodDays");
            input.put("targetId","official");
            assertEquals(404,request("POST",root+"/checkout",input,partner).statusCode());
            input.put("targetId",owner.clubId);
            input.put("amount",1);
            assertEquals(400,request("POST",root+"/checkout",input,partner).statusCode());
            input.remove("amount");
            var response=request("POST",root+"/checkout",input,partner);
            assertEquals(200,response.statusCode(),response.body());
            String id=data(response).required("id").asText();
            var b=adDb.get(id);
            assertEquals(700,b.amount);
            assertEquals(86400_000L,b.billFrom-b.startsAt);
            assertEquals(2*86400_000L,b.endsAt-b.billFrom);
            assertEquals("unpaid",b.status);
            assertEquals(id,data(request("POST",root+"/checkout",input,partner)).required("id").asText());
            assertEquals(404,request("GET",root+"/mine/"+id,null,platform).statusCode());
            assertEquals(0,data(request("GET",root+"/reviews",null,platform)).required("total").asInt());
            assertEquals(404,request("POST",root+"/reviews/"+id,map("approve",true),platform).statusCode());
            assertEquals(12,data(request("GET",root+"/available",null,partner)).at("/offers/0/ranges").size());
            input.put("requestKey",unique());
            assertEquals(409,request("POST",root+"/checkout",input,partner).statusCode());
            assertThrows(ApiException.class,()->adPayments.accept(id,new PaymentGateway.VerifiedPayment("wechat_native",
                    id,"wrong",b.merchantId,1,"CNY","ev")));
            assertEquals("unpaid",adDb.get(id).status);
            org.mockito.Mockito.doReturn(adReceipt(b)).when(webGateway).verify(org.mockito.ArgumentMatchers.anyMap(),org.mockito.ArgumentMatchers.any());
            for(int n=0;n<2;n++)payments.notify("wechat",Map.of(),new byte[]{1});
            assertEquals("pending",adDb.get(id).status);
            assertNull(adDb.get(id).codeUrl);
            assertNull(ledgerDb.payment(id));
            assertEquals(1,data(request("GET",root+"/reviews?status=pending",null,platform)).required("total").asInt());
            assertEquals(403,request("POST",root+"/reviews/"+id,map("approve",true),partner).statusCode());
            assertEquals(403,assertThrows(ApiException.class,()->ads.review(viewer,"clubs",id,map("approve",true))).status);
            assertFalse(ranking.layout("clubs").ids().contains(owner.clubId));
            var approved=request("POST",root+"/reviews/"+id,map("approve",true),platform);
            assertEquals(200,approved.statusCode(),approved.body());
            assertEquals(owner.clubId,ranking.layout("clubs").firstId());
            assertEquals(owner.clubId,data(request("GET","/v1/catalog/clubs",null,Map.of())).at("/0/id").asText());
            assertEquals(409,request("POST",root+"/reviews/"+id,map("approve",false,"reason","重复"),platform).statusCode());
            ads.configure(operator,"clubs",1,map("enabled",false,"dailyPrice",555,"revision",1));
            assertEquals(700,adDb.get(id).amount);
            clock.now.set(b.endsAt-1);
            assertEquals(owner.clubId,ranking.layout("clubs").firstId());
            clock.advance(1);
            assertFalse(ranking.layout("clubs").ids().contains(owner.clubId));
        }finally{resetAds(before);}
    }

    @Test void homeAdOnlyGiftsTheRemainingHoursWhenTodayIsSelected() {
        long before=clock.millis();
        var zone=ZoneId.of("Asia/Shanghai");
        var first=LocalDate.of(2027,1,1);
        long jan1=first.atStartOfDay(zone).toInstant().toEpochMilli();
        long day=86_400_000L;
        adChannel();
        // Same empty position and same daily rate. Only the selected calendar dates differ.
        for(int offset:new int[]{0,2}){
            try{
                clock.now.set(jan1+10*3600_000L);
                ads.configure(operator,"products",1,map("enabled",true,"dailyPrice",250,"revision",0));
                var inventory=json.valueToTree(ads.available(operator,"products",null));
                var input=adInput(first.plusDays(offset).toString(),inventory.at("/choices/0"));
                input.put("endDate",first.plusDays(offset+2).toString());
                var b=adDb.get((String)ads.checkout(operator,"products","",input).get("id"));
                assertEquals(jan1+offset*day,b.startsAt);
                assertEquals(jan1+(offset+3)*day,b.endsAt);
                assertEquals(jan1+(offset==0?1:2)*day,b.billFrom);
                assertEquals(offset==0?2:3,b.periodDays);
                assertEquals(offset==0?500:750,b.amount);
                adPayments.accept(b.id,adReceipt(b));
                ads.review(operator,"products",b.id,map("approve",true));
                assertEquals(offset==0,ranking.layout("products").ids().contains(b.targetId));
                if(offset>0){
                    clock.now.set(b.startsAt-1);
                    assertFalse(ranking.layout("products").ids().contains(b.targetId));
                    clock.advance(1);
                }
                assertEquals(b.targetId,ranking.layout("products").firstId());
                clock.now.set(b.endsAt);
                assertFalse(ranking.layout("products").ids().contains(b.targetId));
            }finally{resetAds(before);}
        }
    }

    @Test void homeAdFutureDatesConflictRejectionAndTimeoutRefundOnlyOnce() throws Exception {
        long before=clock.millis();
        adChannel();
        try{
            for(int i=1;i<=2;i++)ads.configure(operator,"products",i,map("enabled",true,"dailyPrice",250*i,"revision",0));
            var inventory=json.valueToTree(ads.available(operator,"products",null));
            var card=inventory.at("/choices/0");
            LocalDate today=LocalDate.parse(inventory.path("today").asText());
            var input=adInput(today.plusDays(15).toString(),card);
            assertThrows(ApiException.class,()->ads.checkout(operator,"products","",input));
            input.put("startDate",today.plusDays(4).toString());
            assertThrows(ApiException.class,()->ads.checkout(operator,"products","",input)); // end beyond the window
            input.put("endDate",today.plusDays(2).toString());
            assertThrows(ApiException.class,()->ads.checkout(operator,"products","",input));
            input.put("endDate",today.plusDays(5).toString());
            var pool=Executors.newFixedThreadPool(2);
            var gate=new CountDownLatch(1);
            Callable<String> submit=()->{
                gate.await();
                var copy=new HashMap<>(input);copy.put("requestKey",unique());
                try{return (String)ads.checkout(operator,"products","",copy).get("id");}
                catch(ApiException e){assertEquals(409,e.status);return "";}
            };
            var left=pool.submit(submit);var right=pool.submit(submit);gate.countDown();
            String id;
            try{id=left.get(5,TimeUnit.SECONDS)+right.get(5,TimeUnit.SECONDS);}finally{pool.shutdownNow();}
            assertEquals(32,id.length());
            var b=adDb.get(id);
            assertEquals(b.startsAt,b.billFrom);
            var remaining=json.valueToTree(ads.available(operator,"products",card.path("id").asText()));
            assertEquals(today.plusDays(3).toString(),remaining.at("/offers/1/ranges/0/lastEnd").asText());
            input.put("slotNo",2);input.put("startDate",today.plusDays(3).toString());
            input.put("endDate",today.plusDays(4).toString());
            assertThrows(ApiException.class,()->ads.checkout(operator,"products","",input));
            org.mockito.Mockito.doReturn(new PaymentGateway.Status("paid",adReceipt(b))).when(webGateway).query(org.mockito.ArgumentMatchers.any());
            clock.advance(16_000);
            adPayments.sync(id);
            assertEquals("pending",adDb.get(id).status);
            var refundKeys=new ArrayList<String>();
            org.mockito.Mockito.doAnswer(call->{
                Refund r=call.getArgument(0);Payment p=call.getArgument(1);
                assertEquals(p.amount,r.amount);assertEquals("tx"+p.id,p.transactionId);
                refundKeys.add(r.id);
                if(refundKeys.size()==1)throw new ApiException(503,"网络异常");
                return new PaymentGateway.RefundStatus(refundKeys.size()==2?"processing":"refunded",r.id,"wx"+p.id,r.amount);
            }).when(webGateway).refundAd(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
            ads.review(operator,"products",id,map("approve",false,"reason","更换素材"));
            assertTrue(adDb.get(id).syncError);
            for(int i=0;i<2;i++){clock.advance(61_000);adPayments.sync(id);}
            assertEquals("refunded",adDb.get(id).status);
            assertEquals(1,new HashSet<>(refundKeys).size());
            adPayments.accept(id,adReceipt(b));adPayments.sync(id);
            assertEquals(3,refundKeys.size());
            var late=adDb.get((String)ads.checkout(operator,"products","",input).get("id"));
            adPayments.accept(late.id,adReceipt(late));
            var future=adInput(today.plusDays(5).toString(),card);
            future.put("endDate",future.get("startDate"));
            var next=adDb.get((String)ads.checkout(operator,"products","",future).get("id"));
            assertEquals(1,next.periodDays);
            assertEquals(250,next.amount);
            adPayments.accept(next.id,adReceipt(next));
            ads.review(operator,"products",next.id,map("approve",true));
            assertFalse(ranking.layout("products").ids().contains(next.targetId));
            clock.now.set(late.startsAt);
            adPayments.sync(late.id);
            assertEquals("refunded",adDb.get(late.id).status);
            assertEquals(4,refundKeys.size());
            clock.now.set(next.startsAt);
            assertEquals(next.targetId,ranking.layout("products").firstId());
            clock.now.set(next.endsAt);
            assertFalse(ranking.layout("products").ids().contains(next.targetId));
        }finally{resetAds(before);}
    }

    @Test void homeAdLateReceiptDoesNotRecoverAnExpiredSlotOrDoubleRefund(){
        long before=clock.millis();
        adChannel();
        try{
            ads.configure(operator,"clubs",1,map("enabled",true,"dailyPrice",300,"revision",0));
            var inventory=json.valueToTree(ads.available(operator,"clubs",null));
            var input=adInput(inventory.path("today").asText(),inventory.at("/choices/0"));
            var b=adDb.get((String)ads.checkout(operator,"clubs","",input).get("id"));
            org.mockito.Mockito.doReturn(new PaymentGateway.Status("pending",null)).when(webGateway).query(org.mockito.ArgumentMatchers.any());
            org.mockito.Mockito.doReturn(new PaymentGateway.Status("closed",null)).when(webGateway).close(org.mockito.ArgumentMatchers.any());
            clock.now.set(b.expiresAt);
            adPayments.sync(b.id);
            assertEquals("closed",adDb.get(b.id).status);
            input.put("requestKey",unique());
            String other=(String)ads.checkout(operator,"clubs","",input).get("id");
            adPayments.accept(b.id,adReceipt(b));
            assertEquals("refunding",adDb.get(b.id).status);
            var notification=new PaymentGateway.VerifiedRefund(b.id,"tx"+b.id,b.merchantId,"wx"+b.id,b.amount,"refunded");
            assertThrows(ApiException.class,()->adPayments.acceptRefund(new PaymentGateway.VerifiedRefund(
                    b.id,"wrong",b.merchantId,"wx"+b.id,b.amount,"refunded")));
            org.mockito.Mockito.doReturn(notification).when(webGateway).verifyAdRefund(org.mockito.ArgumentMatchers.anyMap(),org.mockito.ArgumentMatchers.any());
            payments.notify("wechat",Map.of(),new byte[]{1});
            adPayments.acceptRefund(notification);
            adPayments.sync(b.id);
            assertEquals("refunded",adDb.get(b.id).status);
            assertEquals("unpaid",adDb.get(other).status);
            assertNull(ranking.layout("clubs").firstId());
            input.put("requestKey",unique());
            clock.now.set(b.billFrom);
            assertThrows(ApiException.class,()->ads.checkout(operator,"clubs","",input));
        }finally{resetAds(before);}
    }

    @Test void homeRankingsAreOfficialOnlyAndKeepFilteredPagesStable() throws Exception {
        String base="/v1/admin/home-ranking/",products=base+"products",members=base+"members",directory=base+"clubs";
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var admin=cookieHeaders(login,true);
        var finance=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of()),true);
        var member=qualified("escort");
        String key=unique(),path="/v1/catalog/products?serviceType=hourly&query="+key;
        String username="rank_"+unique();
        registerClub(map("username",username,"ownerName","主理人","password",PASSWORD,"name","排序测试"+key));
        String club=authDb.staffByUsername(username).clubId;
        clubs.change(operator,club,map("status","active","platformBps",500));
        var empty=Collections.nCopies(5,null);
        assertEquals(401,request("GET",products,null,Map.of()).statusCode());
        for(var denied:List.of(finance,bearer(member))){
            assertEquals(403,request("GET",directory,null,denied).statusCode());
            assertEquals(403,request("GET",members+"/options",null,denied).statusCode());
            assertEquals(403,request("PATCH",products,map("slots",empty,"expectedRevision",0),denied).statusCode());
        }
        assertEquals(400,request("GET",base+"invalid",null,admin).statusCode());
        var state=data(request("GET",products,null,admin));
        assertEquals(5,state.required("slots").size());
        int rev=state.required("revision").asInt();
        long now=clock.millis();
        try {
            for(int i=1;i<=14;i++){
                Product p=new Product();
                p.id=key+String.format(Locale.ROOT,"%02d",i);
                p.sellerName="君茂电竞";p.serviceType="hourly";p.gameId="delta";p.price=100;
                p.active=i!=13;p.title="排序商品";p.description=key;p.createdAt=now;
                profiles.insertProduct(p);
            }
            assertEquals(13,data(request("GET",products+"/options?query="+key,null,admin)).size());
            var save=map("expectedRevision",rev,"slots",Arrays.asList(null,null,key+"14",null,key+"11"));
            assertEquals(403,request("PATCH",products,save,cookieHeaders(login,false)).statusCode());
            assertEquals(409,request("PATCH",products,save,admin).statusCode());
            // Simulate pins saved before V53. Legacy reads remain stable until each slot is configured.
            jdbc.update("UPDATE home_ranking SET third_id=?,fifth_id=?,revision=revision+1 WHERE kind='products'",key+"14",key+"11");
            assertEquals(key+"14",data(request("GET",products,null,admin)).at("/slots/2/id").asText());
            var first=data(request("GET",path,null,Map.of()));
            assertEquals(10,first.required("items").size());
            assertEquals(key+"01",first.at("/items/0/id").asText());
            assertEquals(key+"14",first.at("/items/2/id").asText());
            assertEquals(key+"11",first.at("/items/4/id").asText());
            assertEquals(key+"08",first.at("/items/9/id").asText());
            assertEquals(0,data(request("GET",path+"&clubId="+club,null,Map.of())).required("items").size());
            String next=path+"&cursor="+first.required("nextCursor").asText();
            var rest=data(request("GET",next,null,Map.of()));
            assertEquals(List.of(key+"09",key+"10",key+"12"),rest.required("items").valueStream().map(i->i.path("id").asText()).toList());
            jdbc.update("UPDATE product SET active=FALSE WHERE id=?",key+"14");
            assertEquals(key+"03",data(request("GET",path,null,Map.of())).at("/items/2/id").asText());
            assertFalse(data(request("GET",products,null,admin)).at("/slots/2/active").asBoolean());
            jdbc.update("UPDATE home_ranking SET third_id=NULL,fifth_id=NULL,revision=revision+1 WHERE kind='products'");
            assertEquals(409,request("GET",next,null,Map.of()).statusCode());

            assertEquals(club,data(request("GET",directory+"/options?query="+key,null,admin)).at("/0/id").asText());
            var mid=member.actor.playerId();
            assertEquals(mid,data(request("GET",members+"/options?query="+member.phone,null,admin)).at("/0/id").asText());
            assertEquals(409,request("PATCH",directory,map("expectedRevision",0,"slots",empty),admin).statusCode());
            jdbc.update("UPDATE home_ranking SET first_id=?,revision=revision+1 WHERE kind='clubs'",club);
            int revision=data(request("GET",members,null,admin)).required("revision").asInt();
            for(var invalid:List.of(List.of(mid),Arrays.asList(null,mid,null,mid,null),Arrays.asList(null,"missing",null,null,null)))
                assertEquals(400,request("PATCH",members,map("expectedRevision",revision,"slots",invalid),admin).statusCode());
            var update=map("expectedRevision",revision,"slots",Arrays.asList(mid,null,null,null,null));
            data(request("PATCH",members,update,admin));
            assertEquals(409,request("PATCH",members,update,admin).statusCode());
            for(int i=0;i<4;i++){
                Product product=new Product();
                product.id=unique();product.clubId=club;product.sellerName="排序测试"+key;
                product.serviceType="hourly";product.gameId="delta";product.price=500-i*100;
                product.active=i!=2;product.title=i==3?"代练":"测试服务";product.description=key;product.createdAt=now;
                profiles.insertProduct(product);
            }
            var card=data(request("GET","/v1/catalog/clubs",null,Map.of())).get(0);
            assertEquals(club,card.required("id").asText());
            assertEquals(0,card.required("memberCount").asInt());
            var offers=card.required("offers");
            assertEquals(1,offers.size());
            assertEquals(3,offers.get(0).size());
            assertEquals("delta",offers.at("/0/gameId").asText());
            assertEquals("hourly",offers.at("/0/serviceType").asText());
            assertEquals(400,offers.at("/0/minPrice").asInt());
            assertEquals(mid,data(request("GET","/v1/catalog/escorts",null,Map.of())).at("/0/id").asText());
            assertEquals(mid,data(request("GET","/v1/catalog/escorts?serviceType=escort",null,Map.of())).at("/0/id").asText());
            clubs.change(operator,club,map("status","paused"));
            assertFalse(data(request("GET","/v1/catalog/clubs",null,Map.of())).valueStream().anyMatch(c->club.equals(c.path("id").asText())));
        } finally {
            jdbc.update("DELETE FROM product WHERE description=?",key);
            jdbc.update("UPDATE home_ranking SET first_id=NULL,third_id=NULL,fifth_id=NULL,revision=revision+1");
        }
    }

    @Test void mixedCatalogUsesAllPagesForCategoriesAndStableNumericSorts() throws Exception {
        String key=unique().substring(0,12), path="/v1/catalog/products?clubId=official&gameId=delta&query="+key;
        var buyer=rawUser().actor.id();
        try {
            for(int i=0;i<14;i++){
                var p=new Product();
                p.id=key+String.format(Locale.ROOT,"%02d",i);
                p.sellerName="君茂电竞";p.gameId="delta";p.title="活动";p.description=key;
                p.serviceType=i%2==0?"hourly":"escort";
                p.playCategory=i==13?key:"娱乐";
                p.price=100+i/3*100;p.active=true;p.createdAt=i;
                profiles.insertProduct(p);
            }
            // The last product by price has two valid orders for 97 and 3 copies. Hours never increase heat.
            record Purchase(String product,String type,int hours,int copies,String status,int refund) {}
            var purchases=List.of(
                new Purchase("13","escort",1,97,"completed",0),
                new Purchase("13","escort",1,3,"completed",500),
                new Purchase("13","escort",1,2,"unpaid",0),
                new Purchase("13","escort",1,2,"cancelled",0),
                new Purchase("13","escort",1,2,"completed",1000),
                new Purchase("00","hourly",3,1,"completed",0));
            int serial=0;
            for(var purchase:purchases){
                jdbc.update("""
                    INSERT INTO club_order(id,club_id,product_id,boss_id,boss_name,game_id,game_name,region,
                        service_type,task,unit_price,quantity,copies,amount,commission_bps,earnings,status,
                        refund_status,refund_amount,note,created_at,expires_at,paid_at)
                    VALUES(?, 'official', ?, ?, '会员', 'delta','三角洲','国服',?,'',500,?,?,?,
                        2000,400,?,?,?,'',1,2,?)
                    """,key+"o"+serial++,key+purchase.product(),buyer,purchase.type(),
                        purchase.hours(),purchase.copies(),500*purchase.hours()*purchase.copies(),purchase.status(),
                        purchase.refund()>0?"refunded":"none",purchase.refund(),"unpaid".equals(purchase.status())?null:1L);
            }
            var hot=data(request("GET",path+"&sort=heatDesc",null,Map.of()));
            assertEquals(key+"13",hot.at("/items/0/id").asText());
            assertEquals(100,hot.at("/items/0/heat").asInt(-1));
            assertEquals(1,hot.at("/items/1/heat").asInt(-1));
            assertEquals(0,hot.at("/items/2/heat").asInt(-1));
            assertEquals(400,request("GET",path+"&sort=random",null,Map.of()).statusCode());
            for(String sort:List.of("priceAsc","priceDesc","heatAsc","heatDesc")){
                var first=data(request("GET",path+"&sort="+sort,null,Map.of()));
                assertTrue(first.required("playCategories").toString().contains(key));
                assertEquals(10,first.required("items").size());
                var next=data(request("GET",path+"&sort="+sort+"&cursor="+first.required("nextCursor").asText(),null,Map.of()));
                assertEquals(4,next.required("items").size());
                Set<String> ids=new HashSet<>(),types=new HashSet<>();
                Integer last=null;
                for(var page:List.of(first,next))for(var item:page.required("items")){
                    ids.add(item.path("id").asText());types.add(item.path("serviceType").asText());
                    int value=item.required(sort.startsWith("price")?"price":"heat").asInt();
                    if(last!=null)assertTrue(sort.endsWith("Asc")?value>=last:value<=last);
                    last=value;
                }
                assertEquals(14,ids.size());assertEquals(2,types.size());
            }
            var only=data(request("GET",path+"&playCategory="+key,null,Map.of()));
            assertEquals(1,only.required("items").size());
            assertEquals(key+"13",only.at("/items/0/id").asText());
        }finally{
            jdbc.update("DELETE FROM club_order WHERE boss_id=? AND id LIKE ?",buyer,key+"o%");
            jdbc.update("DELETE FROM product WHERE description=?",key);
        }
    }

    @Test void productCursorIsStableAcrossNewArrivalsAndHiddenRows() throws Exception {
        var buyer=rawUser();
        var key=unique();
        var path="/v1/catalog/products?serviceType=hourly&gameId=delta&query="+key;
        var now=clock.millis();
        try {
            for(int i=1;i<=15;i++){
                Product product=new Product();
                product.id=key+String.format(Locale.ROOT,"%02d",i);
                product.sellerName="君茂电竞";
                product.serviceType="hourly";product.gameId="delta";product.price=100;
                product.active=i!=3;
                product.title=i==5?"代打":"分页商品";
                product.description=key;product.createdAt=now;
                profiles.insertProduct(product);
            }
            var first=data(request("GET",path,null,Map.of()));
            assertEquals(10,first.required("items").size());
            assertEquals(key+"12",first.at("/items/9/id").asText());
            var cursor=first.required("nextCursor").asText();
            assertEquals(400,request("GET",path+"&cursor=invalid",null,Map.of()).statusCode());
            assertEquals(10,data(request("GET",path+"&clubId=one,two,three,official",null,Map.of())).required("items").size());
            assertEquals(401,request("GET",path+"&following=true",null,Map.of()).statusCode());
            assertEquals(0,data(request("GET",path+"&following=true",null,bearer(buyer))).required("items").size());
            catalog.setClubFollow(buyer.actor,map("clubId","official","following",true,"expectedUserId",buyer.actor.id()));
            jdbc.update("UPDATE product SET active=TRUE,created_at=? WHERE id=?",now+1,key+"03");
            jdbc.update("UPDATE product SET active=FALSE WHERE id=?",key+"12");
            var second=data(request("GET",path+"&following=true&clubId=official,other&cursor="+cursor,null,bearer(buyer)));
            assertEquals(3,second.required("items").size());
            assertEquals(key+"13",second.at("/items/0/id").asText());
            assertFalse(second.has("nextCursor"));
            assertEquals(0,data(request("GET",path+"&clubId=other",null,Map.of())).required("items").size());
            var single=data(request("GET","/v1/products?productId="+key+"15",null,Map.of()));
            assertEquals(1,single.size());
            assertEquals(key+"15",single.at("/0/id").asText());
        } finally {
            jdbc.update("DELETE FROM product WHERE description=?",key);
        }
    }

    @Test void clubFollowsAreSharedAcrossClientsAndPrivateToTheBuyer() throws Exception {
        var buyer=rawUser();
        var other=rawUser();
        var path="/v1/account/club-follows";
        var login=auth.passwordLogin(buyer.phone,PASSWORD,"192.0.2.42",false);
        var web=Map.of("Cookie","norman-user-session="+login.token(),"X-CSRF-Token",login.csrf(),
            "Origin","http://127.0.0.1:4180","X-Client-Type","h5");
        var username="fans_"+unique();
        registerClub(map("username",username,"ownerName","主理人","password",PASSWORD,"name","关注测试"+unique()));
        var club=authDb.staffByUsername(username).clubId;
        var follow=map("clubId",club,"following",true,"expectedUserId",buyer.actor.id());
        var unfollow=map("clubId",club,"following",false,"expectedUserId",buyer.actor.id());
        assertEquals(401,request("GET",path,null,Map.of()).statusCode());
        String members="/v1/catalog/escorts?following=true";
        assertEquals(401,request("GET",members,null,Map.of()).statusCode());
        assertEquals(200,request("GET",members+"&clubId=a,b,c,d",null,bearer(buyer)).statusCode());
        assertEquals(400,request("GET",members+"&clubId=a,,b",null,bearer(buyer)).statusCode());
        assertEquals(403,assertThrows(ApiException.class,()->catalog.clubFollows(operator)).status);
        assertEquals(409,request("POST",path,follow,bearer(other)).statusCode());
        assertEquals(409,request("POST",path,follow,bearer(buyer)).statusCode());
        assertEquals(400,request("POST",path,map("clubId",club,"expectedUserId",buyer.actor.id()),bearer(buyer)).statusCode());
        clubs.change(operator,club,map("status","active","platformBps",500));
        var directory=data(request("GET","/v1/catalog/clubs",null,Map.of()));
        assertTrue(directory.valueStream().anyMatch(c->club.equals(c.path("id").asText())));
        assertFalse(directory.has("userId"));
        for (var item:directory) assertEquals(Set.of("id","clubNo","name","memberCount","favoriteCount","offers"),Set.copyOf(item.propertyNames()));
        for(int i=0;i<2;i++)assertEquals(200,request("POST",path,follow,bearer(buyer)).statusCode());
        var card=data(request("GET","/v1/catalog/clubs",null,Map.of())).valueStream()
            .filter(c->club.equals(c.path("id").asText())).findFirst().orElseThrow();
        assertEquals(1,card.required("favoriteCount").asInt());
        assertTrue(card.required("offers").isEmpty());
        assertEquals(List.of(club),data(request("GET",path,null,web)).path("clubIds").valueStream().map(JsonNode::asText).toList());
        assertEquals(0,data(request("GET",path,null,bearer(other))).required("clubIds").size());
        clubs.change(operator,club,map("status","paused"));
        assertEquals(0,data(request("GET",path,null,web)).required("clubIds").size());
        assertFalse(data(request("GET","/v1/catalog/clubs",null,Map.of())).valueStream().anyMatch(c->club.equals(c.path("id").asText())));
        clubs.change(operator,club,map("status","active"));
        assertEquals(club,data(request("GET",path,null,web)).at("/clubIds/0").asText());
        for(int i=0;i<2;i++)assertEquals(200,request("POST",path,unfollow,web).statusCode());
        assertEquals(0,data(request("GET",path,null,bearer(buyer))).required("clubIds").size());
        assertEquals(200,request("POST",path,follow,web).statusCode());
        closure.deleteUser(operator,buyer.actor.id(),map("confirm",true));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM club_follow WHERE user_id=?",Integer.class,buyer.actor.id()));
    }

    @Test void socialCardsArePrivateReciprocalAndIndependentFromClubFavorites() throws Exception {
        var fan=rawUser();
        var member=qualified("hourly");
        var other=rawUser();
        String route="/v1/account/social",profile="/v1/account/profile";
        var follow=map("expectedUserId",fan.actor.id(),"profileId",member.actor.playerId(),"following",true);
        assertEquals(401,request("GET",route+"/fans",null,Map.of()).statusCode());
        assertEquals(409,request("POST",route,follow,bearer(other)).statusCode());
        assertEquals(400,request("POST",route,map("expectedUserId",fan.actor.id(),"profileId",fan.actor.playerId(),"following",true),bearer(fan)).statusCode());
        var reciprocal=map("expectedUserId",member.actor.id(),"profileId",fan.actor.playerId(),"following",true);
        assertEquals(404,request("POST",route,reciprocal,bearer(member)).statusCode());
        for(int i=0;i<2;i++){
            var stats=data(request("POST",route,follow,bearer(fan)));
            assertEquals(1,stats.required("following").asInt());
            assertEquals(0,stats.required("favorites").asInt());
        }
        String target="/v1/catalog/escorts/"+member.actor.playerId();
        assertTrue(data(request("GET",target,null,bearer(fan))).required("following").asBoolean());
        assertFalse(data(request("GET",target,null,Map.of())).required("following").asBoolean());
        assertEquals(1,data(request("GET",route,null,bearer(member))).required("fans").asInt());
        var card=data(request("GET",route+"/fans",null,bearer(member))).at("/items/0");
        assertEquals(Set.of("name","id","avatar","following","member"),Set.copyOf(card.propertyNames()));
        assertEquals(fan.actor.playerId(),card.required("id").asText());
        assertFalse(card.required("member").asBoolean());
        assertEquals(200,request("POST",route,reciprocal,bearer(member)).statusCode());
        assertTrue(data(request("GET",route+"/fans",null,bearer(member))).at("/items/0/following").asBoolean());
        assertEquals(0,data(request("GET",route+"/following",null,bearer(other))).required("items").size());
        assertEquals(400,request("GET",route+"/fans?cursor=invalid",null,bearer(member)).statusCode());
        follow.put("following",false);
        assertEquals(0,data(request("POST",route,follow,bearer(fan))).required("following").asInt());
        assertEquals(0,data(request("GET",route+"/fans",null,bearer(member))).required("items").size());
        assertEquals(403,request("PATCH",profile,map("expectedUserId",fan.actor.id(),"escort",map("gender","male")),bearer(fan)).statusCode());
        for(var gender:List.of("female","male","unknown","bad")){
            var change=map("expectedUserId",member.actor.id(),"escort",map("gender",gender));
            var response=request("PATCH",profile,change,bearer(member));
            if(gender.equals("bad")){assertEquals(400,response.statusCode());continue;}
            assertEquals(gender,data(response).at("/escort/gender").asText());
            var filter=data(request("GET","/v1/catalog/escorts?clubId=official&gameId=delta&gender=female",null,Map.of()));
            assertEquals(gender.equals("female"),filter.valueStream().anyMatch(v->v.get("id").asText().equals(member.actor.playerId())));
        }
        assertEquals(400,request("GET","/v1/catalog/escorts?gender=bad",null,Map.of()).statusCode());
        closure.deleteUser(operator,fan.actor.id(),map("confirm",true));
        assertEquals(0,data(request("GET",route,null,bearer(member))).required("following").asInt());
    }

    @Test void firstApplicationGenderPersistsAcrossClubsAndSelfIsVisibleOnlyForBrowsing() throws Exception {
        var member=user();
        String id=member.actor.playerId(),path="/v1/catalog/escorts";
        var input=map("clubId","000001","clubName","君茂电竞","memberNickname","成员"+member.phone,
                "memberPhone",member.phone,"serviceType","hourly","gameIds",List.of("delta"),"gender","invalid");
        assertEquals(400,assertThrows(ApiException.class,()->catalog.apply(member.actor,input)).status);
        input.put("gender","female");
        String application=(String)catalog.apply(member.actor,input).get("id");
        catalog.review(operator,application,map("status","assessment"));
        catalog.review(operator,application,map("status","approved","score",88));
        var headers=bearer(member);
        assertEquals("female",data(request("GET",path+"/"+id,null,headers)).required("gender").asText());
        String scope=path+"?clubId=official&gameId=delta";
        assertTrue(data(request("GET",scope+"&gender=female",null,headers)).valueStream().anyMatch(p->id.equals(p.path("id").asText())));
        for(String url:List.of(path,scope+"&gender=male",scope+"&serviceType=hourly")){
            assertFalse(data(request("GET",url,null,headers)).valueStream().anyMatch(p->id.equals(p.path("id").asText())));
        }
        var more=map("clubId","000001","clubName","君茂电竞","serviceType","escort","gameIds",List.of("delta"),"gender","male");
        assertEquals(409,assertThrows(ApiException.class,()->catalog.apply(member.actor,more)).status);
        more.remove("gender");
        catalog.apply(member.actor,more);
        assertEquals("female",data(request("GET",path+"/"+id,null,headers)).required("gender").asText());
        assertEquals(200,request("PATCH","/v1/account/profile",map("expectedUserId",member.actor.id(),"escort",map("gender","male")),headers).statusCode());
        assertTrue(data(request("GET",scope+"&gender=male",null,headers)).valueStream().anyMatch(p->id.equals(p.path("id").asText())));
        assertFalse(data(request("GET",scope+"&gender=female",null,headers)).valueStream().anyMatch(p->id.equals(p.path("id").asText())));
    }

    @Autowired ClubBannerService banners;
    @Test void clubBannerScopeSixSlotsAndPublicImages() throws Exception {
        var member=qualified("escort");
        var buyer=rawUser();
        String username="banner_"+unique();
        registerClub(map("username",username,"ownerName","主理人","password",PASSWORD,"name","轮播测试"+unique()));
        var club=authDb.staffByUsername(username).clubId;
        clubs.change(operator,club,map("status","active","platformBps",500));
        var manager=new Actor("b"+unique(),"主理人","admin",null,"","staff",false,club);
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var headers=cookieHeaders(login,true);
        var finance=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of()),true);
        String admin="/v1/admin/club-banners",path="/v1/catalog/clubs/official/banners";
        var out=new java.io.ByteArrayOutputStream();
        var img=new java.awt.image.BufferedImage(480,180,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var random=new Random(3);
        for(int i=0;i<img.getWidth();i++)for(int j=0;j<img.getHeight();j++)img.setRGB(i,j,random.nextInt());
        javax.imageio.ImageIO.write(img,"JPEG",out);
        String jpeg="data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(out.toByteArray());
        assertTrue(jpeg.length()>65_536);
        var ad=map("clubId","official","kind","member","positionNo",1,"playerId",member.actor.playerId(),"cover",jpeg);
        assertEquals(403,request("GET",admin,null,bearer(buyer)).statusCode());
        assertEquals(403,request("POST",admin,ad,finance).statusCode());
        assertEquals(404,assertThrows(ApiException.class,()->banners.save(manager,ad)).status);
        ad.put("clubId",club);
        assertEquals(400,assertThrows(ApiException.class,()->banners.save(manager,ad)).status);
        ad.put("clubId","official");
        assertEquals(400,request("POST",admin,map("clubId","official","positionNo",1,"kind","activity","cover",jpeg),headers).statusCode());
        assertEquals(400,request("POST",admin,map("clubId","official","positionNo",1,"kind","activity","cover","bad","activity",jpeg),headers).statusCode());
        try{
            assertEquals(200,request("POST",admin,ad,headers).statusCode());
            var saved=data(request("GET",path,null,Map.of()));
            assertEquals(member.actor.playerId(),saved.at("/0/playerId").asText());
            assertEquals(saved,data(request("GET",path,null,bearer(member))));
            assertEquals("male",data(request("GET","/v1/catalog/escorts/"+member.actor.playerId(),null,bearer(member))).required("gender").asText());
            String first=saved.at("/0/id").asText();
            assertEquals(404,assertThrows(ApiException.class,()->banners.remove(manager,first)).status);
            assertEquals(409,request("POST",admin,ad,headers).statusCode());
            for(int n=2;n<=7;n++){
                var activity=map("clubId","official","positionNo",n,"kind","activity","cover",jpeg,"activity",jpeg);
                assertEquals(n==7?400:200,request("POST",admin,activity,headers).statusCode());
            }
            var list=data(request("GET",path,null,Map.of()));
            assertEquals(6,list.size());
            String activityId=list.at("/1/id").asText();
            assertFalse(list.get(1).has("activityJpeg"));
            assertEquals("image/jpeg",request("GET",path+"/"+activityId+"/activity",null,Map.of()).headers().firstValue("Content-Type").orElseThrow());
            assertEquals(404,request("GET",path+"/"+first+"/activity",null,Map.of()).statusCode());
            assertEquals(404,request("GET","/v1/catalog/clubs/"+club+"/banners/"+activityId+"/cover",null,Map.of()).statusCode());
            var edit=map("clubId","official","positionNo",2,"expectedId",activityId,"kind","activity","cover",jpeg);
            assertEquals(200,request("POST",admin,edit,headers).statusCode());
            assertEquals(404,request("GET",path+"/"+activityId+"/activity",null,Map.of()).statusCode());
            assertEquals(409,request("POST",admin,edit,headers).statusCode());
            jdbc.update("DELETE FROM service_qualification WHERE player_id=?",member.actor.playerId());
            assertEquals(5,data(request("GET",path,null,Map.of())).size());
            assertEquals(404,request("GET",path+"/"+first+"/cover",null,Map.of()).statusCode());
            assertEquals(200,request("DELETE",admin+"/"+first,null,headers).statusCode());
        }finally{jdbc.update("DELETE FROM club_banner WHERE club_id='official'");}
    }

    @Test void clubApplicationBelongsToGuestStaffPortalOnly() throws Exception {
        var oldUser=user();
        assertEquals(403,request("POST",APPLY_CLUB,Map.of(),bearer(oldUser)).statusCode());
        assertEquals(403,request("POST",APPLY_CLUB,Map.of(),Map.of()).statusCode());
        assertEquals(403,request("POST",APPLY_CLUB,Map.of(),Map.of("X-Client-Type","h5","Origin","http://127.0.0.1:4180","X-Session-Audience","user")).statusCode());
        assertEquals(401,request("GET",APPLY_CLUB,null,GUEST).statusCode());
        assertEquals(404,request("POST","/v1/club-applications",Map.of(),bearer(oldUser)).statusCode());
        assertEquals(404,request("GET","/v1/club-applications",null,bearer(oldUser)).statusCode());
        assertEquals(400,request("POST",APPLY_CLUB,map("role","admin","clubId","official"),GUEST).statusCode());
        assertEquals(404,request("POST",APPLY_CLUB+"/status",map("receipt",Crypto.token()),GUEST).statusCode());
    }

    @Test void clubPayoutDetailsAndDefaultCommissionHaveSeparatePermissions() throws Exception {
        String username="payout_"+unique(),name="收款测试"+unique();
        var body=map("name",name,"username",username,"ownerName","主理人","password",PASSWORD,"defaultCommissionBps",2400);
        assertEquals(400,request("POST",APPLY_CLUB,body,GUEST).statusCode());
        body.put("bankCard","6222020000000000");
        assertEquals(400,request("POST",APPLY_CLUB,body,GUEST).statusCode());
        body.put("bankName","测试银行");body.put("bankHolder","测试收款人");
        var image=new java.awt.image.BufferedImage(64,64,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var png=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"PNG",png);
        String qr="data:image/png;base64,"+Base64.getEncoder().encodeToString(png.toByteArray());
        body.put("wechatQr",qr);body.put("alipayQr",qr);
        assertEquals(200,request("POST",APPLY_CLUB,body,GUEST).statusCode());
        String clubId=authDb.staffByUsername(username).clubId;
        clubs.change(operator,clubId,map("status","active","platformBps",500));
        var officialHeaders=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of()),true);
        var clubHeaders=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",username,"password",PASSWORD),Map.of()),true);
        String payout="/v1/admin/clubs/"+clubId+"/payout",defaults="/v1/admin/club-default-commission";
        assertEquals(403,request("GET",payout,null,clubHeaders).statusCode());
        assertEquals(403,request("PATCH",payout,map("bankName","测试"),clubHeaders).statusCode());
        var details=data(request("GET",payout,null,officialHeaders));
        assertEquals("6222020000000000",details.path("bankCard").asText());
        assertTrue(details.path("wechatQr").asText().startsWith("data:image/jpeg;base64,"));
        assertTrue(details.path("alipayQr").asText().startsWith("data:image/jpeg;base64,"));
        var list=request("GET","/v1/admin/clubs",null,officialHeaders);
        assertEquals(200,list.statusCode());
        assertFalse(list.body().contains("6222020000000000"));
        assertFalse(list.body().contains("data:image/"));
        assertNotEquals("6222020000000000",jdbc.queryForObject("SELECT bank_card FROM operating_club WHERE id=?",String.class,clubId));
        assertEquals(2400,data(request("GET",defaults,null,clubHeaders)).path("defaultCommissionBps").asInt());
        assertEquals(200,request("PATCH",defaults,map("defaultCommissionBps",2700),clubHeaders).statusCode());
        assertEquals(2700,data(request("GET",defaults,null,clubHeaders)).path("defaultCommissionBps").asInt());
        assertEquals(200,data(request("GET",defaults,null,clubHeaders)).path("referralBps").asInt());
        assertEquals(409,request("PATCH",defaults,map("defaultCommissionBps",100,"referralBps",101),clubHeaders).statusCode());
        for (int rate : List.of(400,9500,0))
            assertEquals(200,request("PATCH",defaults,map("defaultCommissionBps",rate,"referralBps",Math.min(rate,200)),clubHeaders).statusCode());
        assertEquals(409,request("PATCH",defaults,map("defaultCommissionBps",9501),clubHeaders).statusCode());
        assertEquals(0,data(request("GET",defaults,null,clubHeaders)).path("defaultCommissionBps").asInt());
        assertEquals(403,request("PATCH","/v1/admin/clubs/"+clubId,map("selfOperated",true),clubHeaders).statusCode());
        assertEquals(200,request("PATCH","/v1/admin/clubs/"+clubId,map("selfOperated",true),officialHeaders).statusCode());
        assertTrue(clubs.list(operator).stream().anyMatch(c->c.id.equals(clubId)&&c.selfOperated));
        assertEquals(403,request("GET","/v1/admin/clubs",null,clubHeaders).statusCode());
        assertEquals(403,request("PATCH","/v1/admin/clubs/"+clubId,map("selfOperated",false),clubHeaders).statusCode());
        assertEquals(200,request("PATCH","/v1/admin/clubs/"+clubId,map("selfOperated",false),officialHeaders).statusCode());
        assertEquals(200,request("PATCH",payout,map("wechatQr",details.path("wechatQr").asText()),officialHeaders).statusCode());
        var changed=data(request("GET",payout,null,officialHeaders));
        assertTrue(changed.path("bankCard").isNull()||changed.path("bankCard").isMissingNode());
        assertTrue(changed.path("alipayQr").isNull()||changed.path("alipayQr").isMissingNode());
        assertEquals(details.path("wechatQr").asText(),changed.path("wechatQr").asText());
        clubs.change(operator,clubId,map("status","removed"));
    }

    @Test void officialClubManagementRemainsAvailableWhenOperationsArePaused() throws Exception {
        var original=clubDb.find("official");
        var originalPayout=clubDb.payout("official");
        assertEquals("active",original.status);
        assertTrue(original.selfOperated);
        assertNotNull(original.platformBps);
        var login=staffAccount("admin");
        String route="/v1/admin/clubs/official",payoutRoute=route+"/payout";
        var headers=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",login,"password",PASSWORD),Map.of()),true);
        try {
            assertEquals(200,request("PATCH",route,map("status","paused"),headers).statusCode());
            assertEquals("paused",clubDb.find("official").status);
            assertTrue(catalog.publicClubs().stream().noneMatch(c->c.id.equals("official")));
            assertTrue(catalog.products().stream().noneMatch(p->p.clubId.equals("official")));
            assertEquals(409,assertThrows(ApiException.class,()->catalog.activeClub("official")).status);
            var pausedLogin=request("POST","/v1/auth/staff/login",map("username",login,"password",PASSWORD),Map.of());
            assertEquals(200,pausedLogin.statusCode());
            var pausedHeaders=cookieHeaders(pausedLogin,true);
            assertEquals(200,request("GET","/v1/admin/clubs",null,pausedHeaders).statusCode());
            assertEquals(403,request("PATCH",route,map("status","removed"),pausedHeaders).statusCode());

            var image=new java.awt.image.BufferedImage(64,64,java.awt.image.BufferedImage.TYPE_INT_RGB);
            var png=new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image,"PNG",png);
            String qr="data:image/png;base64,"+Base64.getEncoder().encodeToString(png.toByteArray());
            assertEquals(200,request("PATCH",payoutRoute,map("bankName","测试银行","bankHolder","测试户名","bankCard","6222020000000000","wechatQr",qr,"alipayQr",qr),pausedHeaders).statusCode());
            var details=data(request("GET",payoutRoute,null,pausedHeaders));
            assertEquals("6222020000000000",details.path("bankCard").asText());
            assertTrue(details.path("wechatQr").asText().startsWith("data:image/jpeg;base64,"));
            assertTrue(details.path("alipayQr").asText().startsWith("data:image/jpeg;base64,"));
            assertEquals(200,request("PATCH",route,map("selfOperated",false),pausedHeaders).statusCode());
            assertFalse(clubDb.find("official").selfOperated);
            assertEquals(200,request("PATCH",route,map("selfOperated",true),pausedHeaders).statusCode());
            assertTrue(clubDb.find("official").selfOperated);

            // Allow an explicit non-zero rate regardless of the older fixture members' rates.
            // The whole test-rate change and the fixture modifications are rolled back together.
            new TransactionTemplate(transactions).executeWithoutResult(tx->{
                jdbc.update("UPDATE service_profile SET commission_bps=0 WHERE id IN (SELECT player_id FROM service_qualification WHERE club_id='official')");
                int rate=original.platformBps==0?original.defaultCommissionBps:0;
                assertNotEquals(original.platformBps,rate);
                var changeRate=map("platformBps",rate,"expectedPlatformBps",original.platformBps);
                clubs.change(operator,"official",changeRate);
                assertEquals(rate,clubDb.find("official").platformBps);
                assertEquals(409,assertThrows(ApiException.class,()->clubs.change(operator,"official",changeRate)).status);
                tx.setRollbackOnly();
            });
            assertEquals(original.platformBps,clubDb.find("official").platformBps);
            assertEquals(200,request("PATCH",route,map("status","active"),pausedHeaders).statusCode());
            assertTrue(catalog.publicClubs().stream().anyMatch(c->c.id.equals("official")));
        } finally {
            // Tests share the fixture database. Restore the official settings for other cases.
            clubDb.updatePayout("official",originalPayout,original.updatedAt);
            clubDb.selfOperated("official",original.selfOperated,original.updatedAt);
            clubDb.change("official",original.status,original.updatedAt);
        }
    }

    @Test void independentRatesAllowZeroClubCommissionAndLockPlatformAtCreation() {
        String username="split_"+unique(),name="独立抽佣"+unique();
        registerClub(map("name",name,"username",username,"ownerName","主理人","password",PASSWORD,"defaultCommissionBps",0));
        var staff=authDb.staffByUsername(username);
        String clubId=staff.clubId;
        clubs.change(operator,clubId,map("status","active","platformBps",500));
        Actor manager=auth.authenticate(auth.staffLogin(username,PASSWORD,"192.0.2.212").token(),"staff",false);
        User member=qualified("escort"),buyer=user();
        String pid=member.actor.playerId();
        var application=catalog.apply(member.actor,map("clubId",staff.clubNo,"clubName",name,"serviceType","escort","gameIds",List.of("delta")));
        catalog.review(manager,(String)application.get("id"),map("status","assessment"));
        catalog.review(manager,(String)application.get("id"),map("status","approved","score",90));
        assertEquals(0,profiles.certificate(pid,clubId,"escort","delta").commissionBps);
        clubs.change(operator,clubId,map("expectedPlatformBps",500,"platformBps",1200));
        catalog.updateProfile(manager,pid,map("available",true,"commissionBps",8800));
        assertEquals(409,assertThrows(ApiException.class,()->catalog.updateProfile(manager,pid,map("commissionBps",8801))).status);
        assertEquals(409,assertThrows(ApiException.class,()->clubs.change(operator,clubId,map("expectedPlatformBps",1200,"platformBps",1201))).status);
        catalog.updateProfile(manager,pid,map("commissionBps",0));
        var product=catalog.createProduct(manager,map("playCategory","团队协作","gameId","delta","serviceType","escort","title","独立抽佣服务","price",10000));
        catalog.updateProduct(manager,product.id,map("active",true));
        var input=map("productId",product.id,"gameId","delta","serviceType","escort","region","国服","contactPhone",buyer.phone,"quantity",1);
        var created=orders.create(webActor(buyer.actor),input,unique());
        assertEquals(8800,created.get("earnings"));
        String id=(String)created.get("id");
        clubs.change(operator,clubId,map("expectedPlatformBps",1200,"platformBps",1500));
        Order saved=orderDb.order(id);
        assertTrue(saved.independentCommission);
        assertEquals(1200,saved.platformBps);
        paid(buyer,saved);
        var offer=orders.list(member.actor,Map.of("scope","hall")).stream().filter(v->id.equals(v.get("id"))).findFirst().orElseThrow();
        assertEquals(8800,offer.get("earnings"));
        var accepted=orders.act(member.actor,id,"accept",Map.of());
        assertEquals(8800,((Member)((List<?>)accepted.get("team")).getFirst()).earnings);
        assertFalse(accepted.containsKey("platformBps"));
        catalog.updateProfile(manager,pid,map("commissionBps",2000));
        orders.act(member.actor,id,"start",Map.of());
        orders.act(member.actor,id,"finish",map("taskCompleted",true));
        orders.act(buyer.actor,id,"confirm",Map.of());
        assertEquals(8800,ledgerDb.income(id,pid).amount);
        input.put("playerId",pid);
        assertEquals(6500,orders.create(webActor(buyer.actor),input,unique()).get("earnings"));
    }

    @Test void partnerClubMayPayMemberIndependentlyBeforePlatformSettlement() throws Exception {
        String username="service_"+unique(),name="服务结算"+unique();
        registerClub(map("name",name,"username",username,"ownerName","主理人","password",PASSWORD,"defaultCommissionBps",2400));
        var staffRow=authDb.staffByUsername(username);
        String clubId=staffRow.clubId;
        clubs.change(operator,clubId,map("status","active","platformBps",500));
        Actor manager=auth.authenticate(auth.staffLogin(username,PASSWORD,"192.0.2.212").token(),"staff",false);
        allowImmediateWithdrawals(manager);
        var member=qualified("escort");
        var application=catalog.apply(member.actor,map("clubId",staffRow.clubNo,"clubName",name,"serviceType","escort","gameIds",List.of("delta")));
        catalog.review(manager,(String)application.get("id"),map("status","assessment"));
        catalog.review(manager,(String)application.get("id"),map("status","approved","score",90));
        catalog.updateProfile(manager,member.actor.playerId(),map("available",true));
        assertEquals(2400,profiles.certificate(member.actor.playerId(),clubId,"escort","delta").commissionBps);
        var item=catalog.createProduct(manager,map("playCategory","团队协作","gameId","delta","serviceType","escort","title","俱乐部服务","price",10000));
        catalog.updateProduct(manager,item.id,map("active",true));
        var buyer=user();
        String oid=(String)orders.create(webActor(buyer.actor),map("productId",item.id,"gameId","delta","serviceType","escort","region","国服","contactPhone",buyer.phone,"quantity",1),unique()).get("id");
        var payment=paid(buyer,orderDb.order(oid));
        // Model a verified H5 capture in the isolated database, using the local gateway receipt.
        jdbc.update("UPDATE payment_attempt SET channel='wechat' WHERE id=?",payment.id);
        orders.act(member.actor,oid,"accept",Map.of());
        orders.act(member.actor,oid,"start",Map.of());
        orders.act(member.actor,oid,"finish",map("taskCompleted",true));
        orders.act(buyer.actor,oid,"confirm",Map.of());
        var adminHeaders=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of()),true);
        var clubHeaders=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",username,"password",PASSWORD),Map.of()),true);
        String report="/v1/admin/clubs/reports/revenue",settle=report+"/batch-settle";
        LocalDate finishedDate=Instant.ofEpochMilli(orderDb.order(oid).finishedAt).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
        LocalDate createdDate=Instant.ofEpochMilli(orderDb.order(oid).createdAt).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
        String placed="?startDate="+createdDate+"&endDate="+createdDate;
        String completed="?startDate="+finishedDate+"&endDate="+finishedDate;
        String later="?startDate="+finishedDate.plusDays(1);
        String clubOrders="/v1/admin/orders",allOrders="/v1/admin/clubs/reports/orders";
        assertEquals(1,data(request("GET",clubOrders+placed+"&query="+oid,null,clubHeaders)).path("totalCount").asInt());
        assertEquals(0,data(request("GET",clubOrders+placed+"&query="+oid,null,adminHeaders)).path("totalCount").asInt());
        assertEquals(403,request("GET",clubOrders+placed,null,bearer(buyer)).statusCode());
        assertEquals(1,data(request("GET",allOrders+placed+"&q="+oid,null,adminHeaders)).path("totalCount").asInt());
        assertEquals(0,data(request("GET",allOrders+later+"&q="+oid,null,adminHeaders)).path("totalCount").asInt());
        assertEquals(2400,data(request("GET",report+completed+"&clubId="+clubId,null,adminHeaders)).path("totals").path("clubProfit").asInt());
        assertEquals(0,data(request("GET",report+later+"&clubId="+clubId,null,adminHeaders)).path("totalCount").asInt());
        assertEquals(2400,data(request("GET","/v1/admin/wallet/overview"+completed,null,clubHeaders)).path("platform").path("profit").asInt());
        assertEquals(0,data(request("GET","/v1/admin/wallet/overview"+later,null,clubHeaders)).path("members").path("totalCount").asInt());
        assertEquals(0,data(request("GET","/v1/admin/wallet/revenue"+later,null,clubHeaders)).path("totalCount").asInt());
        for(String endpoint:List.of(clubOrders,allOrders,report,"/v1/admin/wallet/overview","/v1/admin/wallet/revenue"))
            assertEquals(400,request("GET",endpoint+"?startDate=2026-12-20&endDate=2026-12-19",null,adminHeaders).statusCode(),endpoint);
        String scope="?clubId="+clubId+"&q="+oid+"&cutoffDate=";
        assertEquals(0,data(request("GET",report+scope+finishedDate.minusDays(1),null,adminHeaders)).path("totalCount").asInt());
        var before=data(request("GET",report+scope+finishedDate,null,adminHeaders)).path("items").get(0);
        assertEquals(500,before.path("platformProfit").asInt());
        assertEquals(9500,before.path("clubUnsettled").asInt());
        assertEquals(7100,before.path("memberCost").asInt());
        assertEquals(2400,before.path("clubProfit").asInt());
        assertEquals(7100,available(member));
        assertThrows(ApiException.class,()->clubs.change(operator,clubId,map("status","removed")));
        var webMember=auth.passwordLogin(member.phone,PASSWORD,"192.0.2.42",false);
        User walletMember=new User(auth.authenticate(webMember.token(),"user",false),webMember.token(),member.phone);
        bind(walletMember);
        assertThrows(ApiException.class,()->wallets.withdraw(walletMember.actor,map("amount",7100,"password",PASSWORD,"clubId","official"),unique()));
        String withdrawal=(String)wallets.withdraw(walletMember.actor,map("amount",7100,"password",PASSWORD,"clubId",clubId),unique()).get("id");
        assertThrows(ApiException.class,()->wallets.action(finance(),withdrawal,"paid",Map.of()));
        assertEquals("paid",wallets.action(manager,withdrawal,"paid",Map.of()).get("status"));
        // Paying the member from club funds neither decreases nor confirms the platform's payable.
        var afterMember=data(request("GET",report+"?clubId="+clubId+"&q="+oid,null,adminHeaders)).path("items").get(0);
        assertEquals(9500,afterMember.path("clubUnsettled").asInt());
        assertEquals(0,afterMember.path("clubSettled").asInt());
        assertThrows(ApiException.class,()->clubs.change(operator,clubId,map("status","removed")));
        var receipt=map("clubId",clubId,"cutoffDate",finishedDate.toString(),"orders",List.of(map("orderId",oid,"amount",9500)),
            "reference","fixture-"+unique(),"requestId",unique());
        assertEquals(403,request("POST",settle,receipt,clubHeaders).statusCode());
        assertEquals(409,request("POST",settle,map("clubId",clubId,"cutoffDate",finishedDate.toString(),"orders",List.of(map("orderId",oid,"amount",2400)),
            "requestId",unique()),adminHeaders).statusCode());
        var paidBatch=request("POST",settle,receipt,adminHeaders);
        assertEquals(200,paidBatch.statusCode());
        assertEquals(9500,data(paidBatch).path("amount").asInt());
        assertEquals(data(paidBatch),data(request("POST",settle,receipt,adminHeaders)));
        var after=data(request("GET",report+"?clubId="+clubId+"&q="+oid,null,adminHeaders)).path("items").get(0);
        assertEquals(0,after.path("clubUnsettled").asInt());
        assertEquals(9500,after.path("clubSettled").asInt());
        assertEquals(0,available(walletMember));
        clubs.change(operator,clubId,map("status","removed"));
    }

    @Test void declinedClubCanCorrectAndReapplyWithoutReusingCredentials() {
        String login="candidate_"+unique();
        var body=map("name","申请"+unique(),"ownerName","测试主理人","username",login,"password",PASSWORD);
        var first=registerClub(body);
        String id=authDb.staffByUsername(login).clubId;
        assertThrows(ApiException.class,()->registerClub(body));
        clubs.change(operator,id,map("status","rejected"));
        assertNull(authDb.staffByUsername(login));
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("status","active","platformBps",500)));
        var second=registerClub(body);
        String next=authDb.staffByUsername(login).clubId;
        assertNotEquals(id,next);
        assertEquals("rejected",clubs.progress(map("receipt",first.get("receipt"))).get("status"));
        assertEquals("pending",clubs.progress(map("receipt",second.get("receipt"))).get("status"));
        assertTrue(authDb.staffByUsername(login).disabled);
        clubs.change(operator,next,map("status","rejected"));
    }

    @Test void simultaneousRegistrationsReceiveDistinctNumbers() throws Exception {
        var start=new CountDownLatch(1);
        var numbers=new HashSet<String>();
        try(var workers=Executors.newFixedThreadPool(3)){
            var jobs=new ArrayList<Future<String>>();
            for(int i=0;i<3;i++)jobs.add(workers.submit(()->{
                String user="c_"+unique();
                start.await();
                registerClub(map("name","并发"+unique(),"username",user,"ownerName","主理人","password",PASSWORD));
                var staff=authDb.staffByUsername(user);
                clubs.change(operator,staff.clubId,map("status","rejected"));
                return staff.clubNo;
            }));
            start.countDown();
            for(var job:jobs){
                String number=job.get(20,TimeUnit.SECONDS);
                assertTrue(number.matches("[0-9]{6}"));
                assertNotEquals(0,Integer.parseInt(number)%111111);
                assertTrue(numbers.add(number));
            }
        }
    }

    @Test void pendingClubsRatesAndExplicitApplicationsUseSeparateClubScopes() {
        String name="联动"+unique(),login="p_"+unique(),otherLogin="p_"+unique();
        int before=(int)admin.dashboard(operator).get("pendingClubs");
        registerClub(map("name",name,"username",login,"ownerName","主理人","password",PASSWORD));
        assertEquals(before+1,admin.dashboard(operator).get("pendingClubs"));
        assertEquals(409,assertThrows(ApiException.class,()->registerClub(map("name"," "+name.toUpperCase(java.util.Locale.ROOT)+" ","username",otherLogin,"ownerName","新主理人","password",PASSWORD))).status);
        assertThrows(ApiException.class,()->registerClub(map("name","君茂电竞","username",otherLogin,"ownerName","新主理人","password",PASSWORD)));
        String id=authDb.staffByUsername(login).clubId;
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("platformBps",345,"expectedPlatformBps",0)));
        clubs.change(operator,id,map("status","active","platformBps",0));
        assertEquals(before,admin.dashboard(operator).get("pendingClubs"));
        Actor manager=auth.authenticate(auth.staffLogin(login,PASSWORD,"192.0.2.212").token(),"staff",false);
        registerClub(map("name","新"+name,"username",otherLogin,"ownerName","新主理人","password",PASSWORD));
        String second=authDb.staffByUsername(otherLogin).clubId;
        assertEquals(0,admin.dashboard(manager).get("pendingClubs"));
        clubs.change(operator,second,map("status","active","platformBps",500));
        var adjust=map("platformBps",345,"expectedPlatformBps",0);
        assertEquals(403,assertThrows(ApiException.class,()->clubs.change(manager,id,adjust)).status);
        assertEquals(403,assertThrows(ApiException.class,()->clubs.change(manager,"official",adjust)).status);
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("platformBps",10001,"expectedPlatformBps",0)));
        clubs.change(operator,id,adjust);
        assertEquals(409,assertThrows(ApiException.class,()->clubs.change(operator,id,adjust)).status);
        clubs.change(operator,id,map("status","paused"));
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("platformBps",10000,"expectedPlatformBps",345)));
        clubs.change(operator,id,map("platformBps",1500,"expectedPlatformBps",345));
        assertTrue(clubs.list(operator).stream().anyMatch(c->c.id.equals(id)&&c.platformBps==1500&&"paused".equals(c.status)));
        clubs.change(operator,id,map("status","active"));

        var u=user();
        String publicId=authDb.staffByUsername(login).clubNo;
        assertTrue(publicId.matches("[0-9]{6}"));
        assertEquals(publicId,auth.current(manager).get("clubNo"));
        assertEquals("000001",profiles.officialClub().clubNo);
        assertEquals(id,profiles.activeClubId(publicId));
        assertThrows(ApiException.class,()->catalog.apply(u.actor,map("clubId",publicId,"gameIds",List.of("lol"),"serviceType","hourly")));
        var input=map("clubId",publicId,"clubName","不匹配","gameIds",List.of("lol"),"serviceType","hourly",
            "memberNickname","成员"+u.phone,"memberPhone",u.phone);
        assertThrows(ApiException.class,()->catalog.apply(u.actor,input));
        assertTrue(catalog.applications(u.actor).isEmpty());
        input.put("clubName",name);
        var primary=catalog.apply(u.actor,input);
        assertEquals(id,primary.get("clubId"));
        assertEquals(1,catalog.applications(u.actor).size());
        assertEquals(1,catalog.applications(manager).size());
        assertTrue(catalog.applications(operator).stream().noneMatch(a->u.actor.id().equals(a.get("userId"))));
        assertThrows(ApiException.class,()->catalog.apply(u.actor,input));
        String secondNumber=authDb.staffByUsername(otherLogin).clubNo;
        catalog.apply(u.actor,map("clubId",secondNumber,"clubName","新"+name,"gameIds",List.of("lol"),"serviceType","hourly"));
        assertEquals(2,catalog.applications(u.actor).size());
        var missingClub=map("gameIds",List.of("lol"),"serviceType","hourly");
        assertEquals(400,assertThrows(ApiException.class,()->catalog.apply(u.actor,missingClub)).status);
        assertTrue(catalog.applications(operator).stream().noneMatch(a->u.actor.id().equals(a.get("userId"))));
        var official=catalog.apply(u.actor,map("clubId","000001","clubName","君茂电竞","gameIds",List.of("lol"),"serviceType","hourly"));
        assertEquals("official",official.get("clubId"));
        assertEquals("君茂电竞",official.get("clubName"));
        assertEquals(3,catalog.applications(u.actor).size());
        clubs.change(operator,id,map("status","removed"));
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("platformBps",300,"expectedPlatformBps",1500)));
        clubs.change(operator,second,map("status","removed"));
    }

    @Test void platformShareCardPublishesOnlyPublicFieldsAndKeepsCoverOnTitleEdit() throws Exception {
        String admin="/v1/admin/share", path="/v1/catalog/share";
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var platform=cookieHeaders(login,true);
        var finance=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of()),true);
        var state=data(request("GET",admin,null,platform));
        String original="君茂竞技 · 好游戏，一起出发";
        int version=state.required("revision").asInt();
        assertEquals(original,state.required("title").asText());
        assertEquals("",state.required("imageUrl").asText());
        var input=map("title","一起组局","expectedRevision",version);
        assertEquals(401,request("GET",admin,null,Map.of()).statusCode());
        for(var denied:List.of(finance,bearer(user()))){
            assertEquals(403,request("GET",admin,null,denied).statusCode());
            assertEquals(403,request("PATCH",admin,input,denied).statusCode());
        }
        assertEquals(403,request("PATCH",admin,input,cookieHeaders(login,false)).statusCode());
        for(String title:List.of("  ","超".repeat(65),"两\n行","代练")){
            assertEquals(400,request("PATCH",admin,map("title",title,"expectedRevision",version),platform).statusCode());
        }
        for(String url:List.of("/v1/admin/users","http://media.example.org/a.jpg","https://a@media.example.org/a.jpg","data:image/png;base64,a","javascript:alert(1)")){
            assertEquals(400,request("PATCH",admin,map("title","组局","imageUrl",url,"expectedRevision",version),platform).statusCode());
        }
        input.put("cover","bad");
        assertEquals(400,request("PATCH",admin,input,platform).statusCode());
        var out=new java.io.ByteArrayOutputStream();
        var image=new java.awt.image.BufferedImage(500,400,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var random=new Random(4);
        for(int x=0;x<500;x++)for(int y=0;y<400;y++)image.setRGB(x,y,random.nextInt());
        javax.imageio.ImageIO.write(image,"JPEG",out);
        assertTrue(out.size()>65_536);
        input.put("cover","data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(out.toByteArray()));
        try {
            var result=request("PATCH",admin,input,platform);
            assertEquals(200,result.statusCode(),result.body());
            String cover=data(result).required("imageUrl").asText();
            assertEquals(path+"/cover?v="+(version+1),cover);
            assertEquals(409,request("PATCH",admin,map("title","旧版本","expectedRevision",version),platform).statusCode());
            var edit=map("title","  君茂一起玩  ","expectedRevision",version+1);
            assertEquals(200,request("PATCH",admin,edit,platform).statusCode());
            var card=data(request("GET",path,null,Map.of()));
            assertEquals(2,card.size());
            assertEquals("君茂一起玩",card.required("title").asText());
            assertEquals(cover,card.required("imageUrl").asText());
            var get=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+cover)).GET().build();
            var bytes=HttpClient.newHttpClient().send(get,HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200,bytes.statusCode());
            assertEquals("image/jpeg",bytes.headers().firstValue("Content-Type").orElse(""));
            assertEquals(500,javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes.body())).getWidth());
            String link="https://cdn.example.org/card.png?v=3";
            assertEquals(200,request("PATCH",admin,map("title","组局","expectedRevision",version+2,"imageUrl",link),platform).statusCode());
            assertEquals(link,data(request("GET",path,null,Map.of())).required("imageUrl").asText());
            assertEquals(404,request("GET",cover,null,Map.of()).statusCode());
        } finally {
            int current=data(request("GET",admin,null,platform)).required("revision").asInt();
            assertEquals(200,request("PATCH",admin,map("title",original,"imageUrl","","expectedRevision",current),platform).statusCode());
        }
        assertEquals("",data(request("GET",path,null,Map.of())).required("imageUrl").asText());
    }

    @Test void iosSwitchAppliesOnlyToNewMiniOrdersAndRequiresOfficialAdmin() throws Exception {
        String path="/v1/admin/switches";
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var platform=cookieHeaders(login,true);
        var finance=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of()),true);
        var buyer=user();
        var headers=new HashMap<>(bearer(buyer));
        headers.put("X-Mini-Platform","ios");
        headers.put("Idempotency-Key",unique());
        var existing=create(buyer,"hourly",500);
        var input=map("productId",existing.productId,"gameId","delta","serviceType","hourly","region","国服","contactPhone",buyer.phone,"quantity",1);
        var state=data(request("GET",path,null,platform));
        assertTrue(state.path("miniIosOrderingEnabled").asBoolean());
        int revision=state.path("revision").asInt();
        var disable=map("miniIosOrderingEnabled",false,"expectedRevision",revision);
        assertEquals(401,request("GET",path,null,Map.of()).statusCode());
        for (var denied:List.of(finance,bearer(buyer))) {
            assertEquals(403,request("GET",path,null,denied).statusCode());
            assertEquals(403,request("PATCH",path,disable,denied).statusCode());
        }
        assertEquals(403,request("PATCH",path,disable,cookieHeaders(login,false)).statusCode());
        assertEquals(400,request("PATCH",path,map("miniIosOrderingEnabled","true","expectedRevision",revision),platform).statusCode());
        assertEquals(400,request("PATCH",path,map("miniIosOrderingEnabled",true,"expectedRevision",revision,"clubId","official"),platform).statusCode());
        var original=request("POST","/v1/orders",input,headers);
        assertEquals(200,original.statusCode());
        try {
            assertEquals(200,request("PATCH",path,disable,platform).statusCode());
            assertEquals(409,request("PATCH",path,disable,platform).statusCode());
            var publicState=data(request("GET","/v1/club",null,Map.of("X-Client-Type","mini-program")));
            assertFalse(publicState.path("miniIosOrderingEnabled").asBoolean(true));
            assertFalse(publicState.has("revision"));
            assertFalse(data(request("GET","/v1/club",null,Map.of())).has("miniIosOrderingEnabled"));
            assertEquals(data(original).path("id"),data(request("POST","/v1/orders",input,headers)).path("id"));
            headers.put("Idempotency-Key",unique());
            assertEquals(403,request("POST","/v1/orders",input,headers).statusCode());
            headers.remove("X-Mini-Platform");
            headers.put("User-Agent","Mozilla/5.0 (iPad; CPU OS 18_0) MicroMessenger");
            assertEquals(403,request("POST","/v1/orders",input,headers).statusCode());
            headers.remove("X-Client-Type");
            assertEquals(403,request("POST","/v1/orders",input,headers).statusCode());
            headers.put("X-Client-Type","mini-program");
            headers.put("User-Agent","Android MicroMessenger");
            assertEquals(200,request("POST","/v1/orders",input,headers).statusCode());
            assertDoesNotThrow(()->orders.create(webActor(buyer.actor),input,unique()));
        } finally {
            var restore=map("miniIosOrderingEnabled",true,"expectedRevision",revision+1);
            assertEquals(200,request("PATCH",path,restore,platform).statusCode());
        }
        headers.put("X-Mini-Platform","ios");
        headers.put("Idempotency-Key",unique());
        assertEquals(200,request("POST","/v1/orders",input,headers).statusCode());
    }

    @Test void publicServicesRejectBoostingWithoutBlockingProhibitionNotices() {
        String id=(String)catalog.createProduct(operator,map("playCategory","团队协作","gameId","delta","serviceType","hourly","title","组队体验","description","严禁代练、代打","price",500)).id;
        for(String text:List.of("接代练","账号代 打","招募打手","代-打上分")){
            assertEquals(400,assertThrows(ApiException.class,()->catalog.updateProduct(operator,id,map("description",text))).status);
            assertEquals(400,assertThrows(ApiException.class,()->catalog.createProduct(operator,map("playCategory","团队协作","gameId","delta","serviceType","hourly","title",text,"price",500))).status);
        }
        assertEquals("严禁代练、代打",profiles.lockProduct(id).description);
    }

    @Test void platformReportsUseScopedMembershipsAndFrozenNetRates() throws Exception {
        String username="report_"+unique(), name="报表俱乐部"+unique();
        registerClub(map("username",username,"ownerName","报表主理人","password",PASSWORD,"name",name));
        var account=authDb.staffByUsername(username);
        String id=account.clubId;
        clubs.change(operator,id,map("status","active","platformBps",500));
        Actor manager=auth.authenticate(auth.staffLogin(username,PASSWORD,"192.0.2.204").token(),"staff",false);
        var partner=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",username,"password",PASSWORD),Map.of()),true);
        var platform=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of()),true);
        var financeHeaders=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of()),true);
        assertEquals(403,request("GET","/v1/admin/switches",null,partner).statusCode());
        assertEquals(403,request("GET","/v1/admin/share",null,partner).statusCode());
        assertEquals(403,request("PATCH","/v1/admin/share",map("title","组局","expectedRevision",0),partner).statusCode());
        assertEquals(403,request("GET","/v1/admin/wallet/virtual-settlement",null,partner).statusCode());
        assertEquals(403,request("GET","/v1/admin/home-ranking/products",null,partner).statusCode());
        assertEquals(403,request("PATCH","/v1/admin/home-ranking/clubs",map("expectedRevision",0,"slots",Collections.nCopies(5,null)),partner).statusCode());
        assertEquals(403,request("PATCH","/v1/admin/switches",map("miniIosOrderingEnabled",false,"expectedRevision",0),partner).statusCode());
        String reports="/v1/admin/clubs/reports/",scope="?clubId="+id;
        for(String route:List.of("players","orders","revenue")){
            assertEquals(403,request("GET",reports+route+scope,null,partner).statusCode());
            assertEquals(403,request("GET",reports+route+scope,null,financeHeaders).statusCode());
        }
        assertEquals(400,request("GET",reports+"revenue?source=other",null,platform).statusCode());
        assertEquals(400,request("GET",reports+"orders?page=0",null,platform).statusCode());
        var worker=qualified("escort");
        for(String type:List.of("escort","hourly")){
            var app=catalog.apply(worker.actor,map("clubId",account.clubNo,"clubName",name,"serviceType",type,"gameIds",List.of("delta")));
            catalog.review(manager,(String)app.get("id"),map("status","assessment"));
            catalog.review(manager,(String)app.get("id"),map("status","approved","score",90));
        }
        catalog.updateProfile(manager,worker.actor.playerId(),map("available",true));
        var members=data(request("GET",reports+"players"+scope,null,platform));
        assertEquals(1,members.path("totalCount").asInt());
        var profile=members.path("items").get(0);
        assertTrue(profile.path("available").asBoolean()&&profile.path("hourly").asBoolean()&&profile.path("escort").asBoolean());
        assertEquals(account.clubNo,profile.path("clubNo").asText());
        assertFalse(profile.has("phone")||profile.has("userId"));
        var item=catalog.createProduct(manager,map("playCategory","团队协作","gameId","delta","title","报表服务","price",10000,"serviceType","escort"));
        catalog.updateProduct(manager,item.id,map("active",true));
        var buyer=user();
        var input=map("productId",item.id,"gameId","delta","region","国服","quantity",1,"serviceType","escort","contactPhone",buyer.phone);
        String key=unique();
        String oid=(String)orders.create(webActor(buyer.actor),input,key).get("id");
        clubs.change(operator,id,map("expectedPlatformBps",500,"platformBps",1000));
        assertEquals(oid,orders.create(webActor(buyer.actor),input,key).get("id"));
        assertEquals(500,orderDb.order(oid).platformBps);
        String oid2=(String)orders.create(webActor(buyer.actor),input,unique()).get("id");
        assertEquals(1000,orderDb.order(oid2).platformBps);
        var items=data(request("GET",reports+"orders"+scope+"&q="+oid,null,platform));
        assertEquals(1,items.path("totalCount").asInt());
        assertFalse(items.toString().contains(buyer.phone));
        assertEquals("unknown",items.path("items").get(0).path("source").asText());
        String earnings=reports+"revenue"+scope;
        assertEquals(0,data(request("GET",earnings,null,platform)).path("totalCount").asInt());
        // Synthetic receipts cover historical projections independently of live settlement eligibility.
        for(String orderId:List.of(oid,oid2)){
            String payment=unique();
            jdbc.update("""
                INSERT INTO payment_attempt(id,order_id,user_id,channel,request_key,amount,currency,status,transaction_id,merchant_id,created_at,updated_at)
                SELECT ?,id,boss_id,?,?,amount,'CNY','paid',?,'test-merchant',created_at,created_at FROM club_order WHERE id=?
                """,payment,orderId.equals(oid)?"wechat_native":"wechat_virtual",unique(),unique(),orderId);
            jdbc.update("UPDATE club_order SET status='completed',paid_at=created_at,finished_at=created_at,payment_id=? WHERE id=?",payment,orderId);
        }
        jdbc.update("UPDATE club_order SET refund_status='refunded',refund_amount=501,earnings=6650 WHERE id=?",oid2);
        var h5=data(request("GET",earnings+"&source=h5",null,platform));
        assertEquals(1,h5.path("totalCount").asInt());
        var row=h5.path("items").get(0);
        assertEquals(500,row.path("platformProfit").asLong());
        assertEquals(2000,row.path("clubProfit").asLong());
        assertEquals(7500,row.path("memberCost").asLong());
        assertEquals("h5",row.path("source").asText());
        var mini=data(request("GET",earnings+"&source=mini",null,platform)).path("items").get(0);
        assertEquals(10000,mini.path("amount").asLong());
        assertEquals(9499,mini.path("orderNet").asLong());
        assertEquals(949,mini.path("platformProfit").asLong());
        assertEquals(1900,mini.path("clubProfit").asLong());
        var own=data(request("GET","/v1/admin/wallet/revenue?clubId=official",null,partner));
        assertEquals(2,own.path("totalCount").asInt());
        for(var r:own.path("items")){
            assertEquals(id,r.path("clubId").asText());
            assertEquals(10000,r.path("amount").asLong());
        }
        assertTrue(own.findValues("platformProfit").isEmpty());
        assertTrue(own.findValues("platformBps").isEmpty());
        assertEquals(20000,own.path("totals").path("amount").asLong());
        assertEquals(19499,own.path("totals").path("orderNet").asLong());
        assertEquals(1449,data(request("GET",earnings,null,platform)).path("totals").path("platformProfit").asLong());
        assertEquals(3900,own.path("totals").path("clubProfit").asLong());
        assertTrue(data(request("GET",earnings+"&page=2",null,platform)).path("items").isEmpty());
        assertEquals(2,data(request("GET",reports+"revenue?q="+account.clubNo,null,platform)).path("totalCount").asInt());
        jdbc.update("UPDATE club_order SET platform_bps=NULL WHERE id=?",oid2);
        assertEquals(1,data(request("GET",earnings,null,platform)).path("totals").path("unpricedCount").asInt());
    }

    @Test void clubLifecycleAndSimultaneousClubMembershipsAreIsolated() throws Exception {
        var owner=user();
        String username="partner_"+unique();
        var application=clubApplication(map("username",username,"ownerName","俱乐部主理人","password",PASSWORD,"name","测试俱乐部"+unique()));
        var submitted=request("POST",APPLY_CLUB,application,GUEST);
        assertEquals(200,submitted.statusCode());
        assertTrue(submitted.headers().allValues("Set-Cookie").isEmpty());
        var receipt=map("receipt",data(submitted).path("receipt").asText());
        var status=data(request("POST",APPLY_CLUB+"/status",receipt,GUEST));
        assertEquals(1,status.size());
        assertEquals("pending",status.path("status").asText());
        String id=authDb.staffByUsername(username).clubId;
        assertTrue(clubs.list(operator).stream().anyMatch(c->id.equals(c.id)&&"pending".equals(c.status)));
        assertEquals(401,assertThrows(ApiException.class,()->auth.staffLogin(username,"wrong","192.0.2.202")).status);
        assertEquals(403,assertThrows(ApiException.class,()->auth.staffLogin(username,PASSWORD,"192.0.2.202")).status);
        assertThrows(ApiException.class,()->clubs.change(owner.actor,id,map("status","active","platformBps",500)));
        assertEquals(403,assertThrows(ApiException.class,()->clubs.change(owner.actor,"official",map("status","paused"))).status);
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("status","active","platformBps",10001)));
        clubs.change(operator,id,map("status","active","platformBps",500));
        assertEquals("active",data(request("POST",APPLY_CLUB+"/status",receipt,GUEST)).path("status").asText());
        var login=auth.staffLogin(username,PASSWORD,"192.0.2.202");
        assertEquals(false,login.session().get("official"));
        Actor manager=auth.authenticate(login.token(),"staff",false);
        assertEquals(id,manager.clubId());
        assertEquals(id,auth.current(manager).get("clubId"));
        var httpLogin=request("POST","/v1/auth/staff/login",map("username",username,"password",PASSWORD),Map.of());
        var headers=cookieHeaders(httpLogin,true);
        for(String route:List.of("users","staff","clubs","security/ip-bans")){
            assertEquals(403,request("GET","/v1/admin/"+route,null,headers).statusCode(),route);
        }
        assertEquals(200,request("GET","/v1/admin/settlements",null,headers).statusCode());
        assertEquals(403,assertThrows(ApiException.class,()->admin.disableUser(manager,owner.actor.id(),true)).status);
        assertTrue(wallets.list(manager).isEmpty());
        assertTrue(catalog.adminProducts(manager).isEmpty());
        assertThrows(ApiException.class,()->catalog.updateProduct(manager,"club-escort-delta",map("active",false)));
        var item=catalog.createProduct(manager,map("playCategory","团队协作","gameId","delta","title","护航体验","price",1200,"serviceType","escort"));
        assertEquals(id,item.clubId);
        assertEquals("",item.task);
        assertTrue(item.checkoutEnabled);
        catalog.updateProduct(manager,item.id,map("active",true));
        assertTrue(catalog.products().stream().anyMatch(p->p.id.equals(item.id)&&p.clubNo.equals(authDb.staffByUsername(username).clubNo)));
        assertFalse(catalog.adminProducts(operator).stream().anyMatch(p->item.id.equals(p.id)));
        var member=qualified("escort");
        var other=qualified("escort");
        String player=member.actor.playerId();
        var app=catalog.apply(member.actor,map("clubId",authDb.staffByUsername(username).clubNo,"clubName",application.get("name"),"serviceType","escort","gameIds",List.of("delta")));
        String appId=(String)app.get("id");
        assertEquals(2,catalog.applications(member.actor).size());
        assertTrue(catalog.applications(operator).stream().noneMatch(a->appId.equals(a.get("id"))));
        assertThrows(ApiException.class,()->catalog.review(operator,appId,map("status","assessment")));
        catalog.review(manager,appId,map("status","assessment"));
        catalog.review(manager,appId,map("status","approved","score",81));
        catalog.updateProfile(manager,player,map("available",true,"commissionBps",1600));
        assertEquals(1,catalog.profiles(manager,null).size());
        assertEquals(1,catalog.escorts(null,"delta","escort",null,id).size());
        assertThrows(ApiException.class,()->catalog.updateProfile(manager,other.actor.playerId(),map("available",false)));
        assertEquals(1500,profiles.certificate(player,"official","escort","delta").commissionBps);
        assertEquals(1600,profiles.certificate(player,id,"escort","delta").commissionBps);
        var buyer=user();
        var directoryPath="/v1/catalog/escorts?gameId=delta&serviceType=escort&following=true";
        assertEquals(0,data(request("GET",directoryPath,null,bearer(buyer))).size());
        catalog.setClubFollow(buyer.actor,map("clubId",id,"following",true,"expectedUserId",buyer.actor.id()));
        var directory=data(request("GET",directoryPath+"&clubId=official%2C"+id,null,bearer(buyer)));
        assertEquals(1,directory.size());
        assertEquals(player,directory.at("/0/id").asText());
        assertEquals(1,directory.at("/0/memberships").size());
        assertEquals(id,directory.at("/0/memberships/0/clubId").asText());
        assertEquals(0,data(request("GET",directoryPath+"&clubId=official",null,bearer(buyer))).size());
        var input=map("productId",item.id,"serviceType","escort","gameId","delta","region","国服","quantity",1,"contactPhone",buyer.phone);
        var invite=new HashMap<>(input);invite.put("playerId",other.actor.playerId());
        assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),invite,unique()));
        var outside=new HashMap<>(input);
        outside.put("referrerId",other.actor.playerId());
        assertEquals(409,assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),outside,unique())).status);
        String oid=(String)orders.create(webActor(buyer.actor),input,unique()).get("id");
        assertEquals(id,orderDb.order(oid).clubId);
        paid(buyer,orderDb.order(oid));
        assertThrows(ApiException.class,()->orders.get(operator,oid));
        assertThrows(ApiException.class,()->orders.act(operator,oid,"cancel",Map.of()));
        assertEquals(1,orders.list(manager,Map.of("scope","all")).size());
        assertEquals(1L,admin.dashboard(manager).get("todayOrders"));
        var local=create(buyer,"escort",1200);
        paid(buyer,local);
        assertThrows(ApiException.class,()->orders.get(manager,local.id));
        // The test gateway confirms the unified payment before the club-specific hall is visible.
        assertEquals("waiting",orderDb.order(oid).status);
        var hall=Map.of("scope","hall");
        assertTrue(orders.list(member.actor,hall).stream().anyMatch(o->oid.equals(o.get("id"))));
        assertTrue(orders.list(member.actor,hall).stream().anyMatch(o->local.id.equals(o.get("id"))));
        assertFalse(orders.list(other.actor,hall).stream().anyMatch(o->oid.equals(o.get("id"))));
        assertThrows(ApiException.class,()->orders.act(other.actor,oid,"accept",Map.of()));
        catalog.updateProfile(manager,player,map("available",false));
        assertThrows(ApiException.class,()->orders.act(member.actor,oid,"accept",Map.of()));
        assertTrue(profiles.certificate(player,"official","escort","delta").available);
        catalog.updateProfile(manager,player,map("available",true));
        clubs.change(operator,id,map("status","paused"));
        assertFalse(catalog.products().stream().anyMatch(p->item.id.equals(p.id)));
        assertThrows(ApiException.class,()->orders.create(webActor(buyer.actor),input,unique()));
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("status","removed")));
        orders.act(member.actor,oid,"accept",Map.of());
        assertEquals(1600,orderDb.members(oid).getFirst().commissionBps);
        assertThrows(ApiException.class,()->orders.act(member.actor,oid,"add-assistant",map("playerId",other.actor.playerId())));
        orders.act(member.actor,oid,"release",map("version",orderDb.order(oid).version));
        clubs.change(operator,id,map("status","active"));
        assertTrue(catalog.products().stream().anyMatch(p->item.id.equals(p.id)));
        jdbc.update("UPDATE club_order SET status='cancelled' WHERE id=?",oid);
        publicOrders.changed();
        clubs.change(operator,id,map("status","removed"));
        assertNull(auth.authenticate(login.token(),"staff",false));
        assertTrue(profiles.qualifications(player).stream().noneMatch(q->q.clubId.equals(id)));
        assertTrue(profiles.certificate(player,"official","escort","delta").available);
        assertThrows(ApiException.class,()->clubs.change(operator,id,map("status","active")));
    }

    @Test void dashboardUsesDatabaseFinancialAggregates(){
        var before=admin.dashboard(operator);User buyer=user();Order o=create(buyer,"escort",123);paid(buyer,o);var after=admin.dashboard(operator);
        assertEquals(((Number)before.get("todayRevenue")).longValue()+123,((Number)after.get("todayRevenue")).longValue());
        assertEquals(((Number)before.get("todayOrders")).longValue()+1,((Number)after.get("todayOrders")).longValue());
        assertFalse(((List<?>)after.get("recentOrders")).isEmpty());assertEquals(7,((List<?>)after.get("revenueTrend")).size());
    }
    @Test void referralSettingsEnforceBothLimitsAndSnapshotBuyerMembership(){
        User member=qualified("hourly"),ordinary=user();
        String pid=member.actor.playerId();
        assertEquals(409,assertThrows(ApiException.class,()->create(ordinary,"escort",10000,ordinary.actor.playerId())).status);
        assertEquals(409,assertThrows(ApiException.class,()->create(ordinary,"escort",10000,"not-a-player")).status);
        var original=clubs.defaultCommission(operator);
        assertEquals(Map.of("defaultCommissionBps",1500,"referralBps",200),original);
        catalog.updateProfile(operator,pid,map("commissionBps",300,"available",false));
        assertEquals(409,assertThrows(ApiException.class,()->clubs.updateDefaultCommission(operator,
            map("defaultCommissionBps",1500,"referralBps",301))).status);
        assertEquals(original,clubs.defaultCommission(operator));
        assertEquals(409,assertThrows(ApiException.class,()->catalog.updateProfile(operator,pid,map("commissionBps",199))).status);
        try{
            clubs.updateDefaultCommission(operator,map("defaultCommissionBps",1400,"referralBps",125));
            // A qualified buyer may recommend themself even for a different service.
            var order=create(member,"escort",10000,pid);
            assertEquals(1400,order.commissionBps);
            assertEquals(125,order.referralBps);
            assertEquals(pid,orders.get(member.actor,order.id).get("referrerId"));
            assertFalse(orders.get(member.actor,order.id).containsKey("referralBps"));
            clubs.updateDefaultCommission(operator,new HashMap<>(original));
            var lead=qualified("escort");
            paid(member,order);
            completeReferral(member,lead,order.id);
            assertEquals(125,ledgerDb.income(order.id,pid).amount);
        }finally{
            clubs.updateDefaultCommission(operator,new HashMap<>(original));
        }
    }

    private void completeReferral(User buyer,User lead,String id){
        orders.act(lead.actor,id,"accept",Map.of());
        orders.act(lead.actor,id,"start",Map.of());
        orders.act(lead.actor,id,"finish",map("taskCompleted",true));
        assertNull(ledgerDb.income(id,orderDb.order(id).referrerId));
        orders.act(buyer.actor,id,"confirm",Map.of());
        orders.act(buyer.actor,id,"confirm",Map.of());
    }

    @Test void separateReferralIsBookedOnceHasNoOrderAccessAndReversesOnPartialRefund(){
        allowImmediateWithdrawals(operator);
        User buyer=user(),lead=qualified("escort"),referrer=qualified("hourly");
        String pid=referrer.actor.playerId();
        Order o=create(buyer,"escort",10000,pid);
        var payment=paid(buyer,o);
        jdbc.update("UPDATE payment_attempt SET channel='wechat' WHERE id=?",payment.id);
        completeReferral(buyer,lead,o.id);
        var saved=orderDb.order(o.id);
        assertEquals(1,orderDb.members(o.id).size());
        assertEquals(2,walletDb.orderIncome(o.id).size());
        assertEquals(409,assertThrows(ApiException.class,()->orders.act(referrer.actor,o.id,"accept",Map.of())).status);
        assertEquals(403,assertThrows(ApiException.class,()->orders.get(referrer.actor,o.id)).status);
        assertFalse(orders.get(lead.actor,o.id).containsKey("referrerId"));
        assertEquals(200,orders.get(operator,o.id).get("referralAmount"));
        assertEquals(8500,available(lead));
        assertEquals(200,available(referrer));
        assertEquals("referral",walletDb.entries(pid).getFirst().referralKind);
        assertEquals(8700,saved.earnings);
        assertEquals(1300,jdbc.queryForObject("SELECT "+RevenueSql.CLUB_PROFIT+" FROM club_order o WHERE o.id=?",Integer.class,o.id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM club_order o WHERE o.id=? AND "+RevenueSql.MEMBER_BOOKED,Integer.class,o.id));
        orders.act(buyer.actor,o.id,"refund",map("amount",2501,"reason","核实部分服务退款"));
        assertEquals(0,available(referrer));
        orders.act(operator,o.id,"review-refund",map("approve",true,"note","核实部分退款通过"));
        jdbc.update("UPDATE payment_attempt SET channel='test' WHERE id=?",payment.id);
        assertTrue(payments.processRefund(orderDb.order(o.id).refundId));
        assertEquals(149,available(referrer));
        assertEquals(6374,available(lead));
        assertEquals(6523,orderDb.order(o.id).earnings);
        assertEquals(149,ledgerDb.income(o.id,pid).amount);
    }

    @Test void servingReferrerHasOneIncomeAndNoRemainingRewardAfterFullRefund(){
        User buyer=user(),lead=qualified("escort");
        var pid=lead.actor.playerId();
        Order o=create(buyer,"escort",10000,pid);
        paid(buyer,o);
        completeReferral(buyer,lead,o.id);
        var saved=orderDb.order(o.id);
        assertEquals(1,walletDb.orderIncome(o.id).size());
        assertEquals("combined",walletDb.entries(pid).getFirst().referralKind);
        assertEquals(saved.referralIncomeId,orderDb.members(o.id).getFirst().settlementId);
        assertEquals(8700,ledgerDb.income(o.id,pid).amount);
        orders.act(buyer.actor,o.id,"refund",map("amount",o.amount,"reason","服务全部退款"));
        orders.act(operator,o.id,"review-refund",map("approve",true,"note","核实退款"));
        assertTrue(payments.processRefund(orderDb.order(o.id).refundId));
        assertEquals(0,orderDb.order(o.id).referralAmount);
        assertEquals(0,walletDb.orderIncome(o.id).getFirst().amount);
        assertEquals(0,ledgerDb.income(o.id,pid).amount);
    }

    @Test void virtualReconciliationIncludesAnIndependentReferrer(){
        enableVirtualReconciliationFixture();
        User buyer=user(),lead=qualified("escort"),referrer=qualified("hourly");
        var order=create(buyer,"escort",10000,referrer.actor.playerId());
        Payment payment=insertVirtualAttempt(order,"unknown");
        jdbc.update("INSERT INTO wechat_virtual_payment_context(payment_id,app_id,offer_id,openid_cipher) VALUES(?,?,?,?)",
            payment.id,"wx0000000000000001","virtual-offer-fixture",crypto.encrypt("virtual-reconciliation-test-openid"));
        payments.acceptVerified(virtualAuthorization(payment));
        completeReferral(buyer,lead,order.id);
        var saved=orderDb.order(order.id);
        assertEquals(8700,walletDb.pendingVirtualSettlementOrders().stream()
            .filter(row->order.id.equals(row.orderId)).findFirst().orElseThrow().memberAmount);
        String proof="proof_"+unique(),source=tiedCash(saved,10000,proof);
        verifySettledCash(source,proof,9900,saved.paidAt);
        assertTrue(wallets.reconcileVirtualIncome(order.id));
        assertTrue(wallets.reconcileVirtualIncome(order.id));
        assertEquals(8700,walletDb.virtualReceiptBySource(source).allocated);
        assertEquals(8500,available(lead));
        assertEquals(200,available(referrer));
    }

    @Test void memberCommissionIsAdminOnlyAndDoesNotControlProductPricing()throws Exception{
        User member=qualified("escort");String pid=member.actor.playerId();assertEquals(1500,profiles.profile(pid).commissionBps);
        for(Object value:List.of(-1,10001,12.5,"2000",true))assertThrows(ApiException.class,()->catalog.updateProfile(operator,pid,map("commissionBps",value)));
        assertEquals(403,request("PATCH","/v1/admin/players/"+pid,map("commissionBps",0),bearer(member)).statusCode());
        assertThrows(ApiException.class,()->catalog.updateProfile(operator,pid,map("price",100)));
        assertEquals(409,assertThrows(ApiException.class,()->catalog.updateProfile(operator,pid,map("commissionBps",199))).status);
        for(int rate:List.of(200,10000,1234))assertEquals(rate,catalog.updateProfile(operator,pid,map("commissionBps",rate)).get("commissionBps"));
        assertEquals(12800,profiles.product("club-escort-delta").price);
    }
    @Test void memberCommissionSnapshotsDriveOffersCollaborationRefundAndLedger(){
        User buyer=user(),lead=qualified("escort"),assistant=qualified("escort");
        catalog.updateProfile(operator,lead.actor.playerId(),map("commissionBps",1000));catalog.updateProfile(operator,assistant.actor.playerId(),map("commissionBps",3000));
        Order o=create(buyer,"escort",10001);paid(buyer,o);
        var leadOffer=orders.list(lead.actor,Map.of("scope","hall")).stream().filter(v->o.id.equals(v.get("id"))).findFirst().orElseThrow();assertEquals(9000,leadOffer.get("earnings"));
        var assistantOffer=orders.list(assistant.actor,Map.of("scope","hall")).stream().filter(v->o.id.equals(v.get("id"))).findFirst().orElseThrow();assertEquals(7000,assistantOffer.get("earnings"));assertFalse(leadOffer.containsKey("contactPhone"));
        orders.act(lead.actor,o.id,"accept",Map.of());assertEquals(1000,orderDb.members(o.id).getFirst().commissionBps);
        catalog.updateProfile(operator,lead.actor.playerId(),map("commissionBps",4000));orders.act(lead.actor,o.id,"add-assistant",map("playerId",assistant.actor.playerId()));assertEquals(8000,orderDb.order(o.id).earnings);
        catalog.updateProfile(operator,assistant.actor.playerId(),map("commissionBps",2000));assertEquals(3000,orderDb.members(o.id).get(1).commissionBps);
        orders.act(lead.actor,o.id,"remove-assistant",map("playerId",assistant.actor.playerId()));assertEquals(9000,orderDb.order(o.id).earnings);
        orders.act(lead.actor,o.id,"add-assistant",map("playerId",assistant.actor.playerId()));assertEquals(8500,orderDb.order(o.id).earnings);
        orders.act(buyer.actor,o.id,"refund",map("amount",1001));orders.act(operator,o.id,"review-refund",map("approve",true,"note","核实后部分退款"));assertEquals(8500,orderDb.order(o.id).earnings);payments.processRefund(orderDb.order(o.id).refundId);assertEquals(7650,orderDb.order(o.id).earnings);
        orders.act(lead.actor,o.id,"start",Map.of());orders.act(lead.actor,o.id,"finish",map("taskCompleted",true,"note","约定任务已经完成"));orders.act(buyer.actor,o.id,"confirm",Map.of());orders.act(buyer.actor,o.id,"confirm",Map.of());
        assertEquals(4050,ledgerDb.income(o.id,lead.actor.playerId()).amount);assertEquals(3600,ledgerDb.income(o.id,assistant.actor.playerId()).amount);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM income_entry WHERE order_id=?",Integer.class,o.id));
        var completed = orders.list(lead.actor,Map.of("status","completed")).stream()
            .filter(view->o.id.equals(view.get("id"))).findFirst().orElseThrow();
        assertEquals(orders.get(lead.actor,o.id).get("settlementStatus"),completed.get("settlementStatus"));
        assertEquals("13800000000",completed.get("contactPhone"));
    }
    @Test void legacyOrderCommissionAndAllocationsDoNotChangeAfterMemberRatesAreAdjusted(){
        User buyer=user(),lead=qualified("escort"),assistant=qualified("escort");Order o=create(buyer,"escort",10000);
        jdbc.update("UPDATE club_order SET member_commission=FALSE,commission_bps=2500,earnings=7500 WHERE id=?",o.id);paid(buyer,o);
        catalog.updateProfile(operator,lead.actor.playerId(),map("commissionBps",200));catalog.updateProfile(operator,assistant.actor.playerId(),map("commissionBps",10000));
        orders.act(lead.actor,o.id,"accept",Map.of());orders.act(lead.actor,o.id,"add-assistant",map("playerId",assistant.actor.playerId()));assertEquals(7500,orderDb.order(o.id).earnings);assertNull(orderDb.members(o.id).getFirst().commissionBps);
        orders.act(lead.actor,o.id,"start",Map.of());orders.act(lead.actor,o.id,"finish",map("taskCompleted",true,"note","旧订单沿用历史规则"));orders.act(buyer.actor,o.id,"confirm",Map.of());
        assertEquals(3750,ledgerDb.income(o.id,lead.actor.playerId()).amount);assertEquals(3750,ledgerDb.income(o.id,assistant.actor.playerId()).amount);
    }
    @Test void zeroMemberIncomeDoesNotEnqueueAZeroValuePayout(){
        User buyer=user(),member=qualified("escort");catalog.updateProfile(operator,member.actor.playerId(),map("commissionBps",10000));Order o=create(buyer,"escort",100);paid(buyer,o);orders.act(member.actor,o.id,"accept",Map.of());assertEquals(0,orderDb.order(o.id).earnings);
        orders.act(member.actor,o.id,"start",Map.of());orders.act(member.actor,o.id,"finish",map("taskCompleted",true,"note","约定服务已完成"));orders.act(buyer.actor,o.id,"confirm",Map.of());Income income=ledgerDb.income(o.id,member.actor.playerId());assertEquals(0,income.amount);assertEquals("paid",income.status);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM payout WHERE income_id=?",Integer.class,income.id));
    }
    record WalletFixture(User buyer,User member,Order order,Payment payment){}
    private Map<String,Object> priorOfficialSettings;
    @AfterEach void restoreOfficialWithdrawalSettings(){
        if(priorOfficialSettings!=null)clubs.updateWithdrawalSettings(operator,priorOfficialSettings);
    }
    void allowImmediateWithdrawals(Actor manager){
        // Only the built-in club is shared. Partner clubs are created by individual tests.
        if(manager==operator&&priorOfficialSettings==null)priorOfficialSettings=clubs.withdrawalSettings(operator);
        clubs.updateWithdrawalSettings(manager,map("withdrawalDays",List.of(1,2,3,4,5,6,7),"freezeDays",0));
    }
    // These withdrawal and channel proof fixtures use fixed 80% service amounts.
    private User walletMemberAtTwentyPercent(){
        User member=qualified("escort");
        catalog.updateProfile(operator,member.actor.playerId(),map("commissionBps",2000));
        return member;
    }
    WalletFixture completedWallet(boolean real,int amount){
        allowImmediateWithdrawals(operator);
        return completedWalletWithCurrentPolicy(real,amount);
    }
    WalletFixture completedWalletWithCurrentPolicy(boolean real,int amount){
        User buyer=user(),member=walletMemberAtTwentyPercent();Order o=create(buyer,"escort",amount);Payment p=paid(buyer,o);
        // Isolated test database fixture only; no external payment request.
        if(real)jdbc.update("UPDATE payment_attempt SET channel='wechat' WHERE id=?",p.id);
        orders.act(member.actor,o.id,"accept",Map.of());orders.act(member.actor,o.id,"start",Map.of());orders.act(member.actor,o.id,"finish",map("taskCompleted",true,"note","钱包集成测试完成服务"));orders.act(buyer.actor,o.id,"confirm",Map.of());
        // Exercise settlement and withdrawal with an authenticated web member.
        var web = auth.passwordLogin(member.phone(), PASSWORD, "192.0.2.42", false);
        var webMember = new User(auth.authenticate(web.token(), "user", false), web.token(), member.phone());
        return new WalletFixture(buyer,webMember,orderDb.order(o.id),p);
    }
    Actor finance(){var row=authDb.staffByUsername(staffAccount("finance"));return new Actor(row.id,row.name,row.role,null,"","staff",false);}
    void bind(User member){org.mockito.Mockito.when(bankVerification.enabled()).thenReturn(true);wallets.saveVerifiedBank(member.actor,map("holder","测试身份","bankName","测试银行","bankNumber","4111111111111111","password",PASSWORD,"consent",true));}
    long available(User member){return ((Number)wallets.summary(member.actor).get("available")).longValue();}
    String withdrawal(User member,int amount,String key){return (String)wallets.withdraw(member.actor,map("amount",amount,"password",PASSWORD),key).get("id");}
    Map<String,Object> review(String note){return map("note",note,"password",PASSWORD);}
    Map<?,?> memberSettlement(Actor actor){return (Map<?,?>)((List<?>)ledger.wallet(actor).get("settlements")).getFirst();}
    @ParameterizedTest
    @CsvSource({"wechat_h5,false", "wechat_native,true"})
    void verifiedWebWechatIncomeIsAvailableOnConfirmationWithZeroHold(String channel,boolean automatic) throws Exception {
        allowImmediateWithdrawals(operator);
        User buyer=user(),member=walletMemberAtTwentyPercent();
        Order order=create(buyer,"escort",10000);
        var webLogin=auth.passwordLogin(member.phone(),PASSWORD,"192.0.2.42",false);
        var headers=Map.of("Cookie","norman-user-session="+webLogin.token(),"X-Session-Audience","user");

        String merchant="verified-wechat-fixture";
        org.mockito.Mockito.doReturn(true).when(webGateway).configured();
        org.mockito.Mockito.doReturn(merchant).when(webGateway).merchantId();
        org.mockito.Mockito.doReturn(null).when(webGateway).checkoutUnavailableReason(channel);
        org.mockito.Mockito.doReturn(Map.of("fixture",true)).when(webGateway).create(org.mockito.ArgumentMatchers.any());
        String paymentId=(String)payments.create(webActor(buyer.actor),order.id,map("channel",channel),unique(),"192.0.2.7").get("id");
        payments.prepare(paymentId);
        var receipt=new PaymentGateway.VerifiedPayment(channel,paymentId,"wx-"+paymentId,merchant,order.amount,"CNY","event-"+paymentId);
        org.mockito.Mockito.doReturn(receipt).when(webGateway).verify(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        payments.notify("wechat",Map.of(),new byte[]{1});
        assertEquals(paymentId,orderDb.order(order.id).paymentId);

        orders.act(member.actor,order.id,"accept",Map.of());
        orders.act(member.actor,order.id,"start",Map.of());
        orders.act(member.actor,order.id,"finish",map("taskCompleted",true));
        assertEquals("confirming",orderDb.order(order.id).status);
        assertTrue(walletDb.orderIncome(order.id).isEmpty());
        assertEquals(0,available(member));

        if(automatic){
            clock.advance(OrderService.AUTO_CONFIRM_DELAY_MS-1);
            assertFalse(orders.autoConfirm(order.id));
            assertEquals(0,available(member));
            clock.advance(1);
            assertTrue(orders.autoConfirm(order.id));
        }else{
            clock.advance(1000);
            orders.act(buyer.actor,order.id,"confirm",Map.of());
        }

        var income=walletDb.orderIncome(order.id).getFirst();
        assertEquals("real",income.fundMode);
        assertEquals(orderDb.order(order.id).finishedAt,income.releaseAt);
        var response=request("GET","/v1/wallet",null,headers);
        assertEquals(200,response.statusCode(),response::body);
        var wallet=data(response);
        assertEquals(8000,wallet.path("available").asLong());
        assertEquals(0,wallet.path("pending").asLong());
        assertEquals(0,wallet.path("virtualPending").asLong());
        assertEquals(0,wallet.path("holdHours").asLong(-1));
        assertEquals(409,assertThrows(ApiException.class,()->withdrawal(member,100,unique())).status);
        bind(member);
        assertEquals("pending",walletDb.withdrawal(withdrawal(member,100,unique())).status);
    }
    @Test void sevenDayHoldCanEndBeforeTheNextOpenDay(){
        assertEquals(map("withdrawalDays",List.of(2,4),"freezeDays",7),clubs.withdrawalSettings(operator));
        long start=clock.millis();
        try {
            // Complete on Monday in Shanghai. Next Monday the money is mature but the club opens Tuesday.
            var zone=ZoneId.of("Asia/Shanghai");
            clock.now.set(clock.instant().atZone(zone).toLocalDate()
                .with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY))
                .atTime(12,0).atZone(zone).toInstant().toEpochMilli());
            var f=completedWalletWithCurrentPolicy(true,500);
            bind(f.member);
            clock.advance(Duration.ofDays(1).toMillis());
            assertEquals(0,available(f.member));
            assertEquals(409,assertThrows(ApiException.class,()->withdrawal(f.member,100,unique())).status);
            clock.advance(Duration.ofDays(6).toMillis());
            assertEquals(400,available(f.member));
            assertEquals(409,assertThrows(ApiException.class,()->withdrawal(f.member,100,unique())).status);
            clock.advance(Duration.ofHours(12).toMillis());
            assertEquals("pending",walletDb.withdrawal(withdrawal(f.member,100,unique())).status);
        } finally {
            clock.now.set(start);
        }
    }

    @Test void clubWithdrawalRulesFreezeAtConfirmationAndGateOnlyNewApplications() throws Exception {
        var headers=cookieHeaders(request("POST","/v1/auth/staff/login",
            map("username",staffAccount("admin"),"password",PASSWORD),Map.of()),true);
        String path="/v1/admin/club-withdrawal-settings";
        var previous=clubs.withdrawalSettings(operator);
        long start=clock.millis();
        try {
            assertEquals(200,request("GET",path,null,headers).statusCode());
            assertEquals(400,request("PATCH",path,map("withdrawalDays",List.of(1),"freezeDays",31),headers).statusCode());
            int weekday=clock.instant().atZone(ZoneId.of("Asia/Shanghai")).getDayOfWeek().getValue();
            var response=request("PATCH",path,map("withdrawalDays",List.of(weekday),"freezeDays",30),headers);
            assertEquals(200,response.statusCode(),response::body);
            assertEquals(30,data(request("GET",path,null,headers)).path("freezeDays").asInt());
            var f=completedWalletWithCurrentPolicy(true,10000);
            bind(f.member);
            long until=f.order.finishedAt+Duration.ofDays(30).toMillis();
            assertEquals(until,walletDb.orderIncome(f.order.id).getFirst().releaseAt);
            assertEquals(8000L,wallets.summary(f.member.actor).get("pending"));
            clubs.updateWithdrawalSettings(operator,map("withdrawalDays",List.of(1,2,3,4,5,6,7),"freezeDays",0));
            clock.advance(until-clock.millis()-1);
            assertEquals(0,available(f.member));
            assertEquals(409,assertThrows(ApiException.class,()->withdrawal(f.member,100,unique())).status);
            clock.advance(1);
            assertEquals(8000,available(f.member));
            String key=unique(),id=withdrawal(f.member,100,key);
            int next=clock.instant().atZone(ZoneId.of("Asia/Shanghai")).getDayOfWeek().getValue()%7+1;
            clubs.updateWithdrawalSettings(operator,map("withdrawalDays",List.of(next),"freezeDays",1));
            var summary=wallets.summary(f.member.actor);
            var club=(Map<?,?>)((List<?>)summary.get("clubs")).getFirst();
            assertEquals(false,club.get("withdrawalOpenToday"));
            assertEquals(List.of(next),club.get("withdrawalDays"));
            assertEquals(1,club.get("freezeDays"));
            assertEquals(id,withdrawal(f.member,100,key));
            for(String channel:List.of("bank","wechat_qr")){
                var error=assertThrows(ApiException.class,()->wallets.withdraw(f.member.actor,
                    map("clubId","official","channel",channel,"amount",100,"password",PASSWORD),unique()));
                assertEquals(409,error.status);
                assertTrue(error.getMessage().contains("今天不开放提现"));
            }
            assertEquals(1,walletDb.withdrawals(f.member.actor.playerId()).size());
            assertEquals(7900,available(f.member));
            clock.advance(Duration.ofDays(1).toMillis());
            assertNotEquals(id,withdrawal(f.member,100,unique()));
        } finally {
            clock.now.set(start);
            clubs.updateWithdrawalSettings(operator,previous);
        }
    }

    @Test void earlyVirtualReconciliationDoesNotShortenTheClubFreeze(){
        long start=clock.millis();
        try {
            enableVirtualReconciliationFixture();
            var member=walletMemberAtTwentyPercent();
            clubs.updateWithdrawalSettings(operator,map("withdrawalDays",List.of(1,2,3,4,5,6,7),"freezeDays",2));
            var order=completedVirtualSettlementOrder(user(),List.of(member),500,Duration.ofMinutes(15));
            String proof="fixture-recharge-"+unique();
            String recharge=standaloneCash(order,5,"virtual-reconciliation-test-openid",proof);
            verifySettledCash(recharge,proof,450,order.paidAt-1000);
            assertTrue(wallets.reconcileVirtualIncome(order.id));
            long until=order.finishedAt+Duration.ofDays(2).toMillis();
            assertEquals(until,walletDb.orderIncome(order.id).getFirst().releaseAt);
            assertEquals(400L,wallets.summary(member.actor).get("virtualHolding"));
            clock.advance(until-clock.millis()-1);
            assertEquals(0,available(member));
            clock.advance(1);
            assertEquals(400,available(member));
        } finally {
            clock.now.set(start);
        }
    }

    @Test void walletCreditsRealAndSimulationSeparatelyAndNeverBackfillsLegacy() throws Exception {
        var demo=completedWallet(false,10000);var summary=wallets.summary(demo.member.actor);
        assertEquals(8000L,summary.get("simulation"));assertEquals(0L,summary.get("total"));assertEquals(0L,summary.get("balance"));
        assertEquals("simulation",memberSettlement(demo.member.actor).get("fundMode"));
        clock.advance(86400001);assertEquals(0,available(demo.member));bind(demo.member);
        assertEquals(409,assertThrows(ApiException.class,()->withdrawal(demo.member,100,unique())).status);
        var real=completedWallet(true,10000);
        var result=request("GET","/v1/wallet",null,Map.of("Cookie","norman-user-session="+real.member.token,"X-Session-Audience","user"));
        assertEquals(200,result.statusCode());
        var credited=data(result);
        assertEquals(8000L,credited.path("balance").asLong());assertEquals(0,credited.path("pending").asLong());assertEquals(8000L,credited.path("available").asLong());
        assertEquals("real",memberSettlement(real.member.actor).get("fundMode"));
        var withoutProfile=new Actor(real.member.actor.id(),real.member.actor.name(),"user",null,"","user",false);
        var empty=ledger.wallet(withoutProfile);
        assertEquals(0L,empty.get("total"));assertEquals(List.of(),empty.get("settlements"));
        assertEquals(8000L,wallets.summary(real.member.actor).get("balance"));
        String income=ledgerDb.income(real.order.id,real.member.actor.playerId()).id;jdbc.update("DELETE FROM wallet_entry WHERE reference_id=?",income);jdbc.update("DELETE FROM wallet_income WHERE income_id=?",income);
        new TransactionTemplate(transactions).executeWithoutResult(t->ledger.credit(orderDb.lock(real.order.id)));assertEquals(0,available(real.member));assertNull(walletDb.income(income));
        assertFalse(memberSettlement(real.member.actor).containsKey("fundMode"));
    }
    @Test void bankBindingIsEncryptedReauthenticatedAndNotShownToOtherUsers()throws Exception{
        var f=completedWallet(true,10000);String pid=f.member.actor.playerId();assertFalse(cn.normanclub.wallet.WalletService.bankNumber("0".repeat(16)));assertFalse(cn.normanclub.wallet.WalletService.bankNumber("4111111111111112"));
        org.mockito.Mockito.when(bankVerification.enabled()).thenReturn(true);
        assertEquals(403,assertThrows(ApiException.class,()->wallets.saveVerifiedBank(f.member.actor,map("holder","测试身份","bankName","测试银行","bankNumber","4111111111111111","password","wrong","consent",true))).status);assertNull(walletDb.bank(pid));
        assertThrows(ApiException.class,()->wallets.saveVerifiedBank(f.member.actor,map("holder","其他姓名","bankName","测试银行","bankNumber","4111111111111111","password",PASSWORD,"consent",true)));bind(f.member);
        assertNotEquals("4111111111111111",walletDb.bank(pid).numberCipher);assertEquals("4111111111111111",crypto.decrypt(walletDb.bank(pid).numberCipher));String serialized=json.writeValueAsString(wallets.summary(f.member.actor));assertFalse(serialized.contains("4111111111111111"));assertFalse(serialized.contains("测试身份"));
        assertEquals(403,assertThrows(ApiException.class,()->wallets.summary(f.buyer.actor)).status);assertEquals(401,request("GET","/v1/wallet",null,Map.of()).statusCode());assertEquals(403,request("GET","/v1/admin/withdrawals",null,bearer(f.buyer)).statusCode());
    }
    @Test void nativeBankEndpointsRequireAuthenticationAndFailClosedWhenDisabled() throws Exception {
        var member = user();
        String status = "/v1/wallet/bank/verification";
        assertEquals(401,request("GET",status,null,Map.of()).statusCode());
        var result = request("GET",status,null,bearer(member));
        assertEquals(200,result.statusCode());
        assertTrue(data(result).path("enabled").isBoolean());
        assertFalse(data(result).path("enabled").asBoolean());
        assertEquals(409,request("POST","/v1/wallet/bank",Map.of(),bearer(member)).statusCode());
        assertEquals(503,request("POST","/v1/wallet/bank/verified",Map.of(),bearer(member)).statusCode());
    }
    @Test void webBankVerificationRequiresTrustedOriginCsrfAndFreshConsent() throws Exception {
        var member=qualified("escort");
        var login=auth.passwordLogin(member.phone(),PASSWORD,"192.0.2.41",false);
        var headers=new HashMap<>(Map.of("Cookie","norman-user-session="+login.token(),
            "X-Session-Audience","user","X-Client-Type","h5","Origin","http://127.0.0.1:4180"));
        String verified="/v1/wallet/bank/verified";
        var form=map("holder","测试身份","bankName","测试银行","bankNumber","4111111111111111","password",PASSWORD,"consent",true);
        var off=request("GET","/v1/wallet/bank/verification",null,headers);
        assertEquals(200,off.statusCode());
        assertFalse(data(off).get("enabled").asBoolean());
        org.mockito.Mockito.when(bankVerification.enabled()).thenReturn(true);
        assertEquals(403,request("POST",verified,form,headers).statusCode());
        headers.put("X-CSRF-Token",login.csrf());
        headers.put("Origin","https://other.example");
        assertEquals(403,request("POST",verified,form,headers).statusCode());
        headers.put("Origin","http://127.0.0.1:4180");
        assertEquals(409,request("POST","/v1/wallet/bank",form,headers).statusCode());
        form.put("consent",false);
        assertEquals(400,request("POST",verified,form,headers).statusCode());
        assertNull(walletDb.bank(member.actor().playerId()));
        org.mockito.Mockito.verify(bankVerification,org.mockito.Mockito.never())
            .verify(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString());
        form.put("consent",true);
        var response=request("POST",verified,form,headers);
        assertEquals(200,response.statusCode());
        assertEquals("verified",data(response).get("verification").asText());
        assertFalse(response.body().contains("4111111111111111"));
        assertEquals(409,request("POST","/v1/wallet/bank",form,headers).statusCode());
        assertEquals("verified",data(request("GET","/v1/wallet",null,bearer(member))).get("bank").get("verification").asText());
    }
    @Test void walletRequiresCurrentQualificationButKeepsOutstandingEarnedFundsAccessible() throws Exception {
        var unqualified=user();
        assertEquals(403,request("GET","/v1/wallet",null,bearer(unqualified)).statusCode());
        org.mockito.Mockito.when(bankVerification.enabled()).thenReturn(true);
        var bank=map("holder","测试身份","bankName","测试银行","bankNumber","4111111111111111","password",PASSWORD,"consent",true);
        assertEquals(403,request("POST","/v1/wallet/bank/verified",bank,bearer(unqualified)).statusCode());
        var fixture=completedWallet(true,10000);
        catalog.updateProfile(operator,fixture.member.actor.playerId(),map("approved",false));
        assertEquals(8000L,wallets.summary(fixture.member.actor).get("total"));
    }
    @Test void adminMemberDetailsAreLazyPrivateAndOldAuditOutputsAreEmpty()throws Exception{
        User target=qualified("escort");
        bind(target);
        String id=target.actor.id(),profile="/v1/admin/users/"+id+"/details",contact="Fixture_Wechat";
        var adminLogin=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var financeLogin=request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of());
        var adminHeaders=cookieHeaders(adminLogin,true);
        assertEquals(401,request("GET",profile,null,Map.of()).statusCode());
        assertEquals(403,request("GET",profile,null,bearer(target)).statusCode());
        assertEquals(403,request("GET",profile,null,cookieHeaders(financeLogin,true)).statusCode());
        var unbound=data(request("GET",profile,null,adminHeaders));
        assertFalse(unbound.path("wechatBound").asBoolean());
        assertTrue(unbound.path("contactWechat").isNull());
        String bindingId=unique();
        jdbc.update("INSERT INTO login_identity(id,user_id,provider,app_id,subject_hash,subject_cipher,masked_value,created_at) VALUES(?,?,'wechat-mini','wx0000000000000001',?,?,'',1)",
            bindingId,id,crypto.digest("fixture-binding:"+id),crypto.encrypt("fixture-openid-not-contact"));
        var missingContact=data(request("GET",profile,null,adminHeaders));
        assertTrue(missingContact.path("wechatBound").asBoolean());
        assertTrue(missingContact.path("contactWechat").isNull());
        assertTrue(missingContact.path("wechatNickname").isMissingNode()||missingContact.path("wechatNickname").isNull());
        jdbc.update("UPDATE login_identity SET contact_wechat_cipher=?,wechat_nickname_cipher=? WHERE id=?",crypto.encrypt(contact),crypto.encrypt("测试昵称"),bindingId);
        var list=request("GET","/v1/admin/users",null,adminHeaders);
        assertFalse(list.body().contains(target.phone));assertFalse(list.body().contains(contact));
        var details=request("GET",profile,null,adminHeaders);
        assertEquals(200,details.statusCode());
        assertTrue(details.headers().firstValue("cache-control").orElse("").contains("no-store"));
        var found=data(details);
        assertEquals(target.phone,found.path("phone").asText());
        assertTrue(found.path("wechatBound").asBoolean());
        assertEquals(contact,found.path("contactWechat").asText());
        assertEquals("测试昵称",found.path("wechatNickname").asText());
        assertEquals("测试银行",found.path("bank").path("bankName").asText());
        assertEquals("1111",found.path("bank").path("lastFour").asText());
        assertEquals("verified",found.path("bank").path("verification").asText());
        assertFalse(details.body().contains("4111111111111111"));assertFalse(details.body().contains("fixture-openid-not-contact"));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target=? AND action='查看成员详情'",Integer.class,id));
        assertEquals(0,data(request("GET","/v1/admin/audit",null,adminHeaders)).size());
        assertEquals(0,data(request("GET","/v1/admin/dashboard",null,adminHeaders)).path("activity").size());
    }
    @Test void withdrawalIsAtomicIdempotentAndRejectRestoresExactlyOnce(){
        var f=completedWallet(true,10000);bind(f.member);String key=unique(),id=withdrawal(f.member,5000,key);assertEquals(id,withdrawal(f.member,5000,key));assertEquals(3000,available(f.member));assertEquals(5000L,wallets.summary(f.member.actor).get("frozen"));
        assertEquals(3000L,wallets.summary(f.member.actor).get("balance"));
        assertEquals(409,assertThrows(ApiException.class,()->withdrawal(f.member,6000,key)).status);assertEquals(409,assertThrows(ApiException.class,()->bind(f.member)).status);assertEquals(409,assertThrows(ApiException.class,()->wallets.cancel(f.member.actor,id)).status);
        wallets.action(finance(),id,"reject",Map.of());assertEquals(8000,available(f.member));assertEquals("rejected",wallets.action(finance(),id,"reject",Map.of()).get("status"));assertEquals(8000,available(f.member));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM wallet_entry WHERE reference_id=?",Integer.class,id));
    }
    @Test void financeOverviewUsesCompletedVerifiedOrdersAndSeparatesMemberFunds()throws Exception{
        String path="/v1/admin/wallet/overview";
        String financeUsername=staffAccount("finance");
        var financeLogin=request("POST","/v1/auth/staff/login",map("username",financeUsername,"password",PASSWORD),Map.of());
        var serviceLogin=request("POST","/v1/auth/staff/login",map("username",staffAccount("customer_service"),"password",PASSWORD),Map.of());
        var financeHeaders=cookieHeaders(financeLogin,true);
        assertEquals(401,request("GET",path,null,Map.of()).statusCode());
        assertEquals(403,request("GET",path,null,bearer(user())).statusCode());
        assertEquals(403,request("GET",path,null,cookieHeaders(serviceLogin,true)).statusCode());
        assertEquals(400,request("GET",path+"?page=0",null,financeHeaders).statusCode());
        assertEquals(400,request("GET",path+"?page=invalid",null,financeHeaders).statusCode());
        var beforeResponse=request("GET",path,null,financeHeaders);
        assertEquals(200,beforeResponse.statusCode());
        var before=data(beforeResponse);

        var cash=completedWallet(true,10000);
        bind(cash.member);
        var fin=finance();
        String paidWithdrawal=withdrawal(cash.member,1200,unique());
        wallets.action(fin,paidWithdrawal,"paid",Map.of());
        withdrawal(cash.member,2000,unique());
        catalog.updateProfile(operator,cash.member.actor.playerId(),map("approved",false));
        jdbc.update("""
            INSERT INTO payment_attempt(id,order_id,user_id,channel,request_key,amount,currency,status,transaction_id,merchant_id,created_at,updated_at)
            SELECT ?,order_id,user_id,'wechat_native',?,amount,currency,'duplicate_paid',?,merchant_id,created_at,updated_at
            FROM payment_attempt WHERE id=?
            """,unique(),unique(),unique(),cash.payment.id);

        var partial=completedWallet(true,3500);
        orders.act(partial.buyer.actor,partial.order.id,"refund",map("amount",500,"reason","报酬核算部分退款"));
        orders.act(operator,partial.order.id,"review-refund",map("approve",true,"note","部分退款审核通过"));
        // Use the local payment fixture for the confirmed refund, then restore the canonical channel.
        jdbc.update("UPDATE payment_attempt SET channel='test' WHERE id=?",partial.payment.id);
        assertTrue(payments.processRefund(orderDb.order(partial.order.id).refundId));
        jdbc.update("UPDATE payment_attempt SET channel='wechat' WHERE id=?",partial.payment.id);

        enableVirtualReconciliationFixture();
        var virtual=walletMemberAtTwentyPercent();
        completedVirtualSettlementOrder(user(),List.of(virtual),500);
        completedWallet(false,9000);

        var freshLogin=request("POST","/v1/auth/staff/login",map("username",financeUsername,"password",PASSWORD),Map.of());
        var freshHeaders=cookieHeaders(freshLogin,true);
        var result=request("GET",path+"?page=1",null,freshHeaders);
        assertEquals(200,result.statusCode());
        assertTrue(result.headers().firstValue("cache-control").orElse("").contains("no-store"));
        var overview=data(result);
        var platform=overview.path("platform");
        assertEquals(14000,platform.path("amount").asLong()-before.path("platform").path("amount").asLong());
        assertEquals(13500,platform.path("orderNet").asLong()-before.path("platform").path("orderNet").asLong());
        assertEquals(10800,platform.path("memberCost").asLong()-before.path("platform").path("memberCost").asLong());
        assertEquals(2700,platform.path("profit").asLong()-before.path("platform").path("profit").asLong());
        assertEquals(13500,platform.path("clubReceivable").asLong()-before.path("platform").path("clubReceivable").asLong());
        assertEquals(13500,platform.path("clubSettled").asLong()-before.path("platform").path("clubSettled").asLong());
        assertEquals(0,platform.path("clubUnsettled").asLong()-before.path("platform").path("clubUnsettled").asLong());
        var memberFunds=overview.path("members");
        var previousFunds=before.path("members");
        assertEquals(7600,memberFunds.path("balance").asLong()-previousFunds.path("balance").asLong());
        assertEquals(2000,memberFunds.path("withdrawing").asLong()-previousFunds.path("withdrawing").asLong());
        assertEquals(1200,memberFunds.path("withdrawn").asLong()-previousFunds.path("withdrawn").asLong());
        assertEquals(3,memberFunds.path("totalCount").asLong()-previousFunds.path("totalCount").asLong());
        assertEquals(1,memberFunds.path("page").asInt());
        assertEquals(20,memberFunds.path("pageSize").asInt());
        Map<String,JsonNode> rows=new HashMap<>();
        int pages=(memberFunds.path("totalCount").asInt()+19)/20;
        for(int page=1;page<=pages;page++){
            var pageFunds=page==1?memberFunds:data(request("GET",path+"?page="+page,null,freshHeaders)).path("members");
            assertEquals(memberFunds.path("balance"),pageFunds.path("balance"));
            for(var row:pageFunds.path("items"))assertNull(rows.put(row.path("playerId").asText(),row));
        }
        var cashRow=rows.get(cash.member.actor.playerId());
        assertTrue(cashRow.path("hasH5").asBoolean());
        assertFalse(cashRow.path("hasMini").asBoolean());
        assertTrue(rows.get(virtual.actor.playerId()).path("hasMini").asBoolean());
        assertEquals(2,platform.path("sources").size());
        assertTrue(memberFunds.path("sources").size()>=2);
        assertEquals(4800,cashRow.path("balance").asLong());
        assertEquals(2000,cashRow.path("withdrawing").asLong());
        assertEquals(1200,cashRow.path("withdrawn").asLong());
        assertEquals(400,rows.get(virtual.actor.playerId()).path("balance").asLong());
        assertFalse(result.body().contains("4111111111111111"));
        assertTrue(data(request("GET",path+"?page="+(pages+1),null,freshHeaders)).path("members").path("items").isEmpty());
        var historicalIds=new ArrayList<String>();
        for(int index=0;index<20;index++){
            String id="past-"+unique();
            jdbc.update("INSERT INTO wallet_income(income_id,order_id,player_id,fund_mode,amount,release_at) VALUES(?,?,?,'real',1,0)",
                unique(),cash.order.id,id);
            historicalIds.add(id);
        }
        var secondPage=data(request("GET",path+"?page=2",null,freshHeaders)).path("members");
        assertEquals(2,secondPage.path("page").asInt());
        assertEquals(memberFunds.path("balance").asLong()+20,secondPage.path("balance").asLong());
        assertEquals(memberFunds.path("totalCount").asLong()+20,secondPage.path("totalCount").asLong());
        assertFalse(secondPage.path("items").isEmpty());
        for(String id:historicalIds)jdbc.update("DELETE FROM wallet_income WHERE player_id=?",id);
    }
    @Test void concurrentWithdrawalsCannotOverspendOneIncome()throws Exception{
        var f=completedWallet(true,10000);bind(f.member);var gate=new CountDownLatch(1);try(var executor=Executors.newFixedThreadPool(2)){var work=new ArrayList<Future<Integer>>();for(int n=0;n<2;n++)work.add(executor.submit(()->{gate.await();try{withdrawal(f.member,5000,unique());return 200;}catch(ApiException e){return e.status;}}));gate.countDown();var result=new ArrayList<Integer>();for(var future:work)result.add(future.get(20,TimeUnit.SECONDS));Collections.sort(result);assertEquals(List.of(200,409),result);}assertEquals(3000,available(f.member));assertEquals(5000L,wallets.summary(f.member.actor).get("frozen"));
    }
    @Test void simplifiedThreeStateWithdrawalAllowsDirectPaidAndRejectWithoutPasswordOrNote(){
        var f=completedWallet(true,10000);bind(f.member);String id=withdrawal(f.member,4000,unique());Actor fin=finance();
        assertEquals("4111111111111111",wallets.details(fin,id,Map.of()).get("bankNumber"));
        assertEquals(404,assertThrows(ApiException.class,()->wallets.action(fin,id,"approve",Map.of())).status);
        assertEquals(404,assertThrows(ApiException.class,()->wallets.action(fin,id,"start",Map.of())).status);
        assertEquals(404,assertThrows(ApiException.class,()->wallets.action(fin,id,"not-paid",Map.of())).status);
        wallets.action(fin,id,"paid",Map.of());wallets.action(fin,id,"paid",Map.of());
        assertEquals("paid",walletDb.withdrawal(id).status);
        assertEquals(4000L,wallets.summary(f.member.actor).get("settled"));assertEquals(4000,available(f.member));assertEquals("credited",ledgerDb.income(f.order.id,f.member.actor.playerId()).status);
        assertEquals(409,assertThrows(ApiException.class,()->wallets.action(fin,id,"reject",Map.of())).status);
        clock.advance(300001);String second=withdrawal(f.member,4000,unique());
        wallets.action(fin,second,"reject",Map.of());assertEquals("rejected",walletDb.withdrawal(second).status);
        assertEquals(4000,available(f.member));
        assertEquals(409,assertThrows(ApiException.class,()->wallets.action(fin,second,"paid",Map.of())).status);
    }
    @Test void completedRefundFreezesIncomeAndCannotRaceAnAllocatedWithdrawal(){
        var f=completedWallet(true,10000);bind(f.member);String id=withdrawal(f.member,1000,unique());
        assertEquals(409,assertThrows(ApiException.class,()->orders.act(f.buyer.actor,f.order.id,"refund",map("amount",1000,"reason","核实部分服务退款"))).status);wallets.action(finance(),id,"reject",Map.of());
        orders.act(f.buyer.actor,f.order.id,"refund",map("amount",1000,"reason","核实部分服务退款"));assertEquals(0,available(f.member));assertThrows(ApiException.class,()->withdrawal(f.member,100,unique()));
        assertEquals(8000L,wallets.summary(f.member.actor).get("pending"));assertEquals(8000L,wallets.summary(f.member.actor).get("balance"));
        orders.act(operator,f.order.id,"review-refund",map("approve",false,"note","核实服务无需退款"));assertEquals(8000,available(f.member));
        orders.act(f.buyer.actor,f.order.id,"refund",map("amount",1000,"reason","再次核实后部分退款"));orders.act(operator,f.order.id,"review-refund",map("approve",true,"note","核实部分退款通过"));
        // Only the isolated gateway fixture processes this test refund.
        jdbc.update("UPDATE payment_attempt SET channel='test' WHERE id=?",f.payment.id);assertTrue(payments.processRefund(orderDb.order(f.order.id).refundId));assertEquals(7200,available(f.member));assertEquals(7200,ledgerDb.income(f.order.id,f.member.actor.playerId()).amount);
        assertEquals(7200L,wallets.summary(f.member.actor).get("balance"));
    }

    private Order completedVirtualSettlementOrder(User buyer,List<User> members,int amount){
        return completedVirtualSettlementOrder(buyer,members,amount,Duration.ZERO);
    }

    private Order completedVirtualSettlementOrder(User buyer,List<User> members,int amount,Duration confirmationDelay){
        Order order=create(buyer,"escort",amount);
        Payment payment=insertVirtualAttempt(order,"unknown");
        jdbc.update("INSERT INTO wechat_virtual_payment_context(payment_id,app_id,offer_id,openid_cipher) VALUES(?,?,?,?)",
            payment.id,"wx0000000000000001","virtual-offer-fixture",crypto.encrypt("virtual-reconciliation-test-openid"));
        payments.acceptVerified(virtualAuthorization(payment));
        var lead=members.getFirst().actor;
        orders.act(lead,order.id,"accept",Map.of());
        for(User assistant:members.subList(1,members.size()))orders.act(lead,order.id,"add-assistant",map("playerId",assistant.actor.playerId()));
        orders.act(lead,order.id,"start",Map.of());
        orders.act(lead,order.id,"finish",map("taskCompleted",true));
        clock.advance(confirmationDelay.toMillis());
        orders.act(buyer.actor,order.id,"confirm",Map.of());
        return orderDb.order(order.id);
    }

    private void enableVirtualReconciliationFixture(){
        allowImmediateWithdrawals(operator);
        org.mockito.Mockito.doReturn(true).when(virtualGateway).configured();
        org.mockito.Mockito.doReturn("virtual-offer-fixture").when(virtualGateway).merchantId();
        org.mockito.Mockito.when(settlementVerifier.enabled()).thenReturn(true);
        org.mockito.Mockito.when(settlementVerifier.payerScope(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString())).thenAnswer(call->
                settlementScope(crypto.decrypt(call.getArgument(2))));
        org.mockito.Mockito.when(settlementVerifier.verify(org.mockito.ArgumentMatchers.any())).thenReturn(Optional.empty());
    }

    private String settlementScope(String openid){
        return crypto.digest("xpay-settlement:wx0000000000000001:virtual-offer-fixture:"+openid);
    }

    private String standaloneCash(Order order,int coins,String openid,String providerRef){
        String id="W"+unique().substring(1);
        jdbc.update("INSERT INTO wechat_coin_wallet_recharge(id,user_id,request_hash,app_id,offer_id,openid_cipher,coins,status,channel_order_id,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
            id,order.bossId,crypto.digest(id),"wx0000000000000001","virtual-offer-fixture",crypto.encrypt(openid),coins,"paid",providerRef,order.paidAt-1000);
        return id;
    }

    private String tiedCash(Order order,int amount,String providerRef){
        String id="C"+unique().substring(1);
        jdbc.update("INSERT INTO wechat_virtual_recharge(id,payment_id,amount,target_coins,status,channel_order_id,created_at) VALUES(?,?,?,?,?,?,?)",
            id,order.paymentId,amount,amount/100,"credited",providerRef,order.paidAt-1000);
        return id;
    }

    private void verifySettledCash(String source,String reference,long net,long paidAt){
        org.mockito.Mockito.when(settlementVerifier.verify(org.mockito.ArgumentMatchers.argThat(
            (WechatVirtualSettlementVerifier.Charge item)->item!=null&&item.id().equals(source)))).thenAnswer(call->{
                assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                return Optional.of(new WechatVirtualSettlementVerifier.Receipt(reference,source,"wx0000000000000001",
                    "virtual-offer-fixture",settlementScope("virtual-reconciliation-test-openid"),net,paidAt,clock.millis()));
            });
    }

    @Test void virtualWithdrawalHistoryUsesInitiationTimeAndOnlyMatchingAccountPeriods() throws Exception {
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var headers=cookieHeaders(login,true);
        String path="/v1/admin/wallet/virtual-settlement";
        String app="wx"+unique().substring(0,16);
        long first=Instant.parse("2026-01-01T00:13:49Z").toEpochMilli();
        String[] numbers={"test-before","test-first","test-still","test-new","test-other","test-empty"};
        String[] states={"failed","succeeded","processing","submitted","succeeded","empty"};
        try {
            for(int i=0;i<numbers.length;i++){
                long at=first+i*86_400_000L;
                jdbc.update("""
                    INSERT INTO wechat_virtual_withdrawal
                      (withdraw_no,app_id,offer_id,business_day,amount_fen,state,wx_withdraw_no,created_at,updated_at,next_check_at)
                    VALUES(?,?,?,?,?,?,?,?,?,?)
                    """,numbers[i],app,i==4?"other":"offer",LocalDate.of(2026,1,1).plusDays(i),i==5?0:100+i,states[i],
                    i==3||i==5?null:"provider-"+i,at,at+300_000,i==2||i==3?at+600_000:null);
            }
            var rows=data(request("GET",path,null,headers)).path("withdrawals");
            assertEquals(5,rows.size(),rows::toString);
            assertEquals("test-other",rows.path(0).path("withdrawNo").asText());
            assertTrue(rows.path(0).path("sourceAccount").isNull()||rows.path(0).path("sourceAccount").isMissingNode());
            assertEquals("1000000002",rows.path(1).path("sourceAccount").asText());
            assertEquals("62************02",rows.path(1).path("destinationAccount").asText());
            assertEquals("submitted",rows.path(1).path("status").asText());
            assertEquals("processing",rows.path(2).path("status").asText());
            assertEquals("62************01",rows.path(2).path("destinationAccount").asText());
            assertEquals("test-first",rows.path(3).path("withdrawNo").asText());
            assertEquals("1000000001",rows.path(3).path("sourceAccount").asText());
            assertEquals("succeeded",rows.path(3).path("status").asText());
            assertEquals(101,rows.path(3).path("amount").asInt());
            assertEquals(first+86_400_000L,rows.path(3).path("createdAt").asLong());
            assertEquals(first+86_400_000L+300_000L,rows.path(3).path("successConfirmedAt").asLong());
            assertEquals(first+4*86_400_000L+300_000L,rows.path(0).path("successConfirmedAt").asLong());
            assertEquals("failed",rows.path(4).path("status").asText());
            for(int i:new int[]{1,2,4})assertFalse(rows.path(i).hasNonNull("successConfirmedAt"));
            assertTrue(rows.path(4).path("destinationAccount").isNull()||rows.path(4).path("destinationAccount").isMissingNode());
            assertFalse(rows.toString().contains("provider-"));
            assertFalse(rows.toString().contains(app));
        } finally {
            jdbc.update("DELETE FROM wechat_virtual_withdrawal WHERE app_id=?",app);
        }
    }

    @Test void automaticVirtualReconciliationReleasesOnlyFullyBackedEarnedShares() throws Exception{
        enableVirtualReconciliationFixture();
        User buyer=user(),lead=walletMemberAtTwentyPercent(),assistant=walletMemberAtTwentyPercent();
        Order order=completedVirtualSettlementOrder(buyer,List.of(lead,assistant),10000);
        String base="/v1/admin/wallet/virtual-settlement";
        var finance=request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of());
        assertEquals(403,request("GET",base,null,cookieHeaders(finance,true)).statusCode());
        var login=request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of());
        var headers=cookieHeaders(login,true);
        assertEquals(401,request("GET",base,null,Map.of()).statusCode());
        assertEquals(403,request("GET",base,null,bearer(lead)).statusCode());
        assertFalse(wallets.reconcileVirtualIncome(order.id));
        org.mockito.Mockito.verify(settlementVerifier,org.mockito.Mockito.never()).verify(org.mockito.ArgumentMatchers.any());
        var listed=data(request("GET",base,null,headers));
        assertEquals(0,listed.path("holdHours").asInt());
        assertTrue(listed.path("pendingOrders").toString().contains(order.id));

        String firstProof="first_"+unique(),secondProof="second_"+unique(),foreignProof="foreign_"+unique();
        String first=tiedCash(order,5000,firstProof);
        String second=standaloneCash(order,40,"virtual-reconciliation-test-openid",secondProof);
        String foreign=standaloneCash(order,100,"another-wechat-identity",foreignProof);
        verifySettledCash(first,firstProof,4600,order.paidAt);
        verifySettledCash(foreign,foreignProof,10000,order.paidAt);
        assertFalse(wallets.reconcileVirtualIncome(order.id));
        assertNull(walletDb.virtualReceiptBySource(foreign));
        assertEquals(0,walletDb.virtualReceiptBySource(first).allocated);
        assertEquals(4000L,wallets.summary(lead.actor).get("virtualPending"));
        verifySettledCash(second,secondProof,3500,order.paidAt+1000);
        assertFalse(wallets.reconcileVirtualIncome(order.id));
        verifySettledCash(second,secondProof,3500,order.paidAt);
        assertTrue(wallets.reconcileVirtualIncome(order.id));
        assertTrue(wallets.reconcileVirtualIncome(order.id));

        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM wechat_virtual_settlement_allocation WHERE order_id=?",Integer.class,order.id));
        assertEquals(8000,walletDb.virtualReceiptBySource(first).allocated+walletDb.virtualReceiptBySource(second).allocated);
        assertFalse(data(request("GET",base,null,headers)).path("pendingOrders").toString().contains(order.id));
        for(User member:List.of(lead,assistant)){
            var summary=wallets.summary(member.actor);
            assertEquals(0L,summary.get("virtualPending"));assertEquals(0L,summary.get("pending"));
            assertEquals(4000L,summary.get("balance"));assertEquals(4000L,summary.get("available"));
            var entry=ledgerDb.income(order.id,member.actor.playerId());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM wallet_entry WHERE kind='credit' AND reference_id=?",Integer.class,entry.id));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM wallet_entry WHERE kind='virtual_release' AND reference_id=?",Integer.class,entry.id));
        }
        assertEquals(4000,available(lead));assertEquals(4000,available(assistant));
    }

    @Test void channelFeeOnOneHistoricalIncomeDoesNotBecomeClubProfit() throws Exception {
        enableVirtualReconciliationFixture();
        User member=qualified("escort");
        String pid=member.actor.playerId();
        // A pre-referral legacy order with no club commission.
        jdbc.update("UPDATE service_profile SET commission_bps=0 WHERE id=?",pid);
        Order order=completedVirtualSettlementOrder(user(),List.of(member),10000);
        catalog.updateProfile(operator,pid,map("commissionBps",1500));
        var income=ledgerDb.income(order.id,pid);
        assertEquals(10000,income.amount);
        jdbc.update("UPDATE club_order SET independent_commission=FALSE,earnings=9900 WHERE id=?",order.id);
        jdbc.update("UPDATE income_entry SET amount=9900 WHERE id=?",income.id);
        jdbc.update("UPDATE wallet_income SET amount=9900 WHERE income_id=?",income.id);
        jdbc.update("""
            INSERT INTO wallet_entry(id,player_id,club_id,fund_mode,kind,reference_id,amount,created_at)
            VALUES(?,?,'official','virtual_pending','channel_fee',?,-100,?)
            """,unique(),pid,income.id,clock.millis());
        var saved=orderDb.order(order.id);
        assertFalse(saved.independentCommission);
        assertEquals(9900,CommissionAmounts.total(saved,orderDb.members(order.id)));
        assertEquals(9900,CommissionAmounts.total(saved,orderDb.membersForOrders(List.of(order.id))));
        var headers=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of()),true);
        var row=data(request("GET","/v1/admin/clubs/reports/revenue?q="+order.id,null,headers)).path("items").get(0);
        assertEquals(10000,row.path("amount").asInt());
        assertEquals(9900,row.path("memberCost").asInt());
        assertEquals(0,row.path("clubProfit").asInt(-1));
        assertEquals(0,row.path("platformProfit").asInt(-1));
        assertEquals(9900,row.path("clubSettled").asInt());
    }

    @Test void virtualPartnerMemberCanBePaidWhileClubReceivableNeedsFurtherVerifiedFunds() throws Exception {
        enableVirtualReconciliationFixture();
        String username="virtual_service_"+unique(),name="金币合作结算"+unique();
        registerClub(map("name",name,"username",username,"ownerName","主理人","password",PASSWORD,"defaultCommissionBps",2000));
        var staffRow=authDb.staffByUsername(username);
        String clubId=staffRow.clubId;
        clubs.change(operator,clubId,map("status","active","platformBps",500));
        Actor manager=auth.authenticate(auth.staffLogin(username,PASSWORD,"192.0.2.212").token(),"staff",false);
        allowImmediateWithdrawals(manager);
        User member=qualified("escort"),buyer=user();
        var application=catalog.apply(member.actor,map("clubId",staffRow.clubNo,"clubName",name,"serviceType","escort","gameIds",List.of("delta")));
        catalog.review(manager,(String)application.get("id"),map("status","assessment"));
        catalog.review(manager,(String)application.get("id"),map("status","approved","score",90));
        catalog.updateProfile(manager,member.actor.playerId(),map("available",true));
        var item=catalog.createProduct(manager,map("playCategory","团队协作","gameId","delta","serviceType","escort","title","俱乐部金币服务","price",10000));
        catalog.updateProduct(manager,item.id,map("active",true));
        String oid=(String)orders.create(buyer.actor,map("productId",item.id,"gameId","delta","serviceType","escort","region","国服","contactPhone",buyer.phone,"quantity",1),unique()).get("id");
        var payment=insertVirtualAttempt(orderDb.order(oid),"unknown");
        jdbc.update("INSERT INTO wechat_virtual_payment_context(payment_id,app_id,offer_id,openid_cipher) VALUES(?,?,?,?)",
            payment.id,"wx0000000000000001","virtual-offer-fixture",crypto.encrypt("virtual-reconciliation-test-openid"));
        payments.acceptVerified(virtualAuthorization(payment));
        orders.act(member.actor,oid,"accept",Map.of());
        orders.act(member.actor,oid,"start",Map.of());
        orders.act(member.actor,oid,"finish",map("taskCompleted",true));
        orders.act(buyer.actor,oid,"confirm",Map.of());
        var order=orderDb.order(oid);
        String firstReference="partner_first_"+unique(),secondReference="partner_second_"+unique();
        String first=standaloneCash(order,100,"virtual-reconciliation-test-openid",firstReference);
        String second=standaloneCash(order,20,"virtual-reconciliation-test-openid",secondReference);
        verifySettledCash(first,firstReference,8800,order.paidAt);
        assertFalse(wallets.reconcileVirtualIncome(oid));
        assertEquals(7500,walletDb.virtualReceiptBySource(first).allocated);
        assertEquals(7500,available(member));
        assertFalse(wallets.reconcileVirtualIncome(oid));
        assertEquals(7500,walletDb.virtualAllocationTotal(oid));
        var pending=walletDb.pendingVirtualSettlementOrders().stream().filter(row->row.orderId.equals(oid)).findFirst().orElseThrow();
        assertEquals(7500,pending.allocatedAmount);
        assertEquals(9500,pending.requiredAmount);

        var adminHeaders=cookieHeaders(request("POST","/v1/auth/staff/login",map("username",staffAccount("admin"),"password",PASSWORD),Map.of()),true);
        String report="/v1/admin/clubs/reports/revenue",settle=report+"/"+oid+"/settle";
        var before=data(request("GET",report+"?clubId="+clubId+"&q="+oid,null,adminHeaders)).path("items").get(0);
        assertEquals(9500,before.path("clubUnsettled").asInt());
        assertEquals(2000,before.path("clubProfit").asInt());
        assertFalse(before.path("settlementEligible").asBoolean());
        assertEquals(409,request("POST",settle,map("amount",9500),adminHeaders).statusCode());
        bind(member);
        String withdrawal=(String)wallets.withdraw(member.actor,map("amount",7500,"password",PASSWORD,"clubId",clubId),unique()).get("id");
        assertEquals("paid",wallets.action(manager,withdrawal,"paid",Map.of()).get("status"));
        assertEquals(0,available(member));
        assertThrows(ApiException.class,()->orders.act(buyer.actor,oid,"refund",map("amount",10000,"reason","需要人工核对已付款报酬")));

        verifySettledCash(second,secondReference,1000,order.paidAt-1);
        assertTrue(wallets.reconcileVirtualIncome(oid));
        assertTrue(wallets.reconcileVirtualIncome(oid));
        assertEquals(8800,walletDb.virtualReceiptBySource(first).allocated);
        assertEquals(700,walletDb.virtualReceiptBySource(second).allocated);
        assertEquals(9500,walletDb.virtualAllocationTotal(oid));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM wechat_virtual_settlement_allocation WHERE order_id=?",Integer.class,oid));
        assertEquals(8800,jdbc.queryForObject("SELECT amount FROM wechat_virtual_settlement_allocation WHERE order_id=? AND receipt_id=?",Long.class,oid,walletDb.virtualReceiptBySource(first).id));
        assertFalse(walletDb.pendingVirtualSettlementOrders().stream().anyMatch(row->row.orderId.equals(oid)));
        var afterProof=data(request("GET",report+"?clubId="+clubId+"&q="+oid,null,adminHeaders)).path("items").get(0);
        assertTrue(afterProof.path("settlementEligible").asBoolean());
        assertEquals(9500,afterProof.path("clubUnsettled").asInt());
        assertEquals(200,request("POST",settle,map("amount",9500),adminHeaders).statusCode());
        assertEquals(9500,ledgerDb.clubSettlement(oid).amount);
        var income=ledgerDb.income(oid,member.actor.playerId());
        assertEquals("paid",income.status);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM wallet_entry WHERE kind='virtual_release' AND reference_id=?",Integer.class,income.id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM wallet_entry WHERE kind='club_release' AND reference_id=?",Integer.class,income.id));
    }

    @Test void virtualPayoutSimulationCompletesAutomaticallyAfterConfirmedSettlement() throws Exception {
        enableVirtualReconciliationFixture();
        User member=walletMemberAtTwentyPercent();
        Order order=completedVirtualSettlementOrder(user(),List.of(member),500,Duration.ofMinutes(15));
        bind(member);
        assertTrue(order.finishedAt>order.paidAt);
        assertEquals(order.finishedAt,walletDb.orderIncome(order.id).getFirst().releaseAt);

        var memberHeaders=new HashMap<>(bearer(member));
        memberHeaders.put("Idempotency-Key",unique());
        var amount=map("amount",400,"password",PASSWORD);
        String walletPath="/v1/wallet",withdrawalPath=walletPath+"/withdrawals";
        String proof="fixture-recharge-"+unique();
        String recharge=standaloneCash(order,5,"virtual-reconciliation-test-openid",proof);
        assertFalse(wallets.reconcileVirtualIncome(order.id));
        var waitingForWechat=request("GET",walletPath,null,memberHeaders);
        assertEquals(200,waitingForWechat.statusCode(),waitingForWechat::body);
        assertEquals(0,data(waitingForWechat).path("virtualHoldDays").asInt());
        assertEquals(400,data(waitingForWechat).path("virtualPending").asLong());
        assertEquals(0,data(waitingForWechat).path("available").asLong());
        var withoutProof=request("POST",withdrawalPath,amount,memberHeaders);
        assertEquals(409,withoutProof.statusCode(),withoutProof::body);
        assertTrue(walletDb.withdrawals(member.actor.playerId()).isEmpty());

        verifySettledCash(recharge,proof,450,order.paidAt-1000);
        assertTrue(wallets.reconcileVirtualIncome(order.id));
        assertEquals(400,walletDb.virtualReceiptBySource(recharge).allocated);
        assertEquals(400,available(member));
        var submitted=request("POST",withdrawalPath,amount,memberHeaders);
        assertEquals(200,submitted.statusCode(),submitted::body);
        var withdrawal=data(submitted);
        assertEquals("pending",withdrawal.path("status").asText());
        assertEquals(400,withdrawal.path("amount").asLong());
        String id=withdrawal.path("id").asText();
        assertFalse(id.isBlank());
        assertEquals(400L,wallets.summary(member.actor).get("frozen"));

        var financeLogin=request("POST","/v1/auth/staff/login",map("username",staffAccount("finance"),"password",PASSWORD),Map.of());
        assertEquals(200,financeLogin.statusCode(),financeLogin::body);
        var financeHeaders=cookieHeaders(financeLogin,true);
        String payoutPath="/v1/admin/withdrawals/"+id;
        for(int attempt=0;attempt<2;attempt++){
            var recorded=request("POST",payoutPath+"/paid",Map.of(),financeHeaders);
            assertEquals(200,recorded.statusCode(),recorded::body);
            assertEquals("paid",data(recorded).path("status").asText());
        }

        var replay=request("POST",withdrawalPath,amount,memberHeaders);
        assertEquals(200,replay.statusCode(),replay::body);
        assertEquals(id,data(replay).path("id").asText());
        assertEquals("paid",data(replay).path("status").asText());
        var finalWallet=request("GET",walletPath,null,memberHeaders);
        assertEquals(200,finalWallet.statusCode(),finalWallet::body);
        var summary=data(finalWallet);
        assertEquals(0,summary.path("available").asLong());
        assertEquals(0,summary.path("frozen").asLong());
        assertEquals(400,summary.path("settled").asLong());
        assertEquals(1,walletDb.withdrawals(member.actor.playerId()).size());
        assertEquals(List.of("freeze","paid"),jdbc.queryForList(
            "SELECT kind FROM wallet_entry WHERE reference_id=? ORDER BY kind",String.class,id));
    }

    @Test void concurrentVirtualReconciliationCannotAllocateTheSameReceiptMoneyTwice() throws Exception{
        enableVirtualReconciliationFixture();
        User buyer=user(),first=walletMemberAtTwentyPercent(),second=walletMemberAtTwentyPercent();
        Order a=completedVirtualSettlementOrder(buyer,List.of(first),10000),b=completedVirtualSettlementOrder(buyer,List.of(second),10000);
        String reference="verified_"+unique();
        String source=standaloneCash(a,100,"virtual-reconciliation-test-openid",reference);
        verifySettledCash(source,reference,9000,a.paidAt);
        var gate=new CountDownLatch(1);
        try(var workers=Executors.newFixedThreadPool(2)){
            Callable<Boolean> one=()->{gate.await();return wallets.reconcileVirtualIncome(a.id);};
            Callable<Boolean> two=()->{gate.await();return wallets.reconcileVirtualIncome(b.id);};
            var x=workers.submit(one);var y=workers.submit(two);gate.countDown();
            assertNotEquals(x.get(15,TimeUnit.SECONDS),y.get(15,TimeUnit.SECONDS));
        }
        var receipt=walletDb.virtualReceiptBySource(source);
        assertEquals(8000,receipt.allocated);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM wechat_virtual_settlement_allocation WHERE receipt_id=?",Integer.class,receipt.id));
    }

    @Test void historicalCashRequiresFreshNetProofAndCannotBypassKnownLocalRefunds(){
        enableVirtualReconciliationFixture();
        User buyer=user(),member=walletMemberAtTwentyPercent();
        Order order=completedVirtualSettlementOrder(buyer,List.of(member),500);
        String source="C"+unique().substring(1),reference="historic_"+unique();
        String refunded=standaloneCash(order,10,"virtual-reconciliation-test-openid","refunded_"+unique());
        jdbc.update("UPDATE wechat_coin_wallet_recharge SET status='refunded' WHERE id=?",refunded);
        org.mockito.Mockito.when(settlementHistory.find(org.mockito.ArgumentMatchers.eq("wx0000000000000001"),
            org.mockito.ArgumentMatchers.eq("virtual-offer-fixture"),org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(order.paidAt))).thenReturn(List.of(source,refunded));
        org.mockito.Mockito.when(settlementVerifier.verifyHistorical(org.mockito.ArgumentMatchers.eq(source),
            org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(Optional.empty());
        assertFalse(wallets.reconcileVirtualIncome(order.id));assertNull(walletDb.virtualReceiptBySource(source));
        org.mockito.Mockito.verify(settlementVerifier,org.mockito.Mockito.never()).verifyHistorical(
            org.mockito.ArgumentMatchers.eq(refunded),org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString());

        long cashPaidAt=order.paidAt-1000;
        String payerScope=settlementScope("virtual-reconciliation-test-openid");
        var previous=new cn.normanclub.wallet.WalletMapper.SettlementReceipt();
        previous.id=unique();previous.sourceId=source;previous.reference=reference.toUpperCase(Locale.ROOT);
        previous.appId="wx0000000000000001";previous.offerId="virtual-offer-fixture";previous.payerScope=payerScope;
        previous.amount=500;previous.paidAt=cashPaidAt;previous.settledAt=order.paidAt;
        previous.recordedAt=clock.millis();previous.recordedBy="SYSTEM";
        walletDb.insertVirtualReceipt(previous);
        org.mockito.Mockito.when(settlementVerifier.verifyHistorical(org.mockito.ArgumentMatchers.eq(source),
            org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(Optional.of(new WechatVirtualSettlementVerifier.Receipt(reference,source,previous.appId,previous.offerId,
                payerScope,399,cashPaidAt,previous.settledAt)));
        assertFalse(wallets.reconcileVirtualIncome(order.id));assertEquals(0,walletDb.virtualReceiptBySource(source).allocated);
        org.mockito.Mockito.when(settlementVerifier.verifyHistorical(org.mockito.ArgumentMatchers.eq(source),
            org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(Optional.of(new WechatVirtualSettlementVerifier.Receipt(reference,source,previous.appId,previous.offerId,
                payerScope,450,cashPaidAt,previous.settledAt)));
        assertTrue(wallets.reconcileVirtualIncome(order.id));assertEquals(400,walletDb.virtualReceiptBySource(source).allocated);
        assertEquals(400L,wallets.summary(member.actor).get("balance"));assertEquals(400,available(member));
    }

    @Test void unavailableWeChatQueryKeepsReconcilingWithoutMarkingPaymentFailed() {
        var payment = org.mockito.Mockito.mock(PaymentService.class);
        var attempt = new Payment();
        attempt.id = unique();
        org.mockito.Mockito.when(payment.payment(attempt.id)).thenReturn(attempt);
        org.mockito.Mockito.when(payment.configuredFor(attempt)).thenReturn(true);
        org.mockito.Mockito.when(payment.query(attempt.id)).thenThrow(new ApiException(503,"待确认"));
        var task = new Task();
        task.id=unique(); task.type="PAYMENT_QUERY"; task.aggregateId=attempt.id; task.runAt=clock.millis(); task.attempts=12;
        taskDb.enqueue(task);
        new TaskRunner(tasks,orders,orderDb,payment,config,clock,authDb,org.mockito.Mockito.mock(SecurityMapper.class)).execute(task);
        assertEquals("pending",jdbc.queryForObject("SELECT state FROM background_task WHERE id=?",String.class,task.id));
        assertEquals(clock.millis()+3_600_000,jdbc.queryForObject("SELECT run_at FROM background_task WHERE id=?",Long.class,task.id));
    }

    @Test void normalRefundProcessingDoesNotExhaustNetworkFailureRetries(){
        var payment=org.mockito.Mockito.mock(PaymentService.class);var refund=new Refund();refund.id=unique();refund.paymentId=unique();
        org.mockito.Mockito.when(payment.refund(refund.id)).thenReturn(refund);org.mockito.Mockito.when(payment.configuredFor(org.mockito.ArgumentMatchers.any())).thenReturn(true);org.mockito.Mockito.when(payment.processRefund(refund.id)).thenReturn(false);
        Task task=new Task();task.id=unique();task.type="REFUND";task.aggregateId=refund.id;task.runAt=clock.millis();taskDb.enqueue(task);task.attempts=8;
        new TaskRunner(tasks,orders,orderDb,payment,config,clock,authDb,org.mockito.Mockito.mock(SecurityMapper.class)).execute(task);
        assertEquals("pending",jdbc.queryForObject("SELECT state FROM background_task WHERE id=?",String.class,task.id));assertEquals(0,jdbc.queryForObject("SELECT attempts FROM background_task WHERE id=?",Integer.class,task.id));
    }

    @Test void officialAdminCanManagePlatformGamesAndIcons() throws Exception {
        Actor officialAdmin = new Actor("s_official_admin", "管理员", "admin", null, "tok", "staff", false, Actor.OFFICIAL);
        var img = new java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var baos = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "PNG", baos);
        String iconDataUrl = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(baos.toByteArray());

        var created = catalog.createGame(officialAdmin, Map.of(
            "name", "绝地求生",
            "icon", iconDataUrl,
            "regions", List.of("国服", "亚服"),
            "sortOrder", 40
        ));
        String gameId = String.valueOf(created.get("id"));
        assertTrue(String.valueOf(created.get("iconUrl")).startsWith("/v1/catalog/games/" + gameId + "/icon?v="));
        assertTrue(catalog.gameIcon(gameId).length > 16);
        assertTrue(catalog.allGames().stream().anyMatch(g -> gameId.equals(g.get("id")) && "绝地求生".equals(g.get("name"))));

        var updated = catalog.updateGame(officialAdmin, gameId, Map.of("name", "PUBG", "icon", ""));
        assertEquals("PUBG", updated.get("name"));
        assertEquals("", updated.get("iconUrl"));
        assertThrows(ApiException.class, () -> catalog.gameIcon(gameId));

        // Built-in seeded game with existing products cannot be deleted
        assertThrows(ApiException.class, () -> catalog.deleteGame(officialAdmin, "delta"));

        // Newly added unreferenced game can be deleted cleanly
        catalog.deleteGame(officialAdmin, gameId);
        assertFalse(catalog.allGames().stream().anyMatch(g -> gameId.equals(g.get("id"))));
    }

}
