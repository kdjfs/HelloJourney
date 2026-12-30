import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import path from 'node:path'

export default defineConfig({
  // 部署到子路径（例如 https://liufengwei.com/hellojourney/）时用 VITE_BASE_PATH 覆盖；
  // 默认 '/' 保持本地开发和根路径部署不变。
  base: process.env.VITE_BASE_PATH || '/',
  plugins: [react()],
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    globals: true,
    css: true,
    // Windows + jsdom 下 antd 表单类用例单跑约 3.5s，多个 worker 并行时会被首屏模块加载拖到 10s+；
    // 统一放宽到 20s，避免「代码没问题、只是这台机器慢」造成的假红。
    testTimeout: 20000,
  },
  build: {
    // ECharts and maps are lazy-loaded; keep them outside the initial route chunk.
    chunkSizeWarningLimit: 600,
  },
  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src'),
    },
  },
  server: {
    proxy: {
      '/api': {
        target: 'http://localhost:8000',
        changeOrigin: true,
      },
      '/ws': {
        target: 'ws://localhost:8000',
        ws: true,
      },
    },
  },
})
