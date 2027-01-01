<script setup lang="ts">
import {stopVoice} from '../services/voice';
import MemberOnboarding from './MemberOnboarding.vue';
import type {ApplicationInput,MemberEnrollment} from '@stellar/core';
import {copyText} from '../services/display';
import {backToParent} from '../services/navigation';
import {isIosMini,orderNeedsSupport,reservationOnly,showOrderSupport} from '../services/order-platform';
import { computed, onMounted, onUnmounted, nextTick, provide, ref, watch } from 'vue';
import {socialLoginKey} from '../services/club-page';
import {accountHeaderStyle,getPlatformLayout,isWeixinMiniProgram} from '../services/platform';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import CheckoutQuantity from './CheckoutQuantity.vue';
import { acceptanceMode, accountServiceAvailable, api, useIdentity, httpMode, type ClubWorkspace } from '../store';
import SmsLogin from './SmsLogin.vue';
import GameIcon from './GameIcon.vue';
import { registerGames } from '../services/game-icons';
import CatalogPager from './CatalogPager.vue';
import junmaoIcon from '../static/junmao.png';
import {createFeedSwipe,homeFilters,homeTabs,homeIndex,type HomeTab} from '../services/home-catalog';
import CheckoutMemberPicker from './CheckoutMemberPicker.vue';
import ClubHall from './ClubHall.vue';
import ClubAccountOverview from './ClubAccountOverview.vue';
import ClubOrderList from './ClubOrderList.vue';
// #ifdef MP-WEIXIN
import WechatVirtualPaymentSandbox from './WechatVirtualPaymentSandbox.vue';
// #endif
import {orderIncome,virtualIncomeHoldNotice} from '../services/order-income';
import {orderConfirmation} from '../services/order-confirmation';
import {canRecruitMember,canReferMember} from '../services/escort-catalog';
import type {EscortProfile} from '@stellar/core';
import {receivingOrders,receivingBlockReason} from '../services/service-availability';
import {matchesPersonalOrderScope} from '../services/order-scope';
import {isRecruitmentFlow,sharedProductPath,type ClubFlow,type ClubFlowKind} from '../services/club-flow';
import {useRecruitmentEntry} from '../services/recruitment-entry';
import {recruitmentEligibility} from '../services/recruitment-eligibility';
import {useButtonKeys} from '../services/button-keys';
import {subscribeStatusChanges} from '../services/presence';
import {receivableHallOrders,type HallScope} from '../services/hall-orders';
import {assistantOptions} from '../services/assistant-options';
import {currentWechatLoginChannel,restoreWechatCheckout,takeWechatCallback,WECHAT_UNBOUND} from '../services/wechat-login';
import {MINI_PROGRAM_NAME,customerServiceQrUrl,isWechatUserAgent,resolveH5CustomerServiceRedirect} from '../services/customer-service';
import {cashAmount,miniOrderAmount,orderAmount} from '../services/mobile-amounts';
import { ApiError, CATALOG_TTL_MS, mobileRefreshResources, refreshDelay, canServe, money, statusLabels, serviceLabels, time, orderMembers, participantEarnings, orderSummary, orderUnits, orderCopies, MAX_ORDER_COPIES, validContactPhone, type UserIdentity, type Game, type Player, type Order, type Settlement, type ClubSettings, type ServiceType, type Application, type Product, type WechatCustomerService } from '@stellar/core';
defineOptions({options:{styleIsolation:'apply-shared'}});
useButtonKeys('.club-nav [role="button"], .club-bottom-nav [role="button"]');
const props=defineProps<{personalView?:'orders';initialStatus?:string;flow?:ClubFlow}>();
const personalView=props.personalView;
const flow=props.flow;
const recruitFlow=isRecruitmentFlow(flow);
const identity=useIdentity();
const recruitment=useRecruitmentEntry();
provide(socialLoginKey,()=>navigate('me'));
const wechatCallback=httpMode&&!personalView&&!flow&&typeof window!=='undefined'?takeWechatCallback():null;
const checkoutAfterWechat=restoreWechatCheckout(wechatCallback);
watch(()=>identity.session?.userId,(id,previous)=>{
  if(previous&&id!==previous){catalogFeed.value='recommended';filters.value=homeFilters();}
  if(!id&&previous){resetAccountView();if(accountServiceAvailable&&!personalView&&!flow)void load();}
  else if(id&&id!==previous){
    if(previous&&flow)resetAccountView();
    if(previous||!refreshing.value)void load();
  }
});
const platformLayout=ref(getPlatformLayout());
const webViewport=ref<{height:number;width:number;top:number;left:number}|null>(null);
function updateWebViewport(){
  // #ifdef H5
  const viewport=window.visualViewport;webViewport.value={height:viewport?.height||window.innerHeight,width:viewport?.width||window.innerWidth,top:viewport?.offsetTop||0,left:viewport?.offsetLeft||0};
  // #endif
}
function listenWebViewport(add:boolean){
  // #ifdef H5
  if(add){updateWebViewport();window.addEventListener('resize',updateWebViewport);window.visualViewport?.addEventListener('resize',updateWebViewport);window.visualViewport?.addEventListener('scroll',updateWebViewport);}
  else{window.removeEventListener('resize',updateWebViewport);window.visualViewport?.removeEventListener('resize',updateWebViewport);window.visualViewport?.removeEventListener('scroll',updateWebViewport);}
  // #endif
}
const viewportStyle=computed(()=>platformLayout.value?{height:platformLayout.value.windowHeight+'px','--club-viewport-height':platformLayout.value.windowHeight+'px'}:webViewport.value?{height:webViewport.value.height+'px',width:webViewport.value.width+'px',top:webViewport.value.top+'px',left:webViewport.value.left+'px','--club-viewport-height':webViewport.value.height+'px'}:{});
const topbarStyle=computed(()=>accountHeaderStyle(platformLayout.value));
const homeNavStyle=computed(()=>{
  const layout=platformLayout.value;
  if(!layout)return {};
  return {height:Math.max(layout.navHeight,layout.status+44)+'px',paddingTop:layout.status+'px',paddingRight:layout.rightPadding+'px'};
});
const appStyle=computed(()=>platformLayout.value?{
  '--club-safe-bottom':platformLayout.value.safeBottom+'px',
  '--catalog-nav-height':homeNavStyle.value.height,
}:{});
const tab=ref<'home'|'me'>('home'),statusFilter=ref('all');
const catalogFeed=ref<HomeTab>('recommended'),filters=ref(homeFilters());
const activeIndex=computed(()=>homeIndex(catalogFeed.value));
const workerView=computed(()=>identity.workspace==='worker');
const activeMobileView=computed(()=>{
  if(personalView)return 'orders';
  if(flow)return recruitFlow?'checkout':(flow.kind==='onboarding'||flow.kind==='help')?'me':'orders';
  return tab.value==='home'&&workerView.value?'hall':tab.value;
});
const games=ref<Game[]>([]),players=ref<Player[]>([]),orders=ref<Order[]>([]),hall=ref<Order[]>([]),settlements=ref<Settlement[]>([]),settings=ref<ClubSettings|null>(null),applications=ref<Application[]>([]);
const products=ref<Product[]>([]),selectedProduct=ref<Product|null>(null);
const iosCatalog=isIosMini()&&!personalView&&!flow;
const hideProducts=computed(()=>reservationOnly(settings.value,iosCatalog));
const selectedEscort=ref<EscortProfile|null>(null);
const selectedReferrer=ref<EscortProfile|null>(null);
const referrerPicker=ref<InstanceType<typeof CheckoutMemberPicker>>();
const memberPicker=ref<InstanceType<typeof CheckoutMemberPicker>>();
const catalogComponent=ref<InstanceType<typeof CatalogPager>>();
const userIdentity=ref<UserIdentity|null>(null);
const simulatedBuyer=computed(()=>isWeixinMiniProgram && userIdentity.value?.userId===identity.session?.userId && userIdentity.value?.status==='simulated');
const hallScope=ref<HallScope>('public');
const loading=ref(true),refreshing=ref(false),busy=ref(false),error=ref('');
const wechatNotice=computed(()=>{
  const login=flow?.wechatLogin ?? (wechatCallback?.kind==='login'?wechatCallback.result:undefined);
  if(login){
    if(login==='unbound')return WECHAT_UNBOUND;
    if(login==='error')return '微信登录失败，请重试或使用手机号登录';
    return loading.value?'正在恢复微信登录…':'微信登录未完成，请重试或使用手机号登录';
  }
  return wechatCallback?.kind==='bind'?'请登录并在编辑资料中查看微信绑定状态':'';
});
type Sheet='identity-required'|'checkout'|'pay'|'order'|'refund'|'finish'|'help'|'assistants'|'onboarding';
const sheet=ref<Sheet|null>(null),selectedOrder=ref<Order|null>(null);
const flowTitles:Record<Sheet,string>={'identity-required':'下单资格',checkout:'商品详情',pay:'订单支付',order:'订单详情',
  refund:'申请售后',finish:'提交完成',help:'联系客服',assistants:'添加副手',onboarding:'申请入驻'};
const pageTitle=computed(()=>recruitFlow?(sheet.value==='checkout'?'商品详情':identity.session?'招募资格':'登录后招募'):
  flow&&flow.kind!=='recruit-entry'?flowTitles[sheet.value??flow.kind]:personalView?
  (workerView.value?'我的接单':'我的订单'):'');
const contentScrollTop=ref(0);
let lastContentScrollTop=0;
function trackContentScroll(event:{detail:{scrollTop:number}}){lastContentScrollTop=event.detail.scrollTop;}
function resetContentScroll(){contentScrollTop.value=lastContentScrollTop;void nextTick(()=>{contentScrollTop.value=0;lastContentScrollTop=0;});}
const checkoutType=ref<ServiceType>('hourly'),quantity=ref(1),copies=ref(1),contactPhone=ref(''),contactWechat=ref(''),gameAccount=ref('');
const refundReason=ref(''),refundAmount=ref(0);
const refundMode=ref<'cash'|'coins'|'checking'|'unavailable'>('cash');
const now=ref(Date.now()),toast=ref('');let toastTimer:ReturnType<typeof setTimeout>;let interval:ReturnType<typeof setTimeout>;let ticker:ReturnType<typeof setInterval>;
const me=computed(()=>players.value.find(p=>p.userId===identity.session?.userId));
const isMine=(o:Order)=>o.bossId===identity.session?.userId;
const sharePath=computed(()=>{
  if(!identity.session)return null;
  if(sheet.value==='checkout')return sharedProductPath(selectedProduct.value?.id,selectedReferrer.value?.id);
  const order=selectedOrder.value;
  if(sheet.value==='order'&&order&&isMine(order))return sharedProductPath(order.productId,order.referrerId);
  return null;
});
function copyProductLink(){
  // #ifdef H5
  if(sharePath.value)copyText(window.location.origin+window.location.pathname+'#'+sharePath.value);
  // #endif
}
const isLead=(o:Order)=>!!o.playerId&&o.playerId===me.value?.id;
const isInvited=(o:Order)=>!!me.value&&o.status==='waiting'&&o.preferredPlayerId===me.value.id;
const canReceiveOrders=computed(()=>{
  const profile=me.value;
  return !!profile&&games.value.some(game=>canServe(profile,'hourly',game.id)||canServe(profile,'escort',game.id));
});
const receiving=computed(()=>receivingOrders(me.value));
const canOpenWorkerView=computed(()=>canReceiveOrders.value||orders.value.some(order=>
  matchesPersonalOrderScope(order,'assigned',identity.session?.userId,me.value?.id)));
watch(canOpenWorkerView,allowed=>{if(!allowed)identity.workspace='buyer';});
const displayHall=computed(()=>receivableHallOrders(hallScope.value==='public'?hall.value:orders.value,hallScope.value,me.value,identity.session?.userId));
const roleOrders=computed(()=>orders.value.filter(order=>
  matchesPersonalOrderScope(order,workerView.value?'assigned':'created',identity.session?.userId,me.value?.id)));
const baseFilters=[{value:'all',label:'全部'},{value:'waiting',label:'待接单'},{value:'accepted',label:'待服务'},
  {value:'serving',label:'服务中'},{value:'confirming',label:'待确认'},{value:'completed',label:'已完成'},
  {value:'refund',label:'售后'},{value:'cancelled',label:'已取消'}];
const orderFilters=computed(()=>workerView.value?baseFilters:[
  baseFilters[0],{value:'unpaid',label:'待付款'},...baseFilters.slice(1)
]);
function matchesOrderStatus(order:Order,status:string){
  if(status==='all')return true;
  if(status==='refund')return refundFrozen(order)||order.refundStatus==='refunded';
  if(status==='active')return ['waiting','accepted','serving','confirming'].includes(order.status);
  return order.status===status;
}
const displayOrders=computed(()=>roleOrders.value.filter(order=>matchesOrderStatus(order,statusFilter.value)));
const shortcutStatus=computed(()=>workerView.value?
  [{status:'accepted',label:'待服务',icon:'calendar'},{status:'serving',label:'服务中',icon:'flag'},
    {status:'confirming',label:'待确认',icon:'reload'},{status:'completed',label:'已完成',icon:'checkbox'}]:
  [{status:'unpaid',label:'待付款',icon:'wallet'},{status:'waiting',label:'待接单',icon:'calendar'},
    {status:'serving',label:'服务中',icon:'flag'},{status:'confirming',label:'待确认',icon:'reload'}]);
const orderShortcuts=computed(()=>shortcutStatus.value.map(item=>({...item,
  count:roleOrders.value.filter(order=>matchesOrderStatus(order,item.status)).length
})));
const orderIncomeById=computed(()=>Object.fromEntries(orders.value.map(o=>[o.id,orderIncome(o,me.value?.id,settlements.value)])));
const selectedIncome=computed(()=>selectedOrder.value?orderIncome(selectedOrder.value,me.value?.id,settlements.value):null);
const selectedConfirmation=computed(()=>selectedOrder.value?orderConfirmation(selectedOrder.value,now.value,!isMine(selectedOrder.value)):null);
watch(()=>selectedConfirmation.value?.due,(due,previous)=>{
  if(due&&previous===false&&appVisible&&sheet.value==='order')void load(true,true);
});
const checkoutPrice=computed(()=>selectedProduct.value?.price||0);
const checkoutTotal=computed(()=>checkoutPrice.value*(checkoutType.value==='escort'?copies.value:quantity.value));
const assistantSearch=ref('');
const assistantCandidates=computed(()=>assistantOptions(players.value,selectedOrder.value,assistantSearch.value));
watch(sheet,value=>{if(value==='assistants')assistantSearch.value='';});
const gameName=(id:string)=>games.value.find(g=>g.id===id)?.name||id;
const activeCount=computed(()=>roleOrders.value.filter(order=>matchesOrderStatus(order,'active')).length);
function showEventNote(note?:string){return !!note&&!/抽佣|佣金|扣佣|服务费/.test(note);}
function notify(message:string){toast.value=message;clearTimeout(toastTimer);toastTimer=setTimeout(()=>toast.value='',3200);}
async function run(job:()=>Promise<void>){if(busy.value)return;busy.value=true;try{await job();}catch(e){notify(e instanceof Error?e.message:'操作失败，请重试');}finally{busy.value=false;}}
let catalogLoadedAt=0,loadedUserId='',refreshAgain=false,refreshVisibleAgain=false,flowReady=false;
let refreshCatalogAgain=false;
let loadInFlight:Promise<void>|undefined;
const guestHome=computed(()=>accountServiceAvailable&&!identity.session&&!personalView&&!flow);
const guestHelpFlow=computed(()=>flow?.kind==='help'&&!identity.session);
const customerService=ref<WechatCustomerService|null>(null);
const customerServiceLoading=ref(false);
const csQrFailed=ref(false);
const csQrUrl=computed(()=>httpMode&&customerService.value?.qrCodeAvailable&&!csQrFailed.value
  ?customerServiceQrUrl(import.meta.env.VITE_API_BASE_URL||''):'');
const h5WechatBrowser=typeof navigator!=='undefined'&&isWechatUserAgent(navigator.userAgent);
const h5CustomerServiceUrl=computed(()=>!isWeixinMiniProgram&&typeof navigator!=='undefined'
  ?resolveH5CustomerServiceRedirect(customerService.value,navigator.userAgent):null);
async function loadCustomerService():Promise<WechatCustomerService|null>{
  if(!accountServiceAvailable)return customerService.value;
  customerServiceLoading.value=true;
  try{
    const info=await api.wechatCustomerService();
    csQrFailed.value=false;
    customerService.value=info;
    return info;
  }catch{
    return customerService.value;
  }finally{
    customerServiceLoading.value=false;
  }
}
function openCustomerServiceSheet(){
  if(flow?.kind==='help'){sheet.value='help';void loadCustomerService();return;}
  openFlow('help');
}
async function contactCustomerServiceH5(){
  if(!httpMode||typeof window==='undefined'||typeof navigator==='undefined'){
    openCustomerServiceSheet();
    return;
  }
  if(customerServiceLoading.value)return;
  const info=await loadCustomerService();
  const target=resolveH5CustomerServiceRedirect(info,navigator.userAgent);
  if(target){window.location.assign(target);return;}
  openCustomerServiceSheet();
}
function contactCustomerService(){
  if(isWeixinMiniProgram){
    openCustomerServiceSheet();
    return;
  }
  void contactCustomerServiceH5();
}
function openMiniCustomerServiceDirectly(){
  // #ifdef H5
  const target=h5CustomerServiceUrl.value;
  if(target){window.location.assign(target);return;}
  // #endif
  copyMiniProgramName();
}
function copyMiniProgramName(){
  uni.setClipboardData({
    data:MINI_PROGRAM_NAME,
    showToast:false,
    success:()=>notify('已复制「'+MINI_PROGRAM_NAME+'」，可在微信搜索打开小程序联系客服'),
    fail:()=>notify('请在微信搜索「'+MINI_PROGRAM_NAME+'」小程序联系客服')
  });
}
const profileOwner=computed(()=>!personalView&&!flow&&tab.value==='me'?identity.session?.userId:undefined);
const socialCounts=ref<Awaited<ReturnType<typeof api.socialCounts>>>();
let socialRequest=0;
function refreshDisplayedProfile(){
  const owner=profileOwner.value,token=++socialRequest;
  if(owner!==socialCounts.value?.userId)socialCounts.value=undefined;
  if(!owner)return;
  void identity.refreshProfile().catch(()=>{});
  void api.socialCounts().then(counts=>{
    if(token===socialRequest&&owner===profileOwner.value&&counts.userId===owner)socialCounts.value=counts;
  }).catch(()=>{if(token===socialRequest)socialCounts.value=undefined;});
}
watch(profileOwner,refreshDisplayedProfile,{immediate:true});
const icpBeian=computed(()=>{
  if(settings.value?.icpBeian)return settings.value.icpBeian;
  // The build-time filing belongs to the original H5 site only.
  if(typeof window==='undefined'||window.location.hostname!=='www.veteranclub.icu')return '';
  return (import.meta.env.VITE_ICP_BEIAN||'').trim();
});
const pullSection=computed(()=>{
  if(!accountServiceAvailable||personalView||flow||tab.value!=='home')return null;
  return workerView.value?hallScope.value:catalogFeed.value;
});
const pullRefreshing=ref(false);
let pullRevision=0;
watch(pullSection,(section,previous)=>{
  // 切换栏目时收起旧栏目的刷新指示，迟到的请求不能重置新栏目的列表。
  pullRevision++;
  pullRefreshing.value=false;
  if(section&&previous&&workerView.value)resetContentScroll();
});
async function refreshSection(){
  if(!pullSection.value||pullRefreshing.value)return;
  const revision=++pullRevision;
  pullRefreshing.value=true;
  try{
    await load(true,true,true);
    await nextTick();
    if(revision===pullRevision&&activeMobileView.value==='home')await catalogComponent.value?.refresh();
  }finally{
    if(revision===pullRevision)pullRefreshing.value=false;
  }
}
function load(silent=false,visibleOnly=false,forceCatalog=false):Promise<void>{
  if(loadInFlight){
    if(visibleOnly)refreshVisibleAgain=true;else refreshAgain=true;
    if(forceCatalog)refreshCatalogAgain=true;
    return loadInFlight;
  }
  refreshing.value=true;
  loadInFlight=Promise.resolve().then(async()=>{
    try{
      await loadOnce(silent,visibleOnly,forceCatalog);
      while(refreshAgain||refreshVisibleAgain){
        const visible=!refreshAgain,force=refreshCatalogAgain;
        refreshAgain=false;refreshVisibleAgain=false;refreshCatalogAgain=false;
        await loadOnce(true,visible,force);
      }
    }finally{refreshing.value=false;loadInFlight=undefined;}
  });
  return loadInFlight;
}
async function loadOnce(silent:boolean,visibleOnly:boolean,forceCatalog:boolean){
  if(!accountServiceAvailable){
    if(flow?.kind==='help'){sheet.value='help';flowReady=true;}
    loading.value=false;return;
  }
  if(silent&&!identity.session&&!guestHome.value&&!guestHelpFlow.value)return;
  if(!silent)loading.value=true;let requestSession:typeof identity.session=null;
  const refreshCatalog=forceCatalog||!catalogLoadedAt||!silent||Date.now()-catalogLoadedAt>=CATALOG_TTL_MS;
  try{
    if(!identity.session&&!silent)await identity.restore();
    // The visibility rule must be refreshed independently of the five-minute game cache.
    const checkVisibility=iosCatalog&&activeMobileView.value==='home';
    const visibility=checkVisibility?api.settings().then(value=>{
      settings.value=value;
      if(hideProducts.value)products.value=[];
      return value;
    },cause=>{
      settings.value=null;
      products.value=[];
      throw cause;
    }):null;
    if(!identity.session){
      if(flow?.kind==='help'){
        if(!flowReady){sheet.value='help';flowReady=true;void loadCustomerService();}
        error.value='';
        return;
      }
      if(guestHome.value&&(refreshCatalog||checkVisibility)){
        const [latestGames,latestSettings]=await Promise.all([
          refreshCatalog?api.games():games.value,visibility??api.settings()]);
        if(!identity.session){
          games.value=latestGames;registerGames(latestGames);settings.value=latestSettings;
          if(refreshCatalog)catalogLoadedAt=Date.now();
          error.value='';
        }
      }
      return;
    }
    requestSession=identity.session;
    const userId=requestSession.userId;
    if(loadedUserId!==userId){orders.value=[];hall.value=[];settlements.value=[];applications.value=[];selectedOrder.value=null;userIdentity.value=null;loadedUserId=userId;}
    const resources=mobileRefreshResources(activeMobileView.value,sheet.value,canReceiveOrders.value,!visibleOnly);
    const updates:Promise<()=>void>[]=[];
    const request=<T,>(promise:Promise<T>,apply:(value:T)=>void)=>updates.push(promise.then(value=>()=>apply(value)));
    if(refreshCatalog)request(api.games(),value=>{games.value=value;registerGames(value);});
    if(refreshCatalog&&!visibility)request(api.settings(),value=>settings.value=value);
    if(resources.includes('players'))request(api.players(),value=>players.value=value);
    if(resources.includes('orders'))request(api.orders(),value=>orders.value=value);
    if(resources.includes('wallet'))request(api.wallet(),value=>settlements.value=value.settlements);
    if(resources.includes('applications'))request(api.applications(),value=>applications.value=value);
    if(visibility)request(visibility,()=>{});
    if(recruitFlow&&flow?.id&&resources.includes('products'))request(api.products('public',flow.id),value=>products.value=value);
    if(!userIdentity.value||tab.value==='me')request(readAccountIdentity(userId),value=>userIdentity.value=value);
    const apply=await Promise.all(updates);
    if(identity.session!==requestSession)return;
    apply.forEach(update=>update());if(refreshCatalog)catalogLoadedAt=Date.now();
    if(silent&&!forceCatalog&&!hideProducts.value&&activeMobileView.value==='home')catalogComponent.value?.refreshFirst();
    if(canReceiveOrders.value&&(!visibleOnly||activeMobileView.value==='hall')){
      const available=await api.orders({scope:'hall'});
      if(identity.session!==requestSession)return;hall.value=available;
    }else if(!canReceiveOrders.value)hall.value=[];
    if(flowReady&&flow&&(flow.kind==='order'||flow.kind==='pay')){
      try{
        const latest=await api.order(flow.id!);
        if(identity.session!==requestSession)return;
        selectedOrder.value=latest;
        if(sheet.value==='pay'&&latest.status!=='unpaid')sheet.value='order';
        if(sheet.value==='assistants'&&!canEditTeam(latest))sheet.value='order';
      }catch(e){
        if(identity.session===requestSession&&e instanceof ApiError&&(e.code===403||e.code===404)){
          selectedOrder.value=null;
          sheet.value=null;
          flowReady=false;
        }
        throw e;
      }
    }
    if(flow&&!flowReady){
      await initializeFlow();
      if(identity.session!==requestSession)return;
      flowReady=true;
    }
    error.value='';
  }catch(e){
    if(requestSession&&identity.session!==requestSession)return;
    if(e instanceof ApiError&&e.code===401){identity.clear();return;}
    error.value=e instanceof Error?e.message:'加载失败';
  }finally{loading.value=false;}
}
const refundFrozen=(o:Order)=>['pending','processing'].includes(o.refundStatus);
function orderEventLabel(order:Order,label:string){
  return order.refundStatus==='processing'&&label==='退款审核通过，等待用户授权退还金币'
    ?'退款审核通过，等待退还金币':label;
}
function resetAccountView(){
  enrollment.value=null;
  sheet.value=null;selectedOrder.value=null;selectedProduct.value=null;selectedEscort.value=null;selectedReferrer.value=null;userIdentity.value=null;
  orders.value=[];hall.value=[];players.value=[];settlements.value=[];applications.value=[];products.value=[];
  loadedUserId='';catalogLoadedAt=0;flowReady=false;contactPhone.value='';contactWechat.value='';gameAccount.value='';
  statusFilter.value='all';tab.value='home';
}
async function logout(){await run(()=>identity.logout());}
const walletVisible=computed(()=>isWeixinMiniProgram || (identity.profile?.walletEligible ?? !!identity.profile?.escort));
function openWallet(){if(walletVisible.value)uni.navigateTo({url:'/pages/account/wallet'});}
const nativeCheckout=isWeixinMiniProgram&&httpMode;
function paymentUrl(orderId:string){return '/pages/account/wechat-pay?orderId='+encodeURIComponent(orderId);}
function requestPayment(){
  if(!httpMode||!selectedOrder.value)return;
  uni.navigateTo({url:paymentUrl(selectedOrder.value.id)});
}

let checkoutAttempt=0;
const contactPhoneTouched=ref(false);
const contactWechatTouched=ref(false);
watch(sheet,(value,previous)=>{if(previous==='checkout'&&value!=='checkout'){checkoutAttempt++;contactPhone.value='';contactWechat.value='';gameAccount.value='';}});
async function prefillCheckoutContacts(){
  const attempt=++checkoutAttempt,userId=identity.session?.userId;
  const active=()=>attempt===checkoutAttempt&&sheet.value==='checkout'&&identity.session?.userId===userId;
  const cachedProfile=identity.profile;
  if(userId&&cachedProfile&&cachedProfile.userId===userId&&cachedProfile.defaultWechat&&!contactWechatTouched.value){
    contactWechat.value=cachedProfile.defaultWechat;
  }
  await Promise.all([
    api.registrationContact().then(contact=>{
      if(active()&&contact.userId===userId&&!contactPhoneTouched.value)contactPhone.value=contact.phone;
    }).catch(()=>{}),
    identity.refreshProfile().then(profile=>{
      if(active()&&profile&&profile.userId===userId&&!contactWechatTouched.value&&profile.defaultWechat){
        contactWechat.value=profile.defaultWechat;
      }
    }).catch(()=>{}),
  ]);
}
async function readAccountIdentity(userId:string){
  const status=await api.userIdentity();
  if(status.userId&&status.userId!==userId){
    if(identity.session?.userId===userId){
      userIdentity.value=null;
      await identity.restore();
    }
    throw new Error('登录账号已变化，请重新打开页面');
  }
  return status;
}
async function checkOrdering(){
  const userId=identity.session?.userId;if(!userId)return false;
  const status=await readAccountIdentity(userId);if(identity.session?.userId!==userId)return false;
  const result=recruitmentEligibility(status,userId);
  if(result==='changed')throw new Error('登录账号已变化，请重新打开页面');
  userIdentity.value=status;
  if(result!=='eligible'){sheet.value='identity-required';return false;}
  return true;
}
function prepareCheckout(item:Product){
  selectedProduct.value=item;
  checkoutType.value=item.serviceType;
  quantity.value=1;copies.value=1;contactPhone.value='';contactWechat.value='';gameAccount.value='';contactPhoneTouched.value=false;contactWechatTouched.value=false;sheet.value='checkout';
  void prefillCheckoutContacts();
}
async function initializeFlow(){
  if(!flow)return;
  if(recruitFlow){
    selectedEscort.value=null;selectedReferrer.value=null;
    if(!await checkOrdering())return;
    const item=products.value.find(product=>product.id===flow.id);
    if(!item?.active)throw new Error('商品已下架或不存在');
    if(flow.playerId){
      const session=identity.session;
      const member=await api.escort(flow.playerId);
      if(session!==identity.session)return;
      if(member.id!==flow.playerId || member.id===session?.playerId || !canRecruitMember(member,item,session?.playerId)){
        throw new Error('该成员暂时无法接受此服务的指定招募，请返回重新选择');
      }
      selectedEscort.value=member;
    }
    if(flow.referrerId){
      const session=identity.session;
      try{
        const referrer=await api.escort(flow.referrerId);
        if(session!==identity.session)return;
        if(referrer.id===flow.referrerId&&canReferMember(referrer,item))selectedReferrer.value=referrer;
      }catch{
        if(session!==identity.session)return;
        // A shared suggestion is optional. Never submit an unverified ID.
      }
      if(!selectedReferrer.value)notify('未能预选介绍人，可重新选择或留空');
    }
    prepareCheckout(item);
  }else if(flow.kind==='order'||flow.kind==='pay'){
    const session=identity.session;
    const order=await api.order(flow.id!);
    if(identity.session!==session)return;
    selectedOrder.value=order;
    sheet.value=flow.kind==='pay'&&isMine(order)&&order.status==='unpaid'?'pay':
      flow.assistants&&canEditTeam(order)?'assistants':'order';
  }else if(flow.kind==='onboarding'||flow.kind==='help'){
    if(flow.kind==='onboarding'){
      const data=await api.enrollment();
      if(identity.session?.userId!==data.userId)return;
      enrollment.value=data;
    }
    sheet.value=flow.kind;
    if(flow.kind==='help')void loadCustomerService();
  }
}
function openFlow(kind:ClubFlowKind,id?:string,part?:'assistants',replace=false){
  const url=nativeCheckout&&kind==='pay'&&id?paymentUrl(id):
    '/pages/flow/index?kind='+kind+(id?'&id='+encodeURIComponent(id):'')+(part?'&part='+part:'');
  if(replace)uni.redirectTo({url,fail:()=>uni.reLaunch({url})});
  else uni.navigateTo({url});
}
async function book(item:Product){
  if(busy.value||recruitment.checking.value)return;
  if(!item.active){notify('商品已下架或不存在');return;}
  try{await recruitment.enter(item.id);}
  catch(cause){notify(cause instanceof Error?cause.message:'暂时无法确认招募资格，请重试');}
}
async function createOrder(){await run(async()=>{
  const product=selectedProduct.value;if(!product)return;
  if(product.checkoutEnabled===false){notify('该俱乐部尚未开通收款，暂不可下单');return;}
  const owner=identity.session?.userId,attempt=checkoutAttempt;
  const current=()=>!!owner && owner===identity.session?.userId && attempt===checkoutAttempt && appVisible && sheet.value==='checkout';
  if(await orderNeedsSupport(()=>api.settings())){if(current())await showOrderSupport();return;}
  if(!current())return;
  if(!validContactPhone(contactPhone.value)){notify('请填写有效联系电话（手机或座机）');return;}
  const wechatId=contactWechat.value.trim();
  if(!await checkOrdering() || !current())return;
  const member=selectedEscort.value;
  if(member&&(memberPicker.value?.unavailable||!canRecruitMember(member,product,identity.session?.playerId))){
    throw new Error('所选成员当前不可选，请更换成员或选择公开招募');
  }
  const referrer=selectedReferrer.value;
  if(referrer&&(referrerPicker.value?.unavailable||!canReferMember(referrer,product))){
    throw new Error('请更换介绍人或取消选择');
  }
  const region=games.value.find(game=>game.id===product.gameId)?.regions[0];
  if(!region)throw new Error('游戏区服配置暂时不可用，请重新打开商品');
  const orderRequest=api.createOrder({productId:product.id,...(member?{playerId:member.id}:{}),...(referrer?{referrerId:referrer.id}:{}),serviceType:product.serviceType,gameId:product.gameId,region,quantity:product.serviceType==='escort'?1:quantity.value,copies:product.serviceType==='escort'?copies.value:1,contactPhone:contactPhone.value.trim(),contactWechat:wechatId,gameAccount:gameAccount.value.trim()});
  const order=await orderRequest.catch(cause=>{
    throw cause;
  });
  if(!current())return;
  selectedProduct.value=null;
  openFlow('pay',order.id,undefined,true);
});}

function payOrder(order:Order){
  if(!flow||nativeCheckout){openFlow('pay',order.id);return;}
  selectedOrder.value=order;sheet.value='pay';
}
function openOrder(order:Order){
  if(!flow){openFlow('order',order.id);return;}
  selectedOrder.value=order;sheet.value='order';
}
function canEditTeam(order:Order){return isLead(order)&&order.serviceType==='escort'&&order.status==='accepted'&&!refundFrozen(order);}
function openAssistants(order:Order){
  if(canEditTeam(order))openFlow('order',order.id,'assistants');
}
async function releaseOrder(order:Order){
  if(busy.value||!isLead(order)||order.status!=='accepted'||refundFrozen(order))return;
  const answer=await uni.showModal({title:'取消接单？',content:'订单将回到接单大厅公开招募，已选成员将被移除。',confirmText:'退回大厅',cancelText:'保留接单'});
  if(!answer.confirm)return;
  await run(async()=>{
    await api.act(order.id,'release',{version:order.version});
    if(flow)backToParent();else await load(true);
    uni.showToast({title:'已退回接单大厅',icon:'none'});
  });
}
async function action(name:string,o=selectedOrder.value,body?:unknown){
  if(!o)return;
  if(name==='accept'){
    const reason=receivingBlockReason(me.value);
    if(reason){notify(reason);return;}
  }
  await run(async()=>{
    const updated=await api.act(o.id,name,body);
    if(flow)selectedOrder.value=updated;
    await load(true);
    openOrder(updated);
    notify(({pay:'模拟支付成功，等待接单',accept:'接单成功，请开始服务',start:'服务已开始，协作名单已锁定',
      finish:'已提交，等待下单用户确认',confirm:'订单已完成',refund:'已进入售后处理','add-assistant':'副手已加入'} as Record<string,string>)[name]||'操作成功');
  });
}
function refund(o:Order){
  selectedOrder.value=o;refundReason.value='';refundAmount.value=o.amount/100;sheet.value='refund';
  refundMode.value='cash';
  if(nativeCheckout&&o.paymentId)void loadRefundMode(o);
}
async function loadRefundMode(o:Order){
  const owner=identity.session?.userId;
  if(!nativeCheckout||!o.paymentId||!owner||o.bossId!==owner)return;
  refundMode.value='checking';
  const current=()=>sheet.value==='refund'&&selectedOrder.value?.id===o.id&&identity.session?.userId===owner;
  try{
    const payment=await api.payment(o.paymentId);
    if(!current())return;
    if(payment.orderId!==o.id||payment.id!==o.paymentId||payment.status!=='paid')throw new Error('付款记录无效');
    refundMode.value=payment.channel==='wechat_virtual'?'coins':'cash';
  }catch{if(current())refundMode.value='unavailable';}
}
function finish(o:Order){selectedOrder.value=o;sheet.value='finish';}
const enrollment=ref<MemberEnrollment|null>(null);
async function submitApplication(input:ApplicationInput){
  const current=enrollment.value;
  if(!current||input.expectedUserId!==current.userId||current.userId!==identity.session?.userId){notify('请重新打开入驻页');return;}
  await run(async()=>{
    const application=await api.apply(input);
    if(identity.session?.userId!==current.userId)return;
    enrollment.value={...current,memberNickname:current.memberNickname||input.memberNickname,memberPhone:current.memberPhone||input.memberPhone};
    applications.value=[application,...applications.value.filter(a=>a.id!==application.id)];
    notify('已提交'+gameName(input.gameIds[0])+(input.serviceType==='escort'?'护航':'组队')+'考核申请');
    await load(true);
  });
}

const feedSwipe=createFeedSwipe(
  ()=>activeMobileView.value==='home'&&!pullRefreshing.value?catalogFeed.value:null,
  switchFeed,
);
function switchFeed(next:HomeTab){
  if(next===catalogFeed.value)return;
  stopVoice();
  catalogFeed.value=next;
  if(next==='clubs')void catalogComponent.value?.refreshClubs();
}
function navigate(next:'home'|'me'){
  if(next==='home'&&activeMobileView.value==='home')catalogComponent.value?.scrollToTop();
  tab.value=next;resetContentScroll();
}
function selectWorkspace(next:ClubWorkspace){
  if(next==='worker'&&!canOpenWorkerView.value)return;
  identity.workspace=next;
  resetContentScroll();
}
function openOrders(status='all'){
  uni.navigateTo({url:'/pages/account/orders?status='+encodeURIComponent(status)});
}
function selectStatus(status:string){statusFilter.value=status;resetContentScroll();}
function browse(){uni.reLaunch({url:'/pages/index/index'});}
function openOnboarding(){if(flow)sheet.value='onboarding';else openFlow('onboarding');}
function openRealName(){
  if(recruitFlow)flowReady=false;
  uni.navigateTo({url:'/pages/account/identity'});
}
function openAccountSecurity(){uni.navigateTo({url:'/pages/account/security'});}
function openAccountProfile(){uni.navigateTo({url:'/pages/account/profile'});}
const tabs=[{id:'home',label:'首页',icon:'home'},{id:'me',label:'我的',icon:'person'}] as const;
let mounted=false,appVisible=true;
let stopPresence:(()=>void)|undefined,presenceLoading=false,presenceAgain=false;
async function refreshPresence(){
  if(!appVisible||!identity.session)return;
  if(presenceLoading){presenceAgain=true;return;}
  const session=identity.session;presenceLoading=true;
  try{const latest=await api.players();if(appVisible&&identity.session===session)players.value=latest;}
  catch{/* Normal polling handles network and expired-session errors. */}
  finally{presenceLoading=false;if(presenceAgain){presenceAgain=false;void refreshPresence();}}
}
function startPresence(){
  // Checkout queries the publishing club's eligible members directly.
  if(recruitFlow)return;
  stopPresence?.();
  stopPresence=appVisible&&identity.session?subscribeStatusChanges(()=>void refreshPresence()):undefined;
}
watch(()=>identity.session,()=>{if(mounted)startPresence();});
function stopTimers(){clearTimeout(interval);clearInterval(ticker);stopPresence?.();stopPresence=undefined;}
function scheduleRefresh(){clearTimeout(interval);if(!appVisible)return;const view=['order','pay','refund','finish','assistants'].includes(sheet.value||'')?'orders':activeMobileView.value;interval=setTimeout(async()=>{try{await load(true,true);}finally{scheduleRefresh();}},refreshDelay('mobile',view));}
function startTimers(){stopTimers();startPresence();scheduleRefresh();ticker=setInterval(()=>now.value=Date.now(),1000);}
watch([activeMobileView,sheet],()=>{if(mounted&&appVisible&&!loading.value){void load(true,true);scheduleRefresh();}});
watch(sheet,()=>{if(flow)resetContentScroll();});
watch(()=>props.initialStatus,status=>{if(status&&(status==='active'||orderFilters.value.some(filter=>filter.value===status)))statusFilter.value=status;},{immediate:true});
watch(workerView,()=>{if(!orderFilters.value.some(filter=>filter.value===statusFilter.value))statusFilter.value='all';});
function handleBack(){
  if(busy.value)return true;
  if(sheet.value==='assistants'&&flow?.assistants)return false;
  if(selectedOrder.value&&sheet.value&&(['refund','finish','assistants'].includes(sheet.value)||(sheet.value==='pay'&&flow?.kind==='order'))){
    sheet.value='order';return true;
  }
  return false;
}
function leaveScreen(){if(!handleBack())backToParent();}
function resizePage(){platformLayout.value=getPlatformLayout();updateWebViewport();}
function showPage(){
  appVisible=true;
  resizePage();
  now.value=Date.now();
  if(mounted){void load(true,true);refreshDisplayedProfile();void catalogComponent.value?.refreshClubs();}
  startTimers();
}
function hidePage(){
  stopVoice();
  appVisible=false;stopTimers();
}
defineExpose({sharePath,handleBack,showPage,hidePage,resizePage,openAccount:()=>navigate('me')});
onMounted(async()=>{
  listenWebViewport(true);mounted=true;startTimers();
  if(checkoutAfterWechat){
    try{await uni.reLaunch({url:checkoutAfterWechat});return;}catch{/* Handle the callback on the current page. */}
  }
  await load();
  if(wechatCallback&&!identity.session)navigate('me');
  if(wechatCallback?.kind==='bind'&&identity.session){
    navigate('me');
    if(wechatCallback.result==='success'){
      const owner=identity.session.userId;
      refreshDisplayedProfile();
      const channel=currentWechatLoginChannel(isWeixinMiniProgram);
      const bindings=channel?await api.wechatBindings().catch(()=>null):null;
      if(owner===identity.session?.userId)notify(channel&&bindings?.[channel]?'微信已绑定到当前账号':'请在编辑资料中查看绑定状态');
    }else if(wechatCallback.result==='conflict')notify('该微信已被绑定，请检查账号后重试');
    else notify('微信绑定失败，请在编辑资料中重试');
  }
});
onUnmounted(()=>{listenWebViewport(false);hidePage();clearTimeout(toastTimer);});
</script>

<template>
  <view class="viewport-shell" :style="viewportStyle">
    <view class="mobile-app club-shell" :class="{'is-weixin':isWeixinMiniProgram}" :style="appStyle">
      <template v-if="!identity.session&&!guestHome&&!guestHelpFlow">
        <view v-if="personalView||flow" class="club-nav" :style="topbarStyle">
          <button hover-class="club-pressed" class="club-nav-control" aria-label="返回上一页" @tap="leaveScreen">
            <uni-icons type="arrow-left" :size="21" color="var(--club-text)"/>
          </button>
          <view class="club-nav-title">{{pageTitle}}</view>
          <view class="club-nav-spacer"/>
        </view>
        <scroll-view scroll-y class="login-scroll">
          <SmsLogin :checkout="recruitFlow?flow:undefined" :wechat-notice="wechatNotice" :icp-beian="icpBeian" @authenticated="load()"/>
        </scroll-view>
      </template>
      <template v-else>
        <view v-if="activeMobileView==='home'" class="club-nav catalog-toolbar" :style="homeNavStyle"
          @touchstart="feedSwipe.start" @touchmove="feedSwipe.move" @touchend="feedSwipe.end" @touchcancel="feedSwipe.cancel">
          <view class="catalog-tabs" role="group" aria-label="首页内容">
            <button v-for="item in homeTabs" :key="item.id" class="catalog-tab" :class="{current:catalogFeed===item.id}"
              role="button" tabindex="0" :aria-pressed="catalogFeed===item.id" hover-class="club-pressed"
              @tap="switchFeed(item.id)">{{item.label}}</button>
            <view class="catalog-tab-line" aria-hidden="true" :style="{transform:'translateX('+activeIndex*100+'%)'}"/>
          </view>
        </view>
        <view v-else-if="personalView||flow" class="club-nav" :style="topbarStyle">
          <button hover-class="club-pressed" class="club-nav-control" aria-label="返回上一页" @tap="leaveScreen">
            <uni-icons type="arrow-left" :size="21" color="var(--club-text)"/>
          </button>
          <view class="club-nav-title">{{pageTitle}}</view>
          <button v-if="personalView" hover-class="club-pressed" class="club-nav-control club-refresh" role="button" tabindex="0"
            aria-label="刷新订单" :aria-busy="refreshing" :disabled="refreshing" @tap="load(true)">
            <uni-icons type="refresh" :size="20" color="var(--club-muted)"/>
          </button>
          <!-- #ifdef MP-WEIXIN -->
          <button v-else-if="sharePath" open-type="share" class="club-nav-control" hover-class="club-pressed" aria-label="分享商品">
            <uni-icons type="redo" :size="21" color="var(--club-text)"/>
          </button>
          <!-- #endif -->
          <!-- #ifdef H5 -->
          <button v-else-if="sharePath" class="club-nav-control" role="button" tabindex="0" hover-class="club-pressed"
            aria-label="复制商品分享链接" @tap="copyProductLink">
            <uni-icons type="redo" :size="21" color="var(--club-text)"/>
          </button>
          <!-- #endif -->
          <view v-else class="club-nav-spacer"/>
        </view>

        <view v-else-if="platformLayout" aria-hidden="true" class="club-capsule-clearance" :style="{height:platformLayout.navHeight+'px'}"/>

        <view v-if="activeMobileView==='home'&&!loading&&(!iosCatalog||settings)" class="catalog-area">
          <CatalogPager ref="catalogComponent" :feed="catalogFeed" :filters="filters" :games="games"
            :icp-beian="icpBeian" :reservation-only="hideProducts" :error="error"
            :refreshable="!!pullSection" :refreshing="pullRefreshing" @refresh="refreshSection" @retry="load()"
            @feed="switchFeed" @filters="filters=$event" @book="book"/>
        </view>
        <scroll-view v-else :key="activeMobileView" class="page-scroll club-scroll" scroll-y :scroll-top="contentScrollTop" :show-scrollbar="false"
          :refresher-enabled="!!pullSection" :refresher-triggered="pullRefreshing"
          refresher-background="#f1f5f4" refresher-default-style="black" @refresherrefresh="refreshSection" @scroll="trackContentScroll">
          <view v-if="error" class="error-box">{{error}}<button hover-class="club-pressed" @tap="load()">重新加载</button></view>
          <view v-if="loading" class="loading"><view class="loading-ring"/>正在加载…</view>
          <view v-else-if="flow" class="club-flow" :class="'club-flow-'+(sheet||flow.kind)">
            <view v-if="sheet==='identity-required'" class="sheet-content flow-section">
              <view class="sheet-title">{{userIdentity?.status==='self_declared'&&!userIdentity.adult?'未满 18 周岁，暂不能发起招募':'请先完成实名认证'}}</view>
              <view class="sheet-sub">完成实名认证且年满 18 周岁后可发起招募。</view>
              <button v-if="userIdentity?.status==='missing'" hover-class="club-pressed" class="primary full" @tap="openRealName">去实名认证</button>
              <button hover-class="club-pressed" class="secondary full" @tap="leaveScreen">返回</button>
            </view>
            <MemberOnboarding v-else-if="sheet==='onboarding'&&enrollment" :enrollment="enrollment" :profile="me"
              :games="games" :applications="applications" :busy="busy" @submit="submitApplication" @notify="notify"/>

            <view v-else-if="sheet==='checkout'&&selectedProduct" class="flow-section">
              <view class="flow-card">
                <view class="flow-card-title">招募服务</view>
                <view class="flow-service-row">
                  <GameIcon :game-id="selectedProduct.gameId" :size="30"/>
                  <view class="flow-service-copy">
                    <view class="flow-service-name">{{selectedProduct.title}}</view>
                    <text>{{gameName(selectedProduct.gameId)}} · {{checkoutType==='hourly'?'时长组队':'护航服务'}}</text>
                  </view>
                  <text class="flow-status">{{selectedEscort?'指定招募':'公开招募'}}</text>
                </view>
                <view class="checkout-club">
                  <text>所属俱乐部</text>
                  <text class="checkout-club-name" @longpress.stop="copyText(selectedProduct.sellerName)">{{selectedProduct.sellerName}}</text>
                  <text v-if="selectedProduct.clubNo" class="checkout-club-number" @longpress.stop="copyText(selectedProduct.clubNo)">ID {{selectedProduct.clubNo}}</text>
                </view>
                <view v-if="selectedProduct.checkoutEnabled===false" class="input-help">该俱乐部尚未开通收款，暂不可下单。</view>
              </view>
              <CheckoutMemberPicker ref="memberPicker" :key="selectedProduct.id" :product="selectedProduct" :selected="selectedEscort"
                :disabled="busy" @select="selectedEscort=$event"/>
              <CheckoutMemberPicker ref="referrerPicker" :key="'referrer-'+selectedProduct.id" :product="selectedProduct" :selected="selectedReferrer"
                referral :disabled="busy" @select="selectedReferrer=$event"/>
              <view class="flow-card">
                <view class="flow-card-title">游戏安排</view>
                <view class="input-help">请使用本人账号参与游戏，严禁代练、代打。</view>
                <view class="checkout-option-row">
                  <view><text class="checkout-label">{{checkoutType==='hourly'?'服务时长':'购买份数'}}</text>
                    <text class="checkout-unit-price">{{orderAmount(checkoutPrice,true)}} / {{checkoutType==='hourly'?'小时':'份'}}</text>
                  </view>
                  <CheckoutQuantity v-if="checkoutType==='hourly'" v-model="quantity" unit="小时" label="服务时长" :max="8" :disabled="busy"/>
                  <CheckoutQuantity v-else v-model="copies" unit="份" label="购买份数" :max="MAX_ORDER_COPIES" :disabled="busy"/>
                </view>
              </view>
              <view class="flow-card">
                <view class="flow-card-title">联系方式</view>
                <view class="checkout-field-row"><text class="checkout-label">联系电话<text class="required-mark"> *</text></text>
                  <input v-model="contactPhone" class="checkout-input" type="text" inputmode="tel" aria-label="联系电话" placeholder-class="field-placeholder" :cursor-spacing="24" :maxlength="24" placeholder="请输入联系电话" @input="contactPhoneTouched=true"/>
                </view>
                <view class="checkout-field-row"><text class="checkout-label">游戏ID</text>
                  <input v-model="gameAccount" class="checkout-input" aria-label="游戏ID" placeholder-class="field-placeholder" :cursor-spacing="24" :maxlength="80" placeholder="请输入游戏ID"/>
                </view>
                <view class="checkout-field-row"><text class="checkout-label">微信号</text>
                  <input v-model="contactWechat" class="checkout-input" aria-label="微信号" placeholder-class="field-placeholder" :cursor-spacing="24" :maxlength="64" placeholder="选填，方便成员联系" @input="contactWechatTouched=true"/>
                </view>
                <!-- #ifdef MP-WEIXIN -->
                <view v-if="simulatedBuyer" class="flow-meta">测试账号的订单由使用者共享，请勿填写私人信息。付款将实际扣除金币。</view>
                <!-- #endif -->
              </view>
            </view>
            <view v-else-if="sheet==='pay'&&selectedOrder" class="flow-section">
              <view class="flow-card flow-payment-card">
                <view class="pay-icon"><uni-icons type="weixin" :size="37" color="var(--club-success)"/></view>
                <text class="flow-meta">{{selectedOrder.gameName}} · {{serviceLabels[selectedOrder.serviceType]}}</text>
                <!-- #ifdef MP-WEIXIN -->
                <view class="pay-amount">{{miniOrderAmount(selectedOrder.amount)}}</view>
                <!-- #endif -->
                <!-- #ifndef MP-WEIXIN -->
                <view class="pay-amount"><text>¥</text>{{money(selectedOrder.amount)}}</view>
                <!-- #endif -->
                <template v-if="httpMode">
                  <template v-if="nativeCheckout">
                    <view class="flow-meta">待付款订单保留 10 分钟。付款状态以收银台为准。</view>
                    <button hover-class="club-pressed" class="secondary full" :disabled="busy" @tap="requestPayment">查看支付详情</button>
                  </template>
                  <template v-else>
                    <view class="flow-meta">待付款订单保留 10 分钟。支付结果以服务端确认为准。</view>
                    <button hover-class="club-pressed" class="primary full" :disabled="busy" @tap="requestPayment">进入收银台</button>
                  </template>
                </template>
                <template v-else-if="acceptanceMode">
                  <view class="flow-meta">内部验收使用模拟付款。</view>
                  <button hover-class="club-pressed" class="primary full" :disabled="busy" @tap="action('pay')">确认模拟支付</button>
                </template>
              </view>
              <button hover-class="club-pressed" class="secondary full" @tap="leaveScreen">稍后支付</button>
            </view>
            <view v-else-if="sheet==='order'&&selectedOrder" class="flow-section">
              <view class="flow-card">
                <view class="flow-headline">
                  <view v-if="selectedOrder.clubName" class="sheet-sub">{{selectedOrder.clubName}}</view>
                  <view class="flow-service-name">{{selectedOrder.productTitle||serviceLabels[selectedOrder.serviceType]}}</view>
                  <text class="flow-status">{{refundFrozen(selectedOrder)?'售后处理中':statusLabels[selectedOrder.status]}}</text>
                </view>
                <view class="flow-id" @longpress.stop="copyText(selectedOrder.id)">{{selectedOrder.id}}</view>
                <view class="flow-amount"><text>订单金额</text>{{orderAmount(selectedOrder.amount)}}</view>
                <view v-if="selectedConfirmation" class="flow-duration">
                  <text>{{selectedConfirmation.label}}</text>
                  <text v-if="isMine(selectedOrder)&&selectedConfirmation.dueAt&&!selectedConfirmation.due">截止 {{time(selectedConfirmation.dueAt)}}</text>
                </view>
              </view>

              <view class="flow-card">
                <view class="flow-card-title">服务安排</view>
                <view class="detail-row"><text>游戏及区服</text><text>{{selectedOrder.gameName}} · {{selectedOrder.region}}</text></view>
                <view class="detail-row"><text>{{selectedOrder.serviceType==='escort'?'护航服务':'约定时长'}}</text><text>{{orderSummary(selectedOrder)}}</text></view>
                <view class="detail-row"><text>下单用户</text><text @longpress.stop="copyText(selectedOrder.bossName)">{{selectedOrder.bossName}}</text></view>
                <view class="detail-row"><text>接单负责人</text><text @longpress.stop="copyText(selectedOrder.playerName||selectedOrder.preferredPlayerName)">{{selectedOrder.playerName||selectedOrder.preferredPlayerName||'等待接单'}}</text></view>
                <view v-if="selectedOrder.referrerName" class="detail-row"><text>介绍人</text><text>{{selectedOrder.referrerName}}</text></view>
                <view v-if="selectedOrder.note" class="detail-row"><text>历史备注</text><text>{{selectedOrder.note}}</text></view>
              </view>

              <view v-if="selectedOrder.contactPhone" class="flow-card">
                <view class="flow-card-title">预留联系方式</view>
                <view class="detail-row"><text>联系电话</text><text @longpress.stop="copyText(selectedOrder.contactPhone)">{{selectedOrder.contactPhone}}</text></view>
                <view v-if="selectedOrder.gameAccount" class="detail-row"><text>游戏ID</text><text @longpress.stop="copyText(selectedOrder.gameAccount)">{{selectedOrder.gameAccount}}</text></view>
                <view v-if="selectedOrder.contactWechat" class="detail-row"><text>微信号</text><text @longpress.stop="copyText(selectedOrder.contactWechat)">{{selectedOrder.contactWechat}}</text></view>
              </view>

              <view v-if="selectedIncome" class="flow-card">
                <view class="flow-headline"><view class="flow-card-title">{{selectedIncome.amountLabel}}</view>
                  <text class="flow-status">{{selectedIncome.label}}</text>
                </view>
                <view class="personal-income-amount">{{cashAmount(selectedIncome.amount)}}</view>

                <view v-if="selectedIncome.settlement?.fundMode==='virtual_pending'" class="input-help">{{virtualIncomeHoldNotice()}}</view>
                <template v-if="selectedIncome.settlement">
                  <view class="detail-row"><text>结算记录</text><text @longpress.stop="copyText(selectedIncome.settlement.id)">{{selectedIncome.settlement.id}}</text></view>
                  <view class="detail-row"><text>生成时间</text><text>{{time(selectedIncome.settlement.createdAt)}}</text></view>
                  <view v-if="selectedIncome.settlement.paidAt" class="detail-row"><text>{{selectedIncome.settlement.fundMode==='simulation'||!httpMode?'模拟结算时间':'到账时间'}}</text><text>{{time(selectedIncome.settlement.paidAt)}}</text></view>
                </template>
                <button v-if="selectedIncome.settlement?.fundMode&&selectedOrder.status==='completed'&&walletVisible" hover-class="club-pressed" class="secondary full" @tap="openWallet">查看钱包</button>
              </view>

              <view v-if="orderMembers(selectedOrder).length" class="flow-card">
                <view class="flow-card-title">{{selectedOrder.serviceType==='escort'?'协作成员':'服务队友'}}</view>
                <view v-for="(member,i) in orderMembers(selectedOrder)" :key="member.playerId" class="team-member">
                  <view><view @longpress.stop="copyText(member.name)">{{member.name}} <text class="muted">{{i===0?'负责人':'副手'}}</text>

                  </view>
                  <text class="muted">{{member.playerId===me?.id?selectedIncome?.label:refundFrozen(selectedOrder)?'售后暂停结算':selectedOrder.status==='completed'?(selectedOrder.settlementStatus==='credited'?'已记账 · 待转账':selectedOrder.settlementStatus==='paid'||selectedOrder.timeline.some(e=>e.label==='系统自动结算完成（模拟）')?'已自动结算':'自动结算处理中'):'确认完成后结算'}}</text></view>
                  <text v-if="me?.id===member.playerId" class="lime">{{cashAmount(participantEarnings(selectedOrder,member.playerId))}}</text>
                  <button hover-class="club-pressed" v-if="i>0&&canEditTeam(selectedOrder)" class="text-button" :disabled="busy"
                    @tap="action('remove-assistant',selectedOrder,{playerId:member.playerId})">移除</button>
                </view>
                <button hover-class="club-pressed" v-if="canEditTeam(selectedOrder)" class="secondary full" @tap="sheet='assistants'">添加副手</button>
              </view>

              <view v-if="selectedOrder.refundStatus!=='none'" class="flow-card">
                <view class="flow-card-title">售后进度</view>
                <view class="detail-row"><text>当前状态</text><text>{{selectedOrder.refundStatus==='pending'?'待审核':selectedOrder.refundStatus==='processing'?'正在原路退款':selectedOrder.refundStatus==='refunded'?(httpMode?'已原路退款':'已模拟退款'):'未通过'}}</text></view>
                <view class="detail-row"><text>申请金额</text><text>{{cashAmount(selectedOrder.refundAmount||0)}}</text></view>
                <view v-if="selectedOrder.refundReason" class="detail-row"><text>申请原因</text><text>{{selectedOrder.refundReason}}</text></view>
                <view v-if="selectedOrder.refundReviewNote" class="detail-row"><text>处理说明</text><text>{{selectedOrder.refundReviewNote}}</text></view>
              </view>

              <view class="flow-card">
                <view class="flow-card-title">订单动态</view>
                <view class="timeline"><view v-for="(e,i) in selectedOrder.timeline" :key="i" class="timeline-item"><view class="timeline-dot"/>
                  <view><view>{{orderEventLabel(selectedOrder,e.label)}}</view><text @longpress.stop="copyText(e.actor)">{{time(e.at)}} · {{e.actor}}</text><view v-if="showEventNote(e.note)"  class="timeline-note">{{e.note}}</view></view>
                </view></view>
              </view>
              <view class="detail-actions">
                <button hover-class="club-pressed" v-if="isInvited(selectedOrder)" class="primary" :disabled="busy" @tap="action('accept')">接受邀请</button>
                <!-- #ifdef MP-WEIXIN -->
                <button open-type="contact" hover-class="club-pressed" class="secondary" :session-from="'order:'+selectedOrder.id">联系客服</button>
                <!-- #endif -->
                <!-- #ifndef MP-WEIXIN -->
                <button hover-class="club-pressed" class="secondary" @tap="contactCustomerService">联系客服</button>
                <!-- #endif -->
                <template v-if="isMine(selectedOrder)">
                  <button hover-class="club-pressed" v-if="selectedOrder.status==='unpaid'" class="secondary" :disabled="busy" @tap="action('cancel')">取消订单</button>
                  <button hover-class="club-pressed" v-if="selectedOrder.status==='unpaid'" class="primary" @tap="payOrder(selectedOrder)">{{nativeCheckout?'查看支付':'去付款'}}</button>
                  <button hover-class="club-pressed" v-if="nativeCheckout&&refundFrozen(selectedOrder)&&selectedOrder.paymentId" class="secondary" @tap="payOrder(selectedOrder)">查看退款进度</button>
                  <button hover-class="club-pressed" v-if="selectedOrder.status==='confirming'&&!refundFrozen(selectedOrder)" class="primary" :disabled="busy" @tap="action('confirm')">确认完成</button>
                  <button hover-class="club-pressed" v-if="selectedOrder.paidAt&&selectedOrder.status!=='cancelled'&&['none','rejected'].includes(selectedOrder.refundStatus)&&selectedOrder.settlementStatus!=='paid'" class="secondary" @tap="refund(selectedOrder)">申请退款</button>
                </template>
                <template v-if="isLead(selectedOrder)&&!refundFrozen(selectedOrder)">
                  <button v-if="selectedOrder.status==='accepted'" hover-class="club-pressed" class="secondary" :disabled="busy" @tap="releaseOrder(selectedOrder)">取消接单</button>
                  <button hover-class="club-pressed" v-if="selectedOrder.status==='accepted'" class="primary" :disabled="busy" @tap="action('start')">开始服务</button>
                  <button hover-class="club-pressed" v-if="selectedOrder.status==='serving'" class="primary" :disabled="busy"
                    @tap="finish(selectedOrder)">提交完成</button>
                </template>
              </view>
            </view>
            <view v-else-if="sheet==='assistants'&&selectedOrder" class="sheet-content flow-section"><view class="sheet-sub">仅展示已通过该游戏护航考核、平台已开启接单的成员。开始服务后锁定名单。</view><view class="assistant-search"><uni-icons type="search" :size="18" color="var(--club-muted)"/><input v-model="assistantSearch" aria-label="搜索副手" placeholder="搜索成员昵称、标签" placeholder-class="field-placeholder" :maxlength="60"/><button hover-class="club-pressed" v-if="assistantSearch" class="text-button" aria-label="清空搜索" @tap="assistantSearch=''"><uni-icons type="clear" :size="16" color="var(--club-muted)"/></button></view><view class="assistant-count">{{assistantCandidates.length}} 位可添加成员</view><view class="assistant-list"><view v-for="p in assistantCandidates" :key="p.id" class="assistant-row"><view class="assistant-avatar">{{p.name.slice(0,1)}}</view><view class="assistant-info"><text @longpress.stop="copyText(p.name)">{{p.name}}</text><text>{{p.tags.join(' · ')||p.subtitle}}</text></view><button hover-class="club-pressed" class="secondary small" :disabled="busy" :aria-label="'添加副手'+p.name" @tap="action('add-assistant',selectedOrder,{playerId:p.id})">添加</button></view></view><view v-if="!assistantCandidates.length" class="empty">{{assistantSearch?'没有找到匹配成员':'暂无可添加成员'}}</view></view>
            <view v-else-if="sheet==='refund'&&selectedOrder" class="sheet-content flow-section">
              <view class="sheet-sub">俱乐部会核实服务记录并处理你的申请。</view>
              <template v-if="refundMode==='coins'">
                <view class="form-label">申请退回 {{selectedOrder.amount/100}} 金币</view>
                <view class="input-help">金币订单仅支持全额退款。审核通过后，金币将原路退回。</view>
              </template>
              <template v-else-if="refundMode==='cash'">
                <view class="form-label">退款金额（元）</view>
                <input v-model="refundAmount" class="form-input" placeholder-class="field-placeholder" :cursor-spacing="24" type="digit"/>
                <view class="input-help">最高 {{cashAmount(selectedOrder.amount)}}，支持部分退款。</view>
              </template>
              <view v-else-if="refundMode==='checking'" class="input-help" role="status">正在查询原付款方式…</view>
              <view v-else class="input-help" role="status">暂时无法查询原付款方式。<button hover-class="club-pressed" class="secondary full" @tap="loadRefundMode(selectedOrder)">重新查询</button></view>
              <view class="form-label">退款原因</view>
              <textarea v-model="refundReason" class="text-area" placeholder-class="field-placeholder" :cursor-spacing="24" :disable-default-padding="true" placeholder="可补充遇到的问题，也可以直接提交售后" :maxlength="200"/>
              <button hover-class="club-pressed" class="primary full" :disabled="busy||refundMode==='checking'||refundMode==='unavailable'"
                @tap="action('refund',selectedOrder,{amount:refundMode==='coins'?selectedOrder.amount:Math.round(Number(refundAmount)*100),reason:refundReason})">提交退款申请</button>
            </view>
            <view v-else-if="sheet==='finish'&&selectedOrder" class="sheet-content flow-section">
              <view class="sheet-title">确认服务完成</view>
              <view class="sheet-sub">提交后由下单用户验收，1 小时未确认时系统自动验收。</view>
              <button hover-class="club-pressed" class="primary full"
                :disabled="busy"
                @tap="action('finish',selectedOrder,{})">提交完成</button>
            </view>
            <view v-else-if="sheet==='help'" class="sheet-content flow-section">
              <view class="sheet-sub">订单咨询、问题反馈与售后服务均通过小程序在线客服受理。</view>
              <view class="help-card">
                <uni-icons type="headphones" :size="35" color="var(--club-primary)"/>
                <view>
                  <view>{{MINI_PROGRAM_NAME}} · 小程序在线客服</view>
                  <!-- #ifdef MP-WEIXIN -->
                  <text>点击下方按钮即可进入小程序官方客服会话。</text>
                  <!-- #endif -->
                  <!-- #ifndef MP-WEIXIN -->
                  <text>{{csQrUrl?'微信扫码或长按识别下方小程序码进入客服，也可在微信搜索「'+MINI_PROGRAM_NAME+'」小程序联系客服。':'请在微信中打开「'+MINI_PROGRAM_NAME+'」小程序，点击「联系客服」与在线客服沟通。'}}</text>
                  <!-- #endif -->
                </view>
              </view>
              <!-- #ifndef MP-WEIXIN -->
              <view v-if="csQrUrl" class="cs-qr-card">
                <img class="cs-qr-image" :src="csQrUrl" :alt="MINI_PROGRAM_NAME+'小程序客服码'" @error="csQrFailed=true"/>
                <text class="cs-qr-hint">{{h5WechatBrowser?'长按识别上方小程序码，进入「'+MINI_PROGRAM_NAME+'」联系在线客服':'使用微信扫描上方小程序码，进入「'+MINI_PROGRAM_NAME+'」联系在线客服'}}</text>
              </view>
              <!-- #endif -->
              <view class="cs-actions">
                <!-- #ifdef MP-WEIXIN -->
                <button open-type="contact" hover-class="club-pressed" class="primary full">进入在线客服</button>
                <!-- #endif -->
                <!-- #ifndef MP-WEIXIN -->
                <button v-if="h5CustomerServiceUrl" hover-class="club-pressed" class="primary full" :disabled="customerServiceLoading" @tap="openMiniCustomerServiceDirectly">前往「{{MINI_PROGRAM_NAME}}」小程序客服</button>
                <button hover-class="club-pressed" class="secondary full" @tap="copyMiniProgramName">复制小程序名称</button>
                <!-- #endif -->
              </view>
              <view class="sheet-footnote">订单售后申请与处理进展也可在订单详情中直接提交和查看。</view>
            </view>
            <!-- #ifdef MP-WEIXIN -->
            <WechatVirtualPaymentSandbox
              v-if="httpMode&&isWeixinMiniProgram&&selectedOrder&&isMine(selectedOrder)&&(sheet==='pay'||(sheet==='order'&&selectedOrder.status!=='unpaid'))"
              :key="selectedOrder.id"
              :order-id="selectedOrder.id"
              :owner-id="selectedOrder.bossId"
              :can-start="selectedOrder.status==='unpaid'"
            />
            <!-- #endif -->

          </view>
          <view v-else class="club-page-content" :class="{'club-page-standalone':personalView,'tab-content':!personalView}">
          <ClubOrderList v-if="personalView&&identity.session" :orders="displayOrders" :filters="orderFilters" :status="statusFilter"
            :worker="workerView" :income-by-id="orderIncomeById" :owner-id="identity.session.userId" :player-id="me?.id" :busy="busy" :now="now"
            :payment-label="nativeCheckout?'查看支付':'去付款'" :native-checkout="nativeCheckout"
            @filter="selectStatus" @open="openOrder" @pay="payOrder" @release="releaseOrder" @assistants="openAssistants" @browse="browse"/>
          <SmsLogin v-else-if="tab==='me'&&!identity.session" :wechat-notice="wechatNotice" :icp-beian="icpBeian" @authenticated="load()"/>
          <ClubAccountOverview :counts="socialCounts" v-else-if="tab==='me'&&identity.session" :name="workerView?(me?.name||identity.profile?.escort?.name||identity.session.name):(identity.profile?.nickname||identity.session.name)"
            :avatar="workerView&&identity.profile?.escort?identity.profile.escort.avatar:identity.profile?.avatar" :bio="identity.profile?.escort?.bio"
            :role="identity.workspace" :can-work="canOpenWorkerView"
            :shortcuts="orderShortcuts" :wallet-visible="walletVisible&&!simulatedBuyer" :buyer-test="simulatedBuyer"
            :identity-status="simulatedBuyer?'模拟实名':userIdentity?.status==='self_declared'?'已提交':'未填写'" :busy="busy"
            @select-role="selectWorkspace" @open-orders="openOrders" @onboarding="openOnboarding" @wallet="openWallet"
            @identity="openRealName" @security="openAccountSecurity" @edit-profile="openAccountProfile" @help="contactCustomerService" @logout="logout"/>
          <ClubHall v-else-if="workerView&&identity.session" :scope="hallScope" :orders="displayHall" :memberships="me?.memberships" :receiving="receiving" :busy="busy"
            :unavailable-reason="receivingBlockReason(me)||undefined" @select-scope="hallScope=$event" @accept="action('accept',$event)"/>
          </view>
        </scroll-view>

        <view v-if="flow&&sheet==='checkout'&&selectedProduct" class="club-flow-footer">
          <view class="total-price"><text>合计</text>{{orderAmount(checkoutTotal)}}</view>
          <button hover-class="club-pressed" class="primary" :disabled="busy||selectedProduct.checkoutEnabled===false" @tap="createOrder">{{selectedProduct.checkoutEnabled===false?'暂不可下单':busy?'提交中…':'提交招募'}}</button>
        </view>
        <view v-if="!personalView&&!flow" class="club-bottom-nav" role="group" aria-label="主导航">
          <view class="dock-selection" :class="{personal:tab==='me'}" aria-hidden="true"/>
          <button v-for="item in tabs" :key="item.id" hover-class="club-pressed" :class="{active:tab===item.id}"
            role="button" tabindex="0" :aria-label="item.label" :aria-pressed="tab===item.id" @tap="navigate(item.id)">
            <view class="nav-icon">
              <image v-if="item.id==='home'&&tab==='home'" class="club-home-logo" :src="junmaoIcon" mode="aspectFill" aria-hidden="true"/>
              <uni-icons v-else :type="item.icon" color="currentColor" :size="23"/>
            </view>
            <text>{{item.label}}</text>
            <view v-if="item.id==='me'&&activeCount" class="nav-badge" :aria-label="activeCount+'个进行中订单'">{{activeCount>99?'99+':activeCount}}</view>
          </button>
        </view>
      </template>
      <view v-if="toast" class="toast" role="status"><uni-icons type="info" color="var(--club-primary)" :size="18"/>{{toast}}</view>
    </view>
  </view>
</template>

<style lang="scss">
@use "../styles/club-layout";
@use "../styles/mobile";
</style>
