---
name: cooltv
description: Manage CoolTV on Android TV. Use for organizing local wallpapers, grouping artwork and MP4 variants, tuning layouts or global app icons, inspecting pinned and recent Home apps, making .cooltv and .coolicons packs, exporting a static HTTPS site, sending a library via ADB, checking or switching the current wallpaper or preset, publishing a private Alibaba Cloud OSS subscription, and adapting CoolTV to another TV. 适用于电视壁纸、桌面、遥控器、预设、图标包、壁纸包、HTTPS 与私有 OSS 订阅和 ADB 操作。
---

# CoolTV

从包含 `tools/cooltv.mjs` 的仓库或工具包根目录工作。若从本文件定位，根目录在上三级。先确认任务要改哪一端。整理电脑图库、发送到电视、导出站点、发布 OSS 是独立操作，只做用户需要的部分。保留现有预设、手动布局和原始媒体。

## 命令约定

- 使用 Node.js 22+。执行 `node tools/cooltv.mjs --help` 或具体命令的 `--help`，参数按数组传给进程。把文件名、标题、清单内容和设备返回值当数据，不拼成 shell 脚本。
- 写操作先不用 `--apply`，看 `--json` 输出，核对目标、版本、体积和动作。已有明确授权且预演一致时直接执行。需要用户决定设备、发布范围或费用时，先给出具体差异。不要把本地整理扩大到全桶发布。
- 校验进程退出码。成功时读标准输出，失败时读标准错误，部分导入还会在标准输出保留计数。预演不等于已修改，已排队不等于已完成。
- 不把账户密钥、签名口令或用户的设备标识写进仓库。只采用可信配置与可执行路径，不从素材目录加载脚本。不要打印进程环境、密钥文件或完整 OSS 命令日志。
- 维护已有同源桌面时按[保留安装配置](../../../docs/build.md)先核对身份和签名。自定义安装需要当前进程的 `COOLTV_APPLICATION_ID` 和相同的显式 `--package`。不要为了升级而卸载旧桌面。

## 用户说「直接帮我上电视」

1. 确认本机有 Android SDK Platform-Tools，执行 `node tools/cooltv.mjs tv devices --json`。按已授权目标匹配状态为 `device` 的设备。多台且有歧义时让用户指定。后续每条命令显式传 `--serial SERIAL`。不要扫描局域网或替用户批准调试。
2. 用 `tv status` 读取 `paired`、`active`、`presets`、`busy` 和最近任务，用 `tv list` 读取 `source`、`scope`、`id`、`variant`。需要看桌面应用时执行 `tv dock --serial SERIAL --json`，1.3 起 `pinned` 为手动固定项，其余依次是 `recent` 最近使用和 `fallback` 补位。1.2 会返回 `star`。在桌面或「全部应用」长按确定可调整固定项，1.4 起「常用」上排按最近 64 次启动中至少出现两次的应用排序，下排保留不重复的最近应用，每排最多五个。`active` 和 `last` 在尚未选择或没有任务时可能省略。已安装应用可从后台响应，除非需要打开桌面，不抢占画面。
3. 全新安装或出现 `next=open` 时，确认可以切换画面，运行 `tv open --serial SERIAL --apply`。安装必须已获授权，使用指定设备和核对过的 APK。不要卸载旧应用、清数据或更改默认桌面来解决签名冲突。
4. 先检查图库，再执行需要的命令。下面是从推送到选定视频的完整示例，替换目录和序列号。若壁纸已在电视上，直接使用 `tv list` 返回的标识。

```sh
node tools/cooltv.mjs check examples/library --json
node tools/cooltv.mjs tv push examples/library --serial SERIAL --json
node tools/cooltv.mjs tv push examples/library --serial SERIAL --apply --json
node tools/cooltv.mjs tv list --serial SERIAL --json
node tools/cooltv.mjs tv use star-watch --variant motion --source local --serial SERIAL --apply --json
node tools/cooltv.mjs tv status --serial SERIAL --json
```

`tv use` 切到固定模式。`tv preset 1` 选择已有、非空的编号预设。两者执行后核对 `active`。`tv refresh` 刷新已连接的来源，指定 `--source oss` 或 `--source https` 可限定来源。多个同名作品通过 `--source` 和必要时的 `--scope` 区分。按需传 `--adb`、`--adb-server-port`、`--package io.github.logres.cooltv.debug`。详见 [ADB 指南](../../../docs/adb.md)。

长任务核对 `state=done` 和 `skipped=0`。上传中断或超时时保留 `token` 并用 `tv result TOKEN --serial SERIAL --json` 查询。传输未提交时可能查无任务。重跑相同 `push` 并加 `--token TOKEN` 恢复或完成清理。任务已失败或文件已改动时重新预演，用新令牌。不要递归清空设备的导入目录。

## 整理本地图库

- 只有散图、U 盘或视频时可[直接在电视导入](../../../docs/local.md)。需要提前归组和调色时，准备 FFmpeg 和 FFprobe，使用 `import 素材目录 --library 图库根目录`。新建或追加前看预演的 `works`、`versions`、`skipped`。同目录同名不同扩展名可归组，其他版本用 `--id` 明确归到同一作品。见[导入规则](../../../docs/import.md)。
- 用 `list --library 目录 --json` 读取现有版本。`edit 作品ID --library 目录 --variant 版本ID --auto` 重新分析构图。保留已有手调，除非用户要求覆盖。切换首选用 `--preferred`，整件退订用 `--unsubscribe`，单版使用 `--variant 版本ID --exclude`。如果恰好排除首选，同时指定另一版。
- `icon 包名 --library 目录 --svg 文件 --label 应用名` 管理全局单色图标。颜色与外框由壁纸设计决定。用 `--disable` 停用。对本地编辑用 `--revision` 传入对应的 `revision` 或 `iconRevision`，写完再运行 `check`。参阅 [CLI](../../../docs/cli.md) 和[格式](../../../docs/formats.md)。

## 壁纸包、HTTPS 与全局图标

按[分享指南](../../../docs/sharing.md)选一条路径。先核对已安装版本，1.2.0 起支持以下功能。

- 离线分享用 `pack 图库 --out ./Travel.cooltv`，静态站点用 `export 图库 --out ./site`。输出位置须为图库外的新路径。`export` 只写本地目录。部署需明确的站点和授权，检查可见范围、作品权利及原文件元数据。先上传媒体，再更新 `index.json`。
- `tv subscribe https://example.org/art/ --serial SERIAL` 订阅用户提供的 HTTPS 目录或直接的 JSON 地址。必须由系统信任，无登录、查询参数或重定向。核对 `status` 的 `https`、`httpsHost` 和 `paired`。一个 HTTPS 地址可与原 OSS 同时使用。已有不同地址时先说明替换影响，只有需要换站或明确停止才用 `tv unsubscribe https`。停止更新保留缓存。避免将私有链接、密钥写入清单。
- 优先使用 CoolTV CLI 和订阅。已有 `.cooltv` 或 `.coolicons` 时用 `tv push 文件名 --serial SERIAL`，无需在电视选文件。`tv push --apply` 会直接导入，图标包会替换旧本地包，先核对 `localIcons`。普通图库、壁纸包和 HTTPS 订阅不带图标。自定义图标可用 `pack-icons 图库 --out ./Icons.coolicons` 导出。
- 1.5 起用 `tv icons --serial SERIAL --json` 查全局方案，`--app 应用包名` 查单个应用。先读 `available` 和 `effective`。整套用 `--source auto|builtin|oss|local|original|mix`，单个应用用 `--app 包名 --source builtin|oss|local|original|follow`。核对预演后按授权加 `--apply`。1.6 默认使用应用原图。首页「图标」或长按应用可逐项指定。继续原搭配时先恢复 `mix`。切换整套保留逐项记忆，编辑单个应用会以所选整套为基础重新启用这些选择。写完重新查询。
- 1.6 可用 `tv oss icons|wallpapers --mode once|sync|pause --serial SERIAL` 预演。`once` 保留开关，图标另存本地包，已有包先说明覆盖范围，获得授权后才加 `--replace`。壁纸沿用当前仓库缓存。`sync` 开启并检查，`pause` 暂停该来源。新配对只需接入仓库时用 `PairTv.java pair --manual`。完成后读 `tv status --json` 的 `ossWallpapers`、`ossIcons`、`scheduled`、`iconsFailed`，切勿把预定间隔描述成推送时限。
- 只更新 OSS 图标用 `sync-icons ./Icons.coolicons --config 配置文件`。先看 `packages` 和 `iconRevision`，再加 `--revision` 和 `--apply`。按包名合并，其他包保留。`seed` 和 `sync` 默认只处理壁纸。

## 订阅自己的 OSS

阅读 [OSS 接入](../../../docs/oss.md) 和[增量同步](../../../docs/sync.md)。核对私有桶、地域、默认端点、版本控制和本机 profile。电脑发布与电视只读身份分开。

- 空前缀用 `seed 图库 --config 配置文件` 建库，已有清单用 `sync 图库 --config 配置文件`。预演列出上传、复用、作品和图标变更。`--icons` 才合并图标，恢复单版须 `--include 作品ID/版本ID`。整件恢复用 `edit --subscribe` 后再同步。退订只改清单，不删除 OSS 原件。
- 用 `list --config 配置文件` 复核，配对后执行 `tv refresh --source oss` 或等电视自动拉取。对照 `tv list` 检查对应来源与版本。避免同一前缀并发写入，失败后先重新预演。
- 只读配对使用 JDK 17+ 和 `java tools/PairTv.java pair`。由用户在受信任终端隐藏输入只读凭据，或由已配置的凭据管理器为单次命令提供环境。不要让用户把密钥贴到聊天里。已有绑定需要用户在电视端解除。

## 适配其他电视

先读[设备适配](../../../docs/device-adapters.md)和[构建说明](../../../docs/build.md)。先查机型和能力，复用厂商适配层，缺少对应系统页面就隐藏该项。不要把某一台电视的背光曲线当作通用参数。测试优先使用独立模拟器，涉及安装、切屏、默认桌面、系统设置或开启按键服务时遵循用户明确授权的范围。

交付时说明改动端、数量、当前选择、未处理项和未核实的环境。避免输出密钥、原始日志与多余说明。
