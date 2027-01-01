import {clubTime,formatCompactMoney} from './runtime';
export interface ClubOption {id:string;name:string;clubNo:string}
export interface ClubOffer {gameId:string;serviceType:ServiceType;minPrice:number}
export interface CatalogClub extends ClubOption {
  offers?:ClubOffer[];
  memberCount?:number;
  favoriteCount?:number;
}
export type MemberGender='unknown'|'male'|'female';
export type SocialList='following'|'fans';
export interface SocialCounts {userId:string;following:number;fans:number;favorites:number}
export interface SocialCard {id:string;name:string;avatar:string;member:boolean;following:boolean}
export interface SocialPage {userId:string;items:SocialCard[];nextCursor?:string}
export interface ClubBanner {id:string;positionNo:number;kind:'activity'|'member';playerId?:string}
export interface ClubBannerSettings {clubId:string;banners:ClubBanner[];members:{id:string;name:string}[]}
export interface ClubBannerInput {
  clubId:string;positionNo:number;expectedId?:string;kind:ClubBanner['kind'];playerId?:string;cover?:string;activity?:string;
}
export interface ClubFollows {userId:string;clubIds:string[]}
export type CatalogSort='recommended'|'priceAsc'|'priceDesc'|'heatAsc'|'heatDesc';
export interface CatalogQuery {serviceType?:ServiceType;playCategory?:string;sort?:CatalogSort;gameId?:string;query?:string;clubId?:string;following?:boolean}
export interface ProductPage {items:Product[];playCategories?:string[];nextCursor?:string}
export type HomeRankingKind='products'|'clubs'|'members';
export interface RankingOption {id:string;name:string;detail:string;active:boolean}
export interface HomeRanking {revision:number;slots:Array<RankingOption|null>}
export interface ClubMembership {clubId:string;clubName:string;gameId:string;serviceType:ServiceType;available:boolean}
export interface OperatingClub extends ClubOption {
  status:'pending'|'rejected'|'active'|'paused'|'removed'; ownerName:string; username:string;
  platformBps?:number; defaultCommissionBps?:number; selfOperated?:boolean;
  bankConfigured?:boolean; wechatQrConfigured?:boolean; alipayQrConfigured?:boolean;
  createdAt:number; playerCount:number; productCount:number;
}
export interface ClubPayout {bankName:string|null;bankHolder:string|null;bankCard:string|null;wechatQr:string|null;alipayQr:string|null}
export interface ClubDefaultCommission {defaultCommissionBps:number;referralBps:number}
export interface ClubWithdrawalSettings {withdrawalDays:number[];freezeDays:number}
export type ClubReportSection='players'|'orders'|'revenue';
export type RevenueSource='h5'|'mini'|'unknown';
export interface ReportDates {startDate?:string;endDate?:string}
export interface ClubReportFilters extends ReportDates {clubId?:string;page:number;source:'all'|'h5'|'mini';q:string}
export interface ClubBatchSettlementOrder {orderId:string;amount:number}
export interface ClubBatchSettlementInput {clubId:string;cutoffDate:string;orders:ClubBatchSettlementOrder[];reference?:string;requestId:string}
export interface ClubBatchSettlementResult {batchId:string;clubId:string;amount:number;orderCount:number;settledAt:number;reference?:string|null}
export interface RevenueTotals {amount:number;orderNet:number;memberCost:number;clubProfit:number;platformProfit?:number;clubReceivable?:number;clubUnsettled?:number;clubSettled?:number;unpricedCount:number}
export interface ClubReportRow {
  clubId:string;clubName:string;clubNo:string;
  playerId?:string;name?:string;hourly?:boolean;escort?:boolean;available?:boolean;joinedAt?:number;
  orderId?:string;productTitle?:string;bossName?:string;playerName?:string;gameName?:string;serviceType?:ServiceType;
  status?:OrderStatus;refundStatus?:RefundStatus;amount?:number;paidAt?:number;createdAt?:number;
  source?:RevenueSource;platformBps?:number;finishedAt?:number;orderNet?:number;memberCost?:number;clubProfit?:number;platformProfit?:number;
  selfOperated?:boolean;clubReceivable?:number;clubUnsettled?:number;clubSettled?:number;settlementStatus?:'settled'|'pending';settlementEligible?:boolean;settlementBlockReason?:string;
}
export interface ClubReport {items:ClubReportRow[];page:number;pageSize:number;totalCount:number;totals?:RevenueTotals}
export interface ClubApplicationInput extends ClubPayout {name:string;ownerName:string;username:string;password:string;defaultCommissionBps:number}
export interface Product { playCategory?:string; coverUrl?:string; heat?:number; clubId?:string; clubNo?:string; checkoutEnabled?:boolean; id:string; userId:string|null; playerId:string|null; sellerType?:'club'|'member'; sellerName:string; gameId:string; serviceType:ServiceType; title:string; description:string; price:number; task?:string; active:boolean; createdAt:number }
export type ProductCreate = Pick<Product,'gameId'|'serviceType'|'title'|'price'> & Partial<Pick<Product,'description'>> & {playCategory:string;cover?:string;requestId?:string};
export type ProductUpdate = Partial<Pick<Product,'title'|'description'|'price'|'active'|'playCategory'>> & {cover?:string};
export const isClubProduct=(product:Product)=>product.sellerType==='club';
export type ServiceType = 'escort' | 'hourly';
export const serviceTypeLabels = {hourly:'娱乐',escort:'技术'} as const;
export const serviceLabels: Record<ServiceType,string> = {escort:'护航订单',hourly:'组队订单'};
export interface MemberEnrollment { clubs?:ClubOption[]; userId:string; memberNickname?:string; memberPhone?:string; qrConfigured?:boolean }
export interface ApplicationInput { clubId:string; clubName:string; serviceType:ServiceType; gameIds:string[]; introduction?:string; expectedUserId?:string; memberNickname?:string; memberPhone?:string; gender?:'male'|'female' }
export interface Application { clubId?:string; clubName?:string; id:string; userId:string; playerId:string; name:string; serviceType:ServiceType; gameIds:string[]; introduction:string; status:'pending'|'assessment'|'approved'|'rejected'; createdAt:number; score?:number; reviewNote?:string; reviewedAt?:number }
export interface TeamMember { playerId:string; name:string; settlementId?:string; commissionBps?:number|null; earnings?:number }
export type Role = 'user' | 'boss' | 'player' | 'admin' | 'customer_service' | 'finance' | 'viewer';
export type OrderStatus = 'unpaid' | 'waiting' | 'accepted' | 'serving' | 'confirming' | 'completed' | 'cancelled';
export type RefundStatus = 'none' | 'pending' | 'processing' | 'refunded' | 'rejected';
export interface Session { clubId?:string;clubNo?:string;clubName?:string;official?:boolean;officialAdmin?:boolean;clubStatus?:string; token: string; role: Role; userId: string; name: string; playerId?: string; expiresAt?:number }
export interface WechatLoginStatus { miniProgram: boolean; h5: boolean; orderPaymentByCode?:boolean }
export interface WechatCustomerService { name: string; miniUrlLink?: string; qrCodeAvailable: boolean }
export interface UserIdentity { userId:string; status:'missing'|'self_declared'|'simulated'; adult:boolean; onboarded:boolean; maskedName:string; maskedIdNumber:string; submittedAt?:number|null; consentVersion:string; verification:'not_verified'; canOrder:boolean }
export interface UserIdentityInput { name:string; idNumber:string; consent:boolean; consentVersion:string; expectedUserId?:string }
export interface PaymentAttempt { id:string; orderId:string; channel:string; amount:number; currency:string; status:string; clientParams?:Record<string,unknown>; virtualRefundCoins?:number; virtualAction?:'debit_pending'|'debit_review' }
export interface WechatSandboxPayment { attemptId:string; mode:'short_series_goods'; signData:string; paySig:string; signature:string }
export interface WechatSandboxPaymentStatus { attemptId:string; status:'pending'|'paid'|'closed'|'refunded' }
export interface Game { id: string; name: string; short: string; color: string; tagline: string; regions: string[]; iconUrl?: string; sortOrder?: number }
export interface GameInput { id?: string; name?: string; icon?: string; regions?: string[]; color?: string; tagline?: string; sortOrder?: number }
export interface Player { gender?:MemberGender; memberships?:ClubMembership[]; id: string; userId: string; name: string; subtitle: string; gameIds: string[]; tags: string[]; rating: number; completed: number; price: number; commissionBps?:number; color: string; avatar: string; available: boolean; busy?:boolean; approved: boolean; qualifications: ServiceType[]; qualificationGames?: Partial<Record<ServiceType,string[]>>; bio: string }
export interface AccountProfile { userId: string; nickname: string; avatar: string; defaultWechat?: string; walletEligible?:boolean; escort: { gender?:MemberGender; name?:string; avatar: string; bio: string; voiceUrl?:string; voiceDurationMs?:number } | null }
export interface AccountProfileInput { expectedUserId: string; nickname?: string; avatar?: string; defaultWechat?: string; escort?: { gender?:MemberGender; avatar?: string; bio?: string; voicePcm?:string } }
export type EscortProfile = Pick<Player,'memberships'|'id'|'name'|'gameIds'|'qualifications'|'qualificationGames'|'available'|'bio'> & { gender?:MemberGender; following?:boolean; busy: boolean; avatarUrl: string; voiceUrl?:string; voiceDurationMs?:number };
export interface ClubUser { id:string; name:string; playerId?:string; createdAt?:number }
export interface AdminMemberDetails {
  userAvatar?:string|null;
  memberAvatar?:string|null;
  voiceDurationMs?:number|null;
  voiceUrl?:string|null;
  memberNickname?:string|null;
  memberPhone?:string|null;
  id:string;
  phone:string|null;
  bank:Pick<WalletBank,'bankName'|'lastFour'|'verification'>|null;
  /** 用户设置的默认微信号（兼容 2026-12-07 前绑定时填写的历史微信号）。 */
  contactWechat:string|null;
  wechatBound?:boolean;
  wechatNickname?:string|null;
  isPlayer?:boolean;
  wechatPayeeQr?:string|null;
  wechatPayeeQrUpdatedAt?:number|null;
}
/** 小程序绑定微信时通过微信头像昵称组件选择的展示信息，同步设为平台头像和昵称。 */
export interface WechatProfile { nickname?:string|null; avatar?:string }
export interface WechatProfileInput { nickname?:string; avatar?:string }
export interface TimelineEvent { at: number; label: string; actor: string; note?: string }
export interface Order { referrerId?:string;referrerName?:string;referralBps?:number;referralAmount?:number;clubId?:string;clubName?:string; productId?:string; productTitle?:string; serviceType:ServiceType; task:string; team:TeamMember[]; startedAt?:number; autoConfirmAt?:number; version?:number; gameAccount?:string; taskCompleted?:boolean; id: string; bossId: string; bossName: string; gameId: string; gameName: string; region: string; playerId?: string; playerName?: string; preferredPlayerId?: string; preferredPlayerName?: string; unitPrice: number; quantity: number; copies?:number; amount: number; commissionBps: number; memberCommission?:boolean; independentCommission?:boolean; estimatedCommissionBps?:number; earnings: number; status: OrderStatus; refundStatus: RefundStatus; refundReason?: string; refundAmount?: number; refundReviewNote?: string; note: string; contactPhone?:string; contactWechat?:string; createdAt: number; paidAt?: number; finishedAt?: number; paymentId?: string; settlementId?: string; settlementStatus?:'credited'|'paid'; timeline: TimelineEvent[] }
export interface Settlement { referralAmount?:number; id: string; playerId: string; playerName: string; orderIds: string[]; amount: number; status: 'pending' | 'credited' | 'paid'; fundMode?:'real'|'simulation'|'virtual_pending'; createdAt: number; paidAt?: number }
export interface Audit { id: string; at: number; actor: string; action: string; target: string; detail: string }
export interface PlatformSwitches { miniIosOrderingEnabled: boolean; revision: number }
export interface ShareCard { title: string; imageUrl: string }
export interface ShareCardSettings extends ShareCard { revision: number }
/** Omit both image fields to keep the current cover. An empty imageUrl restores the bundled Logo. */
export type ShareCardInput = { title: string; expectedRevision: number } & (
  { cover: string; imageUrl?: never } | { imageUrl?: string; cover?: never }
);
export interface ClubSettings { miniIosOrderingEnabled?: boolean; name: string; commissionBps: number; unpaidTimeoutMinutes: number; announcement: string; icpBeian?: string }
export interface Database {clubCommission?:ClubDefaultCommission; userFollows?:Record<string,string[]>; clubFollows?:Record<string,string[]>; enrollments?:Record<string,MemberEnrollment>; accountNames?:Record<string,string>; voices?:Record<string,string>; schema: number; products?:Product[]; catalogRevision?:number; demoIdentityAdults?:Record<string,boolean>; demoClosedAccounts?:string[]; profileAvatars?:Record<string,{user?:string;escort?:string}>; defaultWechats?:Record<string,string>; payeeQrs?:Record<string,{qrCode:string;updatedAt:number}>; applications:Application[]; revision: number; games: Game[]; players: Player[]; orders: Order[]; settlements: Settlement[]; audit: Audit[]; settings: ClubSettings; sessions: Session[]; sequence: number }
export interface OrderFilters { status?: string; gameId?: string; query?: string; scope?: 'mine' | 'hall' | 'all'; serviceType?:ServiceType; refund?: string }
export interface AdminOrderFilters extends ReportDates {status:string;gameId:string;serviceType:string;query:string}
export interface AdminOrderPage {items:Order[];counts:Record<string,number>;totalCount:number;page:number;pageSize:number}
export interface OrderInput { referrerId?:string; gameAccount?:string; productId?:string; serviceType?:ServiceType; task?:string; taskPrice?:number; gameId: string; region: string; playerId?: string; quantity: number; copies?:number; contactPhone:string; contactWechat?:string; note?: string }
export interface Dashboard { todayRevenue: number; todayOrders: number; liveOrders: number; refundPending: number; pendingApplications?: number; pendingClubs?: number; pendingWithdrawals?: number; onlinePlayers: number; totalPlayers: number; availablePlayers: number; unassigned: number; pendingPayout: number; revenueTrend: {label: string; revenue: number; orders: number}[]; gameDistribution: {name: string; orders: number; color: string}[]; recentOrders: Order[]; activity: Audit[] }
export interface Wallet { total: number; pending: number; settled: number; available: number; orders: Order[]; settlements: Settlement[] }
export type WithdrawalChannel='bank'|'wechat_qr';
export type WithdrawalStatus='pending'|'paid'|'rejected';
export interface Withdrawal {id:string;playerId:string;playerName:string;clubId?:string;clubName?:string;channel?:WithdrawalChannel;amount:number;status:WithdrawalStatus;bankName:string;lastFour:string;maskedHolder:string;reviewNote?:string;paymentReference?:string;paymentNote?:string;createdAt:number;updatedAt:number;paidAt?:number}
export interface WithdrawalPayeeDetails {channel?:WithdrawalChannel;holder?:string;bankName?:string;bankNumber?:string;playerName?:string;qrCode?:string;amount:number}
export const withdrawalLabels:Record<WithdrawalStatus,string>={pending:'待付款',paid:'已付款',rejected:'已拒绝'};
export interface WalletBank {bankName:string;lastFour:string;maskedHolder:string;updatedAt:number;verification:'manual_required'|'verified'}
export interface WalletBankInput {holder:string;bankName:string;bankNumber:string;password:string;consent:boolean}
export interface MemberWalletBalance {total:number;balance?:number;pending:number;available:number;frozen:number;settled:number;simulation:number;virtualPending?:number;virtualHolding?:number}
export interface MemberWalletClub extends MemberWalletBalance {
  clubId:string;clubName:string;
  withdrawalDays?:number[];freezeDays?:number;withdrawalOpenToday?:boolean;
}
export interface MemberWalletEntry {referralKind?:'combined'|'referral';id:string;clubId?:string;clubName?:string;fundMode:'real'|'simulation'|'virtual_pending';kind:string;referenceId:string;amount:number;createdAt:number}
export interface MemberWallet extends MemberWalletBalance {clubs?:MemberWalletClub[];virtualHoldDays?:number;holdHours:number;wechatQrConfigured?:boolean;bank?:WalletBank|null;withdrawals:Withdrawal[];entries:MemberWalletEntry[]}
export interface WalletFunds { balance:number; withdrawing:number; withdrawn:number }
export interface WalletMemberFunds extends WalletFunds { playerId:string; name:string; hasH5?:boolean;hasMini?:boolean;hasUnknown?:boolean }
export interface AdminWalletOverview {
  platform:{ amount:number; orderNet:number; memberCost:number; profit:number;clubReceivable?:number;clubUnsettled?:number;clubSettled?:number;sources?:{source:RevenueSource;amount:number;orderNet:number;memberCost:number;profit?:number;clubReceivable?:number;clubUnsettled?:number;clubSettled?:number}[] };
  members:WalletFunds & { sources?:(WalletFunds & {source:RevenueSource})[]; items:WalletMemberFunds[]; totalCount:number; page:number; pageSize:number };
}
export interface VirtualSettlementReceipt {id:string;reference:string;amount:number;allocated:number;remaining:number;settledAt:number;recordedAt:number}
export interface VirtualSettlementOrder {orderId:string;orderAmount:number;memberAmount:number;memberCount:number;finishedAt:number;withdrawableAt:number;allocatedAmount?:number;requiredAmount?:number}
export interface VirtualWithdrawalRecord {
  createdAt:number;
  successConfirmedAt?:number|null;
  withdrawNo:string;
  sourceAccount?:string|null;
  destinationAccount?:string|null;
  amount:number;
  status:'submitted'|'processing'|'succeeded'|'failed';
}
export interface VirtualSettlementOverview {receipts:VirtualSettlementReceipt[];pendingOrders:VirtualSettlementOrder[];withdrawals:VirtualWithdrawalRecord[];holdHours?:number;virtualHoldDays?:number}
export interface WechatWalletRecharge {
  id:string;
  coins:number;
  status:'pending'|'paid'|'closed'|'review'|'refunded';
  createdAt:number;
  clientParams?:{mode:'short_series_coin';signData:string;paySig:string;signature:string};
}
export interface StorageAdapter { getItem(key: string): string | null; setItem(key: string, value: string): void }
export interface ApiResponse<T> { code: number; message: string; data: T; requestId: string }
export type Transport = <T>(method: string, path: string, body?: unknown, token?: string, idempotencyKey?:string) => Promise<T>;
export const statusLabels: Record<OrderStatus, string> = {unpaid:'待付款',waiting:'待接单',accepted:'待开始',serving:'服务中',confirming:'待确认',completed:'已完成',cancelled:'已取消'};
export const roleLabels: Record<Role,string> = {user:'用户',boss:'用户',player:'用户',admin:'管理员',customer_service:'客服',finance:'财务',viewer:'只读访客'};
export const money = (cents: number) => (cents / 100).toFixed(2);
export const compactMoney = formatCompactMoney;
export const time = clubTime;
export const isStaff = (role: Role) => ['admin','customer_service','finance','viewer'].includes(role);

export const orderMembers=(o:Order):TeamMember[]=>o.team?.length?o.team:(o.playerId?[{playerId:o.playerId,name:o.playerName||''}]:[]);
export const orderRevenue=(o:Order)=>Math.max(0,o.amount-(o.refundStatus==='refunded'?(o.refundAmount||0):0));
export const participantEarnings=(o:Order,playerId?:string)=>{
  const team=orderMembers(o),index=team.findIndex(m=>m.playerId===playerId);if(index<0)return 0;
  // Use the server's per-member amount. Platform terms are never sent to user or partner clients.
  const booked=team[index].earnings;
  if(booked!=null)return booked;
  if(team.length===1&&o.status==='completed'&&team[0].settlementId)return o.earnings-(o.referralAmount??0);
  if(!o.memberCommission)return Math.floor(o.earnings/team.length)+(index<o.earnings%team.length?1:0);
  const revenue=orderRevenue(o),gross=Math.floor(revenue/team.length)+(index<revenue%team.length?1:0);
  return Math.floor(gross*(10000-(team[index].commissionBps??o.commissionBps))/10000);
};
export const totalMemberEarnings=(o:Order)=>orderMembers(o).length?orderMembers(o).reduce((sum,member)=>sum+participantEarnings(o,member.playerId),o.referralAmount??0):Math.floor(orderRevenue(o)*(10000-o.commissionBps)/10000);
export const MAX_ORDER_COPIES=99;
export const validContactPhone=(value:unknown):value is string=>typeof value==='string'&&/^\+?[0-9][0-9 -]{5,23}$/.test(value.trim())&&value.replace(/\D/g,'').length>=7&&value.replace(/\D/g,'').length<=15;
export const orderCopies=(o:Pick<Order,'copies'>)=>o.copies??1;
export const totalOrderHours=(o:Pick<Order,'quantity'|'copies'>)=>o.quantity*orderCopies(o);
export const orderUnits=(o:Order)=>o.serviceType==='escort'?`${o.productTitle||"护航服务"} ×${orderCopies(o)}`:`${totalOrderHours(o)}小时`;
export const orderSummary=(o:Order)=>orderUnits(o);

export const qualifiedGames=(p:Pick<Player,'qualifications'|'qualificationGames'>,type:ServiceType):string[]=>p.qualifications.includes(type)?(p.qualificationGames?.[type]??[]):[];
export function certifiedInClub(person:Pick<Player,'memberships'>, clubId:string|undefined, type:ServiceType, gameId:string, requireAvailable=false){
  const club=clubId||'official';
  if(!person.memberships)return club==='official';
  return person.memberships.some(m=>m.clubId===club&&m.serviceType===type&&m.gameId===gameId&&(!requireAvailable||m.available));
}
export const canServe=(p:Player,type:ServiceType,gameId:string)=>p.approved&&qualifiedGames(p,type).includes(gameId);
