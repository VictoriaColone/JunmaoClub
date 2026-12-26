<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Plus, Refresh, Upload, Delete } from '@element-plus/icons-vue';
import { ApiError, type Game, type GameInput } from '@stellar/core';
import { api } from '../store';
import ShareCardPanel from './ShareCardPanel.vue';
import deltaIcon from '../assets/games/delta.png';
import valorantIcon from '../assets/games/valorant.png';
import lolIcon from '../assets/games/lol.png';

const builtinIcons: Record<string, string> = {
  delta: deltaIcon,
  valorant: valorantIcon,
  lol: lolIcon,
};

const props = defineProps<{ readonly?: boolean }>();
const emit = defineEmits<{ reload: []; expired: [] }>();

const activeTab = ref('games');
const games = ref<Game[]>([]);
const loading = ref(false);
const saving = ref(false);
const loadError = ref('');

const dialogOpen = ref(false);
const editing = ref<Game | null>(null);
const formName = ref('');
const formRegions = ref('国服');
const formSortOrder = ref(100);
const formIconPreview = ref('');
const formIconPayload = ref<string | undefined>(undefined);
const iconChanged = ref(false);
const fileInput = ref<HTMLInputElement | null>(null);

const apiBase = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '');
function resolveIconUrl(url?: string) {
  if (!url) return '';
  if (url.startsWith('data:') || /^https?:\/\//i.test(url)) return url;
  return apiBase + (url.startsWith('/') ? url : '/' + url);
}
function gameIconSrc(game: Pick<Game, 'id' | 'iconUrl'>) {
  return resolveIconUrl(game.iconUrl) || builtinIcons[game.id] || '';
}

async function load() {
  loading.value = true;
  loadError.value = '';
  try {
    games.value = await api.adminGames();
  } catch (e) {
    if (e instanceof ApiError && e.code === 401) {
      emit('expired');
      return;
    }
    loadError.value = e instanceof Error ? e.message : '游戏列表加载失败';
  } finally {
    loading.value = false;
  }
}

function openCreate() {
  if (props.readonly) return;
  editing.value = null;
  formName.value = '';
  formRegions.value = '国服';
  formSortOrder.value = (games.value.reduce((m, g) => Math.max(m, g.sortOrder ?? 100), 0) || 0) + 10;
  formIconPreview.value = '';
  formIconPayload.value = undefined;
  iconChanged.value = false;
  dialogOpen.value = true;
}

function openEdit(game: Game) {
  if (props.readonly) return;
  editing.value = game;
  formName.value = game.name;
  formRegions.value = (game.regions || ['国服']).join('\n');
  formSortOrder.value = game.sortOrder ?? 100;
  formIconPreview.value = gameIconSrc(game);
  formIconPayload.value = undefined;
  iconChanged.value = false;
  dialogOpen.value = true;
}

function triggerFile() {
  fileInput.value?.click();
}

async function resizeIconToPng(file: File): Promise<string> {
  if (!/^image\/(png|jpeg|jpg|webp)$/i.test(file.type)) {
    throw new Error('请选择 PNG 或 JPG 格式的图标图片');
  }
  const objectUrl = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const el = new Image();
      el.onload = () => resolve(el);
      el.onerror = () => reject(new Error('图标读取失败，请更换图片'));
      el.src = objectUrl;
    });
    const maxDim = 128;
    const scale = Math.min(1, maxDim / Math.max(img.width, img.height));
    const width = Math.max(16, Math.round(img.width * scale));
    const height = Math.max(16, Math.round(img.height * scale));
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('浏览器不支持图片处理');
    ctx.clearRect(0, 0, width, height);
    ctx.drawImage(img, 0, 0, width, height);
    const pngData = canvas.toDataURL('image/png');
    const approxBytes = Math.ceil((pngData.length - 'data:image/png;base64,'.length) * 3 / 4);
    if (approxBytes <= 48 * 1024) return pngData;
    const jpgData = canvas.toDataURL('image/jpeg', 0.88);
    const jpgBytes = Math.ceil((jpgData.length - 'data:image/jpeg;base64,'.length) * 3 / 4);
    if (jpgBytes > 48 * 1024) throw new Error('压缩后图标仍超过 48 KB，请选择更简洁的 128×128 图标');
    return jpgData;
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

async function onFileSelected(event: Event) {
  const input = event.target as HTMLInputElement | null;
  const file = input?.files?.[0];
  if (input) input.value = '';
  if (!file) return;
  try {
    const dataUrl = await resizeIconToPng(file);
    formIconPreview.value = dataUrl;
    formIconPayload.value = dataUrl;
    iconChanged.value = true;
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '图标处理失败');
  }
}

function clearIcon() {
  formIconPreview.value = editing.value ? (builtinIcons[editing.value.id] || '') : '';
  formIconPayload.value = '';
  iconChanged.value = true;
}

function parseRegionsText(text: string): string[] {
  const parts = text
    .split(/[\n,，、]+/)
    .map((s) => s.trim())
    .filter(Boolean);
  return parts.length ? Array.from(new Set(parts)) : ['国服'];
}

async function save() {
  const name = formName.value.trim();
  if (!name) {
    ElMessage.warning('请输入游戏名称');
    return;
  }
  if (name.length > 40) {
    ElMessage.warning('游戏名称不能超过 40 字');
    return;
  }
  const payload: GameInput = {
    name,
    regions: parseRegionsText(formRegions.value),
    sortOrder: Math.max(0, Math.min(9999, Math.round(Number(formSortOrder.value) || 0))),
  };
  if (iconChanged.value) {
    payload.icon = formIconPayload.value ?? '';
  }
  saving.value = true;
  try {
    if (editing.value) {
      await api.updateGame(editing.value.id, payload);
      ElMessage.success('游戏信息已更新');
    } else {
      await api.createGame(payload);
      ElMessage.success('游戏已新增');
    }
    dialogOpen.value = false;
    await load();
    emit('reload');
  } catch (e) {
    if (e instanceof ApiError && e.code === 401) {
      emit('expired');
      return;
    }
    ElMessage.error(e instanceof Error ? e.message : '保存失败');
  } finally {
    saving.value = false;
  }
}

async function removeGame(game: Game) {
  if (props.readonly || saving.value) return;
  try {
    await ElMessageBox.confirm(
      `确认删除游戏「${game.name}」？若该游戏下已有商品、订单或成员资格记录，系统将阻止删除。`,
      '删除游戏',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning', closeOnClickModal: false },
    );
  } catch {
    return;
  }
  saving.value = true;
  try {
    await api.deleteGame(game.id);
    ElMessage.success('游戏已删除');
    await load();
    emit('reload');
  } catch (e) {
    if (e instanceof ApiError && e.code === 401) {
      emit('expired');
      return;
    }
    ElMessage.error(e instanceof Error ? e.message : '删除失败');
  } finally {
    saving.value = false;
  }
}

onMounted(() => {
  void load();
});
</script>

<template>
  <section class="panel platform-desk">
    <el-tabs v-model="activeTab" class="platform-tabs">
      <el-tab-pane label="游戏管理" name="games">
        <div class="platform-toolbar">
          <div class="platform-toolbar-copy">
            <strong>支持的游戏列表</strong>
            <span class="cell-sub">共 {{ games.length }} 款游戏，修改后将实时同步至 H5 与微信小程序首页筛选、入驻与商品配置。</span>
          </div>
          <div class="platform-toolbar-actions">
            <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
            <el-button v-if="!readonly" type="primary" :icon="Plus" @click="openCreate">新增游戏</el-button>
          </div>
        </div>

        <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" class="platform-alert" />

        <el-table :data="games" v-loading="loading" row-key="id" empty-text="暂无配置的游戏">
          <el-table-column label="图标" width="76" align="center">
            <template #default="{ row }">
              <div class="game-icon-cell" :style="{ background: gameIconSrc(row) ? '#1b1f2a' : (row.color || '#90c6aa') + '20', color: row.color || '#90c6aa' }">
                <img v-if="gameIconSrc(row)" :src="gameIconSrc(row)" :alt="row.name" class="game-icon-img" />
                <span v-else>{{ row.short || row.name.slice(0, 1) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="游戏名称" min-width="150">
            <template #default="{ row }">
              <strong>{{ row.name }}</strong>
              <div class="cell-sub">标识：{{ row.id }}</div>
            </template>
          </el-table-column>
          <el-table-column label="支持区服" min-width="200">
            <template #default="{ row }">
              <span>{{ (row.regions || []).join(' / ') || '国服' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="排序" width="90" align="center">
            <template #default="{ row }">
              <span>{{ row.sortOrder ?? 100 }}</span>
            </template>
          </el-table-column>
          <el-table-column v-if="!readonly" label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="saving" @click="openEdit(row)">编辑</el-button>
              <el-button link type="danger" :disabled="saving || games.length <= 1" @click="removeGame(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
      <el-tab-pane label="分享管理" name="share" lazy>
        <ShareCardPanel :readonly="readonly" @expired="emit('expired')" />
      </el-tab-pane>
    </el-tabs>

    <el-dialog
      v-model="dialogOpen"
      :title="editing ? '编辑游戏' : '新增游戏'"
      width="min(480px, 94vw)"
      :close-on-click-modal="false"
    >
      <el-form label-position="top" @submit.prevent="save">
        <el-form-item label="游戏名称" required>
          <el-input v-model="formName" maxlength="40" show-word-limit placeholder="例如：三角洲、无畏契约、英雄联盟" />
        </el-form-item>

        <el-form-item label="游戏图标">
          <div class="icon-upload-row">
            <div class="icon-preview-box">
              <img v-if="formIconPreview" :src="formIconPreview" alt="游戏图标预览" class="icon-preview-img" />
              <span v-else class="icon-preview-empty">{{ formName.trim().slice(0, 1) || '图' }}</span>
            </div>
            <div class="icon-upload-controls">
              <div class="icon-upload-buttons">
                <el-button :icon="Upload" @click="triggerFile">{{ formIconPreview ? '更换图标' : '上传图标' }}</el-button>
                <el-button v-if="formIconPreview" :icon="Delete" text type="danger" @click="clearIcon">清除图标</el-button>
              </div>
              <p class="icon-upload-hint">
                建议尺寸：<strong>128 × 128 px（1:1 正方形）</strong>，支持透明底 PNG 或 JPG，单张不超过 48 KB（大图将自动等比缩放）。
              </p>
            </div>
            <input ref="fileInput" type="file" accept="image/png,image/jpeg,image/webp" class="hidden-file-input" @change="onFileSelected" />
          </div>
        </el-form-item>

        <el-form-item label="默认区服（选填，换行或逗号分隔）">
          <el-input
            v-model="formRegions"
            type="textarea"
            :rows="3"
            placeholder="默认：国服&#10;多区服请换行或用逗号分隔，例如：艾欧尼亚、峡谷之巅"
          />
        </el-form-item>

        <el-form-item label="排序权重（越小越靠前）">
          <el-input-number v-model="formSortOrder" :min="0" :max="9999" :step="10" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="saving" @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">{{ editing ? '保存修改' : '确认新增' }}</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.platform-desk { padding: 18px 20px; }
.platform-toolbar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 14px; }
.platform-toolbar-copy { display: flex; flex-direction: column; gap: 4px; }
.platform-toolbar-actions { display: flex; align-items: center; gap: 8px; }
.platform-alert { margin-bottom: 12px; }
.game-icon-cell { width: 38px; height: 38px; margin: 0 auto; padding: 6px; border-radius: 10px; display: flex; align-items: center; justify-content: center; font-weight: 700; font-size: 15px; overflow: hidden; box-sizing: border-box; }
.game-icon-img { width: 100%; height: 100%; object-fit: contain; display: block; }
.icon-upload-row { display: flex; align-items: flex-start; gap: 14px; width: 100%; }
.icon-preview-box { width: 64px; height: 64px; padding: 10px; flex: none; border-radius: 14px; border: 1px dashed var(--el-border-color); background: #1b1f2a; display: flex; align-items: center; justify-content: center; overflow: hidden; box-sizing: border-box; }
.icon-preview-img { width: 100%; height: 100%; object-fit: contain; display: block; }
.icon-preview-empty { font-size: 20px; font-weight: 700; color: var(--el-text-color-secondary); }
.icon-upload-controls { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.icon-upload-buttons { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.icon-upload-hint { margin: 0; font-size: 12px; line-height: 1.5; color: var(--el-text-color-secondary); }
.hidden-file-input { display: none; }
</style>
