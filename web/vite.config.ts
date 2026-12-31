import { svelte } from '@sveltejs/vite-plugin-svelte'
import { defineConfig } from 'vite'

const server = 'http://localhost:8080'

export default defineConfig({
  plugins: [svelte()],
  server: {
    // Der Server nimmt Änderungen nur von seiner eigenen Adresse an.
    proxy: { '/api': { target: server, headers: { Origin: server } } },
  },
})
