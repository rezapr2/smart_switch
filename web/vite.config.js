import { readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { gzipSync } from 'node:zlib';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// The device serves file.gz when asked for file, so only the small copy is stored.
function gzipOutput() {
  let outDir;
  return {
    name: 'gzip-output',
    apply: 'build',
    configResolved(config) {
      outDir = join(config.root, config.build.outDir);
    },
    closeBundle() {
      for (const name of readdirSync(outDir)) {
        if (!/\.(html|js|css)$/.test(name)) continue;
        const file = join(outDir, name);
        writeFileSync(`${file}.gz`, gzipSync(readFileSync(file), { level: 9 }));
        rmSync(file);
      }
    },
  };
}

// `npm run dev` passes API calls on to a device, or to the simulator with
// DEVICE=http://127.0.0.1:8080.
const device = process.env.DEVICE ?? 'http://192.168.2.1';

export default defineConfig({
  base: './',
  plugins: [react(), gzipOutput()],
  build: {
    outDir: '../data/dist',
    emptyOutDir: true,
    target: ['chrome80', 'safari13.1', 'firefox78'], // phones can be old
    modulePreload: false,
    rolldownOptions: {
      output: {
        // Short, fixed names: SPIFFS paths are limited to 31 characters.
        entryFileNames: 'app.js',
        assetFileNames: '[name][extname]',
        codeSplitting: false,
      },
    },
  },
  server: {
    proxy: { '/config': device, '/configsave': device },
  },
});
