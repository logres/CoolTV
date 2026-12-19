# 图库与图标格式 v1

一个作品可以有多个静态或视频版本。命令行工具把它们按作品归组，用清单记录名称、订阅状态、首选版本和可选构图。文件夹与私有 OSS 使用同一套相对路径。

```text
library/
└── tv/
    └── live/
        ├── _catalog.v1.json
        ├── _icons.v1.json
        └── works/
            └── coastal-light/
                ├── original.jpg
                └── motion.mp4
```

在电视导入已整理的本地图库时，选择 `library` 本身，或直接选择 `tv/live` 目录。用 OSS 时，桶里的对象键从 `tv/live/` 开始，例如 `tv/live/works/coastal-light/original.jpg`。使用私有桶和电视只读身份，配置步骤见 [OSS 接入](oss.md)。

作品 ID 和版本 ID 使用 1–80 个小写字母、数字、连字符或下划线，并以字母或数字开头。一个作品内每个版本 ID 只能对应一个文件。两份清单均用无 BOM 的 UTF-8 JSON。下面的规则适用于整理好的 v1 图库。也可以在电视单独导入图片或视频。

## 作品清单

`_catalog.v1.json` 的 `version` 为 `1`，`works` 是以作品 ID 为键的对象。一个尽量简短的作品可以这样写。

```json
{
  "version": 1,
  "works": {
    "coastal-light": {
      "title": "海岸微光",
      "collection": "风景",
      "order": 0,
      "preferred": "original",
      "subscribed": true,
      "variants": {
        "original": "静态",
        "motion": "动态"
      }
    }
  }
}
```

| 字段 | 用途 |
| --- | --- |
| `title`、`collection` | 作品显示名称与作品集，最多分别为 150 和 40 个字符 |
| `number`、`order` | 作品编号可写为 `"01"`。`order` 为 0 到 2147483647 的整数，较小的值靠前 |
| `variants` | 版本 ID 到显示名称的映射，版本名最多 70 个字符。工具生成的 `upl-` 版本需要有对应名称才视为已发布 |
| `preferred` | 作品的首选版本。指向同一作品的有效版本 |
| `preferenceRevision` | 调整首选时写入的修订标识，手工创建时可省略 |
| `subscribed`、`excludedVariants` | `subscribed: false` 退订整件作品。也可用 `excludedVariants: ["motion"]` 退订单个版本，至少保留首选版 |
| `replacements` | 可选。私有 OSS 同步时，将同一作品中已退订的旧版本 ID 映射到新版本 ID，例如 `{"wide":"clean"}`。仅当本地能唯一识别两份文件、新版已经下载、媒体类型一致且均未在电视上隐藏时，才会按原位置替换预设、固定槽位和已记住的选择。省略此字段时，退订保留原有本地引用。 |
| `featured` | 保留旧版星标字段。电视按订阅及本机预设播放 |
| `metadata` | 以版本 ID 为键的可选文件信息和构图。其他常见的说明字段包括 `source`、`page`、`original` 和 `alias` |

作品通过 `works` 登记，展示字段可以按需添加。OSS 中缺少作品清单时，电视保留旧图库。目录外的作品不会自动订阅。结构化本地导入会选取清单中已订阅的作品及版本。退订的作品可以只保留清单记录。再次订阅前需要有对应媒体。

电视直接导入散图或普通文件夹时，不需要预先准备清单。应用按文件内容标识作品，自动填写配置并保存在本机。已有本地清单的有效 `design` 可直接沿用，OSS 版本的 `design` 需同时匹配对象 ETag。详见[本地导入](local.md)。

### 文件与校验

- 静态版本使用 JPG、JPEG、PNG 或 WebP，单张不超过 10 MiB。最大宽高各为 16384 像素，原图不超过 6400 万像素，解码取样后还需符合电视的位图上限。
- 视频版本使用 H.264 或 H.265 MP4，单段不超过 512 MiB，分辨率不超过 4096 × 2400。可以带音轨。
- 一套图库最多 500 个媒体文件。静态图总量不超过 1 GiB，全部媒体文件不超过 6 GiB。电视还需要为导入留出内部存储空间。

发布时 CLI会自动填写各版本的文件校验值。手工写 `metadata.original` 时，`etag` 填媒体文件字节的 MD5（32 位十六进制），`sha256` 填同一份字节的 SHA-256（64 位十六进制）。建议用小写和不带引号的摘要文本。Windows 可用 `Get-FileHash -Algorithm MD5` 和 `Get-FileHash -Algorithm SHA256` 计算。macOS 或 Linux 可用 `openssl dgst -md5` 和 `openssl dgst -sha256`。命令最后传入媒体文件路径。

可选媒体信息有 `width`、`height`（像素），`audio`（有无音轨），`seconds`（时长），`fps`（帧率），`codec` 和 `audioCodec`（编码名），以及 `source`、`page`（来源说明和 HTTP/HTTPS 页面）。写入的校验值必须对应实际媒体。重新压缩或更换媒体后需更新校验值。

本地导入会将清单提供的校验值与文件比较，并逐个解码媒体。OSS 会报告对象 ETag。CoolTV 下载时检查该 ETag，并在存在 `x-oss-meta-sha256` 时校验下载内容。分段上传产生的 ETag 可能与文件 MD5 不同。需要同时支持本地导入时，使用 `seed` 或 `sync` 发布至 OSS，或为本地副本以真实文件 MD5 写入 `etag`。

### 构图

构图位于 `works.<作品 ID>.metadata.<版本 ID>.design`。本地导入可省略整块，电视会在导入时根据画面生成构图。电视读取手工整理的本地图库时允许只给 `design`，但命令行校验要求带构图的版本写入 `etag`。提供了 `etag` 或 `sha256` 时会逐项校验。OSS 订阅只采用和对象 ETag 匹配的构图，建议通过 [CLI](cli.md) 发布。下面是一个完整的 `design` 对象。

```json
{
  "layout": "right",
  "foreground": "#FFFFFF",
  "accent": "#D4AA78",
  "shade": 22,
  "fit": "cover",
  "mode": "manual",
  "desktopScale": 92,
  "tone": 90
}
```

| 字段 | 取值与含义 |
| --- | --- |
| `layout` | `left`、`right`、`bottom-left`、`bottom-right`，控制桌面内容的位置 |
| `foreground`、`accent` | 文字用 `#FFFFFF` 或 `#161C2C`。强调色用六位 RGB 十六进制颜色 |
| `shade` | 0–90 的整数，控制桌面内容附近的渐变遮罩 |
| `fit` | `cover` 铺满，`contain` 保留完整画面，`paper` 用于白底静态图 |
| `mode` | `auto` 为自动推荐，`manual` 为手工构图 |
| `desktopScale` | 可选，70–100 的整数。控制壁纸在桌面构图里的缩放，省略时随布局和填充方式取默认值 |
| `tone` | 可选，20–100 的整数。控制整幅画面的明暗，100 为原画，省略时也使用原画亮度 |

## 离线包与静态清单

[分享工具](sharing.md) 将 v1 图库转换为可独立验证的快照。`.cooltv` 包内的 `tv/live/_catalog.v1.json` 与站点的 `index.json` 使用同一数据结构。每个已发布版本都有名称和对应的 `metadata` 条目。仅包含已订阅版本，首选项必须指向包内版本。

| 每版必填字段 | 规则 |
| --- | --- |
| `file` | 相对路径 `works/作品ID/版本ID.扩展名`，扩展名为小写 jpg、jpeg、png、webp 或 mp4 |
| `bytes` | 原文件的正整数字节数 |
| `sha256` | 原文件 SHA-256，小写 64 位十六进制 |
| `etag` | 原文件 MD5，小写 32 位十六进制，与站点响应头无关 |

文件路径必须与当前作品和版本一致，不允许绝对地址或跳转目录。电视验证文件长度和摘要后再提交。作品和版本 ID 保持不变时，更新同一地址的标题或构图不会触发媒体重传。

## 图标清单

`_icons.v1.json` 可省略。它的 `version` 为 `1`，`icons` 最多 256 项，按 Android 应用包名区分。每个 `packageName` 唯一，`label` 为 1–60 字符的显示名，`enabled` 控制是否使用这个图标。`.coolicons` 与图标清单结构相同，可通过 `tv push --name` 导入本地，也可存放在 OSS 的 `tv/live/icons/<名称>.coolicons`，或单独发布为 HTTPS 文件供 `tv subscribe --icons` 订阅。同名本地库替换，不同库并存。选定的主用库保存在电视本地。未覆盖的应用使用原图。壁纸包、图库文件夹和壁纸链接均不会替换图标。图标清单只改变已有应用的图形，不能安装软件、创建独立入口或提供对应服务。

```json
{
  "version": 1,
  "icons": [
    {
      "packageName": "org.example.weather",
      "label": "天气",
      "enabled": true,
      "paths": [
        {
          "d": "M 3 18 L 12 4 L 21 18 Z",
          "fill": "nonzero",
          "stroke": 0,
          "cap": "round",
          "join": "round"
        }
      ]
    }
  ]
}
```

用 [icon 命令](cli.md) 导入自有 SVG。工具把图形转换为采用 24 × 24 视框的单色路径。每个图标可有 1–48 条路径，单条 `d` 最多 16384 字符，单个图标合计最多 24576 字符，图标清单最多 512 KiB。路径用空格分隔的绝对命令 `M`、`L`、`Q`、`C`、`Z`，以 `M` 开始。坐标绝对值不超过 256，最多四位小数。

路径的 `fill` 为 `nonzero`、`evenodd` 或 `none`，`stroke` 为 0–24 的描边宽度。没有填充时需要正的描边宽度。`cap` 为 `round`、`butt` 或 `square`，`join` 为 `round`、`bevel` 或 `miter`。每个图标都应在视框内有可见图形。

## 校验一套图库

在仓库根目录用 Node.js 22+ 执行。两条命令检查同一个目录。

```sh
node tools/cooltv.mjs check ./examples/library
node tools/cooltv.mjs check ./examples/library/tv/live
```

检查工具只读取指定的本地目录。它检查清单、文件路径、媒体数量和体积、原文件 MD5 和 SHA-256、图片文件头与尺寸、MP4 文件头和清单标注的编码与尺寸，以及图标路径。它不会解码整段视频。已有校验值和文件不匹配、缺少已订阅文件等错误会使程序以非零状态退出。未填校验值和缺少文件的退订作品会收到提示。

编辑器可使用 [作品清单 JSON Schema](../schema/wallpaper-catalog.v1.schema.json) 和 [图标清单 JSON Schema](../schema/icons.v1.schema.json) 检查字段结构。文件是否存在、摘要是否匹配和媒体合计限制由检查工具验证。
