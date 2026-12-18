import { ref } from 'vue';
import {withUserSession} from './user-action';
import { accountServiceAvailable, api, useIdentity } from '../store';
import { recruitmentUrl } from './club-flow';
import { recruitmentEligibility } from './recruitment-eligibility';
import { orderNeedsSupport, showOrderSupport } from './order-platform';

export function useRecruitmentEntry() {
  const identity=useIdentity();
  const checking=ref(false);

  async function enter(productId:string,memberId?:string) {
    if(checking.value)return;
    checking.value=true;
    try {
      if(!accountServiceAvailable)throw new Error('请在已连接服务的用户端发起招募。');
      const login=()=>uni.navigateTo({url:recruitmentUrl(productId,memberId,true)});
      await withUserSession(identity,login,async owner=>{
        if(await orderNeedsSupport(()=>api.settings())){await showOrderSupport();return;}
        const status=await api.userIdentity();
        if(owner!==identity.session?.userId)return;
        const result=recruitmentEligibility(status,owner);
        if(result==='eligible'){
          await uni.navigateTo({url:recruitmentUrl(productId,memberId)});
        }else if(result==='missing'){
          const answer=await uni.showModal({title:'请先完成实名认证',content:'完成实名且年满 18 周岁后可发起招募。',confirmText:'去实名'});
          if(answer.confirm&&owner===identity.session?.userId)await uni.navigateTo({url:'/pages/account/identity'});
        }else if(result==='underage'){
          await uni.showModal({title:'未满 18 周岁',content:'根据您填写的身份证信息，暂不能发起招募。',showCancel:false});
        }else{
          await identity.restore();
          throw new Error('登录账号已变化，请重新发起招募。');
        }
      });
    }finally{
      checking.value=false;
    }
  }

  return {checking,enter};
}
