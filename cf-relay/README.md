# Cloudflare Worker 海外源拉取中继（cf-relay）

专门给国内 VPS 上的 `rss-reader` 抓取海外被墙/慢速订阅源（如 `feeds.feedburner.com`、`hlj.fun/feed`、GitHub Releases、Medium 等）以及回退拉取海外防盗链图片。

> ⚠️ **重要提醒**：`*.workers.dev` 域名在中国大陆通常被屏蔽，**必须给 Worker 绑定一个你自己的自定义域名**（任意子域均可，不需要备案，但 DNS 需托管在 Cloudflare）。

## 1. 部署 Worker（网页点几下就行，不用装命令行）

1. 登录 [Cloudflare Dashboard](https://dash.cloudflare.com/) → **Workers & Pages** → **Create** → **Create Worker**。
2. 起名（如 `rss-cf-relay`）→ 点 **Deploy** → 再点 **Edit code**。
3. 清空默认代码，把本目录 [worker.js](./worker.js) 的内容完整粘贴进去 → 点 **Deploy**。

## 2. 设置密钥 `RELAY_SECRET`

1. 进入该 Worker → **Settings** → **Variables and Secrets**。
2. 点 **Add** → 类型选 **Secret**：
   - Variable name：`RELAY_SECRET`
   - Value：生成一串长随机字符（如 `openssl rand -hex 24`）
3. 保存部署。

## 3. 绑定自定义域名

1. 进入该 Worker → **Settings** → **Domains & Routes** → **Add** → **Custom Domain**。
2. 填入你的子域名，例如 `relay.yourdomain.com`（DNS 需在 Cloudflare 上）。
3. 等待 SSL 自动生效后，浏览器打开 `https://relay.yourdomain.com/health`，返回 `{"ok":true,"service":"rss-cf-relay"}` 即成功！

## 4. 在 1Panel `rss-reader` 容器中启用

在 1Panel → **容器 → 编排 → rss-reader** 的 `environment:` 中添加以下变量并重启编排：

```yaml
    environment:
      - APP_TOKEN=你的登录密码
      - RELAY_URL=https://relay.yourdomain.com/fetch
      - RELAY_SECRET=与上方一致的密钥
```

## 5. 针对海外源开启「走海外代理/中继」

1. 打开 `rss-reader` → **订阅源**。
2. 找到失败的海外源（例如 `feeds.feedburner.com/ruanyifeng`、`hlj.fun/feed`）。
3. 长按该订阅源 → **「编辑」** → 打开 **「走海外代理/中继」** 开关并保存 → 回到列表点 **「刷新」** 即可通过 Cloudflare 节点拉取！
4. 另外：如果某张海外图片国内 VPS `/img` 直拉超时，服务端也会自动用这个中继兜底拉取一次。
