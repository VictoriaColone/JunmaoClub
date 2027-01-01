import {homeAdsApi} from './home-ads';
import type {OfficialAdministrator,NewAdministrator,AdminChange} from './official-admin';
import { defineStore } from 'pinia';
import { ref } from 'vue';
import { ApiError, ClubApi, createHttpTransport, createAcceptanceTransport, type Session, type OperatingClub, type ClubApplicationInput } from '@stellar/core';
export const httpMode=import.meta.env.VITE_API_MODE==='http';
export const acceptanceMode=import.meta.env.VITE_API_MODE==='acceptance';
// The admin always authenticates with the server, including acceptance builds.
const staffRequest=acceptanceMode?createAcceptanceTransport(import.meta.env.VITE_API_BASE_URL||'/api','staff'):createHttpTransport(import.meta.env.VITE_API_BASE_URL||'/api','staff');
export const api=new ClubApi(staffRequest);
export const homeAds=homeAdsApi(staffRequest);

const adminPath='/v1/admin/staff';
export const officialAdmins={
  list:()=>staffRequest<OfficialAdministrator[]>('GET',adminPath+'?adminsOnly=true'),
  create:(input:NewAdministrator)=>staffRequest<OfficialAdministrator>('POST',adminPath,input),
  change:(id:string,input:AdminChange)=>staffRequest<OfficialAdministrator>('PATCH',adminPath+'/'+encodeURIComponent(id),input),
};

const wxPath='/v1/auth/staff/wechat/';
export interface StaffQr {ticket:string;url:string;expiresIn:number}
export interface StaffScan {status:'pending'|'scanned'|'pairing'|'bound'|'cancelled'|'authenticated';session?:Session}
export const staffWechat={
  status:()=>staffRequest<{enabled:boolean;bound:boolean}>('GET',wxPath+'status'),
  start:(workspace:string)=>staffRequest<StaffQr>('POST',wxPath+'start',{workspace}),
  bind:(workspace:string,password:string)=>staffRequest<StaffQr>('POST',wxPath+'bind',{workspace,password}),
  unbind:(password:string)=>staffRequest<void>('POST',wxPath+'unbind',{password}),
  poll:(workspace:string,ticket:string)=>staffRequest<StaffScan>('POST',wxPath+'poll',{workspace,ticket}),
  cancel:(workspace:string,ticket:string)=>staffRequest<StaffScan>('POST',wxPath+'cancel',{workspace,ticket}),
  pair:(workspace:string,ticket:string,pairingCode:string)=>staffRequest<StaffScan>('POST',wxPath+'pair',{workspace,ticket,pairingCode}),
};

const receiptKey='junmao-club-application-receipt';
export function readClubApplicationReceipt(){
  try{return sessionStorage.getItem(receiptKey)||'';}catch{return '';}
}
export function saveClubApplicationReceipt(receipt:string){
  try{
    if(receipt)sessionStorage.setItem(receiptKey,receipt);
    else sessionStorage.removeItem(receiptKey);
  }catch{ /* The open page still has the receipt if storage is disabled. */ }
}
const applicationPath='/v1/auth/staff/club-applications';
export function submitClubApplication(body:ClubApplicationInput){
  return staffRequest<{status:'pending';receipt:string}>('POST',applicationPath,body);
}
export function clubApplicationStatus(receipt:string){
  return staffRequest<Pick<OperatingClub,'status'>>('POST',applicationPath+'/status',{receipt});
}

export const useStaff=defineStore('staff',()=>{
  localStorage.removeItem('norman-acceptance-admin-session');localStorage.removeItem('stellar-admin-session');
  const session=ref<Session|null>(null);
  const denied=ref(false);
  function save(value:Session|null){denied.value=false;session.value=value;api.session=value;}
  async function login(username:string,password:string,official:boolean){
    acceptLogin(await api.staffLogin(username,password,official?'official':'club'));
  }
  function acceptLogin(loggedIn:Session){
    save(loggedIn);
    if(!loggedIn.official)saveClubApplicationReceipt('');
  }
  async function restore(official=false){
    try{
      save(await api.currentSession(official?'official':undefined));
      return session.value;
    }catch(error){
      if(error instanceof ApiError && (error.code===401||official&&error.code===403)){
        save(null);
        denied.value=error.code===403;
        return null;
      }
      throw error;
    }
  }
  async function logout(){try{await api.logout();}catch(error){if(!(error instanceof ApiError&&error.code===401))throw error;}save(null);}
  function clear(){save(null);}
  return {session,denied,login,acceptLogin,restore,logout,clear};
});
