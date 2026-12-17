# 从文件到电视桌面

![本地导入、HTTPS、OSS 与电视索引](media/catalog.svg)

## 数据怎么流动

1. **本地导入**通过系统选择器取得一次性读取权限，或读取应用的导入目录。电脑运行 [tv push](adb.md) 会为这一批文件建立独立暂存目录，导入成功后按摘要清理。[LocalImport](../app/src/main/java/com/gathin/tvhome/LocalImport.java) 在暂存文件上校验摘要和媒体格式。有有效构图就沿用，否则从缩略图或视频代表帧生成配置。本地图库采用增量添加和更新，更新时不会因缺少旧文件而删除旧作品。
2. **离线包和普通 HTTPS** 共用 [PublishedCatalog](../app/src/main/java/com/gathin/tvhome/PublishedCatalog.java)。`.cooltv` 先检查 ZIP 目录和每个媒体的双摘要，再进入本地导入队列。HTTPS 用独立地址读取 `index.json`，按路径、长度和 SHA-256 判断是否复用文件，完整验证后发布该来源的索引。失败时丢弃本批新增文件。
3. **OSS 订阅**由电视主动请求。电脑上的命令行工具维护 `tv/live/` 下的作品和图标清单。电视用只读身份列对象，核对清单版本和媒体 ETag。[WallpaperFeed](../app/src/main/java/com/gathin/tvhome/WallpaperFeed.java) 检查本机副本，按需获取新文件或替换有变化的文件。同一版本的构图单独变更时，可复用原媒体。
4. **本地索引**把标题、版本关系、缓存标识、媒体规格和推荐构图保存在应用私有设置里。媒体落在应用专属目录。导入和订阅共用一条写入队列，避免两个任务分别根据旧快照提交。媒体先写临时文件，再移动到正式位置，随后提交新索引。文件与设置分步落盘，断电时可能留下未引用的媒体副本。
5. **播放**从索引中选择当前版本。桌面、图库和预设使用同一个作品模型。手动布局和明暗按版本另存。「恢复推荐」移除本机覆盖值。播放无需访问原 U 盘，断网时可使用已下载的内容。

## 为什么同名作品会分开

整理后的图库用作品 ID 归组，用版本 ID 区分同一构图的图片、视频、有字或无字版本。每个本地图集、每个 HTTPS 清单地址和每个私有 OSS 来源有各自的标识空间。同一套示例同时导入本地又订阅到电视，会形成两组独立内容。若只想显示一套，选择一种来源即可。

单独导入文件时，默认采用 `file-` 加完整 SHA-256 作为作品 ID。标题可以相同，身份由内容确定。替换内容但保留手调时应使用固定作品和版本 ID 的 v1 图库。

## 应用与壁纸的边界

[DockHistory](../app/src/main/java/com/gathin/tvhome/DockHistory.java) 保留最多 4 个有序固定项、32 个最近使用的不同包名，以及最近 64 次成功启动的包名。「常用」每行最多五项，按次数和最近时间分行去重。固定项靠前，最近使用依次补位。首次升级按原桌面顺序迁移可见星标，旧手排记录继续用于补位。桌面与全部应用共用 [AppActionMenu](../app/src/main/java/com/gathin/tvhome/AppActionMenu.java)。`tv dock` 调用与桌面相同的选择逻辑，跳过图标加载。

[PosterIcon](../app/src/main/java/com/gathin/tvhome/PosterIcon.java) 通过 [IconPlan](../app/src/main/java/com/gathin/tvhome/IconPlan.java) 解析唯一主用库。没有选择时用应用原图。所选库缺少对应包名时同样回到应用原图。只有应用自身没有有效图标时才尝试内置图形和系统默认图标。每套库独立缓存，和壁纸 ID 无关。旧混搭配置迁移时沿用有效基础库，否则回到应用原图。

[LibraryBrowser](../app/src/main/java/com/gathin/tvhome/LibraryBrowser.java) 共用遥控导航和卡片绘制。[AppIconMenu](../app/src/main/java/com/gathin/tvhome/AppIconMenu.java) 从库列表进入全套图标预览。[GallerySources](../app/src/main/java/com/gathin/tvhome/GallerySources.java) 用同一份壁纸索引汇总地址、组套和占用空间。图库仍以作品为单位显示，来源筛选随本次浏览结束。

[WallpaperSyncJob](../app/src/main/java/com/gathin/tvhome/WallpaperSyncJob.java) 将首次配对、ADB 命令和周期同步分为三个任务。有任一活动订阅时，向系统登记一个需要网络、重启后保留的 30 分钟周期任务。`RECEIVE_BOOT_COMPLETED` 用于让系统持久化任务。电视无需在开机时自行启动界面。前台检查和后台更新走同一个串行队列。壁纸暂停后，图标仍可单独同步。

## 更新失败时

- 壁纸清单缺失、版本不支持、列表不完整或仓库暂时为空时，电视保留可用的离线内容。OSS 单个下载失败时尽量沿用已验证的旧版本。HTTPS 更新按整批提交。
- 已授权的 OSS 图标只在 ETag 变化时重新下载，校验后原子替换订阅缓存。列表读取失败或新图标包无效时保留旧缓存。成功读完全部分页且确认图标清单已移除时，撤下对应订阅图标，保留其他在线库与本地导入库。
- [WallpaperRetirement](../app/src/main/java/com/gathin/tvhome/WallpaperRetirement.java) 记录失去索引引用的缓存副本。清理会检查保留引用和七天宽限期。原 U 盘文件不参与清理。
- [SourceForm](../app/src/main/java/com/gathin/tvhome/SourceForm.java) 共用「添加 OSS」入口。无凭证时使用公开 HTTPS 清单或图标文件。带凭证时由 [OssEndpoint](../app/src/main/java/com/gathin/tvhome/OssEndpoint.java) 校验官方桶域名，再通过设备密钥加密和验证只读访问。访问凭证只归该桶使用。
- [HttpsIconFeeds](../app/src/main/java/com/gathin/tvhome/HttpsIconFeeds.java) 按规范化 URL 区分图标订阅。已验证缓存和 ETag 均可用时发条件请求。无 ETag 时比对内容摘要。校验失败沿用上一个可用版本。退订会先把图标保存到独立本地库。
- 电视上的移除只作用于本机。电脑用 `edit` 和 `sync` 退订时只修改作品清单，OSS 原件仍计入存储。已有本地导入不会随订阅移除。

## 代码入口

| 位置 | 负责的工作 |
| --- | --- |
| [MainActivity](../app/src/main/java/com/gathin/tvhome/MainActivity.java)、[PosterHome](../app/src/main/java/com/gathin/tvhome/PosterHome.java) | 应用、遥控器焦点、壁纸布局和系统页面返回 |
| [WallpaperPlayer](../app/src/main/java/com/gathin/tvhome/WallpaperPlayer.java)、[GalleryPreview](../app/src/main/java/com/gathin/tvhome/GalleryPreview.java) | 静态解码、视频播放、预览和声音 |
| [WallpaperIndex](../app/src/main/java/com/gathin/tvhome/WallpaperIndex.java)、[WallpaperSubscription](../app/src/main/java/com/gathin/tvhome/WallpaperSubscription.java) | 来源隔离、清单合并、本地读取和增量刷新 |
| [PosterSample](../app/src/main/java/com/gathin/tvhome/PosterSample.java)、[PosterStyle](../app/src/main/java/com/gathin/tvhome/PosterStyle.java) | 一次取样、位置选择和逐版覆盖 |
| [命令行](../tools/cooltv.mjs)、[图库核心](../tools/core/library.cjs) | 在电脑归组、分析构图、编辑版本与图标、发布清单 |
| [ADB 客户端](../tools/tv.mjs)、[Android 入口](../app/src/main/java/com/gathin/tvhome/WallpaperAgent.java) | 指定设备、查询、切换和提交导入任务 |
| [任务回执](../app/src/main/java/com/gathin/tvhome/WallpaperAgentTasks.java) | 按令牌跟踪进度，记录最近 32 个任务 |
| [设备适配](device-adapters.md) | 系统入口探测、厂商差异和快捷侧栏 |
