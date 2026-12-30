# edgeone-img-proxy

零依赖、纯 Web Standard API 的 **EdgeOne 边缘函数** 图片代理，配合 `rss-reader` 后端的 `IMG_PROXY_BASE_URL` 使用，让多图文章的图片流量完全绕开 5M 源站服务器。

## 工作原理

```text
5M 源站 (rss-reader)
  └─ 仅用本地 CPU 计算 HMAC-SHA256 签名，下发:
     https://img.example.com/img?u=...&r=...&s=...

客户端 (PWA / Android WebView)
  └─ 直接请求 EdgeOne 边缘节点 (img.example.com/img)
       ├─ 校验 HMAC_SECRET 签名 + SSRF 防护
       ├─ 内置防盗链 Referer 策略（微信 / 知乎 / 微博 / 博海拾贝等）与失败自动回退
       ├─ 可选海外图床超时自动兜底到 cf-relay
       └─ 返回 Cache-Control: public, max-age=604800, immutable（5M 服务器 0 图片流量）
```

## 1. 部署到 EdgeOne Pages / Makers

目录结构：
- `edge-functions/img.js` → 对外路由 `/img`
- `edge-functions/health.js` → 健康检查 `/health`
- `public/index.html` → 静态占位输出目录

### 方式 A：控制台部署（推荐）
1. 登录腾讯云 EdgeOne 控制台 → **Pages / Makers** → 创建项目。
2. 选择导入当前仓库（或上传打包的 `edgeone-img-proxy/` 目录）：
   - **根目录（Root Directory）**：`edgeone-img-proxy`
   - **构建命令**：留空（无需构建）
   - **输出目录（Output Directory）**：`public`
3. 等待首次部署完成。

### 方式 B：CLI 部署
在 `edgeone-img-proxy/` 目录下执行（需提前安装并登录 `edgeone` CLI）：
```bash
cd edgeone-img-proxy
edgeone makers deploy -n rss-img-proxy
```

## 2. 配置 EdgeOne 环境变量

在项目控制台 → **设置 → 环境变量** 中添加：

| 变量名 | 必填 | 说明 |
|--------|------|------|
| `HMAC_SECRET` | **是** | 高强度随机密钥，**必须与 1Panel `rss-reader` 的 `HMAC_SECRET` 完全一致** |
| `RELAY_URL` | 否 | 海外图床超时兜底中继地址（例如 `https://relay.yourdomain.com/fetch`，见 `../cf-relay/README.md`） |
| `RELAY_SECRET` | 否 | 与 `cf-relay` 一致的鉴权密钥 |

保存后重新部署一次以使环境变量生效。

## 3. 绑定自定义域名与缓存校验

1. 在项目 **自定义域名** 中绑定独立子域名（例如 `img.example.com`），按提示添加 CNAME 解析并开启 HTTPS。
2. 访问 `https://img.example.com/health`，确认返回：
   ```json
   {"ok":true,"service":"rss-edgeone-img-proxy","configured":true,"relayEnabled":false}
   ```
3. **检查缓存键（Cache Key）**：确保对 `/img` 的缓存规则保留**全部查询参数（Query String）**，因为签名和目标图 URL 都在 `?u=...&r=...&s=...` 中；若忽略查询参数会导致不同图片串图。

## 4. 在 1Panel `rss-reader` 中启用

编辑 1Panel 容器 `.env`，显式配置以下两项并重启容器：

```env
HMAC_SECRET=与EdgeOne完全一致的高强度随机串
IMG_PROXY_BASE_URL=https://img.example.com
```

> **提示**：
> - 启用 `IMG_PROXY_BASE_URL` 时**不能**把 `HMAC_SECRET` 留空（留空时后端会自动由 `APP_TOKEN` 派生密钥，容易与 EdgeOne 侧不一致）。
> - Web PWA 和 Android 客户端都原生兼容绝对图片代理地址，**无需重新打包或发版**，重启后端后新拉取的列表和正文会自动走 EdgeOne。
> - 源站自身的 `/img` 路由仍保留可用，随时删掉 `IMG_PROXY_BASE_URL` 并重启即可回退。
