package cn.normanclub.business;

import java.time.Clock;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import cn.normanclub.business.Rows.*;
import cn.normanclub.security.*;
import cn.normanclub.common.*;
import static cn.normanclub.common.ApiException.require;
import static cn.normanclub.business.Rows.map;

@Service
public class CatalogService {
    private final CatalogMapper db;private final OrderMapper orders;private final AuditService audit;private final JsonMapper json;private final Clock clock;private final PresenceUpdates updates;
    private final MemberEnrollmentService enrollment;
    private final HomeRankingService rankings;
    public CatalogService(MemberEnrollmentService enrollment,CatalogMapper db,OrderMapper orders,AuditService audit,
                          JsonMapper json,Clock clock,PresenceUpdates updates,HomeRankingService rankings){
        this.enrollment=enrollment;this.db=db;this.orders=orders;this.audit=audit;
        this.json=json;this.clock=clock;this.updates=updates;this.rankings=rankings;
    }
    public org.springframework.web.servlet.mvc.method.annotation.SseEmitter presence(Actor actor){return updates.subscribe(actor);}
    public void statusChanged(){updates.changed();}
    public static final List<Map<String,Object>> GAMES=List.of(
        map("id","delta","name","三角洲","short","D","color","#90c6aa","tagline","明确目标，默契撤离","regions",List.of("国服")),
        map("id","valorant","name","无畏契约","short","V","color","#fa6c76","tagline","默契配合，漂亮拿下","regions",List.of("国服 · 华东","国服 · 华南","国服 · 华北")),
        map("id","lol","name","英雄联盟","short","L","color","#d7ad65","tagline","下一局，一起翻盘","regions",List.of("艾欧尼亚","峡谷之巅","黑色玫瑰")));
    public static Map<String,Object> game(String id){return GAMES.stream().filter(g->g.get("id").equals(id)).findFirst().orElseThrow(()->new ApiException(400,"请选择有效游戏"));}

    private Map<String,Object> gameView(CatalogMapper.PlatformGame g){
        List<String> regions;
        try {
            regions = g.regions == null || g.regions.isBlank() ? List.of("国服") : strings(g.regions);
        } catch (Exception ignored) {
            regions = List.of("国服");
        }
        if (regions.isEmpty()) regions = List.of("国服");
        String iconUrl = g.iconVersion > 0 ? "/v1/catalog/games/" + g.id + "/icon?v=" + g.iconVersion : "";
        return map(
            "id", g.id,
            "name", g.name,
            "short", g.shortCode == null || g.shortCode.isBlank() ? g.name.substring(0, 1) : g.shortCode,
            "color", g.color == null || g.color.isBlank() ? "#90c6aa" : g.color,
            "tagline", g.tagline == null ? "" : g.tagline,
            "regions", regions,
            "iconUrl", iconUrl,
            "sortOrder", g.sortOrder
        );
    }

    @Transactional(readOnly=true)
    public List<Map<String,Object>> allGames(){
        var list = db.platformGames();
        if (list == null || list.isEmpty()) return GAMES;
        return list.stream().map(this::gameView).toList();
    }

    @Transactional(readOnly=true)
    public Map<String,Object> requireGame(String id){
        require(id != null && !id.isBlank() && id.length() <= 24, 400, "请选择有效游戏");
        var row = db.platformGame(id);
        require(row != null, 400, "请选择有效游戏");
        return gameView(row);
    }

    @Transactional(readOnly=true)
    public byte[] gameIcon(String id){
        require(id != null && id.matches("[A-Za-z0-9_-]{1,24}"), 404, "游戏图标不存在");
        var row = db.platformGameIcon(id);
        require(row != null && row.iconImage != null && row.iconImage.length > 0, 404, "游戏图标不存在");
        return row.iconImage;
    }

    @Transactional(readOnly=true)
    public List<Map<String,Object>> adminGames(Actor actor){
        actor.requireOfficialAdmin();
        return allGames();
    }

    private List<String> parseRegions(Object raw){
        if (raw == null) return List.of("国服");
        require(raw instanceof List<?>, 400, "游戏区服格式无效");
        List<String> out = new ArrayList<>();
        for (Object item : (List<?>) raw) {
            require(item instanceof String, 400, "游戏区服格式无效");
            String trimmed = ((String) item).trim();
            if (!trimmed.isEmpty()) {
                require(trimmed.length() <= 32, 400, "单个区服名称不能超过 32 字");
                if (!out.contains(trimmed)) out.add(trimmed);
            }
        }
        require(out.size() <= 12, 400, "最多配置 12 个区服");
        return out.isEmpty() ? List.of("国服") : out;
    }

    @Transactional
    public Map<String,Object> createGame(Actor actor, Map<String,Object> body){
        actor.requireOfficial();
        actor.roles("admin");
        Inputs in = new Inputs(body, "id", "name", "icon", "regions", "color", "tagline", "sortOrder");
        String name = in.text("name", 1, 40);
        String id;
        if (in.has("id") && !in.optional("id", 24).isEmpty()) {
            id = in.text("id", 2, 24).toLowerCase(Locale.ROOT);
            require(id.matches("[a-z0-9][a-z0-9_-]{1,23}"), 400, "游戏标识仅支持 2-24 位小写字母、数字、横线或下划线");
        } else {
            id = "g_" + Crypto.id("").replace("-", "").substring(0, 10).toLowerCase(Locale.ROOT);
        }
        require(db.platformGame(id) == null, 409, "该游戏标识已存在");
        require(db.platformGameNameConflict(name, "") == 0, 409, "游戏名称已存在");
        List<String> regions = in.has("regions") ? parseRegions(body.get("regions")) : List.of("国服");
        String color = in.has("color") && !in.optional("color", 16).isEmpty() ? in.text("color", 4, 16) : "#90c6aa";
        require(color.matches("#[0-9a-fA-F]{3,8}"), 400, "颜色格式无效");
        String tagline = in.has("tagline") ? in.optional("tagline", 120) : "";
        int sortOrder = in.has("sortOrder") ? in.integer("sortOrder", 0, 9999) : 100;
        byte[] iconBytes = null;
        String iconMime = null;
        long now = clock.millis();
        long iconVersion = 0;
        if (in.has("icon")) {
            Object rawIcon = body.get("icon");
            if (rawIcon instanceof String s && !s.isBlank()) {
                iconBytes = GameIconImage.decode(s);
                iconMime = "image/png";
                iconVersion = now;
            }
        }
        var row = new CatalogMapper.PlatformGame();
        row.id = id;
        row.name = name;
        row.shortCode = name.substring(0, 1).toUpperCase(Locale.ROOT);
        row.color = color;
        row.tagline = tagline;
        row.regions = encode(regions);
        row.iconImage = iconBytes;
        row.iconMime = iconMime;
        row.iconVersion = iconVersion;
        row.sortOrder = sortOrder;
        row.createdAt = now;
        row.updatedAt = now;
        try {
            db.insertPlatformGame(row);
        } catch (DuplicateKeyException ex) {
            throw new ApiException(409, "游戏名称或标识已存在");
        }
        audit.record(actor.name(), "新增平台游戏", id, name);
        return gameView(row);
    }

    @Transactional
    public Map<String,Object> updateGame(Actor actor, String id, Map<String,Object> body){
        actor.requireOfficial();
        actor.roles("admin");
        require(id != null && id.matches("[A-Za-z0-9_-]{1,24}"), 400, "游戏标识无效");
        var row = db.lockPlatformGame(id);
        require(row != null, 404, "游戏不存在");
        Inputs in = new Inputs(body, "name", "icon", "regions", "color", "tagline", "sortOrder");
        if (in.has("name")) {
            String name = in.text("name", 1, 40);
            require(db.platformGameNameConflict(name, id) == 0, 409, "游戏名称已存在");
            row.name = name;
            row.shortCode = name.substring(0, 1).toUpperCase(Locale.ROOT);
        }
        if (in.has("regions")) {
            row.regions = encode(parseRegions(body.get("regions")));
        }
        if (in.has("color") && !in.optional("color", 16).isEmpty()) {
            String color = in.text("color", 4, 16);
            require(color.matches("#[0-9a-fA-F]{3,8}"), 400, "颜色格式无效");
            row.color = color;
        }
        if (in.has("tagline")) {
            row.tagline = in.optional("tagline", 120);
        }
        if (in.has("sortOrder")) {
            row.sortOrder = in.integer("sortOrder", 0, 9999);
        }
        long now = clock.millis();
        row.updatedAt = now;
        try {
            db.updatePlatformGame(row);
        } catch (DuplicateKeyException ex) {
            throw new ApiException(409, "游戏名称已存在");
        }
        if (in.has("icon")) {
            Object rawIcon = body.get("icon");
            if (rawIcon == null || (rawIcon instanceof String s && s.isBlank())) {
                row.iconImage = null;
                row.iconMime = null;
                row.iconVersion = 0;
            } else {
                require(rawIcon instanceof String, 400, "游戏图标格式无效");
                row.iconImage = GameIconImage.decode((String) rawIcon);
                row.iconMime = "image/png";
                row.iconVersion = now;
            }
            db.updatePlatformGameIcon(row);
        }
        audit.record(actor.name(), "修改平台游戏", id, row.name);
        return gameView(row);
    }

    @Transactional
    public void deleteGame(Actor actor, String id){
        actor.requireOfficial();
        actor.roles("admin");
        require(id != null && id.matches("[A-Za-z0-9_-]{1,24}"), 400, "游戏标识无效");
        var row = db.lockPlatformGame(id);
        require(row != null, 404, "游戏不存在");
        require(db.platformGameCount() > 1, 409, "平台至少需要保留一款游戏");
        int refs = db.gameReferenceCount(id, "%\"" + id + "\"%");
        require(refs == 0, 409, "该游戏已有商品、订单或成员资格记录，无法删除");
        db.deletePlatformGame(id);
        audit.record(actor.name(), "删除平台游戏", id, row.name);
    }
    public static String type(String value){require(Set.of("hourly","escort").contains(value),400,"请选择组队或护航类型");return value;}
    public List<String> strings(String data){return json.readValue(data,new TypeReference<List<String>>(){});}
    public String encode(Object data){return json.writeValueAsString(data);}
    public boolean qualified(Profile p,String type,String game){
        return p!=null&&p.approved&&db.qualifications(p.id).stream()
            .anyMatch(q->q.serviceType.equals(type)&&q.gameId.equals(game));
    }
    @Transactional(readOnly=true)
    public List<CatalogMapper.ClubCard> publicClubs() {
        var cards=rankings.layout("clubs").arrange(db.clubCards(),club->club.id);
        // Match the member detail page's public catalog, including the historical copy filter.
        record ServiceKey(String gameId,String serviceType) {}
        var prices=products().stream().collect(Collectors.groupingBy(p->p.clubId,
            Collectors.toMap(p->new ServiceKey(p.gameId,p.serviceType),p->p.price,Math::min,LinkedHashMap::new)));
        for(var card:cards){
            var entries=prices.get(card.id);
            card.offers=entries==null?List.of():entries.entrySet().stream()
                .map(e->new CatalogMapper.ClubOffer(e.getKey().gameId(),e.getKey().serviceType(),e.getValue())).toList();
        }
        return cards;
    }

    public Map<String,Object> clubFollows(Actor actor) {
        actor.user();
        return map("userId",actor.id(),"clubIds",db.followedClubs(actor.id()));
    }

    @Transactional
    public Map<String,Object> setClubFollow(Actor actor,Map<String,Object> body) {
        actor.user();
        require(actor.id().equals(body.get("expectedUserId")),409,"登录账号已变化");
        require(body.get("following") instanceof Boolean,400,"请指定收藏状态");
        String club = Inputs.identifier(body.get("clubId") instanceof String id ? id : null);
        require(club.length()<=48,400,"俱乐部标识过长");
        // Serialize changes with account closure and other sessions for this user.
        require(db.lockFollower(actor.id())!=null,403,"账号已停用");
        if (Boolean.TRUE.equals(body.get("following"))) {
            db.followClub(actor.id(),activeClub(club).id,clock.millis());
        } else {
            db.unfollowClub(actor.id(),club);
        }
        return clubFollows(actor);
    }

    public CatalogMapper.ClubOption activeClub(String id) {
        // Operational status and commission are configurable for every club, including the official club.
        var club=db.lockActiveClub(Inputs.identifier(id));
        require(club!=null&&club.id.equals(id),409,"俱乐部当前未营业");
        return club;
    }
    private List<Map<String,Object>> memberships(List<Qualification> entries) {
        return entries.stream().map(q->map("clubId",q.clubId,"clubName",q.clubName,"serviceType",q.serviceType,
            "gameId",q.gameId,"available",q.available)).toList();
    }
    public Profile self(Actor actor){actor.user();Profile p=db.byUser(actor.id());require(p!=null,404,"用户档案不存在");return p;}
    public Map<String,Object> profileView(Profile p){return profileView(p,db.qualifications(p.id),orders.busy(p.id)!=null);}
    private Map<String,Object> profileView(Profile p,List<Qualification> q,boolean busy){
        Map<String,List<String>> directions=q.stream().collect(Collectors.groupingBy(v->v.serviceType,LinkedHashMap::new,Collectors.mapping(v->v.gameId,Collectors.toList())));
        return map("memberships",memberships(q),"id",p.id,"userId",p.userId,"name",p.name,"subtitle",ClubBrand.profileSubtitle(p.subtitle),"gameIds",strings(p.gameIds),"tags",strings(p.tags),"rating",p.rating,"completed",p.completed,"price",p.price,"commissionBps",p.commissionBps,"color",p.color,"avatar",p.avatar,"available",q.stream().anyMatch(v->v.available),"busy",busy,"approved",p.approved&&!q.isEmpty(),"qualifications",new ArrayList<>(directions.keySet()),"qualificationGames",directions,"bio",p.bio);
    }
    public List<Map<String,Object>> profiles(Actor actor,String game){
        if(game!=null)requireGame(game);Map<String,List<Qualification>> q=db.allQualifications(actor.clubId(),false).stream().collect(Collectors.groupingBy(v->v.playerId));Set<String> busy=new HashSet<>(actor.staff()?orders.busyInClub(actor.clubId()):orders.busyPlayers());
        return db.profiles(actor.clubId()).stream().filter(p->actor.staff()||q.containsKey(p.id)||p.userId.equals(actor.id()))
            .filter(p->game==null||q.getOrDefault(p.id,List.of()).stream().anyMatch(v->v.gameId.equals(game)))
            .map(p->{
                var certs=q.getOrDefault(p.id,List.of());
                if(actor.staff()&&!certs.isEmpty()){
                    p.gameIds=encode(certs.stream().map(c->c.gameId).distinct().toList());
                    p.commissionBps=certs.getFirst().commissionBps;
                }
                var view=profileView(p,certs,busy.contains(p.id));
                if(actor.staff())view.remove("completed");
                return view;
            }).toList();
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> escorts(Actor visitor,String game,String type,String query){
        return escorts(visitor,game,type,query,null);
    }
    public List<Map<String,Object>> escorts(Actor visitor,String game,String type,String query,String club){
        return escorts(visitor,game,type,query,club,false);
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> escorts(Actor visitor,String game,String type,String query,String club,boolean following){
        return escorts(visitor,game,type,query,club,following,null);
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> escorts(Actor visitor,String game,String type,String query,String club,boolean following,String gender){
        require(gender==null||Set.of("male","female").contains(gender),400,"性别筛选无效");
        String search=query==null||query.isBlank()?null:Inputs.like(query.toLowerCase(Locale.ROOT));
        return publicProfiles(visitor,null,game,type,search,directoryClubs(club),follower(visitor,following),gender);
    }
    private static String follower(Actor visitor,boolean following) {
        if(!following)return null;
        require(visitor!=null,401,"请先登录");
        visitor.user();
        return visitor.id();
    }
    private static List<String> directoryClubs(String club){
        if(club==null)return null;
        String[] ids=club.split(",",-1);
        var clubs=Arrays.stream(ids).map(Inputs::identifier).distinct().toList();
        require(clubs.stream().allMatch(value->value.length()<=48),400,"俱乐部标识过长");
        return clubs;
    }
    @Transactional(readOnly=true) public Map<String,Object> escort(Actor visitor,String id){
        var profiles=publicProfiles(visitor,Inputs.identifier(id),null,null,null,null,null,null);
        require(!profiles.isEmpty(),404,"该护航者资料暂不可用");
        return profiles.getFirst();
    }
    private List<Map<String,Object>> publicProfiles(Actor visitor,String id,String game,String type,String search,List<String> clubs,String follower,String gender){
        if(game!=null)requireGame(game);
        if(type!=null)type(type);
        var layout=id==null?rankings.layout("members"):null;
        var publicProfiles=db.escorts(visitor==null||visitor.staff()?null:visitor.id(),id,game,type,search,clubs,follower,
                layout==null?null:layout.ids(),gender);
        if(publicProfiles.isEmpty())return List.of();
        if(layout!=null)publicProfiles=layout.arrange(publicProfiles,p->p.id);
        var qualifications=db.directoryQualifications(publicProfiles.stream().map(p->p.id).toList(),clubs,follower)
                .stream().collect(Collectors.groupingBy(v->v.playerId));
        Set<String> busy=new HashSet<>(orders.busyPlayers());
        return publicProfiles.stream().map(p->{
            var entries=qualifications.getOrDefault(p.id,List.of());
            var directions=entries.stream().collect(Collectors.groupingBy(
                    q->q.serviceType,LinkedHashMap::new,Collectors.mapping(q->q.gameId,Collectors.toList())));
            return map("id",p.id,"name",p.name,"gameIds",directions.values().stream().flatMap(List::stream).distinct().toList(),
                    "qualifications",new ArrayList<>(directions.keySet()),"qualificationGames",directions,
                    "memberships",memberships(entries),"available",entries.stream().anyMatch(v->v.available&&(game==null||v.gameId.equals(game))&&(type==null||v.serviceType.equals(type))),"busy",busy.contains(p.id),"bio",p.bio,
                    "gender",p.gender,"following",p.followed,"voiceDurationMs",p.voiceDurationMs,
                    "voiceUrl",p.voiceDurationMs==null?null:"/v1/catalog/escorts/"+p.id+"/voice",
                    "avatarUrl",p.hasAvatar?"/v1/catalog/escorts/"+p.id+"/avatar":"");
        }).toList();
    }
    public byte[] escortVoice(String id) {
        var voice=db.voice(Inputs.identifier(id));
        require(voice!=null,404,"该成员暂无语音简介");
        return voice.clip;
    }
    public byte[] escortAvatar(String id){
        var image=db.escortAvatar(Inputs.identifier(id));
        require(image!=null&&image.escortJpeg!=null,404,"该护航者暂无公开头像");
        return image.escortJpeg;
    }

    /** Referrals use the active club roster, independent of game and accepting new work. */
    public Profile lockReferrer(String playerId,String clubId) {
        Profile referrer=db.lockProfile(Inputs.identifier(playerId));
        require(referrer!=null&&referrer.approved&&db.activeAccount(referrer.userId)>0
                &&db.qualifications(playerId).stream().anyMatch(q->clubId.equals(q.clubId)),
                409,"介绍人不在当前商品所属俱乐部，请重新选择");
        return referrer;
    }

    /** Order and payment take this lock after locking the selected product. */
    public Profile lockInvitee(String playerId,String buyerId,String type,String game,String club){
        Profile player=db.lockProfile(Inputs.identifier(playerId));
        var cert=db.certificate(playerId,club,type,game);
        require(player!=null&&!player.userId.equals(buyerId)&&player.approved&&cert!=null&&cert.available
                        &&db.activeAccount(player.userId)>0,
                409,"该护航者当前无法接受此游戏和服务类型的邀请");
        player.commissionBps=cert.commissionBps;
        return player;
    }
    public List<Product> products(){return products(null);}
    public List<Product> products(String productId){
        return db.publicProducts(productId==null?null:Inputs.identifier(productId)).stream()
                .filter(this::publishable).map(this::displayProduct).toList();
    }
    private boolean publishable(Product p){
        return ServiceText.allowed(p.title) && ServiceText.allowed(p.description) && ServiceText.allowed(p.playCategory);
    }

    @Transactional(readOnly=true)
    public byte[] productCover(Actor staff,String id,String version){
        if(staff!=null)staff.roles("admin","viewer");
        var cover=db.productCover(Inputs.identifier(id),version,staff==null?null:staff.clubId());
        require(cover!=null && cover.jpeg!=null,404,"商品封面不存在");
        if(staff==null)require(ServiceText.allowed(cover.title) && ServiceText.allowed(cover.description)
                && ServiceText.allowed(cover.playCategory),404,"商品封面不存在");
        return cover.jpeg;
    }

    private static String category(String value){
        String name=value==null?"":value.strip();
        require(!name.isEmpty() && name.length()<=16 && !"全部".equals(name)
                && name.chars().noneMatch(Character::isISOControl),400,"请填写 1 至 16 字的玩法类目，不能使用“全部”");
        ServiceText.check(name);
        return name;
    }

    private static long sortValue(Product row,String sort){
        return switch(sort){
            case "priceAsc","priceDesc" -> row.price;
            case "heatAsc","heatDesc" -> row.heat;
            default -> row.createdAt;
        };
    }

    private static final int PAGE_SIZE=10;
    @Transactional(readOnly=true)
    public Map<String,Object> productPage(Actor visitor,String game,String type,String query,String club,boolean following,
            String cursor,String playCategory,String sort){
        if(type!=null)type(type);
        if(playCategory!=null)playCategory=category(playCategory);
        require(Set.of("recommended","priceAsc","priceDesc","heatAsc","heatDesc").contains(sort),400,"商品排序方式无效");
        boolean recommended="recommended".equals(sort);
        if(game!=null)requireGame(game);
        var clubs=directoryClubs(club);
        var user=follower(visitor,following);
        var term=query==null?"":query.strip().toLowerCase(Locale.ROOT);
        var search=term.isEmpty()?null:Inputs.like(term);
        var matchingGames=allGames().stream().filter(g->g.get("name").toString().toLowerCase(Locale.ROOT).contains(term))
                .map(g->g.get("id").toString()).toList();
        var layout=rankings.layout("products");
        List<String> pins=recommended?layout.ids():List.of();
        // Categories belong to the whole game, including products beyond page one.
        List<String> categories=cursor==null && clubs!=null && clubs.size()==1 && !following
                ? db.playCategories(clubs.getFirst(),game).stream().filter(ServiceText::allowed).toList() : null;
        long afterValue=0;
        String id=null;
        if(cursor!=null){
            require(cursor.matches("[0-9]{1,18}:[a-zA-Z0-9_-]{1,48}:[0-9]{1,10}"),400,"商品分页标识无效");
            String[] parts=cursor.split(":");
            require(layout.revision()==Long.parseLong(parts[2]),409,"商品列表已更新，请下拉刷新");
            afterValue=Long.parseLong(parts[0]);
            id=parts[1];
        }
        var items=new ArrayList<Product>();
        // Look ahead for a visible product. Historical copy rejected by the content
        // check must not truncate a page or cause a false end of the catalog.
        while(true){
            var batch=db.productPage(type,game,clubs,user,search,matchingGames,afterValue,id,PAGE_SIZE+1,pins,
                    playCategory,sort,sort.endsWith("Asc"));
            for(var product:batch){
                if(!publishable(product))continue;
                if(items.size()==PAGE_SIZE){
                    // Pins precede natural rows in the first query. With at most five pins
                    // on a ten-item page, the last item is always a natural cursor anchor.
                    var last=items.getLast();
                    return map("items",cursor==null&&recommended?layout.arrange(items,p->p.id):items,
                            "playCategories",categories,"nextCursor",sortValue(last,sort)+":"+last.id+":"+layout.revision());
                }
                items.add(displayProduct(product));
            }
            if(batch.size()<=PAGE_SIZE)return map("items",cursor==null&&recommended?layout.arrange(items,p->p.id):items,
                    "playCategories",categories);
            afterValue=sortValue(batch.getLast(),sort);
            id=batch.getLast().id;
        }
    }
    private Product displayProduct(Product product) {
        boolean official=Actor.OFFICIAL.equals(product.clubId);
        product.checkoutEnabled=Boolean.TRUE.equals(db.checkoutEnabled(product.clubId));
        if(official) product.sellerName="君茂电竞";
        product.task="";
        product.coverUrl=product.coverKey==null?null:"/v1/catalog/products/"+product.id+"/cover?v="+product.coverKey;
        if(official) product.title=ClubBrand.catalogTitle(product.title);
        return product;
    }
    public List<Product> adminProducts(Actor actor) {
        actor.roles("admin","viewer");
        return db.adminProducts(actor.clubId()).stream().map(this::displayProduct).toList();
    }
    @Transactional public Product createProduct(Actor actor, Map<String,Object> body) {
        actor.roles("admin");
        Inputs in = new Inputs(body,"gameId","serviceType","title","description","price","requestId","playCategory","cover");
        Product product = new Product();
        product.gameId = in.text("gameId",1,24);
        requireGame(product.gameId);
        product.serviceType = type(in.text("serviceType",1,12));
        product.title = in.text("title",1,40);
        product.playCategory = category(in.optional("playCategory",16));
        String cover=in.optional("cover",62_000);
        byte[] jpeg=cover.isEmpty()?null:BannerImage.decodeProduct(cover);
        product.coverKey=jpeg==null?null:Crypto.sha256(cover);
        product.description = in.optional("description",200);
        ServiceText.check(product.title, product.description);
        product.price = in.integer("price",100,100000);
        require(product.price % 100 == 0,400,"新商品须使用整元单价，以支持小程序金币支付");
        product.task = "";
        String requestId = in.optional("requestId",80);
        require(requestId.isEmpty() || requestId.matches("[A-Za-z0-9_-]{8,80}"),400,"商品保存请求号无效");
        product.id = requestId.isEmpty() ? Crypto.id("product_")
            : "product_" + Crypto.sha256(actor.id() + ":" + requestId).substring(0,32);
        product.clubId = actor.clubId();
        product.sellerName = activeClub(product.clubId).name;
        product.active = false;
        product.createdAt = clock.millis();
        try {
            db.insertProduct(product);
        } catch (DuplicateKeyException conflict) {
            Product existing = requestId.isEmpty() ? null : db.lockProduct(product.id);
            require(existing != null && existing.gameId.equals(product.gameId) && existing.serviceType.equals(product.serviceType)
                && existing.title.equals(product.title) && existing.description.equals(product.description)
                && existing.playCategory.equals(product.playCategory)
                && Objects.equals(existing.coverKey,product.coverKey)
                && existing.price == product.price && existing.clubId.equals(actor.clubId()),
                409,"该保存请求已处理，请刷新商品列表");
            return displayProduct(existing);
        }
        if(jpeg!=null)db.insertCover(product.id,jpeg);
        audit.record(actor.name(),"新增俱乐部商品",product.id,product.title);
        return displayProduct(product);
    }
    @Transactional public Product updateProduct(Actor actor,String id,Map<String,Object> body) {
        actor.roles("admin");
        Inputs in = new Inputs(body,"title","description","price","active","playCategory","cover");
        require(!body.isEmpty(),400,"请提供需要更新的商品信息");
        Product product = db.lockProduct(Inputs.identifier(id));
        require(product != null,404,"俱乐部商品不存在");
        actor.requireClub(product.clubId);
        List<String> changes = new ArrayList<>();
        if (in.has("title")) {
            String title = in.text("title",1,40);
            if (!title.equals(product.title)) changes.add("商品名称");
            product.title = title;
        }
        if (in.has("description")) {
            String description = in.text("description",0,200);
            if (!description.equals(product.description)) changes.add("商品说明");
            product.description = description;
        }
        if (in.has("price")) {
            int price = in.integer("price",100,100000);
            if (price != product.price) changes.add("单价由 " + product.price + " 分改为 " + price + " 分");
            product.price = price;
        }
        if (in.has("active")) {
            boolean active = in.bool("active");
            if (active != product.active) changes.add(active ? "上架" : "下架");
            product.active = active;
        }
        if(in.has("playCategory")){
            String name=category(in.optional("playCategory",16));
            if(!name.equals(product.playCategory))changes.add("玩法类目");
            product.playCategory=name;
        }
        if(in.has("cover")){
            String cover=in.text("cover",0,62_000);
            String key=cover.isEmpty()?null:Crypto.sha256(cover);
            if(!Objects.equals(key,product.coverKey)){
                byte[] jpeg=cover.isEmpty()?null:BannerImage.decodeProduct(cover);
                db.deleteCover(product.id);
                if(jpeg!=null)db.insertCover(product.id,jpeg);
                product.coverKey=key;
                changes.add("商品封面");
            }
        }
        if (in.has("title") || in.has("description") || product.active) ServiceText.check(product.title, product.description,product.playCategory);
        if (!changes.isEmpty()) {
            db.updateProduct(product);
            audit.record(actor.name(),"更新俱乐部商品",product.id,String.join("、",changes));
        }
        return displayProduct(product);
    }
    public Map<String,Object> applicationView(Application a){return map("clubId",a.clubId,"clubName",a.clubName,"id",a.id,"userId",a.userId,"playerId",a.playerId,"name",a.name,"serviceType",a.serviceType,"gameIds",strings(a.gameIds),"introduction",a.introduction,"status",a.status,"score",a.score,"reviewNote",a.reviewNote,"createdAt",a.createdAt,"reviewedAt",a.reviewedAt);}
    public List<Map<String,Object>> applications(Actor a){return db.applications(a.staff(),a.id(),a.clubId()).stream().map(this::applicationView).toList();}
    @Transactional public Map<String,Object> apply(Actor actor,Map<String,Object> body){
        actor.user();Inputs in=new Inputs(body,"clubId","clubName","serviceType","gameIds","introduction","memberNickname","memberPhone","gender","expectedUserId");
        require(!in.has("expectedUserId")||actor.id().equals(in.text("expectedUserId",1,48)),409,"登录账号已变化，请重新打开入驻页");
        String type=type(in.text("serviceType",1,12));List<String> games=in.strings("gameIds",1);String gameId=games.getFirst();var targetGame=requireGame(gameId);
        require(in.has("clubId")&&in.has("clubName"),400,"请选择俱乐部 ID 和名称");
        String number=in.text("clubId",6,6);
        require(number.matches("[0-9]{6}"),400,"俱乐部 ID 应为 6 位数字");
        String id=db.activeClubId(number);
        require(id!=null,409,"未找到营业中的俱乐部，请重新选择");
        var club=activeClub(id);
        require(club.name.equals(in.text("clubName",2,40)),409,"俱乐部 ID 和名称不匹配，请重新选择");
        Profile p=db.lockProfile(self(actor).id);
        require(p!=null&&db.activeAccount(actor.id())>0,403,"当前账号不可用");
        require(db.certificate(p.id,club.id,type,gameId)==null,409,"该游戏的该类型已取得资格");
        require(db.pendingForPlayer(p.id,club.id,type).stream().noneMatch(a->strings(a.gameIds).contains(gameId)),409,"该游戏该类型已有申请正在审核或考核中");
        enrollment.register(actor,p,in);
        String intro=in.optional("introduction",500);
        ServiceText.check(intro);
        Application a=new Application();
        a.clubId=club.id;a.clubName=club.name;a.id=Crypto.id("AP_");a.userId=actor.id();a.playerId=p.id;a.name=p.name;
        a.serviceType=type;a.gameIds=encode(List.of(gameId));a.introduction=intro;a.status="pending";
        a.activeKey=Crypto.sha256(club.id+":"+actor.id()+":"+type+":"+gameId);a.createdAt=clock.millis();
        db.insertApplication(a);
        audit.record(actor.name(),"提交入驻申请",a.id,club.name+" · "+targetGame.get("name")+" · "+(type.equals("escort")?"护航资格":"组队资格"));
        return applicationView(a);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Map<String,Object> review(Actor actor,String id,Map<String,Object> body){
        actor.roles("admin");Inputs in=new Inputs(body,"status","score","note");String status=in.text("status",1,16);
        require(Set.of("assessment","approved","rejected").contains(status),400,"审核操作无效");
        String note=in.optional("note",500);
        var snapshot=db.application(Inputs.identifier(id));require(snapshot!=null,404,"申请不存在");
        actor.requireClub(snapshot.clubId);
        var club=db.lockActiveClub(snapshot.clubId);
        require(club!=null&&club.id.equals(snapshot.clubId),409,"俱乐部当前未营业");
        // Account retirement closes applications under the same member lock.
        Profile p=db.lockProfile(snapshot.playerId);require(p!=null&&db.openAccount(p.userId)>0,404,"用户档案不存在");
        Application a=db.lockApplication(id);require(a!=null,404,"申请不存在");require(Set.of("pending","assessment").contains(a.status),409,"该申请已处理");require(strings(a.gameIds).size()==1,409,"考核申请需按游戏分别处理");
        if(status.equals("assessment"))require(a.status.equals("pending"),409,"已进入专项考核");
        if(status.equals("approved")){
            require(a.status.equals("assessment"),409,"需先通过资料审核");a.score=in.integer("score",60,100);
            boolean firstInClub=db.qualifications(p.id).stream().noneMatch(q->q.clubId.equals(a.clubId));
            if(firstInClub){
                if(actor.official())p.commissionBps=club.defaultCommissionBps;
                else db.initSetting(a.clubId,p.id,club.defaultCommissionBps);
            }
            for(String game:strings(a.gameIds)){Qualification q=new Qualification();q.clubId=a.clubId;q.playerId=p.id;q.serviceType=a.serviceType;q.gameId=game;q.grantedAt=clock.millis();db.grant(q);}
            p.approved=true;List<String> games=new ArrayList<>(strings(p.gameIds));games.addAll(strings(a.gameIds));p.gameIds=encode(games.stream().distinct().toList());db.updateProfile(p);
        }else if(in.has("score"))a.score=in.integer("score",0,100);
        a.status=status;a.reviewNote=note;a.reviewedAt=clock.millis();if(!status.equals("assessment"))a.activeKey=null;db.updateApplication(a);
        String auditDetail=status.equals("approved")?"专项考核通过，成绩 "+a.score+" 分":status.equals("rejected")?"申请未通过":"资料审核通过，安排专项考核";
        audit.record(actor.name(),"审核入驻申请",a.id,note.isEmpty()?auditDetail:note);
        updates.changed();return applicationView(a);
    }
    public Map<String,Object> availability(Actor actor,Map<String,Object> body){throw new ApiException(403,"接单状态由平台管理，用户不能修改");}
    @Transactional public Map<String,Object> updateProfile(Actor actor,String id,Map<String,Object> body){
        actor.roles("admin");Inputs in=new Inputs(body,"available","approved","commissionBps");
        var club=db.lockClubTerms(actor.clubId());
        require(club!=null&&club.id.equals(actor.clubId()),409,"俱乐部未入驻或已停用");
        Profile p=db.lockProfile(Inputs.identifier(id));require(p!=null&&db.openAccount(p.userId)>0,404,"成员不存在");
        var certs=db.qualifications(p.id).stream().filter(q->q.clubId.equals(actor.clubId())).toList();
        require(!certs.isEmpty(),404,"本俱乐部没有该成员");
        boolean available=in.has("available")?in.bool("available"):certs.getFirst().available;
        int bps=in.has("commissionBps")?in.integer("commissionBps",0,10000):certs.getFirst().commissionBps;
        if(in.has("commissionBps")){
            require(bps>=club.referralBps,409,"成员抽佣不能低于本俱乐部的推荐返点");
            require(club.platformBps==null||CommissionAmounts.compatible(club.platformBps,bps),409,"该成员的俱乐部抽佣与平台抽佣合计不能超过 100%");
        }
        if(in.has("approved")){
            require(!in.bool("approved")&&!(in.has("available")&&in.bool("available")),400,"必须通过入驻考核授予资格");
            db.revokeClub(actor.clubId(),p.id);
            available=false;
            p.approved=!db.qualifications(p.id).isEmpty();
        }
        if(actor.official()){p.available=available;p.commissionBps=bps;}
        else db.updateSetting(actor.clubId(),p.id,available,bps);
        db.updateProfile(p);updates.changed();
        p.available=available;
        p.commissionBps=bps;
        var scoped=db.qualifications(p.id).stream().filter(q->q.clubId.equals(actor.clubId())).toList();
        p.gameIds=encode(scoped.stream().map(q->q.gameId).distinct().toList());
        String action=in.has("available")?(p.available?"允许接单":"禁止接单"):"更新成员";
        audit.record(actor.name(),action,p.id,"成员资格及俱乐部抽佣状态已同步，俱乐部抽佣 "+p.commissionBps+" 基点");var view=profileView(p,scoped,orders.busyInClub(actor.clubId()).contains(p.id));
        view.remove("completed");
        return view;
    }
}
