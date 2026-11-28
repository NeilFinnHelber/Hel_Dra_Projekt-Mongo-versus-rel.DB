import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// backend (spring boot) läuft standardmäßig auf localhost:8080.
// der dev server leitet die api pfade weiter -> keine cors/base-url konfiguration nötig.
// anderes backend: API_TARGET=http://host:port npm run dev
const target = process.env.API_TARGET ?? 'http://localhost:8080'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/tests': target,
      '/items': target,
      // postgresql kunden (rest api) + login für schreibende aufrufe
      '/api': target,
      '/login': target,
    },
  },
})
