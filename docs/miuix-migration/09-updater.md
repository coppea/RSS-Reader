# 09 更新器（版本与更新）

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B2/B4/B5 已迁移（输入框；列表行/按钮/行尾值；返回键与页面骨架）；更新逻辑冻结；B7 完成（mochi 依赖已清零）

## 1. 入口

- 设置首页 → 关于 → `版本与更新`（`SettingsScreen.kt:274`）→ `AppRoute.UpdateSettings`（`RssReaderApp.kt:304-311`）→ `UpdateSettingsScreen.kt:27`。
- 逻辑：`feature/update/AppUpdater.kt:54`（`check()` `:74`、`startDownload()` `:96`、伴生解析/校验 `:169-224`）；装配 `AppContainer.kt:90-96`（版本号取自 `PackageManager`，`tag = "V" + versionName`，`versionCode`）。

## 2. 用户可见行为与状态

- 版本信息区块：`当前版本`（当前 tag）+ 仓库 `coppea/RSS-Reader`（`UpdateSettingsScreen.kt:69-72`）。
- **检查更新**（`:78`）→ `Checking`「正在检查更新…」；`UpdatePhase` 五态（`AppUpdater.kt:39-47`）对应文案：
  - `Latest` →「已是最新版 {tag}」（`:89`）
  - `Dev`（本地版本号解析不出 / 测试版）→「当前为测试版 / 远端最新 {remoteTag}」（`:92`）
  - `Available` →「发现新版本 {tag}」+「安装包 {大小}」+ 按钮「下载」、「在浏览器打开 Releases」（`:96-100`）
  - `Started` →「已开始下载 {tag}」+「完成后在通知栏点下载完成通知安装」（`:104-105`）
  - `Failed` →「可重新检查，或用浏览器打开 Releases」（`:109`）
- **下载**（`startDownload(available, proxyPrefix)`）：用系统 `DownloadManager.enqueue`——标题 `rss-reader {tag}`、描述 `RSS Reader 新版本安装包`、`VISIBILITY_VISIBLE_NOTIFY_COMPLETED`、`setAllowedOverRoaming(false)`；**不指定写入路径**（系统共享下载缓存，完成点通知安装）；`startedTag` 防同一版本重复提示；`DownloadManager` 缺失 → `IOException("系统下载服务不可用")` → `Failed`。
- **下载线路**（`:115-119`）：输入「下载代理前缀」（占位说明：可填 GitHub 代理前缀如 `https://gh-proxy.com/`，留空直连；仅影响安装包下载，检查更新始终直连 GitHub API）+「保存代理前缀」→ 校验失败「代理前缀地址格式无效 / 代理前缀无效 / 更新线路配置有误」；成功「已保存代理前缀」（`:136`）→ `store.updatePrefs { updateProxyCustomUrl = … }`。
- 「在浏览器打开 Releases」失败 →「无法打开浏览器」（`:61`）。
- 检查更新是**手动触发**（不自动、不节流）；下载完成不自动安装（用户点通知）。

## 3. 数据与副作用

- `AppUpdater.phase: StateFlow<UpdatePhase>`（`:70`）；OkHttp 超时 8s/8s/12s（`:60-64`）。
- 纯函数（可单测）：`parseLatestRelease(raw)`（`:169`）、`tagToBuild(tag)`（`:181`）、`localBuild(versionCode, versionTag)`（`:189`）、`downloadUrlFor(tag)`（`:197`）、`normalizeProxyPrefix(raw)`（`:203`）、`applyProxyPrefix(targetUrl, proxyPrefix)`（`:221`）。
- 持久化：仅 `update_proxy_custom_url`（prefs 键见 `RssStore.kt:1637`，`ReaderPrefs.updateProxyCustomUrl`）。
- 无应用内下载状态机 / 进度轮询 / 自校验（B1 简化版已删）。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `UpdateSettingsScreen.kt` | `MochiBackButton`、`MochiListSection`、`MochiListRow`、`MochiListButton`、`MochiListTextFieldRow`、`MochiListTrailingValue`、`MochiToastState` | B2/B4/B5 |
| `AppContainer.kt` / `MainActivity.kt` | 无（AppContainer 无 Mochi；MainActivity 仅 `mochiEnableEdgeToEdge`） | B7 |

## 5. 验收项

**单测（已有，须保持绿）**
- `AppUpdaterTest`（5 条）：`parsesReleaseTagsAndBuildNumbers`、`buildsDownloadUrlsAndAppliesProxyPrefix`、`normalizesProxyPrefix`、`parsesLatestReleaseJson`、`fallsBackToKnownAssetUrlWhenAssetMissing`。

**真机手工（K90）**
- 进入页面显示当前版本与仓库；点「检查更新」走完五态（可断网触发 `Failed`、可用当前版本触发 `Latest`）。
- 有新版本时显示大小与两个按钮；点「下载」出现「已开始下载」与通知栏进度；完成后从通知安装。
- 代理前缀：非法输入有对应错误文案；保存成功后重启仍生效；留空=直连。
- 「在浏览器打开 Releases」正常打开（无浏览器时 toast「无法打开浏览器」）。

**迁移期不可改变的行为约束**
- `AppUpdater` 全部逻辑与纯函数不动；`UpdatePhase` 五态语义、`startedTag` 去重、超时配置不变。
- 「检查更新手动、下载后不自动装、不写公共 Download 目录、不申请存储权限」的产品边界不变。
- 文案与「下载线路」说明逐字保留（它解释了「检查直连 / 下载可代理」的区别）。
