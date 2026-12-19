# 分享壁纸和图标

有文件就用壁纸包，想让多台电视跟着更新就用 HTTPS。两种方式都能保留标题、版本、首选项和推荐布局，电视上的手动调整始终留在本机。自己的私有图库可继续使用 [OSS](oss.md)。

| 拿到什么 | 在电视上怎么用 |
| --- | --- |
| [远行壁纸包](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Samples.cooltv) | 用 `tv push CoolTV-Samples.cooltv --name 远行` 导入到本地图集 |
| HTTPS 目录地址 | 「壁纸 → 图库 → 来源 → HTTPS 订阅 → 添加链接」 |
| [像素图标包](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Icons.coolicons) | 用 `tv push CoolTV-Icons.coolicons --name 像素` 导入十枚图标 |
| [示例站点](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Website.zip) | 在电脑解压，部署到自己控制的 HTTPS 站点，把地址交给电视 |

表中命令需补充 `--serial TV_SERIAL`，加上 `--apply` 后执行。空图库直接从「壁纸」进入来源。没有文件选择器的电视可以用 [ADB](adb.md) 发送资源包。壁纸和图标各自单独导入，换壁纸时沿用全局图标。

## 做一份可离线使用的壁纸包

需要 Node.js 22 或更高版本。在工具包的 `CoolTV` 根目录执行。下面用内附图库演示，换成你自己[整理好的图库](import.md)也可以。

```sh
node tools/cooltv.mjs pack examples/library --out ./Travel.cooltv
node tools/cooltv.mjs pack examples/library --out ./Travel.cooltv --apply
```

复制这一个文件到 U 盘，或运行下面的命令。导入成功后可以移走原包。重复导入会新增或更新同一作品的版本，本批省略的旧版本仍保留。

```sh
node tools/cooltv.mjs tv push ./Travel.cooltv --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv list --serial TV_SERIAL --json
```

## 把同一份图库发布为 HTTPS 订阅

```sh
node tools/cooltv.mjs export examples/library --out ./site
node tools/cooltv.mjs export examples/library --out ./site --apply
```

1. 检查 `site/index.json` 和 `site/works/`。只发布自己有权分享的内容。导出会筛掉退订版本和本地来源字段，媒体原字节保留，发布前检查照片定位等元数据。
2. 把 `site` 的内容按原路径部署到静态服务器。例如首页为 `https://example.org/art/index.json`，第一张图片应在 `https://example.org/art/works/coastal-light/original.jpg`。用可直接 GET 的可信 HTTPS 地址，无需列目录或后端应用。
3. 在电视输入 `https://example.org/art/`，或填完整的 `.json` 地址。也可以从电脑发送，先把示例网址换成真实站点。

```sh
node tools/cooltv.mjs tv subscribe https://example.org/art/ --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv refresh --source https --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv status --serial TV_SERIAL --json
```

电视会先校验清单和每个新增文件，全部成功才保存地址和新索引。同一地址、相同路径、长度和 SHA-256 的正常缓存会复用。只改标题或构图时只需刷新清单。更新时导出到新目录，优先整站切换。逐个上传时先传媒体、最后替换清单，同时刷新 CDN 缓存。站点返回错误、内容不符或清单为空时，电视继续使用上一次成功的版本。

- 使用系统信任的 TLS 证书和最终地址。路径可用英文字母、数字、`/`、`-`、`_`、`.` 和 `~`。禁用重定向、登录信息、查询参数、锚点和相对跳转。目录自动补 `index.json`。站点须允许匿名读取，地址应按公开信息处理。
- 图库和图标页各自管理订阅。公开 OSS 静态链接从「来源 → OSS → 添加 OSS」接入。私有桶在同一表单展开「添加访问凭证」，也可在电脑上用 [PairTv](oss.md)。
- 对单条壁纸链接可手动更新或开关自动更新。「管理」里可查看地址、改名和退订。退订后，未被引用的订阅文件进入 7 天回收期。本地导入和预设保留。多条链接时从 `tv status --json` 的 `httpsFeeds` 复制目标 `scope`，执行 `node tools/cooltv.mjs tv unsubscribe https --scope SCOPE --serial TV_SERIAL --apply`。
- 图库打开时列出所有来源的作品。「来源」里点封面可只看这一套，顶部显示「图库 › 图集名」。选「全部壁纸」回到原位置。也可以从「筛选 → 来源」切换范围。不同来源的同名作品可用 `tv list --json` 的 `source`、`scope`、`id` 和 `variant` 区分。

## 只换图标

在 [CoolTV CLI](adb.md) 用 `tv push` 发送独立图标包。默认以文件名作为库名，可用 `--name` 指定名称。同名包会替换，不同名包并存。

```sh
node tools/cooltv.mjs pack-icons examples/pixel --out ./Icons.coolicons --apply
node tools/cooltv.mjs tv push ./Icons.coolicons --serial TV_SERIAL --json
node tools/cooltv.mjs tv push ./Icons.coolicons --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv icons --serial TV_SERIAL --json
```

首页「图标」列出应用原图、CoolTV 内置实心图标、本地库、OSS 和 HTTPS 图标库。新安装默认使用「应用原图」。升级保留现有选择。打开一套即可看全部图标，按确定对照亮底和暗底，左右翻看。预览不会切换图标库。

上移到「设为主用」并确认，或用菜单键直接跳到顶部。一次只用一套，不支持跨库混搭。主用库没有覆盖的应用显示原图。应用自身也没有图标时尝试内置图形，再用 Android 默认图标。

| 操作 | 作用 |
| --- | --- |
| 库内「更新」 | 只更新当前在线库 |
| 库内「存到本地」 | 保存一份独立副本，同名时先确认 |
| 库内「移除」 | 移除该本地库，移除主用库后恢复应用原图 |
| 外层「全部更新」 | 检查已授权的 OSS 和所有图标链接，发现新上架的 OSS 图标库 |
| 外层「自动更新」 | 控制图标库的持续同步。关闭后仍可使用缓存和手动更新 |

## 订阅一套图标

把 `.coolicons` 或相同结构的 `.json` 单独放到静态站点，使用可直接读取的 HTTPS 文件链接。打开「图标 → 来源 → HTTPS 订阅 → 添加链接」。公开 OSS 可以从「图标 → 来源 → OSS → 添加 OSS」进入。图标和壁纸分开订阅。

```sh
node tools/cooltv.mjs tv subscribe https://example.org/pixel.coolicons --icons --serial TV_SERIAL --apply
node tools/cooltv.mjs tv icons --serial TV_SERIAL --json
node tools/cooltv.mjs tv unsubscribe icons --scope SCOPE --serial TV_SERIAL --apply
```

最后一条仅用于退订。把 `SCOPE` 换成图标库对应的 `scope`。也可以在来源页选择「管理 → 退订」。电视把有效缓存转为本地图标库，同名时追加编号。退订的库若正在使用，继续使用本地副本。私有桶的「断开」会同时取消该桶的壁纸和图标授权，见 [OSS 说明](oss.md)。

## 文件约定

- `pack` 和 `export` 只输出清单里已订阅的媒体，自动写入相对路径、字节数和双摘要。目标须是图库外的新路径，父目录须存在。
- `.cooltv` 使用无压缩 ZIP32，包内为 `tv/live/_catalog.v1.json` 与 `tv/live/works/…`，整体小于 4 GiB。电视导入时要留出暂存包、媒体副本和 256 MiB 余量。大图库优先拆包或用 HTTPS。请使用 `pack` 生成，直接压缩原目录可能包含多余条目或使用不同编码。
- `.coolicons` 是独立的 [v1 图标清单](formats.md)，最大 512 KiB。它没有壁纸 ID、配对信息或可执行代码。`.cooltv` 和 `export` 生成的壁纸站点均不含图标包。
- [作品及媒体约束](formats.md)适用于两种壁纸发布方式。文件摘要用于发现损坏，来源可信程度由你选择的发布者和站点决定。
