# 从电脑用 ADB 操作电视

需要 Node.js 22+、Android SDK Platform-Tools，以及支持 Agent v1 的 CoolTV。电视需已授权这台电脑进行 ADB 调试。先找出目标序列号，再用它查询状态和图库。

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

1.5 起可后台读取整套选择，或传 `--app` 查询某个已安装应用。`--package` 始终指 CoolTV 自己的安装包。下例中，读取和预演都不会切换图标。

```sh
node tools/cooltv.mjs tv icons --serial TV_SERIAL --json
node tools/cooltv.mjs tv icons --app org.videolan.vlc --serial TV_SERIAL --json
node tools/cooltv.mjs tv icons --source builtin --serial TV_SERIAL --json
node tools/cooltv.mjs tv icons --app org.videolan.vlc --source original --serial TV_SERIAL --json
```

查看 `available` 后按需要给其中一条选择命令加 `--apply`。整套可选 `auto`、`builtin`、`oss`、`local`、`original` 和已保存的 `mix`。逐个应用可选现有来源或 `follow`。`selected` 是保存的选择，`effective` 是实际匹配到的来源。`saved` 为本机记住的逐应用选择数。见[图标搭配](sharing.md)。

## 从已配对的 OSS 取资源

CoolTV 1.6 起可指定 `icons` 或 `wallpapers`。下列命令默认预演，执行时追加 `--apply`。无需把设备密钥交给 Agent。

```sh
node tools/cooltv.mjs tv oss icons --mode once --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss icons --mode sync --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss wallpapers --mode pause --serial TV_SERIAL --json
node tools/cooltv.mjs tv oss wallpapers --mode once --serial TV_SERIAL --json
```

| 模式 | 图标 | 壁纸 |
| --- | --- | --- |
| `once` | 另存为本地包，已有包时须明确加 `--replace` | 按当前仓库更新离线图库，复用已下载文件 |
| `sync` | 启用 OSS 图标并立即检查 | 启用持续同步并立即检查 |
| `pause` | 暂停并停用 OSS 图标来源 | 停止自动更新，保留现有内容 |

`once` 保留此前的订阅开关。仅希望手动导入时，初次配对加 `--manual` 或暂停对应订阅。图标来源通过 `tv icons` 选择。已选某来源的应用会显示这个来源的新版本。

`tv status --json` 的 `ossWallpapers`、`ossIcons`、`httpsSync` 分别表示三个开关。`scheduled` 列出是否已安排后台检查，`intervalMinutes` 为申请的分钟数。`ossChecked`、`iconsChecked` 是壁纸和图标最近一次检查成功的 Unix 毫秒时间，零表示尚无记录。`iconsFailed` 表示上一次图标检查失败。

## 安装与首次打开

已安装时跳过安装命令。`open` 会把 CoolTV 切到前台，不会修改系统默认桌面。已打开过的电视通常可以保持当前画面直接导入。新安装后 Android 可能暂不调度后台任务。若错误含有 `"next":"open"`，先确认可以切屏，打开一次再按下方的令牌恢复。

```sh
adb -s TV_SERIAL install -r CoolTV-1.2.0.apk
node tools/cooltv.mjs tv open --serial TV_SERIAL --apply --json
```

电视通过受 `android.permission.DUMP` 保护的显式广播接收应用命令。无需 root、辅助功能或打开应用网络端口。ADB 本身能控制设备，只授权可信电脑，用完后可关闭调试。[Android ADB 指南](https://developer.android.com/tools/adb)

## 导入本机图库

`push` 接受 [v1 图库](formats.md) 的根目录或 `tv/live`。先看预演，确认文件和大小，再加 `--apply`。预演只读取本机文件。目录发送只包含作品清单和清单明确列出、仍在订阅的媒体。图标用独立的 `.coolicons` 发送。重复推送同一套文件会再次传输，但电视可复用本地已有内容。新导入不会因本批省略某件作品而移除已经导入的本地副本。

```powershell
node tools/cooltv.mjs tv push './我的图库' --serial TV_SERIAL --json
node tools/cooltv.mjs tv push './我的图库' --serial TV_SERIAL --apply --json
```

工具为这次传输创建独立目录 `/sdcard/Android/data/<包名>/files/.cooltv-inbox/<令牌>/tv/live/`。二进制文件先用 `adb push` 传到随机暂存的兄弟目录，校验 SHA-256 后以无覆盖方式放入正式传输目录，再请电视导入。任务完成且没有跳过时，逐个删除本批摘要匹配的传输文件和已经空出的子目录。普通 `files/inbox` 和其他令牌的目录继续独立使用。

## 刷新订阅与选择壁纸

`refresh` 默认刷新已连接的 OSS 和 HTTPS。指定 `--source oss` 或 `--source https` 只更新其一。`use` 可使用 `list` 中的作品 ID、来源和版本 ID。省略版本时沿用电视的首选规则。`preset` 选择编号为 1–5 的预设。写入命令均可去掉 `--apply` 预演。

```powershell
node tools/cooltv.mjs tv refresh --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv use star-watch --variant motion --source local --serial TV_SERIAL --apply
node tools/cooltv.mjs tv preset 2 --serial TV_SERIAL --apply
```

尚未配对时，可用 `java tools/PairTv.java --help` 查看一次性配对命令。`status` 会显示配对和任务状态、已有编号预设的名称与条目数，以及当前选择。`use` 会切到固定模式，`preset` 只启用电视上已经编辑好的非空预设。`list --json` 返回含 `source`、`id` 和 `variant` 的完整版本列表。

## 独立资源包和 HTTPS

以下命令适用于 1.2.0 起的电视端。每行可独立使用。示例地址须替换为自己的[静态站点](sharing.md)。

```sh
node tools/cooltv.mjs tv push ./Travel.cooltv --serial TV_SERIAL --apply
node tools/cooltv.mjs tv push ./Icons.coolicons --serial TV_SERIAL --apply
node tools/cooltv.mjs tv subscribe https://example.org/art/ --serial TV_SERIAL --apply
node tools/cooltv.mjs tv refresh --source https --serial TV_SERIAL --apply
node tools/cooltv.mjs tv unsubscribe https --serial TV_SERIAL --apply
```

`status --json` 的 `paired` 表示私有 OSS，`https` 和 `httpsHost` 表示普通订阅。`localIcons` 为本地启用数量，`ossIcons` 为是否启用已配对的 OSS 图标。查询只显示站点主机名。`tv use` 的 `--source` 支持 `local`、`oss` 和 `https`。同类来源的 ID 冲突时，把 `tv list --json` 返回的 `scope` 原样传给 `--scope`。停止 HTTPS 订阅后，缓存和原有配对都保留。

## 查询或恢复任务

`push`、`subscribe` 和 `refresh` 会等待电视完成任务。默认等待 120 秒，`--timeout <秒>` 支持 1–3600 秒。超时时电视可能仍在处理，使用命令返回的令牌查询。

```powershell
node tools/cooltv.mjs tv result TOKEN --serial TV_SERIAL --json
node tools/cooltv.mjs tv push './我的图库' --token TOKEN --serial TV_SERIAL --apply --json
```

电视保留最近 32 条回执。导入任务提交后，令牌绑定本批清单和媒体的内容摘要。传输中断时，用同一份图库和原令牌重发。已完整写入且摘要一致的文件会复用，也能借令牌查询已提交任务或补做清理。ADB 断开时可能留下未完成的随机暂存目录，这些目录在令牌目录之外，同令牌重发时会另建暂存目录。如果正式传输目录内的文件校验失败、电视拒绝旧令牌，或任务已经失败，核对错误后用新令牌重新开始。保留的旧目录可在电视文件系统中单独检查。

命令正常返回时读取标准输出 JSON。失败时检查退出码和标准错误，长任务错误可携带 `token`。`result` 成功时返回 `queued`、`running` 或 `done`，导入任务还提供 `added`、`updated`、`reused` 和 `skipped`。跳过了媒体时，命令以非零状态退出并保留传输目录，`--json` 同时报告计数与错误。无需连接电视即可运行 `node --test tools/tv.test.mjs` 验证 CLI 的设备请求、传输和重试流程。
