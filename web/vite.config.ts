import { defineConfig } from 'vitest/config';
import type { Plugin } from 'vite';

const CSP = [
  "default-src 'self'", "script-src 'self'", "style-src 'self'", "img-src 'self' data:",
  "connect-src 'self' https://raw.githubusercontent.com https://fahrplan.oebb.at",
  "worker-src 'self'", "manifest-src 'self'", "object-src 'none'", "base-uri 'none'", "form-action 'none'",
].join('; ');

// The policy only for production builds: the dev server injects styles that 'self' would block.
const csp: Plugin = {
  name: 'oeffi-csp',
  apply: 'build',
  transformIndexHtml: () => [{ tag: 'meta', attrs: { 'http-equiv': 'Content-Security-Policy', content: CSP }, injectTo: 'head-prepend' }],
};

export default defineConfig({
  base: '/oeffi-spotti/',
  plugins: [csp],
  define: { __BUILD__: JSON.stringify((process.env.GITHUB_SHA ?? 'local').slice(0, 7)) },
  server: { fs: { allow: ['..'] } },
  build: { target: 'es2022', modulePreload: { polyfill: false } },
  test: { include: ['src/**/*.test.ts', 'test/**/*.test.ts'], environment: 'node', testTimeout: 120_000 },
});
