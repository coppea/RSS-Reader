# 个人版 RSS 阅读器（rss-reader）

单用户自用、**纯 API 后端 + 原生 Android 客户端**：单 Docker 容器（Node 24 内置 `node:sqlite` + TypeScript + Hono）+ Jetpack Compose + miuix 客户端，专为 **1Panel + OpenResty + 国内小带宽 VPS** 设计。

## 核心能力

- **纯 Bearer API 与模块化路由**：`server/src/routes/{index,shared,sync,feeds,entries,rules,ai}.ts`，无 Web/PWA 静态托管与 Cookie 会话负担。
- **增量同步与批量拉正文**：`GET /api/sync`（复合游标 `(updated_at, id)`，同毫秒不漏数据）与 `POST /api/entries/contents`（单次最多 30 篇），Android 端先回放离线队列再增量同步并单请求批量预缓存未读正文。
- **RSSHub 协议（`rsshub://`）**：订阅地址可直接填 `rsshub://github/issue/xxx` 这类路由（也用 `rsshub:///路由`）；服务端内置 22 个公共实例并动态选路——优先上次成功的实例，失败按实例健康度冷却换下一个，条件请求只发同一实例；实例池可按出口路径（直连 / 代理）分别记健康状态，`RSSHUB_INSTANCES` 可追加自定义实例。
- **稳健抓取 & 国内适配**：常驻错峰 `FeedScheduler`、条件请求（`ETag` / `Last-Modified`）、`iconv-lite` 中文编码探测转码、失败指数退避、单源 `use_proxy`（支持 **Cloudflare Worker 海外中继**，见 [cf-relay/README.md](./cf-relay/README.md)，或 `OUTBOUND_PROXY`）。
- **图片代理**：文章正文与缩略图图片统一走站内 `/img` 签名代理（HMAC 校验、按 host 的防盗链 Referer 策略与失败回退、SSRF 防护）。
- **全文抽取**：`worker_threads` 内跑 `defuddle → @mozilla/readability`（`linkedom`）+ `sanitize-html` 白名单净化。
- **规则引擎**：支持全局 / 分组 / 单源作用域、`all` / `any` 条件、隐藏 / 折叠 / 标已读 / 加星 / 打标签 / 自动全文 / 跳过 AI / 自动摘要 / 自动翻译，带实时预览命中与可逆存量重放。
- **AI 摘要与双语翻译**：内置 **B 站免费 `Index-Translate-9B`** 与通用 OpenAI 兼容流式摘要，结果按内容哈希持久化在 `ai_results`。
- **数据治理**：OPML 导入 / 导出、自动清理超期未加星标旧文章（默认保留 90 天）、SQLite 在线快照备份脚本。
- **Android 原生客户端（`android/`）**：本地 SQLite（WAL）缓存 + 离线变更队列 + `WorkManager` 后台增量同步、列表滑动手势 triage、Chrome Custom Tabs、音量键切换上一篇/下一篇。

## 本地开发与测试

```bash
npm install

# 启动后端（非生产环境默认 token: dev-token）
npm run dev:server

# 运行构建与单元测试
npm run build && npm test
```

## 部署（GitHub Actions → 阿里云 ACR → 1Panel）

推送到 `main`（或打 `v*` 标签）会触发：
- [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)：后端构建、单测、Docker 镜像冒烟测试（健康检查、Bearer 鉴权、`/api/sync`、`/api/entries/contents`、FTS5、extract worker、`backup.js`）并推送到 ACR。
- [`.github/workflows/android.yml`](./.github/workflows/android.yml)：Android 客户端单元测试、Lint 与构建。

SQLite 每日在线备份（1Panel 计划任务）：

```bash
docker exec rss-reader node server/dist/backup.js
```
