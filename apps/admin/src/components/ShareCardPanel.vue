<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Link, Refresh, Upload } from '@element-plus/icons-vue';
import {
  ApiError, apiRequestUrl, CLUB_NAME, DEFAULT_SHARE_TITLE, isShareImageLink, isUploadedShareCover,
  type ShareCardInput, type ShareCardSettings,
} from '@stellar/core';
import { api } from '../store';
import { compressBanner } from '../banner-image';
import logo from '../../../mobile/src/static/junmao.png';

const props = defineProps<{ readonly?: boolean }>();
const emit = defineEmits<{ expired: [] }>();
const saved = ref<ShareCardSettings>();
const title = ref('');
const source = ref<'default' | 'upload' | 'url'>('default');
const link = ref('');
const upload = ref('');
const fileInput = ref<HTMLInputElement>();
const loading = ref(false);
const processing = ref(false);
const saving = ref(false);
const error = ref('');
const imageError = ref(false);
const linkLoaded = ref(false);
const busy = computed(() => loading.value || processing.value || saving.value);
const cover = computed(() => {
  if (source.value === 'default') return '';
  if (source.value === 'url') return link.value.trim();
  return upload.value || saved.value?.imageUrl || '';
});
const dirty = computed(() => !!saved.value && (title.value.trim() !== saved.value.title
  || cover.value !== saved.value.imageUrl || (source.value === 'url' && !cover.value)));
const preview = computed(() => {
  if (source.value === 'default') return logo;
  if (source.value === 'url') return isShareImageLink(cover.value) ? cover.value : '';
  return upload.value || apiRequestUrl(import.meta.env.VITE_API_BASE_URL || '/api', cover.value);
});
watch(preview, () => {
  imageError.value = false;
  linkLoaded.value = false;
});

function edit(card: ShareCardSettings) {
  imageError.value = false;
  saved.value = card;
  title.value = card.title;
  source.value = !card.imageUrl ? 'default' : isUploadedShareCover(card.imageUrl) ? 'upload' : 'url';
  link.value = source.value === 'url' ? card.imageUrl : '';
  upload.value = '';
  error.value = '';
}

function handleError(cause: unknown) {
  if (cause instanceof ApiError && cause.code === 401) return emit('expired');
  error.value = cause instanceof Error ? cause.message : '分享配置暂不可用，请稍后重试';
}

async function load() {
  if (busy.value) return;
  if (dirty.value) {
    try {
      await ElMessageBox.confirm('刷新会放弃未保存的修改，确定刷新吗？', '刷新分享配置', {
        confirmButtonText: '放弃修改并刷新', cancelButtonText: '取消',
      });
    } catch { return; }
  }
  loading.value = true;
  error.value = '';
  try { edit(await api.adminShareCard()); }
  catch (cause) { handleError(cause); }
  finally { loading.value = false; }
}

async function selectImage(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || props.readonly || busy.value) return;
  processing.value = true;
  try {
    upload.value = await compressBanner(file, 'share');
    source.value = 'upload';
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : '图片处理失败');
  } finally { processing.value = false; }
}

async function save() {
  const current = saved.value;
  if (!current || props.readonly || busy.value || !dirty.value) return;
  const name = title.value.trim();
  if (!name) return ElMessage.warning('请填写分享标题');
  if (source.value === 'url' && !isShareImageLink(cover.value)) {
    return ElMessage.warning('请输入有效的 HTTPS 图片地址');
  }
  if (source.value === 'url' && cover.value !== current.imageUrl && !linkLoaded.value) {
    return ElMessage.warning(imageError.value ? '图片无法加载，请更换链接或上传图片' : '请等待封面预览加载完成');
  }
  const fields = { title: name, expectedRevision: current.revision };
  const input: ShareCardInput = cover.value === current.imageUrl ? fields
    : source.value === 'upload' ? { ...fields, cover: upload.value } : { ...fields, imageUrl: cover.value };
  saving.value = true;
  error.value = '';
  try {
    edit(await api.updateShareCard(input));
    ElMessage.success('分享配置已保存');
  } catch (cause) { handleError(cause); }
  finally { saving.value = false; }
}

onMounted(load);
</script>

<template>
  <div class="share-heading">
    <div>
      <strong>小程序分享卡片</strong>
      <p>首页和成员详情共用此卡片，适用于好友和朋友圈。小程序下次打开或回到前台时更新。</p>
    </div>
    <el-button :icon="Refresh" :disabled="busy" :loading="loading" @click="load">刷新</el-button>
  </div>
  <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" />
  <div v-if="saved" class="share-editor">
    <el-form label-position="top" :disabled="busy || readonly" @submit.prevent="save">
      <el-form-item label="分享标题" required>
        <el-input v-model="title" maxlength="64" show-word-limit :placeholder="DEFAULT_SHARE_TITLE" />
      </el-form-item>
      <el-form-item label="分享封面">
        <div class="cover-controls">
          <el-button :icon="Upload" :loading="processing" @click="fileInput?.click()">
            {{ source === 'upload' ? '更换图片' : '上传图片' }}
          </el-button>
          <el-button v-if="source !== 'url'" :icon="Link" @click="source = 'url'">使用图片链接</el-button>
          <el-button v-if="source !== 'default'" text @click="source = 'default'">恢复默认封面</el-button>
          <input ref="fileInput" type="file" hidden accept="image/png,image/jpeg,image/webp" @change="selectImage" />
        </div>
        <template v-if="source === 'url'">
          <el-input v-model="link" class="link-input" maxlength="2048" clearable aria-label="封面图片地址" placeholder="https://example.com/share.jpg" />
          <p>请填写公开可访问的 HTTPS 图片地址，建议使用 5:4 的 JPG 或 PNG 横图。</p>
        </template>
        <p v-else>建议使用 1000 × 800 像素横图。支持 12 MB 以内的 JPG、PNG 和 WebP，上传时会居中裁剪为 5:4。</p>
      </el-form-item>
      <div v-if="!readonly" class="actions">
        <el-button native-type="submit" type="primary" :loading="saving" :disabled="!dirty">保存设置</el-button>
        <el-button :disabled="!dirty" @click="edit(saved)">撤销修改</el-button>
      </div>
    </el-form>

    <aside class="share-sample">
      <span>好友分享预览</span>
      <div class="wechat-card">
        <div class="wechat-brand"><img :src="logo" alt="" />{{ CLUB_NAME }}</div>
        <strong>{{ title.trim() || '请填写分享标题' }}</strong>
        <img v-if="preview && !imageError" :key="preview" :src="preview" class="wechat-image"
             referrerpolicy="no-referrer" alt="分享封面预览" @load="linkLoaded = source === 'url'" @error="imageError = true" />
        <div v-else class="wechat-image missing">{{ imageError ? '封面加载失败，请检查图片' : '请填写 HTTPS 图片地址' }}</div>
        <div class="wechat-label"><el-icon><Link /></el-icon>小程序</div>
      </div>
    </aside>
  </div>
</template>

<style scoped>
.share-heading { display:flex; justify-content:space-between; align-items:center; gap:16px; padding:4px 0 18px; }
.share-heading strong { font-size:16px; }
p { margin:6px 0 0; font-size:13px; line-height:1.65; color:var(--club-secondary); }
.share-editor { display:grid; grid-template-columns:minmax(0, 1fr) minmax(282px, 36%); gap:32px; padding:22px 0 8px; border-top:1px solid var(--club-border); }
.share-editor :deep(.el-form-item) { margin-bottom:24px; }
.share-editor :deep(.el-form-item__label) { font-weight:600; color:var(--club-text); }
.cover-controls, .actions { display:flex; align-items:center; flex-wrap:wrap; gap:10px; }
.share-editor .el-button + .el-button { margin-left:0; }
.link-input { margin-top:12px; }
.actions { padding-top:20px; border-top:1px solid var(--club-border); }
.actions .el-button:disabled { opacity:1; color:var(--club-secondary); }
.share-sample { border-left:1px solid var(--club-border); padding-left:30px; font-size:13px; color:var(--club-secondary); }
.wechat-card { width:100%; max-width:300px; box-sizing:border-box; background:#303030; border-radius:9px; padding:13px 10px 9px; margin-top:12px; color:#ddd; }
.wechat-brand,.wechat-label { display:flex; align-items:center; gap:6px; color:#a9a9ad; padding:0 3px; }
.wechat-brand img { width:22px; height:22px; border-radius:50%; }
.wechat-card strong { display:-webkit-box; -webkit-box-orient:vertical; -webkit-line-clamp:2; overflow:hidden; overflow-wrap:anywhere; font-size:16px; font-weight:500; line-height:1.4; margin:10px 3px; }
.wechat-image { display:block; width:100%; aspect-ratio:5 / 4; object-fit:cover; border-radius:4px; }
.missing { display:grid; place-items:center; background:#222; color:#bbb; }
.wechat-label { margin-top:10px; }
@media (max-width:1050px) {
  .share-editor { grid-template-columns:minmax(0,1fr); gap:22px; }
  .share-sample { border:0; padding:0; }
  .share-heading { align-items:flex-start; }
}
</style>
