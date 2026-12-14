import assert from 'node:assert/strict';
import {readFileSync, readdirSync} from 'node:fs';
import path from 'node:path';

// Check compiled styles because uni-app rewrites selectors differently on H5 and WeChat.
export function checkMobileControls(css) {
  assert.match(css, /-webkit-tap-highlight-color:\s*transparent/, '缺少透明触摸高亮');
  assert.match(css, /button\[disabled\]:not\(\[type\]\)[^{]*\{[^}]*background-color:\s*transparent/,
    '缺少无类型按钮禁用态的透明底色，加载时可能出现系统浅灰色块');
  assert.match(css, /button\.club-refresh\[disabled\]\s*\{[^}]*background:\s*transparent/,
    '刷新按钮在加载、选图时应保持透明');
}

function bundledStyles(assets) {
  return readdirSync(assets).filter(file => file.endsWith('.css'))
    .map(file => readFileSync(path.join(assets, file), 'utf8')).join('\n');
}

export function checkWebControls() {
  checkMobileControls(bundledStyles('apps/mobile/dist/build/h5/assets'));
  const admin = bundledStyles('apps/admin/dist/assets');
  assert.match(admin, /-webkit-tap-highlight-color:\s*transparent/, '后台缺少透明触摸高亮');
  assert.match(admin, /\.el-button\.is-loading::?before\s*\{[^}]*content:\s*none/,
    '后台加载态应保留进度图标并移除按钮遮罩');
}
