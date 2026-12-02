import { defineConfig } from 'vite';
import { viteSingleFile } from 'vite-plugin-singlefile';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

/**
 * 源码在 src/，产物 dist/index.html 由 postbuild.js 拷回 web/index.html，
 * 保持原有 8090 静态服务和部署方式完全不变。
 * singlefile 把 JS/CSS 内联，产物仍是单个 index.html。
 */
export default defineConfig({
  root: __dirname,
  base: './',
  plugins: [viteSingleFile()],
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    assetsInlineLimit: 100000000,
    cssCodeSplit: false,
    rollupOptions: {
      input: path.resolve(__dirname, 'index.template.html'),
    },
  },
});
