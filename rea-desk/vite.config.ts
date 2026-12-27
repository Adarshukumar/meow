import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Bind to all interfaces so the live preview can reach the dev/preview server.
// allowedHosts: true lets the preview proxy host through Vite's host check.
export default defineConfig({
  plugins: [react()],
  server: { host: '0.0.0.0', port: 5173, allowedHosts: true },
  preview: { host: '0.0.0.0', port: 4173, allowedHosts: true },
  test: { environment: 'node', include: ['src/**/*.test.{ts,tsx}'] },
});
