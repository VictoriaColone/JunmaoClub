<script setup lang="ts">
import {computed,ref} from 'vue';
import {ElMessage} from 'element-plus';
import {money,requestKey,serviceTypeLabels,type Game,type Product,type ProductCreate,type ProductUpdate,type ServiceType} from '@stellar/core';
import {api,useStaff} from '../store';
import {compressBanner} from '../banner-image';

const props=defineProps<{products:Product[];games:Game[];readonly?:boolean}>();
const emit=defineEmits<{saved:[product:Product]}>();
const staff=useStaff();
const filter=ref('all'), editing=ref<Product|null>(null), dialog=ref(false), saving=ref(false), error=ref('');
const newForm=()=>({title:'',description:'',price:'',gameId:'',serviceType:'' as ServiceType|'',playCategory:''});
const form=ref(newForm());
const cover=ref<string>(),preview=ref(''),reading=ref(false),previewFailed=ref(false);
const imageInput=ref<HTMLInputElement>();
const coverSrc=computed(()=>cover.value??preview.value);
const hasCover=computed(()=>cover.value!==undefined?!!cover.value:!!editing.value?.coverUrl);
function suggestions(term:string,done:(items:{value:string}[])=>void){
  const categories=props.products.filter(p=>!form.value.gameId||p.gameId===form.value.gameId)
    .map(p=>p.playCategory).filter((name):name is string=>!!name&&name.includes(term.trim()));
  done([...new Set(categories)].map(value=>({value})));
}
async function chooseCover(event:Event){
  const input=event.target as HTMLInputElement,file=input.files?.[0];
  input.value='';
  if(!file||reading.value||saving.value)return;
  reading.value=true;
  try{
    cover.value=await compressBanner(file,'product');
    error.value='';
  }catch(e){error.value=e instanceof Error?e.message:'封面读取失败';}
  finally{reading.value=false;}
}
function resetCover(){
  cover.value=undefined;
  preview.value='';
  previewFailed.value=false;
}
async function loadPreview(product:Product){
  if(!product.coverUrl)return;
  const current=editing.value;
  try{
    const image=await api.productCover(product.id,product.coverUrl.split('?v=')[1]||'');
    if(current===editing.value)preview.value=image;
  }catch{if(current===editing.value)previewFailed.value=true;}
}
const creating=computed(()=>dialog.value&&!editing.value);
const serviceType=computed(()=>editing.value?.serviceType||form.value.serviceType);
let createRequestId='';
const gameName=(id:string)=>props.games.find(g=>g.id===id)?.name||id;
const visible=computed(()=>props.products.filter(p=>filter.value==='all'||p.active===(filter.value==='active')));
function add(){
  editing.value=null;
  form.value=newForm();
  resetCover();
  createRequestId=requestKey();
  error.value='';
  dialog.value=true;
}
function edit(product:Product){
  editing.value={...product};
  resetCover();
  void loadPreview(product);
  form.value={playCategory:product.playCategory||'',title:product.title,description:product.description,price:(product.price/100).toFixed(2),gameId:product.gameId,serviceType:product.serviceType};
  error.value='';
  dialog.value=true;
}
async function update(product:Product,changes:ProductUpdate){
  await save(()=>api.updateProduct(product.id,changes),changes.active===undefined?'商品资料已保存':changes.active?'商品已上架':'商品已下架');
}
async function create(product:ProductCreate){
  await save(()=>api.createProduct(product),'商品已保存，可从列表上架',()=>{
    if(filter.value==='active')filter.value='inactive';
  });
}
async function save(request:()=>Promise<Product>,successMessage:string,onSaved?:()=>void){
  if(saving.value)return;
  const session=staff.session;
  saving.value=true;
  error.value='';
  try{
    const saved=await request();
    if(staff.session!==session)return;
    emit('saved',saved);
    onSaved?.();
    dialog.value=false;
    ElMessage.success(successMessage);
  }catch(e){
    if(staff.session!==session)return;
    const message=e instanceof Error?e.message:'商品保存失败，请重试';
    if(dialog.value)error.value=message;else ElMessage.error(message);
  }finally{saving.value=false;}
}
async function submit(){
  const original=editing.value;
  if(saving.value||reading.value||!dialog.value)return;
  const title=form.value.title.trim(),description=form.value.description.trim(),priceText=form.value.price.trim();
  const cents=Math.round(Number(priceText)*100);
  const selectedType=serviceType.value;
  if(!original&&(!form.value.gameId||!selectedType)){error.value='请选择游戏和服务类型';return;}
  const playCategory=form.value.playCategory.trim();
  if(!playCategory||playCategory==='全部'||playCategory.length>16){error.value='请填写 1 至 16 字的玩法类目，不能使用“全部”';return;}
  if(!title||title.length>40){error.value='商品名称须为 1 至 40 字';return;}
  if(!/^\d+(\.\d{1,2})?$/.test(priceText)||cents<100||cents>100000){error.value='单价范围为 1 至 1000 元';return;}
  if(!original&&cents%100!==0){error.value='请输入整元单价，以支持小程序金币支付';return;}
  if(!original){
    if(!selectedType)return;
    await create({gameId:form.value.gameId,serviceType:selectedType,title,description,price:cents,playCategory,cover:cover.value||undefined,
      requestId:createRequestId});
    return;
  }
  const changes:ProductUpdate={};
  if(playCategory!==original.playCategory)changes.playCategory=playCategory;
  if(cover.value!==undefined)changes.cover=cover.value;
  if(title!==original.title)changes.title=title;
  if(description!==original.description)changes.description=description;
  if(cents!==original.price)changes.price=cents;
  if(!Object.keys(changes).length){dialog.value=false;return;}
  await update(original,changes);
}
function beforeClose(done:()=>void){if(!saving.value&&!reading.value)done();}
</script>
<template>
  <section class="panel products-panel">
    <div class="product-toolbar">
      <div class="table-tabs" aria-label="按上架状态筛选">
        <button v-for="item in [{id:'all',name:'全部商品'},{id:'active',name:'已上架'},{id:'inactive',name:'已下架'}]"
          :key="item.id" type="button" :class="{active:filter===item.id}" :aria-pressed="filter===item.id" @click="filter=item.id">{{item.name}}</button>
      </div>
      <el-button v-if="!props.readonly" type="primary" :disabled="saving||!games.length" @click="add">新增商品</el-button>
    </div>
    <el-table :data="visible" row-key="id" empty-text="暂无此状态的俱乐部商品" class="clean-table">
      <el-table-column label="商品名称" min-width="190"><template #default="{row}"><div class="table-game"><strong>{{row.title}}</strong><small>{{gameName(row.gameId)}} · {{serviceTypeLabels[row.serviceType as keyof typeof serviceTypeLabels]}}</small></div></template></el-table-column>
      <el-table-column label="玩法类目" prop="playCategory" min-width="118"/>
      <el-table-column label="单价" width="140"><template #default="{row}"><span class="table-money">¥{{money(row.price)}} / {{row.serviceType==='hourly'?'小时':'份'}}</span></template></el-table-column>
      <el-table-column label="状态" width="90"><template #default="{row}"><span class="status-badge" :class="{serving:row.active}">{{row.active?'已上架':'已下架'}}</span></template></el-table-column>
      <el-table-column v-if="!props.readonly" label="操作" width="136" fixed="right"><template #default="{row}">
        <el-button link type="primary" :disabled="saving" @click="edit(row)">编辑</el-button>
        <el-popconfirm v-if="row.active" :title="'下架「'+row.title+'」？下架后用户无法再购买。'" :width="240"
          confirm-button-text="下架" cancel-button-text="取消" @confirm="update(row,{active:false})">
          <template #reference><el-button link :disabled="saving">下架</el-button></template>
        </el-popconfirm>
        <el-button v-else link :disabled="saving" @click="update(row,{active:true})">上架</el-button>
      </template></el-table-column>
    </el-table>
  </section>
  <el-dialog v-model="dialog" :title="creating?'新增商品':'编辑商品'" width="min(540px, calc(100vw - 32px))" top="5vh"
    :before-close="beforeClose" :close-on-click-modal="false" :show-close="!saving&&!reading">
    <el-form label-position="top" :disabled="saving||reading" @submit.prevent="submit">
      <p v-if="editing" class="product-context">{{gameName(editing.gameId)}} · {{serviceTypeLabels[editing.serviceType]}}</p>
      <div v-else class="product-classification">
        <el-form-item label="游戏" for="club-product-game" required>
          <el-select id="club-product-game" v-model="form.gameId" placeholder="请选择游戏">
            <el-option v-for="game in games" :key="game.id" :label="game.name" :value="game.id"/>
          </el-select>
        </el-form-item>
        <el-form-item label="服务类型" for="club-product-service" required>
          <el-select id="club-product-service" v-model="form.serviceType" placeholder="请选择服务类型">
            <el-option :label="serviceTypeLabels.hourly" value="hourly"/>
            <el-option :label="serviceTypeLabels.escort" value="escort"/>
          </el-select>
        </el-form-item>
      </div>
      <el-form-item label="玩法类目" for="club-product-category" required>
        <el-autocomplete id="club-product-category" v-model="form.playCategory" :maxlength="16" clearable
          :fetch-suggestions="suggestions" placeholder="选择或输入，如娱乐陪玩区"/>
      </el-form-item>
      <div class="product-cover">
        <img v-show="coverSrc" :src="coverSrc||undefined" alt="商品封面预览"/>
        <div v-show="!coverSrc" class="cover-empty">{{hasCover?(previewFailed?'加载失败':'加载中'):'游戏图标'}}</div>
        <div>
          <input ref="imageInput" type="file" hidden accept="image/jpeg,image/png,image/webp" @change="chooseCover"/>
          <el-button :loading="reading" @click="imageInput?.click()">{{hasCover?'更换封面':'上传封面'}}</el-button>
          <el-button v-show="hasCover" link @click="cover=''">移除</el-button>
          <div class="product-hint">居中裁成方图，未上传时使用游戏图标。</div>
        </div>
      </div>
      <el-form-item label="商品名称" for="club-product-title" required><el-input id="club-product-title" v-model="form.title" maxlength="40"/></el-form-item>
      <el-form-item :label="serviceType==='escort'?'每份单价（元）':serviceType==='hourly'?'每小时单价（元）':'单价（元）'" for="club-product-price" required>
        <el-input id="club-product-price" v-model="form.price" inputmode="decimal"/>
        <div v-if="creating" class="product-hint">1 至 1000 元，使用整元单价</div>
      </el-form-item>
      <el-form-item label="商品说明" for="club-product-description"><el-input id="club-product-description" v-model="form.description" type="textarea" maxlength="200" :rows="3" show-word-limit/></el-form-item>
      <p v-show="error" role="alert" class="product-error">{{error}}</p>
      <div class="product-actions"><el-button :disabled="saving" @click="dialog=false">取消</el-button><el-button type="primary" native-type="submit" :loading="saving">{{creating?'保存商品':'保存'}}</el-button></div>
    </el-form>
  </el-dialog>
</template>
<style scoped>
.product-actions{display:flex;justify-content:flex-end;margin-top:22px}
.product-actions :deep(.el-button),.product-toolbar :deep(.el-button){min-height:44px}
.product-toolbar{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;padding-right:16px}
.product-classification{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
.product-classification :deep(.el-select),:deep(.el-autocomplete){width:100%}
.product-cover{display:flex;align-items:center;gap:14px;margin:0 0 18px}
.product-cover img,.cover-empty{width:76px;height:76px;flex:none;object-fit:cover;border-radius:12px}
.cover-empty{display:grid;place-items:center;background:var(--el-fill-color);font-size:12px;color:var(--club-secondary)}
.product-context{margin:0 0 18px;color:var(--club-secondary)}
.product-hint{font-size:13px;line-height:1.5;color:var(--club-secondary);margin-top:6px}
.product-error{font-size:13px;color:var(--club-danger)}
.products-panel{min-width:0;overflow:hidden}
@media(max-width:480px){.product-classification{grid-template-columns:1fr;gap:0}.product-toolbar{padding:0 12px 12px}}
</style>
