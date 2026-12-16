import { defineStore } from 'pinia';
import { ref } from 'vue';
import { ApiError, ClubApi, createHttpTransport, createAcceptanceTransport, type Session, type OperatingClub, type ClubApplicationInput } from '@stellar/core';
export const httpMode=import.meta.env.VITE_API_MODE==='http';
export const acceptanceMode=import.meta.env.VITE_API_MODE==='acceptance';
// The admin always authenticates with the server, including acceptance builds.
const staffRequest=acceptanceMode?createAcceptanceTransport(import.meta.env.VITE_API_BASE_URL||'/api','staff'):createHttpTransport(import.meta.env.VITE_API_BASE_URL||'/api','staff');
export const api=new ClubApi(staffRequest);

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
  function save(value:Session|null){session.value=value;api.session=value;}
  async function login(username:string,password:string){
    const loggedIn=await api.staffLogin(username,password);
    save(loggedIn);
    if(!loggedIn.official)saveClubApplicationReceipt('');
  }
  async function restore(){try{save(await api.currentSession());return session.value;}catch(error){if(error instanceof ApiError&&error.code===401){save(null);return null;}throw error;}}
  async function logout(){try{await api.logout();}catch(error){if(!(error instanceof ApiError&&error.code===401))throw error;}save(null);}
  function clear(){save(null);}
  return {session,login,restore,logout,clear};
});
