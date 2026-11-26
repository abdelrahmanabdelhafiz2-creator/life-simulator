import path from 'node:path';
import { defineConfig } from 'vitest/config';

// Kept separate from vite.config.ts so the Figma Make plugins are not loaded when running unit tests.
export default defineConfig({
  resolve: {
    alias: { '@': path.resolve(import.meta.dirname, './src') },
  },
  test: {
    environment: 'node',
    include: ['tests/**/*.test.ts', 'tests/**/*.test.tsx'],
    restoreMocks: true,
    unstubGlobals: true,
  },
});
