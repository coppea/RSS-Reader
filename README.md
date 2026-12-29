# 个人版 RSS 阅读器（rss-reader）

单用户自用、纯 PWA + 单 Docker 容器（Node 24 内置 `node:sqlite` + TypeScript + Hono + React + Vite PWA），专为 **1Panel + OpenResty + 国内小带宽 VPS** 设计。

## 核心能力（M0 – M3 + P0 & 数据治理）

- **稳健抓取 & 国内适配**：条件请求（`ETag` / `Last-Modified`）、`iconv-lite` 中文编码探测转码（GBK/GB2312/GB18030/Big5/UTF-8）、失败指数退避、底层网络错误原因透出（`err.cause`）、单源 `use_proxy`（支持 **Cloudflare Worker 海外中继**，见 [cf-relay/README.md](./cf-relay/README.md)，或 `OUTBOUND_PROXY`）。
- **全文抽取 & 防盗链图片修复**：`worker_threads` 内跑 `defuddle → @mozilla/readability`（DOM 使用轻量 `linkedom`）+ `sanitize-html` 白名单净化；默认手机直连省带宽，命中已知防盗链或 `onerror` 自动切换 HMAC 签名 `/img` 代理并自动记忆 Referer 策略（含 DNS 级 SSRF 防护）。
- **规则引擎（M2）**：参考 Folo 设计，支持全局 / 分组 / 单源作用域、`all` / `any` 条件、隐藏 / 折叠 / 标已读 / 加星 / 打标签 / 非破坏改写 / 默认内嵌原页 `iframe` / 自动全文 / 跳过 AI / 打开时懒触发自动摘要与翻译，带**实时预览命中**与**可逆存量重放**。
- **视频自动识别与无边框弹窗播放**：自动识别 B 站 / YouTube / Vimeo / `<video>` / `.mp4` 并生成零请求点击播放卡片与无边框弹窗播放器。
- **AI 摘要与双语翻译（M3）**：
  - **双语翻译**：默认内置 **B 站免费 `Index-Translate-9B`**（自动附带 `chat_template_kwargs: { enable_thinking: false }`），按段落 3 并发 SSE 流式回传、自动跳过同语种段落与代码块，支持 **`[原文 | 双语 | 译文]`** 三态瞬时切换。
  - **流式摘要**：统一 OpenAI 兼容接口（EdgeOne AI 网关、DeepSeek、硅基流动、OpenAI 等），支持**逗号分隔多模型自动回退链**与 `<think>` 跨分片过滤。
  - **手机端设置与持久缓存**：右上角 **`AI`** 面板可直接配置 Key（脱敏存储）、模型链并一键测试连通；结果按内容哈希持久化在 `ai_results`。
- **阅读手感与筛选闭环（P0）**：沉浸式自动隐藏毛玻璃顶栏 + 2px 进度条、图片全屏灯箱放大、文末「上一篇 / 下一篇」连读、手动主题（跟随系统/浅色/深色）与字号/行距调节、正文外链强制新标签打开、**按分组/标签/单源/FTS5 全文搜索**筛选、时间线可选首图缩略图、切回前台自动静默刷新。
- **数据治理**：**OPML 导出 / 导入**、**自动清理超期未加星标旧文章**（默认保留 90 天，星标与稍后阅读永不删除，支持在「源」面板自定义天数或立即清理）、SQLite 在线快照备份脚本。
- **稍后阅读与批量状态 API**：内置虚拟源 `internal://read-later`（跳过抓取、不可修改/删除、排除 OPML 导出、受留存保护），新增 `POST /api/entries/save-url`（支持 `use_proxy` 抓取/重试并入 FTS5 搜索）与 `POST /api/entries/batch-state`；Web PWA 与 Android 端均已打通。
- **Android 原生客户端（`android/`，Jetpack Compose + Mochi）**：
  - **离线优先与本地缓存**：原生 `SQLiteOpenHelper`（WAL）持久化订阅、文章摘要、正文与 AI 缓存，弱网/5xx 写操作自动入队（Outbox），配合 `ConnectivityManager` 网络恢复监听与 `WorkManager` 后台定时预缓存与自动清理。
  - **高频手势体系（Triage）**：列表右滑快捷触发（切换已读/星标/打开原页）、左滑完整菜单、滚动自动标已读（防抖批处理）、长按批量标读（「将以上/以下标为已读」）、正文横滑切篇与音量键翻页。
  - **全局分享接管与 Chrome Custom Tabs**：支持从其他 App 通过 `ACTION_SEND` 分享链接（智能识别普通网页或订阅源，支持离线入队）；外链与可选「原页」通过 Chrome Custom Tabs 打开并预热（无兼容浏览器自动回退系统浏览器）。

## 本地开发与测试

```bash
npm install
npm run build --workspace=shared

# 终端 1：启动后端（非生产环境默认 token: dev-token）
npm run dev:server

# 终端 2：启动前端 Vite 开发服务器
npm run dev:web

# 运行全部构建与单元测试
npm run build && npm test
```

## GitHub Actions → 阿里云 ACR 自动构建与 1Panel 部署

仓库内置 [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)：每次推送到 `main`（或打 `v*` 标签）会自动运行构建与单测、Docker 镜像冒烟测试（健康检查、首页、401/200 鉴权与 `backup.js`），通过后推送至阿里云容器镜像服务（ACR）。

1. 在 GitHub 仓库 **Settings → Secrets and variables → Actions** 配置：
   - Variables：`ACR_REGISTRY`（如 `registry.cn-beijing.aliyuncs.com`）、`ACR_NAMESPACE`、`ACR_USERNAME`（可选 `ACR_REPO`，默认 `rss-reader`）
   - Secret：`ACR_PASSWORD`（阿里云 ACR 访问凭证固定密码）
2. 在 VPS `/opt/1panel/docker/compose/rss-reader/` 放入 `.env` 与 `docker-compose.yml`：
   ```env
   RSS_IMAGE=registry.cn-beijing.aliyuncs.com/<命名空间>/rss-reader:latest
   APP_TOKEN=<高强度随机串>
   ```
   （若 ACR 仓库为私有，首次需在 VPS 执行 `docker login --username=<用户名> <ACR_REGISTRY>`。）
3. 后续更新只需在 1Panel 里**拉取镜像并重启容器**（或 `docker compose pull && docker compose up -d`）。
4. 在 **1Panel → 网站 → 反向代理** 绑定已备案域名并开启 HTTPS，在 `root` 规则「源文」中确认包含 SSE 关缓冲配置：
   ```nginx
   proxy_http_version 1.1;
   proxy_set_header Connection "";
   proxy_buffering off;
   proxy_cache off;
   proxy_read_timeout 300s;
   ```

## SQLite 每日在线备份（1Panel 计划任务）

WAL 模式下切勿直接 `cp rss.db`。请在 1Panel → **计划任务** 新增 Shell 脚本任务，每天执行一次：

```bash
docker exec rss-reader node server/dist/backup.js
```

快照会安全导出至 `./data/backups/rss-YYYYMMDD-HHmmss.db`（自动保留最近 7 份）。
