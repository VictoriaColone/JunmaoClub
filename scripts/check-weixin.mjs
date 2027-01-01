import assert from 'node:assert/strict';
import {readFileSync,readdirSync,statSync,existsSync} from 'node:fs';
import path from 'node:path';
import {checkMobileControls} from './check-control-styles.mjs';
const root=path.resolve('apps/mobile/dist/build/mp-weixin');
function files(dir){return readdirSync(dir).flatMap(name=>{const p=path.join(dir,name);return statSync(p).isDirectory()?files(p):[p];});}
const all=files(root);
const internalOrderCopy=/下单开关|下单设置|正在确认下单状态|开关管理|平台开关|(?:iOS|苹果)\s*(?:小程序|用户)?\s*(?:下单|开关|商品不可见)/i;
for(const file of all.filter(p=>/\.(?:wxml|js|json)$/.test(p))){
  assert.ok(!internalOrderCopy.test(readFileSync(file,'utf8')),path.relative(root,file)+' 不应展示内部下单配置文案');
}
const project=JSON.parse(readFileSync(path.join(root,'project.config.json'),'utf8'));
const app=JSON.parse(readFileSync(path.join(root,'app.json'),'utf8'));
assert.equal(project.compileType,'miniprogram');
assert.match(project.appid,/^(wx[0-9a-f]{16}|touristappid)$/);
assert.equal(project.setting.urlCheck,true,'保留合法域名校验');
const entry = 'pages/index/index';
const accountPages = ['orders','profile','connections','fans','favorites','wallet','identity','security','wechat-pay','coin-payment','coin-recharge','wallet-withdrawals','wallet-entries'];
assert.equal(app.pages[0],entry,'首页需为默认启动页');
// The native page container can show through before the first frame of WXSS.
// Use the configured theme rather than the color of a previous release.
const pagesSource=readFileSync(path.resolve('apps/mobile/src/pages.json'),'utf8').replace(/^[ \t]*\/\/.*$/gm,'');
const pageBackground=JSON.parse(pagesSource).globalStyle.backgroundColor;
assert.match(pageBackground,/^#[\da-f]{6}$/i,'请在 pages.json 中指定有效的全局页面背景色');
assert.equal(app.window.backgroundColor,pageBackground,'小程序背景色与源码中的当前主题不一致');
for(const page of app.pages){
  const config=JSON.parse(readFileSync(path.join(root,page+'.json'),'utf8'));
  assert.equal(config.backgroundColorContent,pageBackground,page+' 原生容器与当前主题背景不一致');
  for(const key of ['backgroundColor','navigationBarBackgroundColor','backgroundColorTop','backgroundColorBottom']){
    assert.equal(config[key]??app.window[key],pageBackground,page+' 转场底色不一致 '+key);
  }
}
assert.ok(!app.pages.includes('pages/account/products'),'小程序不应注册个人商品页面');
for(const page of [entry,'pages/catalog/escort','pages/catalog/club','pages/catalog/activity','pages/flow/index',...accountPages.map(name=>`pages/account/${name}`)]){
  assert.ok(app.pages.includes(page),`缺少原生页面：${page}`);
  for(const ext of ['.js','.json','.wxml']){
    assert.ok(existsSync(path.join(root,page+ext)),`缺少页面文件：${page+ext}`);
  }
}
for(const wxml of all.filter(file=>file.endsWith('.wxml'))){
  const markup=readFileSync(wxml,'utf8');
  assert.doesNotMatch(markup,/打手/,'用户端请使用成员或护航等称谓');
  assert.doesNotMatch(markup,/<web-view(?:\s|>)/,'小程序页面应为原生构建');
  for(const [control] of markup.matchAll(/<(?:button|navigator)(?=[\s>])[^>]*>/g)){
    assert.match(control,/\shover-class="(?!button-hover"|navigator-hover")[^"]+"/,path.relative(root,wxml)+' 的控件需显式设置点击反馈，避免系统默认底色');
  }
}
for(const json of all.filter(p=>p.endsWith('.json'))){
  const config=JSON.parse(readFileSync(json,'utf8'));
  for(const reference of Object.values(config.usingComponents||{})){
    const target=path.resolve(reference.startsWith('/')?root:path.dirname(json),reference.replace(/^\//,''));
    assert.ok(target.startsWith(root+path.sep),'组件不可引用构建目录以外文件');
    for(const ext of ['.js','.json','.wxml'])assert.ok(existsSync(target+ext),`缺少组件文件: ${target+ext}`);
    const component=JSON.parse(readFileSync(target+'.json','utf8'));
    assert.equal(component.component,true,`组件引用必须指向原生组件，不能引用页面：${target}`);
  }
}
const js=all.filter(p=>p.endsWith('.js')).map(p=>readFileSync(p,'utf8')).join('\n');
for(const page of [entry,'pages/catalog/escort']){
  const source=readFileSync(path.join(root,page+'.js'),'utf8');
  assert.ok(source.includes('onShareAppMessage')&&source.includes('onShareTimeline'),page+' 缺少朋友或朋友圈分享入口');
}
assert.ok(existsSync(path.join(root,'static/junmao.png')),'缺少分享封面');
for(const name of ['CatalogPager','ClubCatalog','HomeDirectory']){
  const markup=readFileSync(path.join(root,'components',name+'.wxml'),'utf8');
  assert.ok(!markup.includes('open-type="share"'),'首页只保留微信菜单分享');
}
const client=readFileSync(path.join(root,'components/ClientPage.wxml'),'utf8');
// ClientPage also hosts order and product details. Only their conditional nav action shares.
const shareButtons=client.match(/<button\b[^>]*open-type="share"[^>]*>/g)??[];
assert.equal(shareButtons.length,1,'只允许保留一个详情分享按钮');
assert.match(shareButtons[0],/wx:elif=.*aria-label="分享商品"/);
assert.ok(client.indexOf(shareButtons[0])>client.indexOf('aria-label="刷新订单"'),'首页不应展示独立分享按钮');
assert.match(readFileSync(path.join(root,'pages/flow/index.js'),'utf8'),/onShareAppMessage.*sharePath/);
assert.equal(client.match(/<checkout-member-picker\b/g)?.length,2,'商品详情需要独立选择指定成员和介绍人');
assert.doesNotMatch(client,/catalog-account/,'首页不应展示独立登录按钮');
const clubPage=readFileSync(path.join(root,'pages/catalog/club.wxml'),'utf8');
assert.match(clubPage,/slide-dots/);
assert.match(clubPage,/favorite-mark/);
assert.match(clubPage,/gender-icon/);
assert.match(readFileSync(path.join(root,'components/HomeDirectory.wxml'),'utf8'),/<member-follow\b/);
assert.doesNotMatch(clubPage,/slide-controls|暂停轮播|播放轮播/);
const pager=readFileSync(path.join(root,'components/CatalogPager.wxml'),'utf8');
assert.ok(pager.includes('<swiper ')&&pager.includes('<swiper-item ')&&pager.includes('bindchange=')
  &&pager.includes('bindrefresherrefresh=')&&pager.includes('bindscrolltolower='),'首页三个栏目应支持跟手滑动、下拉刷新和上拉加载');
assert.ok(js.includes('openOfficialAccountProfile')&&js.includes('gh_6f722840e5c5'),'预约需要打开服务号主页');
if(process.argv.includes('--check-api')){
  const apiBase=process.env.VITE_API_BASE_URL;
  assert.equal(process.env.VITE_API_MODE,'http','公网预览须使用 HTTP 模式');
  assert.notEqual(project.appid,'touristappid','公网预览须使用项目 AppID');
  const transport=readFileSync(path.join(root,'services/transport.js'),'utf8');
  assert.ok(apiBase?.startsWith('https://')&&transport.includes(JSON.stringify(apiBase)),'产物未接入指定的公网 API');
  if (apiBase === 'https://api.veteranclub.icu/api') {
    assert.ok(!js.includes('https://www.veteranclub.icu/api'),'小程序仍依赖用户网页域名');
  }
  console.log('小程序公网 API 地址校验通过。');
}
assert.doesNotMatch(js,/打手/,'用户端请使用成员或护航等称谓');
assert.ok(!/new (?:URL|Intl\.DateTimeFormat)\(/.test(js),'模拟服务不能依赖浏览器 URL / Intl');
assert.ok(!/\.\.\/\.\.\/node-modules/.test(js),'不允许残留工作区外部组件路径');
const paymentPage=readFileSync(path.join(root,'pages/account/wechat-pay.js'),'utf8');
assert.doesNotMatch(paymentPage,/WeixinJSBridge|\/connect\/oauth2\/authorize/,'小程序不得包含公众号 H5 收银台');
assert.ok(all.some(file=>file.endsWith('.wxss')&&readFileSync(file,'utf8').includes('.is-weixin')),'缺少微信小程序布局适配');
const appStyle=readFileSync(path.join(root,'app.wxss'),'utf8');
checkMobileControls(appStyle);
assert.ok(!appStyle.includes(':root'),'小程序样式不应包含浏览器根选择器');
assert.ok(appStyle.includes('--club-primary'),'缺少共享主题');
const bytes=all.reduce((n,p)=>n+statSync(p).size,0);
assert.ok(bytes<2*1024*1024,'主包大于 2 MiB，需要分包');
console.log(`WeChat build checked: ${all.length} files, ${(bytes/1024).toFixed(0)} KiB, ${project.appid==='touristappid'?'游客模拟项目':'已配置 AppID'}。`);
console.log('编译产物校验通过；开发者工具、真机、微信登录及支付尚需独立验收。');
