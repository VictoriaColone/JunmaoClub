import {ref,effectScope,nextTick} from 'vue';
import {useProductPages} from '../apps/mobile/src/services/product-pages';
import test from 'node:test';
import assert from 'node:assert/strict';
import {catalogProducts,ClubApi,createMockServer,STORAGE_KEY,type CatalogQuery,type ProductPage,createMockTransport,MemoryStorage,type EscortProfile,type Product} from '../packages/core/src/index';
import {clubsFromProducts} from '../packages/core/src/club-products';
import {favoriteClubs,catalogShortcuts,createFeedSwipe,homeFilters,homeIndex,homeTabs,isProductFeed,searchClubs,toggleClub,type HomeTab} from '../apps/mobile/src/services/home-catalog';
import {escortProducts,memberClubs,memberOffer,scopedMember} from '../apps/mobile/src/services/escort-catalog';

const base:Product={id:'one',clubId:'official',clubNo:'000001',sellerType:'club',sellerName:'君茂电竞',
  title:'小时组队',description:'灵活组队',price:6900,gameId:'delta',serviceType:'hourly',active:true,
  userId:null,playerId:null,createdAt:0};
const second={...base,id:'two',clubId:'forest',clubNo:'134567',sellerName:'森林电竞',checkoutEnabled:false};
const catalog=[base,second,{...second,id:'three',gameId:'lol'},{...base,id:'off',active:false},
  {...second,id:'other',serviceType:'escort' as const}];

test('游戏和俱乐部只展示三个快捷项，保留已选项和原排序',()=>{
  const options=['a','b','c','d','e'].map(id=>({id}));
  const shortcuts=(ids:string[])=>catalogShortcuts(options,ids).map(item=>item.id);
  assert.deepEqual(catalogShortcuts([],[]),[]);
  assert.deepEqual(catalogShortcuts(options.slice(0,3),['c']),options.slice(0,3));
  assert.deepEqual(shortcuts([]),['a','b','c']);
  assert.deepEqual(shortcuts(['e']),['a','b','e']);
  assert.deepEqual(shortcuts(['deleted','d','b','e','c']),['b','d','e']);
});

const touch=(clientX:number,clientY:number)=>({touches:[{clientX,clientY}],changedTouches:[]});
const release=(clientX:number,clientY:number)=>({touches:[],changedTouches:[{clientX,clientY}]});

test('首页三个栏目按显示顺序切换，滑到两端不循环，标题栏每次只切一页',()=>{
  assert.deepEqual(homeTabs.map(tab=>tab.label),['精选','推荐','大神']);
  assert.deepEqual(homeTabs.map(tab=>homeIndex(tab.id)),[0,1,2]);
  assert.deepEqual(homeTabs.map(tab=>isProductFeed(tab.id)),[true,false,false]);
  let feed:HomeTab='recommended';
  const changes:HomeTab[]=[];
  const swipe=createFeedSwipe(()=>feed,next=>{feed=next;changes.push(next);});
  for(const dx of [90,-110,-120,-130,-90,115,100,120,130]){
    swipe.start(touch(160,200));
    swipe.move(touch(160+dx/2,205));
    swipe.end(release(160+dx,210));
    swipe.end(release(160-dx,210));
  }
  assert.deepEqual(changes,['clubs','members','clubs','recommended']);
});

test('标题栏轻触、纵向滚动、斜滑、多指、取消、刷新或中途切换栏目不触发横滑',()=>{
  let current:HomeTab|null='recommended';
  const swipe=createFeedSwipe(()=>current,()=>assert.fail('不应切换栏目'));
  for(const [x,y] of [[220,100],[190,104],[100,210]]){
    swipe.start(touch(220,100));swipe.end(release(x,y));
  }
  swipe.start(touch(220,100));swipe.move(touch(218,133));swipe.end(release(45,146));
  swipe.start(touch(220,100));swipe.move({touches:touch(180,100).touches.concat(touch(20,100).touches),changedTouches:[]});
  swipe.end(release(40,100));
  swipe.start(touch(220,100));swipe.cancel();swipe.end(release(40,100));
  swipe.start(touch(220,100));current='members';swipe.end(release(40,100));
  current=null;swipe.start(touch(220,100));current='recommended';swipe.end(release(40,100));
});

test('收藏移至个人页，首页仅保存精选筛选，切换账号后重置',()=>{
  const filters=homeFilters();
  filters.recommended.clubIds.push('official');
  assert.deepEqual(Object.keys(filters),['recommended']);
  assert.equal(filters.recommended.gameId,'delta');
  assert.deepEqual(homeFilters().recommended.clubIds,[]);
});

test('推荐俱乐部保留服务端前五位顺序，搜索俱乐部名称与 ID 不二次排序',()=>{
  const clubs=[6,4,5,1,3,2].map(i=>({id:String(i),name:'Club '+i,clubNo:String(i).padStart(6,'0')}));
  assert.deepEqual(searchClubs(clubs,'').slice(0,5).map(c=>c.id),['6','4','5','1','3']);
  assert.deepEqual(searchClubs(clubs,' cLub '),clubs);
  assert.deepEqual(searchClubs(clubs,'000004'),[clubs[1]]);
});

test('首页可以继续选择第四家，取消后可以重新选',()=>{
  const selected=['official','forest','river'];
  assert.deepEqual(toggleClub(selected,'mountain'),[...selected,'mountain']);
  const remaining=toggleClub(selected,'forest')!;
  assert.deepEqual(remaining,['official','river']);
  assert.deepEqual(toggleClub(remaining,'mountain'),['official','river','mountain']);
  assert.deepEqual(selected,['official','forest','river']);
});

test('招募商品按俱乐部、游戏、类型和搜索词取交集，收藏页只显示已收藏的营业中俱乐部',async()=>{
  const games=await new ClubApi(createMockTransport(new MemoryStorage(),0)).games();
  const ids=(scope:string[]|null,term='',game='all')=>catalogProducts(catalog,games,game,'hourly',term,scope).map(p=>p.id);
  assert.deepEqual(ids(null),['one','two','three']);
  assert.deepEqual(ids(['official']),['one']);
  assert.deepEqual(ids([]),[]);
  assert.deepEqual(ids(['forest'],' 森林 ','delta'),['two']);
  assert.deepEqual(ids(['forest'],'英雄联盟'),['three']);
  const clubs=clubsFromProducts(catalog);
  assert.deepEqual(favoriteClubs(clubs,[]),[]);
  assert.deepEqual(favoriteClubs(clubs,['forest','closed','official']).map(c=>c.id),['forest','official']);
  assert.deepEqual(ids(null,'134567'),['two','three']);
  assert.deepEqual(ids(null,'灵活'),['one','two','three']);
  assert.deepEqual(clubsFromProducts(catalog).map(c=>c.id),['official','forest']);
  assert.deepEqual(clubsFromProducts([{...base,clubId:undefined,clubNo:undefined}]),[{id:'official',clubNo:'000001',name:'君茂电竞',
    offers:[{gameId:'delta',serviceType:'hourly',minPrice:6900}]}]);
});

test('大神起价仅使用同一俱乐部、游戏、类型的在售商品，不混用时价与份价',()=>{
  const member:EscortProfile={id:'a',name:'成员',gameIds:['delta','lol'],available:true,busy:false,bio:'',avatarUrl:'',
    qualifications:['escort','hourly'],qualificationGames:{hourly:['delta','lol'],escort:['delta']},
    memberships:[
      {clubId:'official',clubName:'君茂电竞',gameId:'delta',serviceType:'hourly',available:true},
      {clubId:'forest',clubName:'森林电竞',gameId:'lol',serviceType:'hourly',available:false},
      {clubId:'forest',clubName:'森林电竞',gameId:'delta',serviceType:'escort',available:true}
    ]};
  const cards=clubsFromProducts([base,{...base,price:5200},{...base,active:false,price:1},
    {...second,price:100},{...second,gameId:'lol',price:200},{...second,serviceType:'escort',price:300}]);
  const clubs=new Map(cards.map(club=>[club.id,club]));
  assert.deepEqual(memberOffer(member,clubs),{gameId:'delta',serviceType:'hourly',minPrice:5200});
  const inClub=scopedMember(member,['forest'],'delta')!;
  assert.deepEqual(inClub.qualifications,['escort']);
  assert.deepEqual(inClub.gameIds,['delta']);
  assert.deepEqual(memberOffer(inClub,clubs),{gameId:'delta',serviceType:'escort',minPrice:300});
  assert.equal(scopedMember(member,['forest'],'lol')?.available,false);
  assert.equal(scopedMember(member,['forest'],'valorant'),null);
  clubs.delete('official');
  assert.deepEqual(memberOffer(member,clubs),{gameId:'delta',serviceType:'escort',minPrice:300});
  assert.equal(memberOffer({...member,memberships:undefined},clubs),undefined);
  assert.equal(memberOffer(member,new Map()),undefined);
});

test('成员的接单状态、游戏、详情商品限定在所选俱乐部的同一项资格内',()=>{
  const member:EscortProfile={id:'test',name:'成员',gameIds:['delta','lol'],qualifications:['hourly','escort'],
    qualificationGames:{hourly:['delta','lol'],escort:['delta']},bio:'',avatarUrl:'',busy:false,available:true,
    memberships:[
      {clubId:'official',clubName:'君茂电竞',gameId:'delta',serviceType:'hourly',available:true},
      {clubId:'forest',clubName:'森林电竞',gameId:'lol',serviceType:'hourly',available:false},
      {clubId:'forest',clubName:'森林电竞',gameId:'delta',serviceType:'escort',available:true}
    ]};
  assert.equal(scopedMember(member,['forest'],'delta','hourly'),null);
  assert.equal(scopedMember(member,[],'all','hourly'),null);
  const scoped=scopedMember(member,['forest'],'all','hourly')!;
  assert.equal(scoped.available,false);
  assert.deepEqual(scoped.qualificationGames?.hourly,['lol']);
  assert.deepEqual(memberClubs(scoped,'all','hourly'),['森林电竞']);
  assert.deepEqual(escortProducts(scoped,catalog,'all','hourly').map(p=>p.id),['three']);
  assert.equal(scopedMember(member,['official','forest'],'all','hourly')?.available,true);
  const legacy={...member,memberships:undefined};
  assert.equal(scopedMember(legacy,['forest'],'delta','hourly'),null);
  assert.equal(scopedMember(legacy,['official'],'delta','hourly'),legacy);
});

test('账号收藏跨会话共享，可重复设置，游客、后台及其他账号不能更改',async()=>{
  const storage=new MemoryStorage();
  const client=()=>new ClubApi(createMockTransport(storage,0));
  const first=client(),second=client(),other=client(),admin=client();
  const [club]=await first.catalogClubs();
  assert.equal(club.favoriteCount,0);
  assert.ok(club.offers?.length);
  await assert.rejects(first.clubFollows(),{code:401});
  const user=await first.login('user');
  await second.login('user'); await other.login('user','u-hourly');await admin.login('admin');
  await assert.rejects(admin.clubFollows(),{code:403});
  await assert.rejects(other.setClubFollow(user.userId,club.id,true),{code:409});
  await assert.rejects(first.setClubFollow(user.userId,'missing',true),{code:409});
  for(let i=0;i<2;i++)await first.setClubFollow(user.userId,club.id,true);
  assert.equal((await first.catalogClubs())[0].favoriteCount,1);
  assert.deepEqual((await second.clubFollows()).clubIds,[club.id]);
  assert.deepEqual((await other.clubFollows()).clubIds,[]);
  await second.setClubFollow(user.userId,club.id,false);
  assert.deepEqual((await first.clubFollows()).clubIds,[]);
});

test('精选商品混排两类服务，按全量玩法和有效订单份数筛选排序',async()=>{
  const storage=new MemoryStorage();
  const db=createMockServer(storage).read();
  db.products=Array.from({length:12},(_,i)=>({...base,id:'featured-'+i,price:(i+1)*100,
    serviceType:i%2?'escort':'hourly',playCategory:i===11?'技术区':'娱乐区',description:'混排测试',heat:9999}));
  const order={...db.orders[0],clubId:'official',productId:'featured-11',paidAt:1,amount:200,
    quantity:1,copies:97,status:'completed' as const,refundStatus:'none' as const};
  db.orders=[order,{...order,id:'partial',copies:3,refundStatus:'refunded',refundAmount:100},
    {...order,id:'full',refundStatus:'refunded',refundAmount:200},
    {...order,id:'cancelled',status:'cancelled'},{...order,id:'unpaid',paidAt:undefined,status:'unpaid'},
    {...order,id:'other',clubId:'forest'}];
  storage.setItem(STORAGE_KEY,JSON.stringify(db));
  const client=new ClubApi(createMockTransport(storage,0));
  const input={clubId:'official',gameId:'delta',query:'混排测试',sort:'priceAsc' as const};
  const first=await client.productPage(input);
  assert.ok(first.playCategories?.includes('技术区'));
  assert.equal(new Set(first.items.map(p=>p.serviceType)).size,2);
  const last=await client.productPage(input,first.nextCursor);
  assert.deepEqual(last.items.map(p=>p.price),[1100,1200]);
  assert.deepEqual(last.items.map(p=>p.heat),[0,100]);
  const byHeat=await client.productPage({...input,sort:'heatDesc'});
  assert.equal(byHeat.items[0].id,'featured-11');
  const filtered=await client.productPage({...input,playCategory:'技术区'});
  assert.deepEqual(filtered.items.map(p=>p.id),['featured-11']);
});

test('首页按游标读取商品，查询条件和收藏状态随每一页传递',async()=>{
  const storage=new MemoryStorage();
  const db=createMockServer(storage).read();
  db.products=Array.from({length:23},(_,i)=>({...base,id:'sample-'+String(i).padStart(2,'0'),createdAt:6}));
  storage.setItem(STORAGE_KEY,JSON.stringify(db));
  const client=new ClubApi(createMockTransport(storage,0));
  const input={serviceType:'hourly' as const,query:'灵活',clubId:'forest,club2,club3,official',following:true};
  await assert.rejects(client.productPage(input),{code:401});
  const user=await client.login('user');
  assert.deepEqual((await client.productPage(input)).items,[]);
  await client.setClubFollow(user.userId,'official',true);
  const first=await client.productPage(input);
  const next=await client.productPage(input,first.nextCursor);
  const end=await client.productPage(input,next.nextCursor);
  assert.deepEqual([first.items.length,next.items.length,end.items.length],[10,10,3]);
  assert.equal(end.nextCursor,undefined);
  assert.deepEqual([...first.items,...next.items,...end.items].map(x=>x.id),db.products.map(x=>x.id));
  assert.deepEqual((await client.products('public',end.items[2].id)).map(x=>x.id),['sample-22']);
});

test('管理员修改排序后继续上拉会用同样的筛选重新读取第一页',async()=>{
  const query=ref<CatalogQuery>({serviceType:'hourly',clubId:'forest,club2,club3,official'});
  const calls:Array<string|undefined>=[];
  const scope=effectScope();
  try{
    const state=scope.run(()=>useProductPages(query,ref(''),async(input,cursor)=>{
      assert.deepEqual(input,query.value);
      calls.push(cursor);
      if(cursor)throw {code:409};
      return calls.length===1?{items:[base],nextCursor:'0:one:1'}:{items:[second],nextCursor:'0:two:2'};
    }))!;
    await nextTick();
    await state.more();
    assert.deepEqual(calls,[undefined,'0:one:1',undefined]);
    assert.deepEqual(state.items.value,[second]);
    assert.equal(state.cursor.value,'0:two:2');
    assert.equal(state.loading.value||state.failed.value,false);
  }finally{scope.stop();}
});

test('连续触底合并请求，保留前页并从同一个游标重试，切换筛选后丢弃迟到的旧页',async()=>{
  const query=ref<CatalogQuery|null>({serviceType:'hourly'});
  const revision=ref('');
  const requests:Array<{after?:string;resolve:(page:ProductPage)=>void;reject:()=>void}>=[];
  const scope=effectScope();
  const state=scope.run(()=>useProductPages(query,revision,(_input,after)=>new Promise((resolve,reject)=>{
    requests.push({after,resolve,reject});
  })))!;
  const tick=async()=>{await nextTick();await Promise.resolve();};
  try{
    requests[0].resolve({items:[base],nextCursor:'0:one'});await tick();
    const failed=state.more();
    await state.more();assert.equal(requests.length,2);
    requests[1].reject();await failed;
    assert(state.failed.value);
    assert.deepEqual(state.items.value,[base]);
    const retry=state.more();
    assert.equal(requests[2].after,requests[1].after);
    requests[2].resolve({items:[base,second],nextCursor:'0:two'});await retry;
    assert.deepEqual(state.items.value.map(item=>item.id),['one','two']);
    state.refreshFirst();assert.equal(requests.length,3);
    const old=state.more();
    query.value={serviceType:'hourly',gameId:'lol'};await tick();
    assert.equal(requests[4].after,undefined);
    requests[4].resolve({items:[catalog[2]]});await tick();
    requests[3].resolve({items:[second],nextCursor:'0:stale'});await old;
    assert.deepEqual(state.items.value.map(item=>item.id),['three']);
    await state.more();assert.equal(requests.length,5);
    revision.value='user:other';await tick();
    assert.deepEqual(state.items.value,[]);
    query.value=null;await tick();
    requests[5].resolve({items:[base]});await tick();
    await state.refresh();
    assert.deepEqual(state.items.value,[]);
    assert.equal(requests.length,6);
  }finally{scope.stop();}
});
