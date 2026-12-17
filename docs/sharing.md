# 分享壁纸和图标

有文件就用壁纸包，想让多台电视跟着更新就用 HTTPS。两种方式都能保留标题、版本、首选项和推荐布局，电视上的手动调整始终留在本机。自己的私有图库可继续使用 [OSS](oss.md)。

![在图库的来源菜单选择接入方式](media/sources.jpg)

| 拿到什么 | 在电视上怎么用 |
| --- | --- |
| [示例壁纸包](https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-Samples.cooltv) | 「壁纸 → 图库 → 来源 → 本地导入 → 壁纸包」，直接选 `.cooltv` |
| HTTPS 目录地址 | 「壁纸 → 图库 → 来源 → HTTPS 订阅」，填地址后选「订阅」 |
| [示例图标包](https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-Icons.coolicons) | 「布局 → 应用图标 → 导入图标包」，选择 `.coolicons` |
| [示例站点](https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-Website.zip) | 在电脑解压，部署到自己控制的 HTTPS 站点，把地址交给电视 |

空图库直接从「壁纸」进入来源。没有文件选择器的电视可以用 [ADB](adb.md) 发送资源包。壁纸和图标各自单独导入，换壁纸时沿用全局图标。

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
- 可以同时保留一个 HTTPS 地址、一份私有 OSS 配对和本地导入。不同来源的同名作品分别显示。如有重复，按 `tv list --json` 的 `source`、`scope`、`id` 和 `variant` 区分。
- 在「HTTPS 订阅」里可开关自动刷新、立即刷新和停止订阅。更换站点前先停止旧地址。`node tools/cooltv.mjs tv unsubscribe https --serial TV_SERIAL --apply` 只停止该地址更新，保留已下载内容、预设和 OSS 配对。

## 只换图标

1.4 起支持直接预览。

从「布局 → 应用图标」进入，在「预览范围」切换当前组合、内置、云端或本地。这里只展示已有的矢量图案，预览不改变设置，也不代表电视装了这些应用。

桌面和「全部应用」共用一套图形。匹配顺序为本地启用的图标、已开启的 OSS 图标、内置图标、应用自带图形。单色图标跟随壁纸的前景色。桌面和应用列表中只显示已安装的应用。

```sh
node tools/cooltv.mjs pack-icons examples/library --out ./Icons.coolicons --apply
node tools/cooltv.mjs tv push ./Icons.coolicons --serial TV_SERIAL --apply --json
```

电视上选择文件后先看图案和本机匹配数，确认才替换原本地包。返回会取消。选择「移除本地包」可撤销本地覆盖。已配对的设备还有「云端图标」开关，关闭后壁纸仍照常同步。要给多台已配对的电视更新图标，用 [sync-icons](sync.md) 按包名合并。

上面的 `tv push --apply` 直接应用文件。没有通用文件选择器的电视也可以先用 ADB 传到收件目录，再从「布局 → 应用图标 → 收到的图标包」预览确认。以下命令使用通用版应用 ID，执行前确认收件位置没有同名文件。

```sh
adb -s TV_SERIAL shell mkdir -p /sdcard/Android/data/io.github.logres.cooltv/files/inbox
adb -s TV_SERIAL push ./Icons.coolicons /sdcard/Android/data/io.github.logres.cooltv/files/inbox/icons.coolicons
```

重新进入图标页时检测收件文件。应用成功后使用应用内副本，收件文件可自行移走。

## 文件约定

- `pack` 和 `export` 只输出清单里已订阅的媒体，自动写入相对路径、字节数和双摘要。目标须是图库外的新路径，父目录须存在。
- `.cooltv` 使用无压缩 ZIP32，包内为 `tv/live/_catalog.v1.json` 与 `tv/live/works/…`，整体小于 4 GiB。电视导入时要留出暂存包、媒体副本和 256 MiB 余量。大图库优先拆包或用 HTTPS。请使用 `pack` 生成，直接压缩原目录可能包含多余条目或使用不同编码。
- `.coolicons` 是独立的 [v1 图标清单](formats.md)，最大 512 KiB。它没有壁纸 ID、配对信息或可执行代码。`.cooltv` 和 HTTPS 站点均不含图标包。
- [作品及媒体约束](formats.md)适用于两种壁纸发布方式。文件摘要用于发现损坏，来源可信程度由你选择的发布者和站点决定。
