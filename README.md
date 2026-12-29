# 个人版 RSS 阅读器（rss-reader · M0 + M1）

单用户自用、纯 PWA + 单 Docker 容器（Node 24 内置 `node:sqlite` + TypeScript + Hono + React + Vite PWA），专为 **1Panel + OpenResty + 国内小带宽 VPS** 设计。

## 已实现能力（M0 + M1）

- **单 Token 鉴权**：`POST /api/session` 换 `HttpOnly; SameSite=Lax` Cookie（兼容 `Authorization: Bearer <APP_TOKEN>`），失败限流
- **源管理 & OPML 导入**：增删改查、嵌套分组 OPML 导入、一键导入 4 个示例源、手动单源/全量刷新、失败退避与错误可视化
- **稳健抓取**：条件请求（`ETag` / `Last-Modified`）、`iconv-lite` 中文编码探测转码（GBK/GB2312/GB18030/Big5/UTF-8）、去重、底层网络错误详情（`err.cause`）、预留单源 `use_proxy`（支持 **Cloudflare Worker 中继**，见 [cf-relay/README.md](./cf-relay/README.md)，或 `OUTBOUND_PROXY`）
- **全文抽取**：`worker_threads` 内跑 `defuddle → @mozilla/readability`（DOM 使用轻量 `linkedom`）+ `sanitize-html` 白名单净化，保留 Feed 原文视图兜底
- **防盗链图片修复**：默认手机直连省 VPS 带宽；命中已知防盗链（如 `assets.bohaishibei.com`）或前端 `onerror` 自动切换 HMAC 签名 `/img` 并自动记忆域名；`/img` 含 DNS 级 SSRF 防护（每次跳转重检）+ Referer 自动探测记忆
- **全文搜索**：SQLite `FTS5 (trigram)` 毫秒级中英文检索（1–2 字自动回退 `LIKE`）
- **PWA 阅读体验**：复用 K90 `standalone` 验证通过的滑出详情层 + `popstate` 边缘侧滑返回滚动保活

## 本地开发

```bash
npm install
npm run build --workspace=shared

# 终端 1：启动后端（默认 dev token: dev-token）
npm run dev:server

# 终端 2：启动前端 Vite 开发服务器
npm run dev:web
```

运行单元测试：

```bash
npm test
```

## 1Panel + OpenResty 部署

1. 将整个项目上传到 VPS（例如 `/opt/1panel/apps/rss-reader`）。
2. 复制环境变量并修改 `APP_TOKEN`：
   ```bash
   cp .env.example .env
   ```
3. 启动单容器（国内服务器可提前在 1Panel 配好 Docker 镜像加速）：
   ```bash
   docker compose up -d --build
   ```
4. 在 **1Panel → 网站 → 创建网站 → 反向代理**，绑定你的已备案域名，开启 HTTPS，代理地址填 `http://127.0.0.1:3000`。
5. 在网站 → **配置 → 反向代理配置** 中确保包含以下选项（关闭缓冲是为后续 M3 的 AI SSE 流式输出预留）：
   ```nginx
   location /api/ {
       proxy_pass http://127.0.0.1:3000;
       proxy_http_version 1.1;
       proxy_set_header Connection "";
       proxy_set_header Host $host;
       proxy_set_header X-Real-IP $remote_addr;
       proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
       proxy_set_header X-Forwarded-Proto $scheme;
       proxy_buffering off;
       proxy_cache off;
       proxy_read_timeout 300s;
   }
   ```

## SQLite 每日在线备份（1Panel 计划任务）

WAL 模式下切勿直接 `cp rss.db`。请在 1Panel → **计划任务** 新增 Shell 脚本任务，每天执行一次：

```bash
docker exec rss-reader node server/dist/backup.js
```

快照会安全导出至 `./data/backups/rss-YYYYMMDD-HHmmss.db`（自动保留最近 7 份）。
