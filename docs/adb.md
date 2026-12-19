# 从电脑用 ADB 操作电视

下载 [CLI](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-CLI-1.20.0.zip) 并在解压后的 `CoolTV` 目录打开终端。需要 Node.js 22+、Android SDK Platform-Tools，以及支持 Agent v1 的 CoolTV。电视需已授权这台电脑进行 ADB 调试。先找出目标序列号，再用它查询状态和图库。

若使用自有签名和自定义应用 ID，先按[构建指南](build.md)指定进程环境和 `--package`，核对同一台电视上的目标安装。

```powershell
node tools/cooltv.mjs tv devices --json
node tools/cooltv.mjs tv status --serial TV_SERIAL --json
node tools/cooltv.mjs tv dock --serial TV_SERIAL --json
node tools/cooltv.mjs tv list --serial TV_SERIAL --json
```

`devices` 显示本机 ADB 服务看到的设备。其余命令须明确指定 `--serial`，并选择状态为 `device` 的电视。默认使用 PATH 中的 `adb`、本机 ADB 端口 `5037` 和正式包 `io.github.logres.cooltv`。可分别通过 `--adb`、`--adb-server-port` 和 `--package io.github.logres.cooltv.debug` 选择本机的其他配置。

`tv dock` 从后台读取最多四个应用位，依次返回显示名、包名和入选原因。`pinned` 对应固定项，`recent` 是从 CoolTV 打开的应用，`fallback` 是手排或配置补位。CLI 也能识别 1.2 设备返回的 `star`。命令不会启动应用，也不需要系统使用记录权限。

## 查看和选择图标

1.7 起仅支持单库生效。可在后台读主用库，或传 `--app` 查询某个已安装应用。`--package` 始终指 CoolTV 自己的安装包。下例中，读取和预演都不会切换图标。

```sh
node tools/cooltv.mjs tv icons --serial TV_SERIAL --json
node tools/cooltv.mjs tv icons --app org.videolan.vlc --serial TV_SERIAL --json
node tools/cooltv.mjs tv icons --source builtin --serial TV_SERIAL --json
node tools/cooltv.mjs tv icons --source original --serial TV_SERIAL --json
```

从 `libraries` 查看每个库的 `id`、`name`、`count`、`active` 和 `updatable`。从 `available` 复制一个库 ID，传给 `--source`，核对后加 `--apply`。`selected` 是主用库。`--app` 仅供查询，`effective` 表示某应用匹配的来源。主用库缺少图标时回退到应用原图。默认是 `original`，`builtin` 对应「CoolTV 内置」，`oss` 是首个已授权桶下的 `_icons.v1.json`。以 `https@` 开头的 ID 对应单独的链接，按完整 ID 选择。详见[图标库](sharing.md)。

### 订阅一个图标链接

从 1.8 起，指定 `--icons` 后直接读取 `.coolicons` 或 v1 `.json`。可选 `--source oss` 把公开链接归入 OSS。必须使用无账号、无查询参数的 HTTPS 最终地址。下列写操作先预演，再按需加 `--apply`。

```sh
node tools/cooltv.mjs tv subscribe https://example.org/pixel.coolicons --icons --serial TV_SERIAL
node tools/cooltv.mjs tv status --serial TV_SERIAL --json
node tools/cooltv.mjs tv icons --serial TV_SERIAL --json
node tools/cooltv.mjs tv unsubscribe icons --scope SCOPE --serial TV_SERIAL
```

`status.iconSubscriptions` 列出链接的名称、主机名、`scope` 和缓存状态。退订时使用对应的 64 位 `scope`。可用缓存转为本地副本，保留用户的主用选择。`unsubscribe https` 只处理壁纸。单独更新一套图标时也可在电视进入该库按「更新」。

## 从已配对的 OSS 取资源

CoolTV 1.6 起可指定 `icons` 或 `wallpapers`。单库更新需要 1.7。下列命令默认预演，执行时追加 `--apply`。无需把设备密钥交给 Agent。

```sh
node tools/cooltv.mjs tv oss icons --mode once --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss icons --mode update --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss icons --mode update --library oss:墨线 --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss icons --mode sync --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss wallpapers --mode pause --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss wallpapers --mode once --serial TV_SERIAL --json
```

| 模式 | 图标 | 壁纸 |
| --- | --- | --- |
| `once` | 另存为本地包，已有包时须明确加 `--replace` | 按当前仓库更新离线图库，复用已下载文件 |
| `update` | 立即刷新已授权桶内的全部图标库或指定库，保留自动更新开关 | 用 `tv refresh` |
| `sync` | 启用图标自动更新并立即检查 | 启用持续同步并立即检查 |
| `pause` | 暂停自动更新，保留缓存和当前选择 | 停止自动更新，保留现有内容 |

`once` 保留此前的订阅开关。图标可用 `--library` 指定 OSS 库，省略时取首个已授权桶的 `_icons.v1.json`。壁纸的 `sync` 和 `pause` 作用于全部已授权桶。图标的 `sync` 和 `pause` 使用全局自动更新开关，也影响 HTTPS 图标后续的自动更新。若只调一个桶的壁纸开关，在电视「图库 → 来源」操作。

`tv status --json` 的 `ossWallpapers` 和 `httpsSync` 表示该类至少有一条自动更新，`ossIcons` 表示已配置带凭证的桶且开启图标同步。`iconFeeds` 是图标链接数，`iconSync` 表示有图标来源且已启用自动更新。`scheduled` 列出是否已安排后台检查，`intervalMinutes` 为申请的分钟数。`ossChecked`、`iconsChecked` 是主私有仓库壁纸和图标库最近一次全量检查成功的 Unix 毫秒时间，零表示尚无记录。`iconsFailed` 表示上一次图标检查失败。

## 安装与首次打开

已安装时跳过安装命令。`open` 会把 CoolTV 切到前台，不会修改系统默认桌面。已打开过的电视通常可以保持当前画面直接导入。新安装后 Android 可能暂不调度后台任务。若错误含有 `"next":"open"`，先确认可以切屏，打开一次再按下方的令牌恢复。

```sh
adb -s TV_SERIAL install -r CoolTV-1.2.0.apk
node tools/cooltv.mjs tv open --serial TV_SERIAL --apply --json
```

电视通过受 `android.permission.DUMP` 保护的显式广播接收应用命令。无需 root、辅助功能或打开应用网络端口。ADB 本身能控制设备，只授权可信电脑，用完后可关闭调试。[Android ADB 指南](https://developer.android.com/tools/adb)

## 导入本机图库

1.7 把每个本地图集独立编组。以文件名或文件夹名为默认名称，预演的 `request.name` 给出实际名称。`--name` 可指定 1 到 32 个字符，首字为中英文或数字，后续可含空格、下划线和短横线，末尾不可为空格。同名图集增量导入，同名图标包完整替换。已有无名导入保留在「本地导入」一组。

`push` 接受 [v1 图库](formats.md) 的根目录或 `tv/live`。先看预演，确认文件和大小，再加 `--apply`。预演只读取本机文件。目录发送只包含作品清单和清单明确列出、仍在订阅的媒体。图标用独立的 `.coolicons` 发送。重复推送同一套文件会再次传输，但电视可复用本地已有内容。新导入不会因本批省略某件作品而移除已经导入的本地副本。

```powershell
node tools/cooltv.mjs tv push './我的图库' --name 群像 --serial TV_SERIAL --json
node tools/cooltv.mjs tv push './我的图库' --name 群像 --serial TV_SERIAL --apply --json
```

工具为这次传输创建独立目录 `/sdcard/Android/data/<包名>/files/.cooltv-inbox/<令牌>/tv/live/`。二进制文件先用 `adb push` 传到随机暂存的兄弟目录，校验 SHA-256 后以无覆盖方式放入正式传输目录，再请电视导入。任务完成且没有跳过时，逐个删除本批摘要匹配的传输文件和已经空出的子目录。普通 `files/inbox` 和其他令牌的目录继续独立使用。

## 刷新订阅与选择壁纸

`refresh` 默认刷新已连接的 OSS 和 HTTPS。`--source oss` 只检查已授权的桶，图标跟随自动更新开关。`--source https` 检查全部公开壁纸与图标链接，含归入 OSS 的公开链接。`use` 可使用 `list` 中的作品 ID、来源和版本 ID。省略版本时沿用电视的首选规则。`preset` 选择编号为 1–5 的预设。写入命令均可去掉 `--apply` 预演。

```powershell
node tools/cooltv.mjs tv refresh --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv use star-watch --variant motion --source local --serial TV_SERIAL --apply
node tools/cooltv.mjs tv preset 2 --serial TV_SERIAL --apply
```

尚未配对时，可用 `java tools/PairTv.java --help` 查看一次性配对命令。`status` 会显示配对和任务状态、已有编号预设的名称与条目数，以及当前选择。`use` 会切到固定模式，`preset` 只启用电视上已经编辑好的非空预设。`list --json` 返回含 `source`、`id` 和 `variant` 的完整版本列表。

## 独立资源包和 HTTPS

以下示例以 1.8 为准。示例地址须替换为自己的[静态站点](sharing.md)。

```sh
node tools/cooltv.mjs tv push ./Travel.cooltv --serial TV_SERIAL --apply
node tools/cooltv.mjs tv push ./Icons.coolicons --serial TV_SERIAL --apply
node tools/cooltv.mjs tv subscribe https://example.org/art/ --serial TV_SERIAL --apply
node tools/cooltv.mjs tv refresh --source https --serial TV_SERIAL --apply
node tools/cooltv.mjs tv unsubscribe https --scope SCOPE --serial TV_SERIAL --apply
```

`status --json` 的 `privateBuckets` 是私有桶数量。`httpsFeeds` 列出公开地址的主机名、`scope` 和更新开关。上例将 `SCOPE` 替换为实际编号，多地址时必须指定。公开 OSS 走同样的 HTTPS 接口，自定义域名可在 `tv subscribe` 后加 `--source oss` 归入 OSS。停止订阅后保留缓存和已有私有配对。

`tv list --json` 返回命名图集的 `kit`。`tv use` 支持 `--source local|oss|https`，同类来源 ID 冲突时再复制对应 `scope` 给 `--scope`。公开 OSS 链接的传输来源是 `https`。

## 查询或恢复任务

`push`、`subscribe`、`unsubscribe icons`、`oss` 和 `refresh` 会等待电视完成任务。默认等待 120 秒，`--timeout <秒>` 支持 1–3600 秒。超时时电视可能仍在处理，使用命令返回的令牌查询。

```powershell
node tools/cooltv.mjs tv result TOKEN --serial TV_SERIAL --json
node tools/cooltv.mjs tv push './我的图库' --token TOKEN --serial TV_SERIAL --apply --json
```

电视保留最近 32 条回执。导入任务提交后，令牌绑定本批清单和媒体的内容摘要。传输中断时，用同一份图库和原令牌重发。已完整写入且摘要一致的文件会复用，也能借令牌查询已提交任务或补做清理。ADB 断开时可能留下未完成的随机暂存目录，这些目录在令牌目录之外，同令牌重发时会另建暂存目录。如果正式传输目录内的文件校验失败、电视拒绝旧令牌，或任务已经失败，核对错误后用新令牌重新开始。保留的旧目录可在电视文件系统中单独检查。

命令正常返回时读取标准输出 JSON。失败时检查退出码和标准错误，长任务错误可携带 `token`。`result` 成功时返回 `queued`、`running` 或 `done`，导入任务还提供 `added`、`updated`、`reused` 和 `skipped`。跳过了媒体时，命令以非零状态退出并保留传输目录，`--json` 同时报告计数与错误。无需连接电视即可运行 `node --test tools/tv.test.mjs` 验证 CLI 的设备请求、传输和重试流程。

## 壁纸存储

在「桌面设置 → 存储空间」查看壁纸文件、缩略图及可提前清理的退订文件。退订从电视确认变更时起计时，满 7 天后由本地任务回收。期间重新订阅会取消回收。当前显示、固定槽位、返回位置和所有预设引用的文件受保护。本地导入和旧版复用的原件不参与自动清理。缩略图单独按容量淘汰。关闭自动同步不会触发退订。

使用 CLI 时先查询清单，再按需确认提前清理。清单变化时须重新查询。操作只涉及电视上的订阅副本，云端文件不变。

```sh
node tools/cooltv.mjs tv storage --serial TV_SERIAL --json
node tools/cooltv.mjs tv cleanup FINGERPRINT --serial TV_SERIAL --apply
```
