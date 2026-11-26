import path from 'node:path';
import { defineConfig } from 'vitest/config';

// Live full-stack tests: the real frontend API client against a RUNNING backend (see scripts/run-fullstack-test.ps1).
// Kept apart from vitest.config.ts so the normal `pnpm test` never needs a backend or a database.
const apiBase = process.env.LIVE_API_BASE_URL;

export default defineConfig({
  resolve: {
    alias: { '@': path.resolve(import.meta.dirname, './src') },
  },
  test: {
    environment: 'node',
    include: ['tests/live/**/*.live.ts'],
    testTimeout: 60_000,
    hookTimeout: 60_000,
    fileParallelism: false,
    // Point lib/api.ts (import.meta.env.VITE_LIFE_SIMULATOR_API_BASE_URL) at the backend started by the runner.
    env: apiBase ? { VITE_LIFE_SIMULATOR_API_BASE_URL: apiBase } : {},
  },
});
