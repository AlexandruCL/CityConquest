import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  return {
    plugins: [react()],
    server: {
      proxy: {
        '/api': { target: env.QUERY_PROXY || 'http://localhost:8085', rewrite: path => path.slice(4) },
        '/ledger': { target: env.LEDGER_PROXY || 'http://localhost:8081', rewrite: path => path.slice(7) },
      },
    },
    test: { environment: 'jsdom' },
  };
});
