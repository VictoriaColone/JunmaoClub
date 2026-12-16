// Loopback preview only. Never inherit server.env, cloud credentials or live payment settings.
import {spawn,spawnSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {mkdirSync,writeFileSync,rmSync} from 'node:fs';
import {createServer} from 'node:net';
import {resolve} from 'node:path';
import {setTimeout as wait} from 'node:timers/promises';

const root=resolve(import.meta.dirname,'..');
const alternate=process.argv.includes('--alternate');
const host='127.0.0.1',webPort=alternate?4238:4237,apiPort=alternate?8092:8091;
const output=alternate?'dist-acceptance-4238':'dist-acceptance';
const origin='http://'+host+':'+webPort,upstream='http://'+host+':'+apiPort;
// Browser cookies are host-scoped. Keep the two test roles in different sessions.
const clubOrigin='http://localhost:'+webPort;
const folder=resolve(root,'.local');
const accountFile=resolve(folder,alternate?'admin-local-4238.txt':'admin-local.txt');
const hashFile=resolve(folder,'admin-local-'+process.pid+'.hash');
const env=Object.fromEntries(['PATH','HOME','JAVA_HOME','TMPDIR','LANG','USER'].filter(k=>process.env[k]).map(k=>[k,process.env[k]]));
env.CLUB_ENV_FILE='/dev/null';

function checkPort(port){
  return new Promise((ok,fail)=>{
    const socket=createServer();
    socket.once('error',()=>fail(new Error('本机端口 '+port+' 正在使用，请检查已运行的预览进程。')));
    socket.listen(port,host,()=>socket.close(ok));
  });
}
const children=new Set();
let stopping=false,credentialsIssued=false;
function stop(code){
  if(stopping)return;
  stopping=true;
  process.exitCode=code;
  for(const child of children)child.kill('SIGTERM');
  rmSync(hashFile,{force:true});
  if(credentialsIssued)rmSync(accountFile,{force:true});
}
function launch(args,settings){
  const child=spawn(process.execPath,args,{env:{...env,...settings},cwd:root,stdio:'inherit'});
  children.add(child);
  child.on('exit',code=>{children.delete(child);stop(code??1);});
  child.on('error',err=>{console.error(err.message);stop(1);});
}
async function ready(url){
  for(let i=0;i<120&&!stopping;i++){
    try{
      const response=await fetch(url,{signal:AbortSignal.timeout(1200)});
      if(response.ok)return true;
    }catch{ /* Spring or the static file server is starting. */ }
    await wait(500);
  }
  if(stopping)return false;
  throw new Error('本地预览未能启动，请查看上方日志。');
}

async function start(){
  await Promise.all([checkPort(webPort),checkPort(apiPort)]);
  if(!process.argv.includes('--built')){
    for(const args of [['scripts/backend.mjs','package','-Pacceptance','-DskipTests'],['scripts/build.mjs']]){
      const build=spawnSync(process.execPath,args,{cwd:root,stdio:'inherit',env:{
        ...env,VITE_API_MODE:'acceptance',VITE_API_BASE_URL:'/api',SITE_OUTPUT_DIR:output
      }});
      if(build.status!==0)throw new Error('本地验收构建未完成。');
    }
  }
  const account='norman_app_manager';
  const password='Test7-'+randomBytes(12).toString('base64url');
  const result=spawnSync('htpasswd',['-niB','-C','12',account],{input:password+'\n',encoding:'utf8',env});
  const hash=result.stdout?.trim().split(':')[1];
  if(result.status!==0||!/^\$2[aby]\$12\$[./A-Za-z0-9]{53}$/.test(hash||''))throw new Error('本地初始化需要支持 BCrypt 的 htpasswd。');
  mkdirSync(folder,{recursive:true,mode:0o700});
  writeFileSync(hashFile,hash,{mode:0o600,flag:'wx'});
  launch(['scripts/backend.mjs','start-acceptance'],{
    SERVER_ADDRESS:host,SERVER_PORT:String(apiPort),CLUB_DEVELOPMENT:'true',ACCEPTANCE_MODE:'true',
    ALLOWED_ORIGINS:[origin,clubOrigin].join(','),COOKIE_SECURE:'false',SMS_PROVIDER:'disabled',
    DB_URL:'jdbc:h2:mem:norman_acceptance;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1',
    DB_USERNAME:'sa',DB_PASSWORD:randomBytes(24).toString('hex'),
    CLUB_ENCRYPTION_KEY:randomBytes(32).toString('base64'),CLUB_HASH_KEY:randomBytes(32).toString('base64'),
    CLUB_MANAGER_PASSWORD_HASH_FILE:hashFile
  });
  if(!await ready(upstream+'/actuator/health'))return;
  launch(['scripts/serve.mjs'],{PORT:String(webPort),SITE_OUTPUT_DIR:output,HTTP_API_UPSTREAM:upstream});
  if(!await ready(origin+'/admin/official'))return;
  rmSync(accountFile,{force:true});
  writeFileSync(accountFile,[
    '君茂竞技 · 仅限本机临时测试，重启预览后刷新',
    origin+'/admin/official#clubs',
    '账号  '+account,
    '密码  '+password,
    '',
    '打开 '+clubOrigin+'/admin/home 申请俱乐部入驻。',
    '测试库为内存数据库，关闭服务后清空。'
  ].join('\n')+'\n',{mode:0o600,flag:'wx'});
  credentialsIssued=true;
  console.log('\n俱乐部申请与登录 '+clubOrigin+'/admin/home\n官方审核 '+origin+'/admin/official#clubs\n本机测试账号见 '+accountFile+'\n按 Ctrl+C 停止，临时数据随进程清空。');
}
for(const signal of ['SIGTERM','SIGINT'])process.once(signal,()=>stop(0));
start().catch(error=>{console.error(error.message);stop(1);});
