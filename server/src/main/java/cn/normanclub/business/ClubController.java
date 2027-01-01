package cn.normanclub.business;

import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import cn.normanclub.common.ApiResponse;
import cn.normanclub.common.ClubBrand;
import cn.normanclub.common.ReportDateRange;
import cn.normanclub.config.ClubConfig;
import cn.normanclub.config.H5Site;
import cn.normanclub.security.Actor;
import static cn.normanclub.business.Rows.map;
import static cn.normanclub.common.ApiException.require;

@RestController
@RequestMapping("/v1")
public class ClubController {
    private final CatalogService catalog;private final OrderService orders;private final LedgerService ledger;private final ClubConfig config;
    private final MemberEnrollmentService enrollment;
    private final PlatformSwitchService switches;
    public ClubController(MemberEnrollmentService enrollment,CatalogService catalog,OrderService orders,LedgerService ledger,ClubConfig config,PlatformSwitchService switches){this.switches=switches;this.enrollment=enrollment;this.catalog=catalog;this.orders=orders;this.ledger=ledger;this.config=config;}
    @GetMapping("/club") ApiResponse<?> club(HttpServletRequest r){
        Map<String,Object> payload=map("name",ClubBrand.NAME,"commissionBps",2000,"unpaidTimeoutMinutes",10,"announcement","一起出发。下单前请确认游戏区服、任务目标或服务时长。");
        if ("mini-program".equals(r.getHeader("X-Client-Type"))) {
            payload.put("miniIosOrderingEnabled", switches.miniIosOrderingEnabled());
        }
        String filing = H5Site.current(r).filing();
        if (filing.isEmpty()) filing = config.icpBeian;
        if (!filing.isEmpty()) payload.put("icpBeian", filing);
        return ApiResponse.ok(payload,r);
    }
    @GetMapping("/catalog/games") ApiResponse<?> games(HttpServletRequest r){return ApiResponse.ok(catalog.allGames(),r);}
    @GetMapping("/catalog/games/{id}/icon") ResponseEntity<byte[]> gameIcon(@PathVariable String id){
        return ResponseEntity.ok()
            .header("Cache-Control","public, max-age=86400")
            .contentType(MediaType.IMAGE_PNG)
            .body(catalog.gameIcon(id));
    }
    @GetMapping("/admin/games") ApiResponse<?> adminGames(@AuthenticationPrincipal Actor actor,HttpServletRequest request){
        return ApiResponse.ok(catalog.adminGames(actor),request);
    }
    @PostMapping("/admin/games") ApiResponse<?> createGame(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,HttpServletRequest request){
        return ApiResponse.ok(catalog.createGame(actor,body),request);
    }
    @PatchMapping("/admin/games/{id}") ApiResponse<?> updateGame(@AuthenticationPrincipal Actor actor,@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest request){
        return ApiResponse.ok(catalog.updateGame(actor,id,body),request);
    }
    @DeleteMapping("/admin/games/{id}") ApiResponse<?> deleteGame(@AuthenticationPrincipal Actor actor,@PathVariable String id,HttpServletRequest request){
        catalog.deleteGame(actor,id);
        return ApiResponse.ok(null,request);
    }
    @GetMapping("/catalog/clubs") ApiResponse<?> clubs(HttpServletRequest r){return ApiResponse.ok(catalog.publicClubs(),r);}
    @GetMapping("/account/club-follows")
    ApiResponse<?> clubFollows(@AuthenticationPrincipal Actor actor,HttpServletRequest request) {
        return ApiResponse.ok(catalog.clubFollows(actor),request);
    }
    @PostMapping("/account/club-follows")
    ApiResponse<?> setClubFollow(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        return ApiResponse.ok(catalog.setClubFollow(actor,body),request);
    }
    @GetMapping("/catalog/escorts") ApiResponse<?> escorts(@AuthenticationPrincipal Actor a,
            @RequestParam(required=false) String gameId,@RequestParam(required=false) String serviceType,
            @RequestParam(required=false) String query,@RequestParam(required=false) String clubId,
            @RequestParam(defaultValue="false") boolean following,@RequestParam(required=false) String gender,HttpServletRequest r){
        return ApiResponse.ok(catalog.escorts(a,gameId,serviceType,query,clubId,following,gender),r);
    }
    @GetMapping("/catalog/escorts/{id}") ApiResponse<?> escort(@AuthenticationPrincipal Actor a,@PathVariable String id,HttpServletRequest r){
        return ApiResponse.ok(catalog.escort(a,id),r);
    }
    @GetMapping("/account/enrollment")
    ApiResponse<?> enrollment(@AuthenticationPrincipal Actor actor,HttpServletRequest request) {
        return ApiResponse.ok(enrollment.get(actor),request);
    }
    @PostMapping("/account/enrollment/qr")
    ApiResponse<?> saveQr(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        return ApiResponse.ok(enrollment.saveQr(actor,body),request);
    }
    @GetMapping("/catalog/escorts/{id}/voice")
    ResponseEntity<org.springframework.core.io.ByteArrayResource> voice(@PathVariable String id) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
            .body(new org.springframework.core.io.ByteArrayResource(catalog.escortVoice(id)));
    }
    @GetMapping("/catalog/escorts/{id}/avatar") ResponseEntity<byte[]> escortAvatar(@PathVariable String id){
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(catalog.escortAvatar(id));
    }
    @GetMapping("/admin/products") ApiResponse<?> adminProducts(@AuthenticationPrincipal Actor actor,HttpServletRequest request) {
        return ApiResponse.ok(catalog.adminProducts(actor),request);
    }
    @PostMapping("/admin/products") ApiResponse<?> createProduct(@AuthenticationPrincipal Actor actor,
            @RequestBody Map<String,Object> body,HttpServletRequest request) {
        return ApiResponse.ok(catalog.createProduct(actor,body),request);
    }
    @PatchMapping("/admin/products/{id}") ApiResponse<?> updateProduct(@AuthenticationPrincipal Actor actor,@PathVariable String id,
            @RequestBody Map<String,Object> body,HttpServletRequest request) {
        return ApiResponse.ok(catalog.updateProduct(actor,id,body),request);
    }
    @GetMapping("/players") ApiResponse<?> players(@AuthenticationPrincipal Actor a,@RequestParam(required=false)String gameId,HttpServletRequest r){return ApiResponse.ok(catalog.profiles(a,gameId),r);}
    @GetMapping(value="/players/events",produces="text/event-stream") org.springframework.web.servlet.mvc.method.annotation.SseEmitter presence(@AuthenticationPrincipal Actor a,jakarta.servlet.http.HttpServletResponse response){response.setHeader("X-Accel-Buffering","no");return catalog.presence(a);}
    @GetMapping("/catalog/products/{id}/cover") ResponseEntity<byte[]> productCover(@PathVariable String id,@RequestParam String v){
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(catalog.productCover(null,id,v));
    }
    @GetMapping("/admin/products/{id}/cover") ApiResponse<?> previewCover(@AuthenticationPrincipal Actor actor,
            @PathVariable String id,@RequestParam String v,HttpServletRequest r){
        var jpeg=catalog.productCover(actor,id,v);
        return ApiResponse.ok("data:image/jpeg;base64,"+java.util.Base64.getEncoder().encodeToString(jpeg),r);
    }
    @GetMapping("/catalog/products") ApiResponse<?> productPage(@AuthenticationPrincipal Actor actor,
            @RequestParam(required=false)String serviceType,@RequestParam(required=false)String gameId,
            @RequestParam(required=false)String playCategory,@RequestParam(defaultValue="recommended")String sort,
            @RequestParam(required=false)String query,@RequestParam(required=false)String clubId,
            @RequestParam(defaultValue="false")boolean following,@RequestParam(required=false)String cursor,HttpServletRequest r){
        return ApiResponse.ok(catalog.productPage(actor,gameId,serviceType,query,clubId,following,cursor,playCategory,sort),r);
    }
    @GetMapping("/products") ApiResponse<?> products(@RequestParam(defaultValue="public")String scope,
            @RequestParam(required=false)String productId,HttpServletRequest r){
        require("public".equals(scope),400,"只支持查询平台商品");
        return ApiResponse.ok(catalog.products(productId),r);
    }
    @GetMapping("/applications") ApiResponse<?> applications(@AuthenticationPrincipal Actor a,HttpServletRequest r){return ApiResponse.ok(catalog.applications(a),r);}
    @PostMapping("/applications") ApiResponse<?> apply(@AuthenticationPrincipal Actor a,@RequestBody Map<String,Object> body,HttpServletRequest r){return ApiResponse.ok(catalog.apply(a,body),r);}
    @PostMapping("/admin/applications/{id}/review") ApiResponse<?> review(@AuthenticationPrincipal Actor a,@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r){return ApiResponse.ok(catalog.review(a,id,body),r);}
    @PostMapping("/player/availability") ApiResponse<?> availability(@AuthenticationPrincipal Actor a,@RequestBody Map<String,Object> body,HttpServletRequest r){return ApiResponse.ok(catalog.availability(a,body),r);}
    @GetMapping("/player/wallet") ApiResponse<?> wallet(@AuthenticationPrincipal Actor a,HttpServletRequest r){return ApiResponse.ok(ledger.wallet(a),r);}
    @PatchMapping("/admin/players/{id}") ApiResponse<?> player(@AuthenticationPrincipal Actor a,@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r){return ApiResponse.ok(catalog.updateProfile(a,id,body),r);}
    @GetMapping("/admin/orders")
    ApiResponse<?> adminOrders(@AuthenticationPrincipal Actor a,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="8") int pageSize,
            @RequestParam(required=false) String status,@RequestParam(required=false) String serviceType,
            @RequestParam(required=false) String gameId,@RequestParam(defaultValue="") String query,
            @RequestParam(required=false) String startDate,@RequestParam(required=false) String endDate,HttpServletRequest r){
        return ApiResponse.ok(orders.adminPage(a,page,pageSize,status,serviceType,gameId,query,ReportDateRange.parse(startDate,endDate)),r);
    }
    @GetMapping("/orders") ApiResponse<?> orders(@AuthenticationPrincipal Actor a,@RequestParam Map<String,String> filter,HttpServletRequest r){return ApiResponse.ok(orders.list(a,filter),r);}
    @GetMapping("/orders/{id}") ApiResponse<?> order(@AuthenticationPrincipal Actor a,@PathVariable String id,HttpServletRequest r){return ApiResponse.ok(orders.get(a,id),r);}
    @PostMapping("/orders") ApiResponse<?> create(@AuthenticationPrincipal Actor a,@RequestBody Map<String,Object> body,@RequestHeader(value="Idempotency-Key",required=false)String key,HttpServletRequest r){
        // Device hints select a product policy only. Authority still comes from the authenticated session.
        String agent = java.util.Objects.toString(r.getHeader("User-Agent"), "").toLowerCase(java.util.Locale.ROOT);
        boolean miniIos = (a.bearer() || "mini-program".equals(r.getHeader("X-Client-Type"))) &&
            ("ios".equalsIgnoreCase(r.getHeader("X-Mini-Platform")) || "ipados".equalsIgnoreCase(r.getHeader("X-Mini-Platform"))
                || agent.contains("iphone") || agent.contains("ipad") || agent.contains("ipod"));
        return ApiResponse.ok(orders.create(a, body, key, miniIos), r);
    }
    @PostMapping("/orders/grab") ApiResponse<?> grab(@AuthenticationPrincipal Actor a,@RequestBody Map<String,Object> body,HttpServletRequest r){return ApiResponse.ok(orders.grab(a,body),r);}
    @PostMapping("/orders/{id}/{action}") ApiResponse<?> act(@AuthenticationPrincipal Actor a,@PathVariable String id,@PathVariable String action,@RequestBody(required=false)Map<String,Object> body,HttpServletRequest r){return ApiResponse.ok(orders.act(a,id,action,body),r);}
}
