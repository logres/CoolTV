# 增量同步到私有 OSS

## 只更新图标

```sh
node tools/cooltv.mjs sync-icons ./Icons.coolicons --config ./cloud.json --json
node tools/cooltv.mjs sync-icons ./Icons.coolicons --config ./cloud.json --apply --json
```

也可传图库目录或 `_icons.v1.json`。命令只读取并合并图标，按包名匹配，省略的包名保持原样。需要防止覆盖另一台电脑的改动时，把预演返回的 `iconRevision` 通过 `--revision` 传给执行命令。先按 [OSS 接入说明](oss.md) 准备私有桶和作品目录。

用 `--name` 在同一桶发布独立图标库。省略名称时仍更新默认库 `tv/live/_icons.v1.json`。下例只写 `tv/live/icons/墨线.coolicons`，先预演，再加 `--apply`。请确认电视只读身份有该对象的读取权限。

```sh
node tools/cooltv.mjs sync-icons ./Icons.coolicons --config ./oss.json --name 墨线
```

电视可用「图标 → 全部更新」发现新库，稍后在库内选「更新」只检查这一套。

## 更新壁纸

`sync` 把本地 v1 图库合并到已有的 `tv/live/`。使用 Node.js 22+ 和带 `ossutil api` 的阿里云 CLI。OSS 桶需为私有，版本控制保持「从未启用」。用 [配置示例](../tools/cloud.example.json) 填写桶、地域和本机登录 profile。首次创建清单使用 `init`，空前缀也可以用 `seed` 初始化完整图库。

```sh
node tools/cooltv.mjs sync ./library --config ./cloud.json
node tools/cooltv.mjs sync ./library --config ./cloud.json --apply
```

可传图库根目录或直接传 `tv/live`。省略 `--apply` 时只读取本地文件、OSS 对象列表和已有清单。输出会列出拟上传和复用的媒体、作品及图标变更。需要机器读取结果时加 `--json`。预演结果反映当时的对象指纹，执行时重新计算计划。

## 订阅如何合并

- 上传范围由本地作品的 `variants`、`metadata` 或 `preferred` 明确指定，同时受整件和单版订阅状态限制。只有仍订阅且实际新增的媒体需要上传。远端同键同内容可复用。已有订阅作品的新增版本用 `import --id <作品 ID>` 生成 `upl-` 版本 ID，电视在清单发布前会隐藏该版本。新作品可直接使用 `original` 等普通 ID。
- 本地省略的作品、版本、字段与旧订阅状态沿用线上值。本地声明仍要订阅的版本必须有可用的本地文件或 OSS 对象。本地可更新标题、编号、作品集、排序、精选、首选及具有本地校验依据的版本标签和媒体参数。同步填写实际 MD5 和 SHA-256，沿用线上其他信息。遇到同键内容不同、同版 ID 指向不同对象，或无法确认旧版身份时，换一个版本 ID 再同步。
- `subscribed: false` 退订整件，明确列入 `excludedVariants` 的版本单独退订。退订只改作品清单，媒体与版本记录会保留。若退订当前首选，工具会选择仍订阅的 `original` 或按 ID 排序的第一版，也可在本地明确填写另一版 `preferred`。退订最后一版时请改为退订整件作品。
- 私有 OSS 清单可以通过 [`replacements`](formats.md) 指定同一作品的替代版本。只在维护者明确要求迁移时使用。`sync` 保留远端已有的映射，不会把本地新增映射写到远端。单纯退订不会自动改变预设。
- 在本地显式填写 `subscribed: true` 可恢复整件作品的订阅。指定 `--include <作品 ID>/<版本 ID>` 可恢复某一版，写多次可恢复多版。同一版需先从本地 `excludedVariants` 中移除。其他版本的退订继续有效。恢复需要 OSS 原对象，或本地存在与线上已记录摘要一致的媒体。
- `--icons` 按包名合并本地 `_icons.v1.json`。同名包采用本地定义，其他包沿用线上定义。可将某个本地图标的 `enabled` 设为 `false` 来停用它。空图标清单与省略 `--icons` 均会保留线上图标清单。

## 权限与失败恢复

只读预演需要对目标桶的 `oss:ListObjects`，前缀条件为 `tv/live/`，以及对需要读取的 v1 清单的 `oss:GetObject`。[只读策略示例](ram-tv-read.json)

应用需要对相同前缀的列出权限，以及在 `tv/live/works/*` 和两份 v1 清单上的对象读取及写入权限。另需目标桶的 `oss:GetBucketAcl` 与 `oss:GetBucketVersioning`，分别核对私有访问和从未启用版本控制。无需授予删除权限。[发布策略](ram-publisher.json) [桶检查附加策略](ram-publisher-init.json)

媒体采用禁止覆盖的上传方式，工具根据 OSS 返回的对象大小和单段 ETag 核对上传结果，再写作品清单。既有媒体也以大小和单段 ETag 匹配本地文件，并核对清单中已有的摘要。作品清单和图标清单分别发布，写前和写后都会核对对象指纹。清单覆盖和前置检查是不同请求，请在每次应用期间只让一个发布方操作该前缀。

错误或连接中断后，已完成的媒体或清单写入可能保留。重新预演并核对结果，再运行 `--apply`。已核验的同键文件可继续复用。同一套配置和相同数据重复执行会得到空写入计划。

## 离线测试

```sh
node --test tools/sync.test.mjs tools/check-library.test.mjs
```

测试使用模拟 OSS 校验预演、合并、退订和恢复、版本冲突、部分上传重试及并发变更检测。
