import {ApiError} from '@stellar/core';
import type {useIdentity} from '../store';

type Identity=Pick<ReturnType<typeof useIdentity>,'session'|'restore'|'clear'>;

// A tab can outlive a session, and a second tab can switch the signed-in account.
export async function withUserSession(identity:Identity,login:()=>unknown,run:(userId:string)=>Promise<void>){
  const owner=identity.session?.userId;
  if(!owner){await login();return;}
  try{
    await identity.restore();
    const current=identity.session?.userId;
    if(!current){await login();return;}
    if(current!==owner)throw new Error('登录账号已变化，请重新操作');
    await run(owner);
  }catch(e){
    if(!(e instanceof ApiError&&e.code===401))throw e;
    if(identity.session&&identity.session.userId!==owner)return;
    if(identity.session)identity.clear();
    await login();
  }
}
