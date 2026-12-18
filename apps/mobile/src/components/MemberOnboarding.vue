<script setup lang="ts">
import {computed,reactive,ref} from 'vue';
import type {Application,ApplicationInput,Game,MemberEnrollment,MemberGender,Player} from '@stellar/core';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import MemberGenderPicker from './MemberGenderPicker.vue';
import {copyText} from '../services/display';
import {useButtonKeys} from '../services/button-keys';
import {matchClub,progressFor,searchChoices,searchKey,services,type SearchChoice,type SearchKey,type Selection} from '../services/member-onboarding';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{enrollment:MemberEnrollment;profile?:Player;games:Game[];applications:Application[];busy:boolean}>();
const emit=defineEmits<{submit:[input:ApplicationInput];notify:[text:string]}>();
useButtonKeys('.member-onboarding uni-button');
const clubs=computed(()=>(props.enrollment.clubs??[]).filter(c=>/^\d{6}$/.test(c.clubNo)));
const groups:SearchKey[][]=[['clubId','clubName'],['game'],['service']];
const labels={clubId:'俱乐部 ID',clubName:'俱乐部名称',game:'游戏',service:'陪玩类型'};
const hints={clubId:'6 位数字',clubName:'输入名称',game:'搜索或选择游戏',service:'搜索组队或护航'};
const fields=reactive<Selection>({clubId:'',clubName:'',game:'',service:''});
const active=ref<SearchKey>();
const searching=ref(false);
const nickname=ref(''),phone=ref('');
const gender=ref<'male'|'female'>('male');
const club=computed(()=>clubs.value.find(c=>c.clubNo===fields.clubId&&c.name===fields.clubName));
const game=computed(()=>props.games.find(g=>g.name===fields.game.trim()));
const service=computed(()=>services.find(s=>s.name===fields.service.trim()));
const options=computed(()=>active.value?searchChoices(active.value,searching.value?fields[active.value]:'',clubs.value,props.games):[]);
const current=computed(()=>club.value&&game.value&&service.value?
  progressFor(club.value.id,game.value.id,service.value.id,props.applications,props.profile):null);
const progress=computed(()=>{
  const id=club.value?.id;
  if(!id)return [];
  return props.games.flatMap(g=>services.map(s=>({id:g.id+'-'+s.id,label:g.name+' · '+s.name,
    ...progressFor(id,g.id,s.id,props.applications,props.profile)}))).filter(item=>item.state);
});
function open(field:SearchKey){
  if(props.busy||active.value===field)return;
  active.value=field;
  searching.value=!(field==='game'?game.value:field==='service'?service.value:club.value);
}
function close(){active.value=undefined;}
function chooseGender(value:MemberGender){
  if(value==='unknown'||props.busy)return;
  close();
  gender.value=value;
}
function change(field:SearchKey,event:Event){
  if(props.busy)return;
  const text=(event as CustomEvent<{value:string}>).detail?.value??(event.target as HTMLInputElement|null)?.value??'';
  active.value=field;
  searching.value=true;
  if(field==='clubId'||field==='clubName')Object.assign(fields,matchClub(clubs.value,field,text));
  else fields[field]=text;
}
function choose(item:SearchChoice){
  const key=active.value;
  if(!key||props.busy)return;
  if(key==='clubId'||key==='clubName'){if(!item.clubNo)return;fields.clubId=item.clubNo;fields.clubName=item.name;}
  else fields[key]=item.name;
  close();
}
function confirm(){
  const field=active.value;
  if(!field)return;
  const typed=searchKey(fields[field]);
  const match=options.value.find(o=>searchKey(field==='clubId'?o.clubNo||'':o.name)===typed);
  if(match)choose(match);
  else if(typed&&options.value.length===1)choose(options.value[0]);
}
function submit(){
  if(props.busy)return;
  close();
  const name=props.enrollment.memberNickname||nickname.value.trim();
  const contact=props.enrollment.memberPhone||phone.value.trim();
  if(!club.value){open(fields.clubName?'clubName':'clubId');emit('notify','请选择匹配的俱乐部 ID 和名称');return;}
  if(!game.value){open('game');emit('notify','请选择游戏');return;}
  if(!service.value){open('service');emit('notify','请选择陪玩类型');return;}
  if(current.value?.locked){emit('notify',current.value.state);return;}
  if(!name){emit('notify','请填写入驻昵称');return;}
  if(!/^1[3-9][0-9]{9}$/.test(contact)){emit('notify','请填写正确的入驻手机号');return;}
  emit('submit',{expectedUserId:props.enrollment.userId,clubId:club.value.clubNo,clubName:club.value.name,
    serviceType:service.value.id,gameIds:[game.value.id],...(!props.enrollment.memberNickname?{memberNickname:name,gender:gender.value}:{}),
    ...(!props.enrollment.memberPhone?{memberPhone:contact}:{})});
}
</script>

<template>
  <view class="member-onboarding flow-section" @tap="close">
    <view class="join-card">
      <view class="join-title">入驻信息</view>
      <view class="join-tip">仅限本人组队或护航，严禁代练、代打。</view>
      <view v-for="group in groups" :key="group[0]" class="join-group">
        <view class="join-columns">
          <view v-for="field in group" :key="field" class="join-cell">
            <view class="join-label">{{labels[field]}}<text class="required"> *</text></view>
            <view class="join-box" :class="{focused:active===field}" @tap.stop="open(field)">
              <input class="join-input" :value="fields[field]" type="text" :inputmode="field==='clubId'?'numeric':'text'" :aria-label="labels[field]" :placeholder="hints[field]"
                :disabled="busy" :maxlength="field==='clubId'?6:60" placeholder-class="field-placeholder" :cursor-spacing="145"
                confirm-type="search" @focus="open(field)" @input="change(field,$event)" @confirm="confirm"/>
              <button class="join-toggle" hover-class="club-pressed" :disabled="busy" :aria-expanded="active===field"
                :aria-label="(active===field?'收起':'选择')+labels[field]" @tap.stop="active===field?close():open(field)">
                <uni-icons :type="active===field?'up':'down'" :size="15" color="#a2aaba"/>
              </button>
            </view>
          </view>
        </view>
        <view v-if="active&&group.includes(active)" class="join-menu" @tap.stop>
          <scroll-view v-if="options.length" scroll-y class="join-list" :style="{height:Math.min(options.length,3)*(group.length===2?66:46)+'px'}">
            <button v-for="item in options" :key="item.id" class="join-choice" hover-class="club-pressed" :disabled="busy"
              :class="{'club-choice':group.length===2,chosen:group.length===2?club?.id===item.id:fields[group[0]]===item.name}" @tap.stop="choose(item)">
              <view class="choice-info"><text>{{item.name}}</text><text v-if="group.length===2" class="choice-id">ID {{item.clubNo}}</text></view>
              <uni-icons v-if="group.length===2?club?.id===item.id:fields[group[0]]===item.name" type="checkmarkempty" :size="18" color="#d9fd88"/>
            </button>
          </scroll-view>
          <view v-else class="join-empty">没有匹配项，请修改搜索内容</view>
        </view>
      </view>
    </view>
    <view class="join-card">
      <view class="join-title">入驻资料</view>
      <view class="join-group">
        <view class="join-label">入驻昵称<text v-if="!enrollment.memberNickname" class="required"> *</text></view>
        <text v-if="enrollment.memberNickname" class="join-value" @longpress.stop="copyText(enrollment.memberNickname)">{{enrollment.memberNickname}}</text>
        <view v-else class="join-box">
          <input v-model="nickname" class="join-input" aria-label="入驻昵称" :disabled="busy" :maxlength="32"
            placeholder="请输入入驻昵称" placeholder-class="field-placeholder" @focus="close"/>
        </view>
        <view v-if="!enrollment.memberNickname" class="join-tip">入驻昵称首次提交后不可修改。</view>
      </view>
      <view class="join-group">
        <view class="join-label">入驻手机号<text v-if="!enrollment.memberPhone" class="required"> *</text></view>
        <text v-if="enrollment.memberPhone" class="join-value" @longpress.stop="copyText(enrollment.memberPhone)">{{enrollment.memberPhone}}</text>
        <view v-else class="join-box">
          <input v-model="phone" class="join-input" aria-label="入驻手机号" type="number" :disabled="busy" :maxlength="11"
            placeholder="请输入手机号" placeholder-class="field-placeholder" @focus="close"/>
        </view>
      </view>
      <view v-if="!enrollment.memberNickname" class="join-gender">
        <MemberGenderPicker :model-value="gender" :disabled="busy" @update:model-value="chooseGender"/>
      </view>
    </view>
    <button class="join-submit" hover-class="club-pressed" :disabled="busy||!!current?.locked" @tap.stop="submit">
      {{busy?'提交中…':current?.locked?current.state:'提交申请'}}
    </button>
    <view v-if="progress.length" class="join-card">
      <view class="join-title">入驻与接单资格</view>
      <view v-for="item in progress" :key="item.id" class="join-status">
        <view class="status-line"><text>{{item.label}}</text><text :class="{certified:item.certified}">{{item.state}}</text></view>
        <view v-if="item.score!=null||item.note" class="join-tip">{{item.score!=null?item.score+' 分 ':''}}{{item.note}}</view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.member-onboarding { display:flex;flex-direction:column;gap:14px;color:var(--club-text) }
.join-card { padding:16px;border:1px solid var(--club-border);border-radius:16px;background:var(--club-surface) }
.join-title { font-size:16px;font-weight:650;line-height:1.4 }
.join-submit { display:flex;align-items:center;justify-content:center;width:100%;min-height:48px;padding:12px 16px;margin:0;
  font-size:15px;font-weight:650;line-height:1.4;color:#1b2412;background:var(--club-primary);border-radius:var(--club-radius-sm) }
.join-submit[disabled] { color:var(--club-secondary);background:var(--club-raised);opacity:1 }
.join-group { margin-top:14px }
.join-gender { margin:8px 0 -8px; }
.join-columns { display:flex;gap:10px }
.join-cell,.choice-info { flex:1;min-width:0 }
.join-label { margin-bottom:7px;font-size:13px;color:var(--club-secondary);line-height:1.5 }
.required,.certified { color:var(--club-primary) }
.join-box,.join-menu { border:1px solid var(--club-border);border-radius:10px;background:var(--club-bg);overflow:hidden }
.join-box { display:flex;align-items:center;padding-left:10px;position:relative }
.join-box.focused,.join-box:focus-within { border-color:var(--club-primary) }
.join-input { flex:1;width:0;min-width:0;height:46px;font-size:14px;color:var(--club-text) }
.join-value { display:block;font-size:15px;line-height:22px;overflow-wrap:anywhere }
.join-toggle,.join-choice { display:flex;align-items:center;justify-content:center;padding:0;margin:0;border:0;border-radius:0;line-height:1.4;background:transparent;color:var(--club-text) }
.join-toggle { flex:none;height:46px;width:44px }
.join-choice { width:100%;height:46px;font-size:14px;text-align:left;padding:0 12px }
.join-choice.club-choice {height:66px}
.join-choice+.join-choice { border-top:1px solid var(--club-border) }
.join-choice.chosen { color:var(--club-primary);background:#d9fd880a }
.choice-info text { display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis }
.choice-id { margin-top:3px;color:var(--club-secondary);font-size:12px }
.join-menu { margin-top:6px }
.join-tip,.join-empty { font-size:12px;line-height:1.6;color:var(--club-secondary);overflow-wrap:anywhere }
.join-tip { margin-top:7px }
.join-empty { padding:14px 11px }
.join-status { padding:12px 0;border-bottom:1px solid var(--club-border) }
.join-status:last-child { border-bottom:none;padding-bottom:0 }
.status-line { display:flex;flex-wrap:wrap;justify-content:space-between;gap:6px;font-size:13px }
@media (max-width:360px) {
  .join-card { padding:12px 10px }
  .join-columns { gap:6px }
}
</style>
