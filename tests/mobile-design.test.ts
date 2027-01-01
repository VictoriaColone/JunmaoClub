import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';
import test from 'node:test';
import { compileStyle, parse } from 'vue/compiler-sfc';
import { miniProgramLayout } from '../apps/mobile/src/services/layout';
import { accountHeaderStyle, accountPageStyle } from '../apps/mobile/src/services/platform';

const root = resolve('apps/mobile/src');
const app = readFileSync(join(root, 'App.vue'), 'utf8');
const palette = new Map(Array.from(app.matchAll(/--club-([\w-]+):\s*(#[a-f0-9]{6});/gi), m => [m[1], m[2]]));

function luminance(hex: string) {
  const [r, g, b] = [1, 3, 5].map(start => {
    const value = parseInt(hex.slice(start, start + 2), 16) / 255;
    return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

test('移动端常用正文、操作和状态配色达到 4.5 比 1', () => {
  function contrast(ink: string, surface: string) {
    const a = palette.get(ink), b = palette.get(surface);
    assert.ok(a && b, ink + ' / ' + surface);
    const dark = luminance(a), light = luminance(b);
    const ratio = (Math.max(dark, light) + 0.05) / (Math.min(dark, light) + 0.05);
    assert.ok(ratio >= 4.5, ink + ' / ' + surface + ' ' + ratio);
  }
  for (const surface of ['bg', 'surface', 'raised']) {
    for (const ink of ['text', 'secondary', 'muted', 'primary', 'link']) contrast(ink, surface);
  }
  for (const state of ['success', 'warning', 'danger']) {
    contrast(state, state + '-bg');
    contrast(state, 'surface');
  }
  contrast('primary', 'tint');
  contrast('link', 'wash');
});

test('移动端 Vue 组件样式可编译，使用的主题变量有定义或回退值', () => {
  const definitions = new Set(Array.from(app.matchAll(/(--club-[\w-]+)\s*:/g), match => match[1]));
  for (const file of readdirSync(root, { recursive: true, encoding: 'utf8' })) {
    if (!file.endsWith('.vue')) continue;
    const filename = join(root, file);
    const { descriptor } = parse(readFileSync(filename, 'utf8'), { filename });
    for (const style of descriptor.styles) {
      if (style.src) continue;
      const result = compileStyle({
        source: style.content, filename, id: 'data-v-test', scoped: style.scoped,
        preprocessLang: style.lang === 'scss' ? 'scss' : undefined,
      });
      assert.equal(result.errors.length, 0, file + ' ' + result.errors.map(String).join(' '));
      for (const [, token] of result.code.matchAll(/var\((--club-[\w-]+)\)/g)) {
        assert.ok(definitions.has(token), file + ' ' + token);
      }
    }
  }
});

test('导航保留微信胶囊右边距、顶部触摸范围和底部安全区，H5 使用 CSS 边距', () => {
  assert.deepEqual(accountHeaderStyle(null), {});
  for (const width of [320, 375, 430]) {
    const metrics = { windowWidth: width, windowHeight: 740, statusBarHeight: 47, safeAreaInsets: { bottom: 34 } };
    const menu = { top: 51, bottom: 83, left: width - 96, height: 32 };
    for (const capsule of [menu, undefined]) {
      const layout = miniProgramLayout(metrics, capsule);
      const style = accountHeaderStyle(layout);
      assert.ok(parseFloat(style.height!) - parseFloat(style.paddingTop!) >= 44);
      assert.ok(width - parseFloat(style.paddingRight!) <= menu.left);
      assert.equal(accountPageStyle(layout)['--club-safe-bottom'], '34px');
    }
  }
});
