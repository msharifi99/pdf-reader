import { defineConfig } from 'vitest/config';

export default defineConfig({ test: { include: ['sync/spikes/s2/*.test.ts'], root: '.' } });
