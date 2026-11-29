/// <reference types="vitest/config" />
import { defineConfig, searchForWorkspaceRoot, type Plugin } from 'vite';
import react from '@vitejs/plugin-react';

// C-08: puertos propios; LiteDD usa 47600 y 5173.
const BACKEND = 'http://127.0.0.1:47800';

// Solo en desarrollo: scripts/dev.sh comparte el token de sesión con Vite (ADR-0003).
// En producción el servidor Java sustituye el marcador al servir la página.
function devToken(): Plugin {
  return {
    name: 'cajonsastre-dev-token',
    apply: 'serve',
    transformIndexHtml: (html) => html.replace('__CAJONSASTRE_TOKEN__', process.env.CAJONSASTRE_DEV_TOKEN ?? ''),
  };
}

export default defineConfig({
  plugins: [react(), devToken()],
  server: {
    host: '127.0.0.1',
    port: 5174,
    strictPort: true,
    // RT-30: las pruebas leen la extensión de «Registrar trabajo» de los recursos del servidor; nada más de fuera.
    fs: { allow: [searchForWorkspaceRoot(process.cwd()), '../src/main/resources/apps/worklog/extension'] },
    proxy: {
      '/api': {
        target: BACKEND,
        // Host y Origin del backend para superar S-11 y S-13.
        changeOrigin: true,
        configure: (proxy) => {
          proxy.on('proxyReq', (req) => {
            if (req.getHeader('origin')) req.setHeader('origin', BACKEND);
          });
        },
      },
    },
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
  test: {
    environment: 'jsdom',
    // theme.test.ts lee el CSS del tema como texto.
    css: { include: [/theme\.css/] },
    globals: true,
  },
});
