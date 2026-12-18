import {useSocialLogin} from './club-page';
import {withUserSession} from './user-action';
import {inject,onUnmounted,provide,ref,watch,type InjectionKey} from 'vue';
import type {CatalogClub,ClubFollows} from '@stellar/core';
import {api,useIdentity} from '../store';

// One directory and one in-flight favorite mutation for the mounted panels.
const directory:InjectionKey<ReturnType<typeof createDirectory>>=Symbol('catalog-clubs');
export function provideCatalogClubs(){
  const state=createDirectory(useSocialLogin());
  provide(directory,state);
  return state;
}
export function useCatalogClubs(){
  const state=inject(directory);
  if(!state)throw new Error('首页未初始化俱乐部目录');
  return state;
}

function createDirectory(login:()=>void) {
  const identity=useIdentity();
  const clubs=ref<CatalogClub[]|null>(null);
  const directoryFailed=ref(false);
  const followed=ref<string[]>([]);
  const status=ref<'loading'|'ready'|'error'>('loading');
  const saving=ref('');
  let directoryRevision=0, followRevision=0;

  async function loadDirectory(){
    const token=++directoryRevision;
    directoryFailed.value=false;
    try{
      const list=await api.catalogClubs();
      if(token===directoryRevision)clubs.value=list;
    }catch{
      // Keep the last successful directory or fall back to product sellers.
      if(token===directoryRevision)directoryFailed.value=true;
    }
  }
  function apply(result:ClubFollows, userId:string){
    if(result.userId!==userId)throw new Error('登录账号已变化，请重新登录');
    followed.value=result.clubIds;
    status.value='ready';
  }
  async function loadFollows(){
    const userId=identity.session?.userId;
    if(!userId||saving.value)return;
    const token=++followRevision;
    if(status.value==='error')status.value='loading';
    try{
      const result=await api.clubFollows();
      if(token===followRevision&&userId===identity.session?.userId)apply(result,userId);
    }catch{
      if(token===followRevision)status.value='error';
    }
  }
  async function follow(clubId:string){
    if(saving.value||status.value==='loading')return;
    const token=++followRevision;
    saving.value=clubId;
    try{
      await withUserSession(identity,login,async userId=>{
        if(token!==followRevision)return;
        if(status.value==='error'){
          const current=await api.clubFollows();
          if(token!==followRevision||userId!==identity.session?.userId)return;
          apply(current,userId);
          uni.showToast({title:'已刷新收藏状态，请重新操作',icon:'none'});
          return;
        }
        const result=await api.setClubFollow(userId,clubId,!followed.value.includes(clubId));
        if(token!==followRevision||userId!==identity.session?.userId)return;
        apply(result,userId);
        void loadDirectory();
      });
    }catch(cause){
      if(token!==followRevision)return;
      uni.showToast({title:cause instanceof Error?cause.message:'收藏更新失败，请重试',icon:'none'});
    }finally{
      if(token===followRevision)saving.value='';
    }
  }
  const refreshClubs=()=>Promise.all([loadDirectory(),loadFollows()]);
  watch(()=>identity.session?.userId,userId=>{
    followRevision++;
    followed.value=[];
    saving.value='';
    status.value=userId?'loading':'ready';
    void loadFollows();
  },{immediate:true});
  void loadDirectory();
  onUnmounted(()=>{directoryRevision++;followRevision++;});
  return {clubs,followed,status,saving,directoryFailed,refreshClubs,follow};
}
