# 从电脑管理 CoolTV

下载 [CoolTV CLI 1.20.0](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-CLI-1.20.0.zip)，在解压后的 `CoolTV` 根目录运行 `node tools/cooltv.mjs --help`。需要 Node.js 22+。命令只使用 Node 自带模块。媒体分析另需 FFmpeg 和 FFprobe。操作电视需要 ADB，首次配对 OSS 还需 JDK 17+。只用本地文件时无需阿里云账号。

`cooltv.mjs` 的写操作有两步。先预演，看清目标、作品和版本，再在相同参数后加 `--apply`。Agent 可加 `--json`，根据退出码、标准输出以及错误时的标准错误判断结果。预演的 `mode` 是 `dry-run`。图库目录指包含 `tv` 子目录的文件夹。以下命令中的 `./library` 是你的工作目录。

## 从零建库

```sh
node tools/cooltv.mjs import ./art --library ./library --json
node tools/cooltv.mjs import ./art --library ./library --apply
node tools/cooltv.mjs check ./library --json
node tools/cooltv.mjs list --library ./library --json
```

同目录的 `海岸.jpg` 和 `海岸.mp4` 会组成同一件作品的两个版本。追加新版本时传 `--id`，详细规则见[导入](import.md)。导入完成后，作品信息、构图和媒体副本都在 `./library/tv/live/`，原始素材可以另行保存。

## 调整一件作品

以下用[示例图库](../examples/library)的副本演示。把它复制为 `./library`，或把示例 ID 换成 `list` 输出的值。名称、系列、排序和首选属于作品。布局、视频或静态标签、明暗和配色属于具体版本。

```sh
node tools/cooltv.mjs edit star-watch --library ./library --preferred original --order 1
node tools/cooltv.mjs edit star-watch --library ./library --variant motion --label "星光" --layout bottom-right --tone 90
node tools/cooltv.mjs edit coastal-light --library ./library --variant original --auto
node tools/cooltv.mjs edit coastal-light --library ./library --variant original --auto --accent "#55E4DE"
```

`--auto` 从媒体重新生成推荐。其他构图参数随后覆盖推荐并标为手动。`--tone` 为整幅壁纸明暗，100 保留原画。`--shade` 是应用栏附近的渐变深度。两者都不改电视系统背光。`paper` 会核对是否为合适的白底图片。参数范围见 [v1 格式](formats.md) 和 `edit --help`。

## 退订与恢复

| 希望的结果 | 传给 `edit 作品ID --library ./library` 的选项 | 发布到 OSS |
| --- | --- | --- |
| 整件退订 | `--unsubscribe` | `sync` |
| 整件恢复 | `--subscribe` | `sync`，仍保留单版排除记录 |
| 只排除视频，首选改为静态 | `--variant motion --exclude --preferred original` | `sync` |
| 重新纳入视频 | `--variant motion --include` | `sync` 另加 `--include star-watch/motion` |

`edit` 只改本地清单。要实际变更电视的 OSS 订阅，要分别对 `edit` 和 `sync` 加 `--apply`。某个版本已在 OSS 退订时，需要显式 `--include` 才能恢复。发布退订后 OSS 仍保存原件，仍产生相应存储费用。CLI 没有删除 OSS 原件的命令。ADB 和 U 盘导入按增量添加或更新，不会清空电视原有本地作品。

## 按应用包名维护图标

```sh
node tools/cooltv.mjs icon io.github.logres.cooltv --label CoolTV --svg docs/media/glyph.svg --library ./library
node tools/cooltv.mjs icon io.github.logres.cooltv --disable --library ./library
```

首条命令加 `--apply` 后才有第二条对应的条目。图标用单色 SVG，工具会转换并校验路径。只改名称可传 `--label`，停用后通过 `--enable` 恢复。图标与作品清单分别存储。图标外的文字和选中颜色由当前壁纸决定。单独发布图标可用 `sync-icons`，加 `--name 墨线` 发布到独立库，需要与壁纸一起发布时才给 `seed` 或 `sync` 加 `--icons`。

## 离线包和 HTTPS 站点

```sh
node tools/cooltv.mjs pack ./library --out ./Travel.cooltv --apply
node tools/cooltv.mjs export ./library --out ./site --apply
node tools/cooltv.mjs pack-icons ./library --out ./Icons.coolicons --apply
node tools/cooltv.mjs sync-icons ./Icons.coolicons --config ./cloud.json --json
```

前三条命令分别生成独立壁纸包、待部署的静态目录和独立图标包，输出路径必须尚不存在。最后一条只预演图标合并。参阅[分享和订阅](sharing.md)。

## 交给电视

- [直接推送](adb.md)用 `node tools/cooltv.mjs tv push ./library --serial TV_SERIAL --apply --json`。完成后以 `tv list` 核对，再用 `tv use` 选择版本。
- [订阅链接](sharing.md)用 `node tools/cooltv.mjs tv subscribe https://example.org/art/ --serial TV_SERIAL` 接入壁纸。图标用 `node tools/cooltv.mjs tv subscribe https://example.org/pixel.coolicons --icons --serial TV_SERIAL`。先检查预演，再加 `--apply`。两类订阅独立更新。
- [U 盘](local.md)复制整个 `tv` 文件夹，授权 CoolTV 读取一次。
- [OSS 首发](oss.md)用 `seed`，后续用 [sync](sync.md)。`node tools/cooltv.mjs list --config ./cloud.json --json` 读取 OSS 仓库，`tv list` 读取电视本机，两者可能在下次刷新前不同。

## 并发和故障

- `list` 返回作品 `revision` 和独立的 `iconRevision`。脚本可把对应值作为 `--revision` 传给 `edit` 或 `icon`。版本不符时停止并重新读取，避免把旧选择套到新内容上。
- 写本地图库时会持有根目录下的 `.cooltv-write-lock`。异常中断后先确认所有写入进程已退出并检查图库。仅当该锁是遗留的空目录时才移除它。
- OSS 更新会在写前和写后复核对象。媒体与两份清单分步提交，无法组成跨对象事务。同一前缀一次只运行一个发布进程。若中断，重跑预演并核对可复用文件。
