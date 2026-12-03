import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  test: {
    include: ['src/**/*.test.ts'],
    environment: 'node',
    // Fixed test configuration (never real endpoints).
    env: { NEXT_PUBLIC_API_BASE_URL: 'https://api.example.test/api/v1.0' },
  },
});
