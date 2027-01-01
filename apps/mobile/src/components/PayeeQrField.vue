<script setup lang="ts">
import {getCurrentInstance, ref} from 'vue';
import {useButtonKeys} from '../services/button-keys';
import UniIcons from '@club-ui/uni-icons/uni-icons.vue';
import {decodedBase64Bytes, encodePayeeQrFile, scaledPayeeQrSize} from '@stellar/core';

defineOptions({options:{styleIsolation:'apply-shared'}});
const props=defineProps<{configured:boolean;busy:boolean}>();
const emit=defineEmits<{change:[value:string];processing:[value:boolean]}>();
useButtonKeys('.qr-field uni-button[role="button"]');
const instance=getCurrentInstance();
const encoding=ref(false);

// #ifdef MP-WEIXIN
async function miniQr(path:string) {
  const info=await uni.getImageInfo({src:path});
  if(!/^(jpeg|jpg|png|webp)$/i.test(info.type||''))throw new Error('请选择 JPG、PNG 或 WebP 图片');
  const {width,height}=scaledPayeeQrSize(info.width,info.height);
  const canvasId='payee-qr';
  const ctx=uni.createCanvasContext(canvasId,instance?.proxy);
  ctx.setFillStyle('#fff');
  ctx.fillRect(0,0,width,height);
  ctx.drawImage(path,0,0,width,height);
  await new Promise<void>(done=>ctx.draw(false,done));
  const fs=uni.getFileSystemManager();
  for(const quality of [0.86,0.74,0.6,0.46]){
    const image=await new Promise<string>((resolve,reject)=>uni.canvasToTempFilePath({
      canvasId,width,height,destWidth:width,destHeight:height,fileType:'jpg',quality,
      success:value=>resolve(value.tempFilePath),fail:reject
    },instance?.proxy));
    try{
      const encoded='data:image/jpeg;base64,'+fs.readFileSync(image,'base64');
      const size=decodedBase64Bytes(encoded);
      if(size>=16&&size<=40*1024)return encoded;
    }finally{fs.unlink({filePath:image});}
  }
  throw new Error('图片压缩后仍过大，请只截取二维码区域');
}
// #endif
async function choose(){
  if(encoding.value||props.busy)return;
  encoding.value=true;
  emit('processing',true);
  try {
    const selected=await uni.chooseImage({count:1,sizeType:['original'],sourceType:['album','camera']});
    const file=Array.isArray(selected.tempFiles)?selected.tempFiles[0]:selected.tempFiles;
    if(file.size>12*1024*1024)throw new Error('原图不能超过 12 MB');
    // #ifdef H5
    if(file instanceof File){emit('change',await encodePayeeQrFile(file));return;}
    // #endif
    // #ifdef MP-WEIXIN
    const path=Array.isArray(selected.tempFilePaths)?selected.tempFilePaths[0]:selected.tempFilePaths;
    emit('change',await miniQr(path));
    // #endif
  }catch(e){
    if(!/cancel/i.test((e as {errMsg?:string})?.errMsg||''))uni.showToast({title:e instanceof Error?e.message:'无法读取图片，请重新选择',icon:'none'});
  }finally{encoding.value=false;emit('processing',false);}
}
async function remove(){
  if(encoding.value||props.busy)return;
  const answer=await uni.showModal({title:'移除收款码？',confirmText:'移除'});
  if(answer.confirm)emit('change','');
}
</script>
<template>
  <view class="qr-field">
    <view class="qr-icon"><UniIcons type="scan" :size="20" color="var(--club-success)"/></view>
    <text class="qr-title">微信收款码</text>
    <button role="button" tabindex="0" class="qr-pick" hover-class="club-pressed" :disabled="busy||encoding" @tap="choose"
      :aria-label="configured?'更换收款码':'上传收款码'">{{encoding?'处理中':configured?'更换':'上传'}}</button>
    <button v-if="configured" role="button" tabindex="0" class="qr-remove" hover-class="club-pressed" aria-label="移除收款码" :disabled="busy||encoding" @tap="remove">移除</button>
    <!-- #ifdef MP-WEIXIN -->
    <canvas canvas-id="payee-qr" class="qr-canvas"/>
    <!-- #endif -->
  </view>
</template>
<style scoped>
.qr-field{display:flex;align-items:center;gap:8px;min-height:64px;padding:8px 16px;border-top:1px solid var(--club-border);border-bottom:1px solid var(--club-border);white-space:nowrap}
.qr-icon{display:flex;flex:0 0 36px;align-items:center;justify-content:center;height:36px;margin-right:2px;border-radius:50%;background:var(--club-success-bg)}
.qr-field .qr-title{margin-right:auto;font-size:13px;font-weight:500}
.qr-field button{display:inline-flex;justify-content:center;align-items:center;min-width:44px;min-height:44px;margin:0;padding:0 6px;font-size:14px;line-height:1.35;font-weight:500;background:transparent}
.qr-field .qr-pick{color:var(--club-link)}
.qr-field .qr-remove{color:var(--club-secondary)}
.qr-field button::after{border:0}
.qr-canvas{position:fixed;left:-640px;top:0;width:560px;height:560px;pointer-events:none}
</style>
