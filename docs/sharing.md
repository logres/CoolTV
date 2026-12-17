# 分享壁纸和图标

有文件就用壁纸包，想让多台电视跟着更新就用 HTTPS。两种方式都能保留标题、版本、首选项和推荐布局，电视上的手动调整始终留在本机。自己的私有图库可继续使用 [OSS](oss.md)。

![在图库的来源菜单选择接入方式](media/sources.jpg)

| 拿到什么 | 在电视上怎么用 |
| --- | --- |
| [示例壁纸包](https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-Samples.cooltv) | 「壁纸 → 图库 → 来源 → 本地导入 → 壁纸包」，直接选 `.cooltv` |
| HTTPS 目录地址 | 「壁纸 → 图库 → 来源 → HTTPS 订阅」，填地址后选「订阅」 |
| [示例图标包](https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-Icons.coolicons) | 用 CoolTV CLI 的 `tv push` 发送 `.coolicons` |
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
- 在「HTTPS 订阅」里可切换持续同步、立即同步和停止订阅。更换站点前先停止旧地址。`node tools/cooltv.mjs tv unsubscribe https --serial TV_SERIAL --apply` 只停止该地址更新，保留已下载内容、预设和 OSS 配对。

## 只换图标

图标通过 [CoolTV CLI](adb.md) 导入，或者由已配对的电视拉取 OSS 图标订阅。可以直接让 Agent 操作。写操作加 `--apply` 才会执行。发送 `.coolicons` 会替换上一次的本地包，OSS 更新则按包名合并。

```sh
node tools/cooltv.mjs pack-icons examples/library --out ./Icons.coolicons --apply
node tools/cooltv.mjs tv push ./Icons.coolicons --serial TV_SERIAL --json
node tools/cooltv.mjs tv push ./Icons.coolicons --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv icons --serial TV_SERIAL --json
```

从 1.6 起，首页的「图标」打开一张六列应用表。能更换图案的应用靠前。选中应用后按确定，移动焦点对照大图和桌面选中效果，再按确定保存。返回取消预览。长按桌面或应用列表中的应用也能进入「更换图标」。

从第一行向上到「整套使用」或「外部资源」。菜单键可直接回到「整套使用」。

| 选择 | 效果 |
| --- | --- |
| 应用原图（默认） | 保留应用自己的颜色。缺图时依次试用内置图形与安卓默认图标 |
| 内置、OSS 订阅、本地导入 | 选定整套，缺少的应用回到原图 |
| 自动搭配 | 主动选择后按本地包、OSS 订阅、内置、应用图案的顺序匹配 |
| 我的搭配 | 恢复逐项指定的来源和基础方案 |
| 跟随整套 | 取消当前应用的单独选择 |

逐个指定过的应用有勾。改用整套会暂时停用已保存的搭配。在另一整套上编辑单个应用时，会沿用之前的逐项选择，并以新整套为基础。指定来源暂时缺图时使用基础方案，图标重新可用后恢复。

### 图标的外部资源

| 操作 | 后续行为 |
| --- | --- |
| 从 OSS 导入 | 下载并校验一次，保存为本地包。已有本地包时先确认替换 |
| OSS 订阅 | 电视按仓库变化更新独立缓存。断网沿用上次成功的图案，关闭开关则暂时停用该来源 |
| 移除本地包 | 只清除本地包，保留订阅和逐应用选择 |

本地包和订阅可以同时存在。导入不切换整套方案。已指定某个来源的应用会跟随该来源更新。壁纸走「壁纸 → 图库 → 来源 → OSS 仓库」，详见 [OSS 设置](oss.md)。

## 文件约定

- `pack` 和 `export` 只输出清单里已订阅的媒体，自动写入相对路径、字节数和双摘要。目标须是图库外的新路径，父目录须存在。
- `.cooltv` 使用无压缩 ZIP32，包内为 `tv/live/_catalog.v1.json` 与 `tv/live/works/…`，整体小于 4 GiB。电视导入时要留出暂存包、媒体副本和 256 MiB 余量。大图库优先拆包或用 HTTPS。请使用 `pack` 生成，直接压缩原目录可能包含多余条目或使用不同编码。
- `.coolicons` 是独立的 [v1 图标清单](formats.md)，最大 512 KiB。它没有壁纸 ID、配对信息或可执行代码。`.cooltv` 和 HTTPS 站点均不含图标包。
- [作品及媒体约束](formats.md)适用于两种壁纸发布方式。文件摘要用于发现损坏，来源可信程度由你选择的发布者和站点决定。
