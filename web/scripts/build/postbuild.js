/**
 * Vite 构建后处理：
 * 1. 替换旧模板残留的图片占位符
 * 2. 生成 dist/index.html（与 assets/ 同目录，dist 可直接作为静态站点部署）
 * 3. 同步一份到 web/index.html，保持本地 8090 静态服务与既有部署方式不变
 *
 * 说明：assets/ 采用运行时字符串路径引用（如 assets/globe/xxx.jpg），不走 Vite 模块图，
 * 因此需在此显式复制，否则 dist 单文件会缺少 Cesium / 贴图 / 模型等资源。
 */
const fs = require('fs');
const path = require('path');

const web = path.resolve(__dirname, '../..');
const dist = path.join(web, 'dist');
const distHtml = path.join(dist, 'index.template.html');
if (!fs.existsSync(distHtml)) throw new Error('找不到构建产物 ' + distHtml);
let html = fs.readFileSync(distHtml, 'utf8');

const G = 'assets/globe/';
const replacements = {
  '__IMG_BG__': G + 'css_globe_bg.jpg',
  '__IMG_DIFFUSE__': G + 'css_globe_diffuse.jpg',
  '__IMG_HALO__': G + 'css_globe_halo.png',
  '__IMG_CREDIT__': '原始素材版权归原作者所有',
};
for (const [k, v] of Object.entries(replacements)) {
  if (html.includes(k)) console.log('替换占位符 ' + k);
  html = html.split(k).join(v);
}

// 1) dist 内的正式入口，与 assets/ 同目录
const distEntry = path.join(dist, 'index.html');
fs.writeFileSync(distEntry, html, 'utf8');
console.log('已生成 ' + distEntry + ' (' + Buffer.byteLength(html) + ' bytes)');

// 2) 删掉 Vite 中间产物，dist 只保留可部署的 index.html + assets/
fs.rmSync(distHtml, { force: true });

// 3) 复制运行时静态资源到 dist/assets/（已存在则覆盖）
const srcAssets = path.join(web, 'assets');
const dstAssets = path.join(dist, 'assets');
if (fs.existsSync(dstAssets)) fs.rmSync(dstAssets, { recursive: true, force: true });
fs.cpSync(srcAssets, dstAssets, { recursive: true });
console.log('已复制静态资源 ' + srcAssets + ' → ' + dstAssets);

// 4) 同步回 web/index.html，保持本地服务不变
const target = path.join(web, 'index.html');
fs.writeFileSync(target, html, 'utf8');
console.log('已生成 ' + target + ' (' + Buffer.byteLength(html) + ' bytes)');
