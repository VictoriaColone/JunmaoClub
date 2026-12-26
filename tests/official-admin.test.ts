import test from 'node:test';
import assert from 'node:assert/strict';
import {ClubApi,type Session,type Transport} from '../packages/core/src';
import {canManageAdmin,isOfficialAdmin,validateAdministrator,type OfficialAdministrator} from '../apps/admin/src/official-admin';

const operator:Session={role:'admin',userId:'one',name:'管理员',token:'',clubId:'official',official:true,officialAdmin:true};
const reader:Session={...operator,userId:'two',role:'viewer'};
const row:OfficialAdministrator={id:'two',username:'member_2',name:'浏览员',access:'view',disabled:false,protectedAccount:false,createdAt:1};

test('官方入口校验归属、官方授权标记和角色，旧会话缺少授权时关闭入口',()=>{
  assert.equal(isOfficialAdmin(operator),true);
  assert.equal(isOfficialAdmin(reader),true);
  assert.equal(isOfficialAdmin(null),false);
  for(const session of [operator,reader]){
    assert.equal(isOfficialAdmin({...session,clubId:'other'}),false);
    assert.equal(isOfficialAdmin({...session,official:false}),false);
    assert.equal(isOfficialAdmin({...session,officialAdmin:undefined}),false);
    assert.equal(isOfficialAdmin({...session,officialAdmin:false}),false);
  }
  for(const role of ['finance','customer_service','user','player','boss'] as const)
    assert.equal(isOfficialAdmin({...operator,role}),false);
});

test('只读账号、本人及内置管理员不显示权限和禁用操作',()=>{
  assert.equal(canManageAdmin(operator,row),true);
  assert.equal(canManageAdmin(operator,{...row,disabled:true}),true);
  assert.equal(canManageAdmin(operator,{...row,protectedAccount:true}),false);
  assert.equal(canManageAdmin(operator,{...row,id:operator.userId}),false);
  assert.equal(canManageAdmin(reader,{...row,id:operator.userId}),false);
  assert.equal(canManageAdmin({...operator,clubId:'club_a'},row),false);
});

test('密码登录与恢复会话均携带官方后台范围，用户端会话路径保持不变',async()=>{
  const calls:unknown[]=[];
  const transport:Transport=async<T>(method:string,path:string,body?:unknown)=>{
    calls.push([method,path,(body as {workspace?:string})?.workspace]);
    return operator as T;
  };
  const api=new ClubApi(transport);
  await api.staffLogin('operator','fixture','official');
  await api.currentSession('official');
  await api.staffLogin('owner','fixture');
  await api.currentSession();
  assert.deepEqual(calls,[
    ['POST','/v1/auth/staff/login','official'],['GET','/v1/auth/session?workspace=official',undefined],
    ['POST','/v1/auth/staff/login','club'],['GET','/v1/auth/session',undefined],
  ]);
});

test('创建管理员校验账号、显示名及密码的字节上限',()=>{
  const input={access:'view' as const,name:'运营账号',username:'qa_user',password:'fixture7'};
  assert.equal(validateAdministrator(input),'');
  assert.ok(validateAdministrator({...input,username:'a b'}));
  assert.ok(validateAdministrator({...input,name:' '}));
  assert.ok(validateAdministrator({...input,password:'Password'}));
  assert.ok(validateAdministrator({...input,password:'长'.repeat(24)+'A1'}));
});
