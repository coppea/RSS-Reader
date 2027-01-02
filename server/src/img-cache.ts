import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export interface CachedImageEntry {
  contentType: string;
  etag: string;
  bytes: Uint8Array<ArrayBuffer>;
}

interface CacheIndexRecord {
  size: number;
  mtimeMs: number;
}

/**
 * Pure-Node bounded LRU disk cache for `/img` proxy responses.
 * File layout: [4-byte BE metaLen][UTF-8 JSON { contentType, etag }][raw bytes]
 */
export class ImgDiskCache {
  private readonly index = new Map<string, CacheIndexRecord>();
  private totalBytes = 0;
  private loaded = false;

  constructor(
    private readonly dir: string,
    private readonly maxBytes: number,
    private readonly maxFiles = 1500,
    private readonly maxSingleFileBytes = 5 * 1024 * 1024
  ) {}

  private hashKey(key: string): string {
    return crypto.createHash('sha256').update(key).digest('hex');
  }

  private filePathForHash(hash: string): string {
    return path.join(this.dir, `${hash}.cache`);
  }

  private ensureLoaded(): void {
    if (this.loaded) return;
    this.loaded = true;
    try {
      fs.mkdirSync(this.dir, { recursive: true });
      const entries = fs.readdirSync(this.dir, { withFileTypes: true });
      const found: Array<{ hash: string; size: number; mtimeMs: number }> = [];
      for (const entry of entries) {
        if (!entry.isFile()) continue;
        if (entry.name.endsWith('.tmp')) {
          try {
            fs.unlinkSync(path.join(this.dir, entry.name));
          } catch {
            // ignore stale tmp cleanup errors
          }
          continue;
        }
        if (!entry.name.endsWith('.cache')) continue;
        const hash = entry.name.slice(0, -'.cache'.length);
        try {
          const stat = fs.statSync(path.join(this.dir, entry.name));
          found.push({ hash, size: stat.size, mtimeMs: stat.mtimeMs });
        } catch {
          // ignore race
        }
      }
      found.sort((a, b) => a.mtimeMs - b.mtimeMs);
      for (const item of found) {
        this.index.set(item.hash, { size: item.size, mtimeMs: item.mtimeMs });
        this.totalBytes += item.size;
      }
      this.evictIfNeeded();
    } catch {
      // Cache directory is best-effort; never crash image proxy
    }
  }

  private evictIfNeeded(): void {
    for (const [hash, rec] of this.index) {
      if (this.totalBytes <= this.maxBytes && this.index.size <= this.maxFiles) break;
      this.index.delete(hash);
      this.totalBytes = Math.max(0, this.totalBytes - rec.size);
      try {
        fs.unlinkSync(this.filePathForHash(hash));
      } catch {
        // ignore
      }
    }
  }

  private removeEntry(hash: string): void {
    const prev = this.index.get(hash);
    if (prev) {
      this.index.delete(hash);
      this.totalBytes = Math.max(0, this.totalBytes - prev.size);
    }
    try {
      fs.unlinkSync(this.filePathForHash(hash));
    } catch {
      // ignore
    }
  }

  get(key: string): CachedImageEntry | null {
    this.ensureLoaded();
    const hash = this.hashKey(key);
    const rec = this.index.get(hash);
    if (!rec) return null;

    const filePath = this.filePathForHash(hash);
    try {
      const buf = fs.readFileSync(filePath);
      if (buf.byteLength < 4) {
        this.removeEntry(hash);
        return null;
      }
      const metaLen = buf.readUInt32BE(0);
      if (metaLen === 0 || 4 + metaLen > buf.byteLength) {
        this.removeEntry(hash);
        return null;
      }
      const metaJson = buf.subarray(4, 4 + metaLen).toString('utf-8');
      const meta = JSON.parse(metaJson) as { contentType?: string; etag?: string };
      if (!meta.contentType || !meta.etag) {
        this.removeEntry(hash);
        return null;
      }
      const slice = buf.subarray(4 + metaLen);
      const copy = new Uint8Array(new ArrayBuffer(slice.byteLength));
      copy.set(slice);

      // Promote to MRU position in Map
      this.index.delete(hash);
      this.index.set(hash, { size: rec.size, mtimeMs: Date.now() });

      return {
        contentType: meta.contentType,
        etag: meta.etag,
        bytes: copy
      };
    } catch {
      this.removeEntry(hash);
      return null;
    }
  }

  set(key: string, contentType: string, bytes: Uint8Array<ArrayBuffer>): string {
    const etag = `"${crypto.createHash('sha256').update(bytes).digest('hex').slice(0, 16)}"`;
    if (bytes.byteLength === 0 || bytes.byteLength > this.maxSingleFileBytes || this.maxBytes <= 0) {
      return etag;
    }

    this.ensureLoaded();
    const hash = this.hashKey(key);
    const metaBuf = Buffer.from(JSON.stringify({ contentType, etag }), 'utf-8');
    const lenBuf = Buffer.allocUnsafe(4);
    lenBuf.writeUInt32BE(metaBuf.byteLength, 0);
    const totalSize = 4 + metaBuf.byteLength + bytes.byteLength;
    const payload = Buffer.concat([lenBuf, metaBuf, Buffer.from(bytes)], totalSize);

    const filePath = this.filePathForHash(hash);
    const tmpPath = `${filePath}.${process.pid}.${crypto.randomBytes(4).toString('hex')}.tmp`;
    try {
      fs.mkdirSync(this.dir, { recursive: true });
      fs.writeFileSync(tmpPath, payload);
      fs.renameSync(tmpPath, filePath);

      const prev = this.index.get(hash);
      if (prev) {
        this.index.delete(hash);
        this.totalBytes = Math.max(0, this.totalBytes - prev.size);
      }
      this.index.set(hash, { size: totalSize, mtimeMs: Date.now() });
      this.totalBytes += totalSize;
      this.evictIfNeeded();
    } catch {
      try {
        if (fs.existsSync(tmpPath)) fs.unlinkSync(tmpPath);
      } catch {
        // ignore
      }
    }
    return etag;
  }
}
