package cn.normanclub.business;

import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import cn.normanclub.auth.AuthMapper;
import cn.normanclub.auth.UserIdentityService;
import cn.normanclub.business.Rows.*;
import cn.normanclub.common.*;
import cn.normanclub.jobs.TaskService;
import cn.normanclub.security.*;
import static cn.normanclub.common.ApiException.require;

@Service
public class OrderService {
    private static final Set<String> STATUSES=Set.of("unpaid","waiting","accepted","serving","confirming","completed","cancelled");
    public static final long AUTO_CONFIRM_DELAY_MS = 3_600_000L;
    private final Crypto crypto;private final PublicOrderPool pool;private final OrderMapper db;private final CatalogMapper catalog;private final CatalogService services;private final AuthMapper users;
    private final LedgerMapper payments;private final LedgerService ledger;private final AuditService audit;private final OrderViews views;private final Clock clock;private final TaskService tasks;
    private final cn.normanclub.wallet.WalletService wallets;private final UserIdentityService identities;
    private final PlatformSwitchService switches;
    public OrderService(OrderMapper db,CatalogMapper catalog,CatalogService services,AuthMapper users,LedgerMapper payments,LedgerService ledger,AuditService audit,OrderViews views,Clock clock,TaskService tasks,PublicOrderPool pool,Crypto crypto,UserIdentityService identities,cn.normanclub.wallet.WalletService wallets,PlatformSwitchService switches){this.switches=switches;this.wallets=wallets;this.identities=identities;this.crypto=crypto;this.pool=pool;this.db=db;this.catalog=catalog;this.services=services;this.users=users;this.payments=payments;this.ledger=ledger;this.audit=audit;this.views=views;this.clock=clock;this.tasks=tasks;}
    public void mayRead(Order o,Actor a){if(a.staff())a.requireClub(o.clubId);require(a.staff()||o.bossId.equals(a.id())||db.members(o.id).stream().anyMatch(m->m.playerId.equals(a.playerId()))||("waiting".equals(o.status)&&Objects.equals(o.preferredPlayerId,a.playerId())&&a.playerId()!=null&&catalog.certificate(a.playerId(),o.clubId,o.serviceType,o.gameId)!=null),403,"无权查看该订单");}
    public Map<String,Object> get(Actor a,String id){Order o=db.order(Inputs.identifier(id));require(o!=null,404,"订单不存在");mayRead(o,a);return views.view(o,a);}
    /** Club management has its own paged read model. The recent-order feed is capped at 500. */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> adminPage(Actor actor,int page,int pageSize,String status,String type,String game,
                                        String query,ReportDateRange dates){
        require(actor.staff()&&actor.clubId()!=null&&!actor.clubId().isBlank(),403,"仅俱乐部管理人员可查询");
        require(page>=1&&pageSize>=1&&pageSize<=200,400,"请检查页码和每页条数");
        var filter=new OrderMapper.AdminFilter();
        filter.clubId=actor.clubId();
        filter.dates=dates;
        filter.type=nonAll(type);
        filter.game=nonAll(game);
        filter.status=nonAll(status);
        if(filter.type!=null)CatalogService.type(filter.type);
        if(filter.game!=null)Inputs.identifier(filter.game);
        require(filter.status==null||STATUSES.contains(filter.status),400,"订单状态无效");
        filter.term=query.isBlank()?null:Inputs.like(query.toLowerCase(Locale.ROOT));
        filter.size=pageSize;
        filter.offset=(page-1L)*pageSize;
        var counts=new LinkedHashMap<String,Long>();
        long total=0;
        for(var row:db.adminCounts(filter)){
            counts.put(row.status,row.total);
            total+=row.total;
        }
        counts.put("all",total);
        long matches=filter.status==null?total:counts.getOrDefault(filter.status,0L);
        var items=filter.offset>=matches?List.of():views.list(db.adminPage(filter),actor,false,null);
        return Rows.map("counts",counts,"totalCount",matches,"items",items,"page",page,"pageSize",pageSize);
    }

    private static boolean eligible(Integer rate,Order order){
        return rate!=null&&CommissionAmounts.accepts(order,rate);
    }

    public List<Map<String,Object>> list(Actor a,Map<String,String> filter){
        require(Set.of("scope","status","serviceType","gameId","query","refund").containsAll(filter.keySet()),400,"筛选条件不受支持");
        String scope=filter.getOrDefault("scope","mine");require(Set.of("mine","all","hall").contains(scope),400,"订单范围无效");
        String type=nonAll(filter.get("serviceType")),game=nonAll(filter.get("gameId")),status=nonAll(filter.get("status")),refund=nonAll(filter.get("refund"));
        if(type!=null)CatalogService.type(type);if(game!=null)services.requireGame(game);
        if(status!=null)require(STATUSES.contains(status),400,"订单状态无效");
        if(refund!=null)require(Set.of("none","pending","processing","refunded","rejected").contains(refund),400,"售后状态无效");
        boolean hall=scope.equals("hall"), memberHall=hall&&!a.staff();
        var qualifications=memberHall?catalog.qualifications(a.playerId()):List.<Qualification>of();
        if(memberHall)require(!qualifications.isEmpty(),403,"尚未取得接单资格");
        String query=filter.get("query")==null?null:Inputs.like(filter.get("query"));
        Profile receiver=memberHall?catalog.profile(a.playerId()):null;
        Map<String,Integer> permissions=receiver!=null&&receiver.approved?qualifications.stream().collect(java.util.stream.Collectors.toMap(q->q.clubId+":"+q.serviceType+":"+q.gameId,q->q.commissionBps)):Map.of();
        List<Order> source=hall?pool.orders():db.list(a.clubId(),a.staff(),false,a.id(),a.playerId(),type,game,status,refund,query);
        String term=filter.getOrDefault("query","").trim().toLowerCase(Locale.ROOT);
        List<Order> selected=source.stream().filter(o->!hall||((a.staff()&&a.clubId().equals(o.clubId)||(!a.staff()&&!o.bossId.equals(a.id())&&eligible(permissions.get(o.clubId+":"+o.serviceType+":"+o.gameId),o)))
            &&(type==null||type.equals(o.serviceType))&&(game==null||game.equals(o.gameId))&&(status==null||status.equals(o.status))&&(refund==null||refund.equals(o.refundStatus))
            &&(term.isEmpty()||(o.id+" "+o.bossName+" "+o.playerName+" "+o.gameName).toLowerCase(Locale.ROOT).contains(term))))
            .sorted(Comparator.comparingLong((Order o)->o.createdAt).reversed()).limit(500).toList();
        return views.list(selected,a,hall,receiver);
    }
    private String nonAll(String value){return value==null||value.isBlank()||value.equals("all")?null:value;}
    @Transactional public Map<String,Object> create(Actor a,Map<String,Object> body,String requestKey){
        return create(a,body,requestKey,false);
    }
    @Transactional public Map<String,Object> create(Actor a,Map<String,Object> body,String requestKey,boolean miniIos){
        a.user();Inputs in=new Inputs(body,"productId","serviceType","task","taskPrice","gameId","region","playerId","referrerId","quantity","copies","note","gameAccount","contactPhone","contactWechat");
        require(requestKey!=null&&requestKey.matches("[A-Za-z0-9_-]{8,80}"),400,"创建订单需要有效的 Idempotency-Key");
        users.lockUser(a.id());identities.requireOrdering(a);String hash=Crypto.sha256(services.encode(new TreeMap<>(body)));Request previous=db.request(a.id(),requestKey);
        if(previous!=null){require(previous.requestHash.equals(hash),409,"同一请求号不能用于不同订单内容");return views.view(db.order(previous.orderId),a);}
        if (miniIos) require(switches.miniIosOrderingEnabled(),403,"请联系客服下单");
        String type=in.has("serviceType")?CatalogService.type(in.text("serviceType",1,12)):"hourly",gameId=in.text("gameId",1,24),region=in.text("region",1,40),productId=in.optional("productId",48);
        require(!in.has("playerId")||!productId.isEmpty(),400,"指定护航者需要选择平台商品");
        require(!in.has("referrerId")||!productId.isEmpty(),400,"选择介绍人需要指定商品");
        Map<String,Object> game=services.requireGame(gameId);require(((List<?>)game.get("regions")).contains(region),400,"请选择有效游戏区服");int quantity=in.integer("quantity",1,8),copies=in.has("copies")?in.integer("copies",1,99):1;

        if(in.has("task"))ServiceText.check(in.text("task",1,200)); // Legacy clients can send only bounded text.
        // Legacy public-order requests also resolve an official catalog item; client price is never used.
        if(productId.isEmpty())productId="club-"+type+"-"+gameId;
        String resolvedProductId=Inputs.identifier(productId);
        Product snapshot=catalog.product(resolvedProductId);require(snapshot!=null&&snapshot.active,409,"商品已下架或不存在");
        var club=services.activeClub(snapshot.clubId);
        Product product=catalog.lockProduct(resolvedProductId);
        require(product!=null&&product.active&&club.id.equals(product.clubId),409,"商品已下架或不存在");
        ServiceText.check(product.title, product.description, in.optional("note",200));
        require(club.checkoutEnabled,409,"该俱乐部尚未完成合作结算资料配置，暂不可下单");
        require(product.gameId.equals(gameId)&&product.serviceType.equals(type),400,"商品游戏或服务类型不一致");
        boolean escort=type.equals("escort");
        if(escort)require(quantity==1,400,"护航按份计价");else require(copies==1,400,"组队订单只需选择服务时长，不支持购买份数");
        String phone=in.optional("contactPhone",24),wechat=in.optional("contactWechat",64);
        if(!in.has("contactWechat")){
            var owner=users.user(a.id());
            if(owner!=null&&owner.defaultWechatCipher!=null)wechat=crypto.decrypt(owner.defaultWechatCipher);
        }
        String digits=phone.replaceAll("[^0-9]","");
        require(phone.matches("\\+?[0-9][0-9 -]{5,23}")&&digits.length()>=7&&digits.length()<=15,400,"请填写有效联系电话（手机或座机）");
        Order o=new Order();o.id=Crypto.id("NC_");o.clubId=club.id;o.clubName=club.name;o.productId=product.id;o.productTitle=Actor.OFFICIAL.equals(club.id)?ClubBrand.catalogTitle(product.title):product.title;o.bossId=a.id();o.bossName=a.name();o.gameId=gameId;o.gameName=(String)game.get("name");o.region=region;o.serviceType=type;o.task="";o.unitPrice=product.price;o.quantity=quantity;o.copies=copies;o.amount=Math.multiplyExact(Math.multiplyExact(o.unitPrice,quantity),copies);o.commissionBps=club.defaultCommissionBps;o.memberCommission=true;o.independentCommission=true;o.status="unpaid";o.refundStatus="none";o.note=in.optional("note",200);o.contactPhoneEnc=crypto.encrypt(phone);o.contactWechatEnc=wechat.isEmpty()?null:crypto.encrypt(wechat);o.createdAt=clock.millis();o.expiresAt=o.createdAt+600_000;
        String account=in.optional("gameAccount",80);
        require(account.codePoints().noneMatch(Character::isISOControl),400,"游戏ID不能包含控制字符");
        o.gameAccountEnc=account.isEmpty()?null:crypto.encrypt(account);
        // The order locks the platform rate. Member-specific club rates lock on joining.
        o.selfOperated=club.selfOperated;
        o.platformBps=club.platformBps;
        if(in.has("referrerId")){
            Profile referrer=services.lockReferrer(in.text("referrerId",1,48),o.clubId);
            o.referrerId=referrer.id;
            o.referrerName=referrer.name;
            o.referralBps=club.referralBps;
        }
        require(CommissionAmounts.accepts(o,o.commissionBps),409,"俱乐部结算比例待核对");
        o.earnings=CommissionAmounts.estimate(o,o.commissionBps);
        if(in.has("playerId")){
            Profile invitee=services.lockInvitee(in.text("playerId",1,48),a.id(),type,gameId,o.clubId);
            require(CommissionAmounts.accepts(o,invitee.commissionBps),409,"该成员当前无法接受邀请，请选择其他成员");
            o.earnings=CommissionAmounts.estimate(o,invitee.commissionBps);
            o.preferredPlayerId=invitee.id;o.preferredPlayerName=invitee.name;
        }
        db.insert(o);
        Request record=new Request();record.ownerId=a.id();record.requestKey=requestKey;record.requestHash=hash;record.orderId=o.id;record.createdAt=clock.millis();db.requestInsert(record);
        tasks.enqueue("CLOSE_ORDER",o.id,o.expiresAt);event(o,a.name(),"订单已创建",null);audit.record(a.name(),"创建订单",o.id,o.gameName+" · "+o.amount+" 分");return views.view(o,a);
    }
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED) public Map<String,Object> act(Actor a,String id,String action,Map<String,Object> body){
        Order o=db.lock(Inputs.identifier(id));require(o!=null,404,"订单不存在");
        if(a.staff())a.requireClub(o.clubId);
        switch(action){
            case "pay" -> throw new ApiException(503,"支付渠道尚未接入，请通过支付尝试接口查询渠道状态");
            case "release" -> {
                lead(o,a);
                Inputs input = new Inputs(body,"version");
                checkVersion(o,input);
                require("accepted".equals(o.status),409,"仅开始服务前可以取消接单");
                returnToHall(o,o.playerName);
            }
            case "accept","assign" -> {
                Inputs in=new Inputs(body,"playerId","reason","version");boolean assign=action.equals("assign");if(assign)a.roles("admin","customer_service");else a.user();
                require(o.paidAt!=null&&Set.of("waiting","accepted").contains(o.status)&&!frozen(o),409,"当前订单不可接取或改派");if(!assign)require(o.status.equals("waiting"),409,"订单已被接取");
                if (assign) {
                    checkVersion(o,in);
                    if (in.optional("playerId",48).isEmpty()) {
                        returnToHall(o,a.name());
                        break;
                    }
                }
                String pid=assign?in.text("playerId",1,48):a.playerId();Profile p=catalog.lockProfile(pid);validMember(o,p);if(!assign)require(o.preferredPlayerId==null||o.preferredPlayerId.equals(pid),403,"这是其他成员的指定邀请");
                if(Objects.equals(o.playerId,pid)&&o.status.equals("accepted"))return views.view(o,a);
                String reason=in.optional("reason",200);
                String previous=o.playerName;db.release(o.id);db.clearMembers(o.id);db.occupy(pid,o.id);add(o,p,0);o.playerId=p.id;o.playerName=p.name;o.status="accepted";event(o,assign?a.name():p.name,previous==null?"成员已接单":"订单已改派",(previous==null?"":previous+" → ")+p.name+(reason.isEmpty()?"":" · "+reason));
            }
            case "add-assistant" -> {Inputs in=new Inputs(body,"playerId");lead(o,a);require(o.serviceType.equals("escort")&&o.status.equals("accepted")&&!frozen(o),409,"仅待开始的护航订单可以添加副手");List<Member> members=db.members(o.id);require(members.size()<8,409,"协作人数已达上限");Profile p=catalog.lockProfile(in.text("playerId",1,48));validMember(o,p);require(members.stream().noneMatch(m->m.playerId.equals(p.id)),409,"该成员已加入协作");db.occupy(p.id,o.id);add(o,p,members.stream().mapToInt(m->m.position).max().orElse(0)+1);event(o,o.playerName,"已添加副手",p.name+(o.memberCommission?" · 服务金额均分后按各自比例抽佣":" · 沿用旧订单净报酬均分规则"));}
            case "remove-assistant" -> {Inputs in=new Inputs(body,"playerId");lead(o,a);require(o.serviceType.equals("escort")&&o.status.equals("accepted")&&!frozen(o),409,"当前不可变更协作成员");String pid=in.text("playerId",1,48);require(!pid.equals(o.playerId)&&db.members(o.id).stream().anyMatch(m->m.playerId.equals(pid)),400,"只能移除已加入的副手");db.removeMember(o.id,pid);db.releaseMember(o.id,pid);event(o,o.playerName,"已移除副手",null);}
            case "start" -> {new Inputs(body);lead(o,a);require(o.status.equals("accepted")&&!frozen(o),409,"当前无法开始服务");o.status="serving";o.startedAt=clock.millis();event(o,o.playerName,"服务已开始",null);}
            case "finish" -> {
                Inputs in = new Inputs(body,"note","taskCompleted");
                lead(o,a);
                require(o.status.equals("serving")&&!frozen(o),409,"当前无法提交完成");
                String legacyNote = in.optional("note",200);
                o.status = "confirming";
                long submittedAt=event(o,o.playerName,OrderMapper.COMPLETION_SUBMITTED_EVENT,legacyNote.isEmpty()?null:legacyNote);
                tasks.enqueue("AUTO_CONFIRM_ORDER",o.id,submittedAt+AUTO_CONFIRM_DELAY_MS);
            }
            case "confirm" -> {
                new Inputs(body);owner(o,a);if(o.status.equals("completed"))return views.view(o,a);
                require(o.status.equals("confirming")&&!frozen(o),409,"当前无法确认完成");
                complete(o,a.name(),"用户确认完成");
            }
            case "cancel" -> {new Inputs(body);if(!Set.of("admin","customer_service").contains(a.role()))owner(o,a);require(o.status.equals("unpaid"),409,"已付款订单请申请售后退款");require(payments.payments(o.id).stream().noneMatch(p->Set.of("creating","pending","unknown").contains(p.status)
                && !(cn.normanclub.payment.WechatVirtualPaymentGateway.CHANNEL.equals(p.channel) && "pending".equals(p.status))),409,"支付结果待确认，请稍后再试");o.status="cancelled";event(o,a.name(),"订单已取消",null);}
            case "refund" -> {Inputs in=new Inputs(body,"amount","reason");
                if(!Set.of("admin","customer_service").contains(a.role())){
                    owner(o,a);
                    // Serialize a user's new refund and account retirement while retaining order-first locking.
                    var buyer=users.lockUser(a.id());
                    require(buyer!=null&&!buyer.disabled,403,"当前账号暂不可用");
                }
                require(payments.clubSettlement(o.id)==null,409,"该订单的俱乐部报酬已付款，请联系客服人工核对退款");
                require(o.paidAt!=null&&!o.status.equals("cancelled")&&Set.of("none","rejected").contains(o.refundStatus)&&(o.settlementId==null||wallets.refundable(o)),409,"该订单已提现或正在提现，请联系客服处理退款");Refund r=new Refund();r.id=Crypto.id("RF_");r.orderId=o.id;r.paymentId=o.paymentId;r.amount=in.integer("amount",1,o.amount);
                var payment=payments.payment(o.paymentId);
                if (payment!=null && cn.normanclub.payment.WechatVirtualPaymentGateway.CHANNEL.equals(payment.channel)) {
                    cn.normanclub.payment.WechatVirtualPaymentGateway.coins(r.amount);
                    require(r.amount==o.amount,409,"小程序金币订单只支持全额退还原金币");
                }
                r.reason=in.optional("reason",200);if(r.reason.isEmpty())r.reason="用户申请售后";r.status="pending";r.createdAt=clock.millis();payments.insertRefund(r);o.refundId=r.id;o.refundAmount=r.amount;o.refundReason=r.reason;o.refundStatus="pending";event(o,a.name(),"已申请退款",r.reason);}
            case "review-refund" -> {Inputs in=new Inputs(body,"approve","note");a.roles("admin","finance");require(o.refundStatus.equals("pending"),409,"该退款已经处理");Refund r=payments.lockRefund(o.refundId);require(r!=null,409,"退款记录缺失");r.reviewNote=in.optional("note",500);r.reviewedAt=clock.millis();o.refundReviewNote=r.reviewNote.isEmpty()?null:r.reviewNote;
                if(in.bool("approve")){
                    require(payments.clubSettlement(o.id)==null,409,"俱乐部报酬已付款，请人工核对退款");
                    r.status="processing";o.refundStatus="processing";
                    tasks.enqueue("REFUND",r.id,clock.millis());
                    event(o,a.name(),"退款审核通过，等待渠道处理",o.refundReviewNote);
                }else{r.status="rejected";o.refundStatus="rejected";ledger.credit(o);event(o,a.name(),"退款申请未通过",o.refundReviewNote);}payments.updateRefund(r);}
            default -> throw new ApiException(404,"接口不存在");
        }
        if(Set.of("refund","review-refund").contains(action))wallets.refundState(o,db);
        persistAction(o,a.name(),action);
        return views.view(db.order(o.id),a);
    }
    private void checkVersion(Order order,Inputs input) {
        if (input.has("version")) require(input.integer("version",0,Integer.MAX_VALUE)==order.version,409,"订单已更新，请刷新后重试");
    }

    private void returnToHall(Order order,String actor) {
        require(order.paidAt!=null && order.startedAt==null && order.settlementId==null && !frozen(order)
            && ("accepted".equals(order.status) || ("waiting".equals(order.status) && order.preferredPlayerId!=null)),
            409,"仅待开始或定向待接单的订单可以退回大厅");
        db.release(order.id);
        db.clearMembers(order.id);
        order.playerId=null;
        order.playerName=null;
        order.preferredPlayerId=null;
        order.preferredPlayerName=null;
        order.earnings=CommissionAmounts.estimate(order,order.commissionBps);
        order.status="waiting";
        event(order,actor,"订单已退回接单大厅",null);
    }

    private void persistAction(Order o,String actor,String action){
        if(o.memberCommission){
            var members=db.members(o.id);
            if(!members.isEmpty())CommissionAmounts.updateTotals(o,members);
        }
        require(db.update(o)==1,409,"订单已更新，请刷新后重试");pool.changed();services.statusChanged();audit.record(actor,"订单操作："+action,o.id,"状态："+o.status+"；售后："+o.refundStatus);
    }
    private void complete(Order order,String actor,String label){
        order.status="completed";order.finishedAt=clock.millis();db.release(order.id);ledger.credit(order);
        String mode=cn.normanclub.wallet.WalletService.incomeFundMode(payments.payment(order.paymentId));
        if("virtual_pending".equals(mode))tasks.enqueueVirtualSettlement(order.id,order.finishedAt);
        String note=switch(mode){
            case "virtual_pending" -> "成员报酬已记入本俱乐部钱包，微信虚拟支付到账足额覆盖成员报酬后可提现";
            case "real" -> "成员报酬已计入本俱乐部可提现余额";
            default -> "模拟报酬已记账，仅供验收";
        };
        event(order,actor,label,note);
    }
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public boolean autoConfirm(String id){
        Order order=db.lock(id);
        if(order==null||!"confirming".equals(order.status)||order.paidAt==null||frozen(order))return true;
        Long submittedAt=db.completionSubmittedAt(id);
        if(submittedAt==null)return true;
        if(clock.millis()-submittedAt<AUTO_CONFIRM_DELAY_MS)return false;
        complete(order,"系统","超时自动确认完成");
        persistAction(order,"系统","auto-confirm");
        return true;
    }
    private boolean frozen(Order o){return Set.of("pending","processing").contains(o.refundStatus);}
    private void owner(Order o,Actor a){a.user();require(o.bossId.equals(a.id()),403,"只能操作自己下单的订单");}
    private void lead(Order o,Actor a){a.user();require(Objects.equals(o.playerId,a.playerId())&&a.playerId()!=null,403,"仅接单负责人可以操作");}
    private void validMember(Order o,Profile p){
        var cert=p==null?null:catalog.certificate(p.id,o.clubId,o.serviceType,o.gameId);
        require(cert!=null&&cert.available,403,"该成员未获得本俱乐部的接单资格或已被禁止接单");
        p.commissionBps=cert.commissionBps;
        require(CommissionAmounts.accepts(o,p.commissionBps),409,"当前成员的结算比例与该订单不匹配，请联系俱乐部");
        require(catalog.activeAccount(p.userId)>0&&!p.userId.equals(o.bossId)&&p.approved,403,"当前账号不可用、资格不匹配或为下单用户本人");
    }
    private void add(Order o,Profile p,int position){Member m=new Member();m.orderId=o.id;m.playerId=p.id;m.name=p.name;m.position=position;m.commissionBps=o.memberCommission?p.commissionBps:null;db.addMember(m);}
    public long event(Order o,String actor,String label,String note){Event e=new Event();e.id=Crypto.id("ev_");e.orderId=o.id;e.at=clock.millis();e.actor=actor;e.label=label;e.note=note;db.event(e);return e.at;}
    @Transactional public Map<String,Object> grab(Actor a,Map<String,Object> body){
        a.user();Inputs in=new Inputs(body,"serviceType","gameId");String type=CatalogService.type(in.text("serviceType",1,12)),game=in.optional("gameId",24);if(!game.isEmpty())services.requireGame(game);
        Profile p=catalog.profile(a.playerId());
        var allowed=catalog.qualifications(a.playerId()).stream().filter(q->q.available&&type.equals(q.serviceType))
            .collect(java.util.stream.Collectors.toMap(q->q.clubId+":"+q.gameId,q->q.commissionBps));
        require(p!=null&&!allowed.isEmpty()&&p.approved,409,"请确认已入驻且平台已允许接单");
        for(Order candidate:pool.orders())if(!candidate.bossId.equals(a.id())&&type.equals(candidate.serviceType)&&(game.isEmpty()||game.equals(candidate.gameId))&&allowed.containsKey(candidate.clubId+":"+candidate.gameId)){
            Order current=db.lock(candidate.id);
            if(current==null||!current.status.equals("waiting")||current.paidAt==null||current.preferredPlayerId!=null||current.playerId!=null||frozen(current))continue;
            if(!eligible(allowed.get(current.clubId+":"+current.gameId),current))continue;
            return act(a,current.id,"accept",Map.of());
        }
        throw new ApiException(404,"当前筛选下暂无可接取的公共单");
    }
    @Transactional public boolean closeExpired(String id){
        Order o=db.lock(id);if(o==null||!o.status.equals("unpaid"))return true;if(o.expiresAt>clock.millis())return false;
        // A cash top-up never pays this order, but an unresolved coin debit must keep it reserved.
        var attempts=payments.payments(id);
        var unresolved=attempts.stream().filter(p->cn.normanclub.payment.WechatVirtualPaymentGateway.CHANNEL.equals(p.channel)
            &&"unknown".equals(p.status)).findFirst().orElse(null);
        if (unresolved!=null) {
            tasks.flagReview("VIRTUAL_DEBIT_REVIEW",unresolved.id,"订单期限已过，金币扣减结果待核对原单号");
            return false;
        }
        if(attempts.stream().anyMatch(p->!cn.normanclub.payment.WechatVirtualPaymentGateway.CHANNEL.equals(p.channel)
            &&Set.of("creating","pending","unknown").contains(p.status)))return false;
        o.status="cancelled";require(db.update(o)==1,409,"订单状态冲突");event(o,"系统","超时未支付，订单已关闭",null);audit.record("系统","自动关闭订单",id,"待支付已满 10 分钟");return true;
    }
}
