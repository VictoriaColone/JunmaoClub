import type {Session} from '@stellar/core';

export type AdminAccess='view'|'operate';
export interface OfficialAdministrator {
  id:string;
  name:string;
  username:string;
  access:AdminAccess;
  disabled:boolean;
  protectedAccount:boolean;
  createdAt:number;
}
export interface NewAdministrator {
  name:string;
  username:string;
  password:string;
  access:AdminAccess;
}
export type AdminChange={access:AdminAccess;disabled?:never}|{disabled:boolean;access?:never};

export function isOfficialAdmin(session:Session|null){
  return session?.officialAdmin===true && session.official===true && session.clubId==='official'
    && (session.role==='admin'||session.role==='viewer');
}

export function canManageAdmin(session:Session|null,row:OfficialAdministrator){
  return isOfficialAdmin(session) && session?.role==='admin' && session.userId!==row.id && !row.protectedAccount;
}

export function validateAdministrator(input:NewAdministrator){
  if(!/^[A-Za-z0-9_.-]{3,64}$/.test(input.username.trim()))return '账号需为 3 至 64 位，可使用字母、数字、点、下划线或短横线';
  const length=input.name.trim().length;
  if(length<2||length>60)return '请输入 2 至 60 个字符的姓名或昵称';
  if(input.password.length<8||new TextEncoder().encode(input.password).length>72||
    !/\p{L}/u.test(input.password)||!/[0-9]/.test(input.password))return '密码至少 8 位，包含字母和数字，最长 72 字节';
  return '';
}
