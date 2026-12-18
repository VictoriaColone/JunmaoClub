<script setup lang="ts">
import {computed,onMounted,ref} from 'vue';
import {ElMessage,ElMessageBox} from 'element-plus';
import {Plus,Refresh,Picture} from '@element-plus/icons-vue';
import {ApiError,apiRequestUrl,type ClubBanner,type ClubBannerSettings} from '@stellar/core';
import {api} from '../store';
import {compressBanner,type ImagePart} from '../banner-image';

const emit=defineEmits<{expired:[]}>();
const data=ref<ClubBannerSettings>(),error=ref('');
const working=ref(false),reading=ref(false),open=ref(false);
const original=ref<ClubBanner>(),slot=ref(1),kind=ref<ClubBanner['kind']>('activity');
const cover=ref(''),activity=ref(''),member=ref('');
const positions=[1,2,3,4,5,6];
const used=computed(()=>data.value?.banners.map(b=>b.positionNo)??[]);
const memberName=(id?:string)=>data.value?.members.find(m=>m.id===id)?.name;
const valid=computed(()=>(original.value||cover.value)&&
  (kind.value==='member'?memberName(member.value):activity.value||original.value?.kind==='activity'));
const parts=[{key:'cover',label:'轮播图',hint:'建议使用 4:1 横图，其他比例会居中裁剪'},
  {key:'activity',label:'活动长图',hint:'等比展示整张长图'}] as const;
function image(b:ClubBanner,part:ImagePart){
  return apiRequestUrl(import.meta.env.VITE_API_BASE_URL||'/api',
    '/v1/catalog/clubs/'+data.value?.clubId+'/banners/'+b.id+'/'+part);
}
function preview(part:ImagePart){
  const local=part==='cover'?cover.value:activity.value;
  if(local)return local;
  if(original.value&&(part==='cover'||original.value.kind==='activity'))return image(original.value,part);
  return '';
}
async function read(e:Event,part:ImagePart){
  const input=e.target as HTMLInputElement,file=input.files?.[0];
  input.value='';
  if(!file||reading.value||working.value)return;
  reading.value=true;
  try{
    const result=await compressBanner(file,part);
    if(part==='cover')cover.value=result;
    else activity.value=result;
  }catch(cause){ElMessage.error(cause instanceof Error?cause.message:'请重新选择图片');}
  finally{reading.value=false;}
}
function edit(b?:ClubBanner){
  const position=b?.positionNo??positions.find(n=>!used.value.includes(n));
  if(!position||working.value)return;
  slot.value=position;
  original.value=b;
  cover.value=activity.value='';
  kind.value=b?.kind??'activity';
  member.value=b?.playerId&&memberName(b.playerId)?b.playerId:'';
  open.value=true;
}
async function update(action:()=>Promise<ClubBannerSettings>,success?:string){
  if(working.value)return;
  working.value=true;
  error.value='';
  try{
    data.value=await action();
    open.value=false;
    if(success)ElMessage.success(success);
  }catch(e){
    if(e instanceof ApiError&&e.code===401){emit('expired');return;}
    const message=e instanceof Error?e.message:'操作失败，请重试';
    if(success)ElMessage.error(message);
    else error.value=message;
  }finally{working.value=false;}
}
function save(){
  if(!data.value||reading.value||!valid.value)return;
  const input={clubId:data.value.clubId,positionNo:slot.value,expectedId:original.value?.id,
    kind:kind.value,cover:cover.value||undefined,
    ...(kind.value==='member'?{playerId:member.value}:{activity:activity.value||undefined})};
  void update(()=>api.saveBanner(input),'俱乐部主页轮播已更新');
}
async function remove(b:ClubBanner){
  try{
    await ElMessageBox.confirm('删除后，俱乐部主页将不再展示这张轮播图。','删除第 '+b.positionNo+' 张轮播图',
      {type:'warning',confirmButtonText:'删除',cancelButtonText:'取消'});
  }catch{return;}
  void update(()=>api.removeBanner(b.id),'已删除轮播图');
}
function load(){void update(()=>api.bannerSettings());}
onMounted(load);
</script>

<template>
  <section class="panel carousel-panel" aria-label="俱乐部广告位管理">
    <div class="carousel-head">
      <div><strong>轮播图片</strong><span v-if="data">{{used.length}} / 6</span></div>
      <div><el-button :icon="Refresh" aria-label="刷新轮播" :disabled="working" @click="load"/>
        <el-button type="primary" :icon="Plus" :disabled="!data||working||used.length>=6" @click="edit()">添加轮播</el-button></div>
    </div>
    <el-alert v-if="error" type="error" :title="error" :closable="false"/>
    <p v-if="!data&&working" role="status">正在加载…</p>
    <template v-if="data">
      <div v-if="!used.length" class="carousel-empty"><el-icon :size="38"><Picture/></el-icon>
        <strong>还没有轮播图</strong><span>可添加图文活动或成员广告，留空时主页不展示轮播区。</span></div>
      <template v-else>
        <p>按位置从小到大展示，自动跳过空位。保存后在本俱乐部主页生效。</p>
        <ol>
          <li v-for="b in data.banners" :key="b.id">
            <b>{{b.positionNo}}</b>
            <el-image :src="image(b,'cover')" fit="cover" :alt="'位置 '+b.positionNo+' 的轮播图'"/>
            <div class="target">
              <strong>{{b.kind==='activity'?'图文活动':'成员广告'}}</strong>
              <span v-if="b.kind==='activity'">打开活动长图</span>
              <span v-else-if="memberName(b.playerId)">{{memberName(b.playerId)}}</span>
              <span v-else class="missing">成员已不可用，前台已隐藏</span>
            </div>
            <div class="actions"><el-button link type="primary" :disabled="working" @click="edit(b)">编辑</el-button>
              <el-button link type="danger" :disabled="working" @click="remove(b)">删除</el-button></div>
          </li>
        </ol>
      </template>
    </template>
  </section>
  <el-dialog v-model="open" :title="original?'编辑轮播':'添加轮播'" append-to-body destroy-on-close
      width="min(540px, calc(100vw - 28px))" top="5vh" :close-on-click-modal="false"
      :show-close="!working&&!reading" :close-on-press-escape="!working&&!reading">
    <div class="banner-form">
      <el-radio-group v-model="kind" size="large" aria-label="轮播类型" :disabled="working||reading">
        <el-radio-button value="activity">图文活动</el-radio-button>
        <el-radio-button value="member">成员广告</el-radio-button>
      </el-radio-group>
      <label>展示位置
        <el-select v-model="slot" aria-label="展示位置" :disabled="!!original||working">
          <el-option v-for="n in positions" :key="n" :value="n" :label="'位置 '+n" :disabled="used.includes(n)"/>
        </el-select>
      </label>
      <template v-for="part in parts" :key="part.key">
        <div v-if="part.key==='cover'||kind==='activity'">
          <label class="upload" :class="{busy:working||reading}">
            <input type="file" :aria-label="part.label" accept="image/jpeg,image/png,image/webp" :disabled="working||reading" @change="read($event,part.key)"/>
            <img v-if="preview(part.key)" :src="preview(part.key)" :class="part.key" :alt="part.label"/>
            <span><el-icon><Plus/></el-icon>{{preview(part.key)?'更换':'上传'}}{{part.label}}</span>
          </label>
          <small>{{part.hint}}</small>
        </div>
      </template>
      <label v-if="kind==='member'">跳转成员
        <el-select v-model="member" aria-label="跳转成员" filterable placeholder="搜索或选择本俱乐部成员" no-data-text="暂无可选成员" :disabled="working">
          <el-option v-for="m in data?.members" :key="m.id" :value="m.id" :label="m.name"/>
        </el-select>
      </label>
    </div>
    <template #footer>
      <el-button :disabled="working||reading" @click="open=false">取消</el-button>
      <el-button type="primary" :loading="working||reading" :disabled="!valid" @click="save">保存轮播</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.carousel-panel{padding:0 24px 18px;max-width:960px}
.carousel-head,.carousel-head>div,.actions,.upload span{display:flex;align-items:center}
.carousel-head{min-height:72px;justify-content:space-between;gap:10px;flex-wrap:wrap;padding:12px 0}
.carousel-head span,.carousel-panel li b{color:var(--club-primary);background:#d9fd8816;border-radius:8px;padding:5px 9px}
.carousel-head span{margin-left:10px;font-size:13px}
.carousel-panel p,.target span,.banner-form small,.carousel-empty{font-size:14px;color:#adb7c9;line-height:1.6}
.carousel-panel p{margin:0 0 12px}
.carousel-panel strong{color:#edf1f8}
.carousel-panel ol{padding:0;margin:0}
.carousel-panel li{display:grid;align-items:center;gap:18px;grid-template-columns:30px 32% minmax(0,1fr) auto;border-top:1px solid var(--club-border);padding:16px 0}
.carousel-panel li b{text-align:center}
.carousel-panel .el-image{aspect-ratio:4;display:block;border-radius:8px;width:100%}
.carousel-empty,.target,.banner-form,.banner-form label{display:grid;gap:6px;overflow-wrap:anywhere}
.carousel-empty{text-align:center;padding:64px 0;justify-items:center;gap:12px}
.target span.missing{color:#ffb1ab}
.actions button{min-height:40px}
.banner-form :deep(.el-radio-button.is-active .el-radio-button__inner){color:#161a12}
.banner-form{gap:12px;max-height:calc(90vh - 166px);overflow-y:auto;padding:2px 6px 4px 2px}
.banner-form small{display:block;margin-top:4px;font-size:13px}
.banner-form .upload{cursor:pointer;position:relative;min-height:78px;border:1px dashed var(--club-border);border-radius:10px;overflow:hidden;place-items:center;background:#101319}
.upload img{display:block;width:100%;object-fit:contain;max-height:145px}
.upload span{color:var(--club-primary);gap:6px;min-height:40px}
.upload input{position:absolute;inset:0;width:100%;height:100%;opacity:0;cursor:inherit}
.upload:focus-within,.upload:hover{border-color:var(--club-primary)}
.upload.busy{cursor:wait;opacity:.6}
@media(max-width:640px){
 .carousel-panel{padding:0 12px 12px}
 .carousel-panel li{grid-template-columns:28px 1fr auto;gap:10px}
 .carousel-panel .el-image{grid-column:2/-1}
 .target{grid-column:2}
}
</style>
