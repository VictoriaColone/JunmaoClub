import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';
import { parse } from 'vue/compiler-sfc';

test('用户端各条件编译分支的按钮使用显式点击反馈，卡内按钮不触发整卡高亮', () => {
  const root = 'apps/mobile/src';
  for (const file of readdirSync(root, { recursive: true, encoding: 'utf8' })) {
    if (!file.endsWith('.vue')) continue;
    const { descriptor, errors } = parse(readFileSync(join(root, file), 'utf8'), { filename: file });
    assert.deepEqual(errors, [], file);
    const ast = descriptor.template?.ast;
    if (!ast) continue;
    type TemplateNodes = typeof ast.children;

    function check(nodes: TemplateNodes, inCard: boolean) {
      for (const node of nodes) {
        if (!('tag' in node)) continue;
        const attr = node.props.find(p => p.name === 'hover-class');
        const hover = attr && 'value' in attr ? attr.value?.content : undefined;
        const location = `${file}:${node.loc.start.line}`;
        if (node.tag === 'button' || node.tag === 'navigator') {
          assert.ok(hover && !['button-hover', 'navigator-hover'].includes(hover), `${location} 使用了系统点击高亮`);
          if (inCard) assert.ok(node.props.some(p => p.name === 'hover-stop-propagation'), `${location} 需阻止卡片同步高亮`);
        }
        check(node.children, inCard || hover === 'club-card-pressed');
      }
    }
    check(ast.children, false);
  }
});
