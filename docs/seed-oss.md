# 从本地图库初始化 OSS

已有 [v1 本地图库](formats.md) 时，可把它作为新私有 OSS 图库的初始内容。示例使用 `examples/library`，也可传入自己的图库根目录或 `tv/live`。此流程与 `init` 两者选一，用于还没有任何对象的 `tv/live/`。

先按 [OSS 接入指南](oss.md) 建立标准存储私有桶，开启阻止公共访问，并保持版本控制为「未启用」。设置阿里云 CLI profile，然后用 [配置示例](../tools/cloud.example.json) 创建自己的 `cloud.json`。执行发布的身份需要 [电脑发布权限](ram-publisher.json) 和 [初始化检查权限](ram-publisher-init.json)。

在仓库根目录执行下面第一条命令查看预演。预演会检查配置和本地文件，生成发布计划。此时不访问 OSS。确认后执行第二条进行发布。

```sh
node tools/cooltv.mjs seed examples/library --config ./cloud.json
node tools/cooltv.mjs seed examples/library --config ./cloud.json --apply
```

默认只上传已订阅版本和作品清单，保留作品和版本 ID、显示名、首选版本与构图。显式添加 `--icons` 才会带上独立图标清单。退订条目及来源网页、本地原文件路径等说明字段留在本地。支持的媒体路径和大小见[格式说明](formats.md)，扩展名使用小写。

工具会核验桶 ACL、版本控制状态及前缀是否为空，并按媒体、可选图标清单、作品清单的顺序创建对象。前缀中只要已有对象，即使只是空初始化生成的清单，也会停止。成功后让已配对的电视刷新。以后的更新使用 [sync](sync.md)。

若发布中断，先检查 OSS 里已经创建的对象。如果作品清单已发布，先用 `list` 和 `sync` 预演核对。只有部分媒体时，保留现状并核对清单。`seed` 只可用于空前缀。发布会产生 OSS 请求及存储费用，电视通过公网下载还可能产生下行流量费用。[OSS 计费说明](https://www.alibabacloud.com/help/en/oss/billing-overview)

隔离测试可用 `node --test tools/seed-oss.test.mjs` 运行，测试使用合成文件和模拟 OSS 响应。
