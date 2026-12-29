import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import esbuild from 'esbuild';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const distDir = path.join(__dirname, 'dist');

fs.rmSync(distDir, { recursive: true, force: true });

await esbuild.build({
  entryPoints: [
    path.join(__dirname, 'src/index.ts'),
    path.join(__dirname, 'src/extract-worker.ts'),
    path.join(__dirname, 'src/backup.ts')
  ],
  outdir: distDir,
  bundle: true,
  splitting: true,
  minify: true,
  platform: 'node',
  target: 'node24',
  format: 'esm',
  external: ['node:*'],
  chunkNames: 'chunk-[hash]',
  banner: {
    js: "import { createRequire as __bundleCreateRequire } from 'node:module'; const require = __bundleCreateRequire(import.meta.url);"
  },
  logLevel: 'info'
});
