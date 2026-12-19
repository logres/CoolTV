# 使用自己的 OSS 壁纸库

CoolTV 从你的私有 OSS 桶读取壁纸、订阅清单和应用图标。电脑用一个 RAM 身份发布，每台电视用单独的只读身份下载。想完全离线使用时，可按[导入说明](import.md)制作本地图库。

## 1. 创建私有桶

在阿里云 OSS 创建一个标准存储桶，将读写权限设为「私有」，开启「阻止公共访问」，将版本控制保持在默认的「未启用」。发布命令通过 OSS 的禁止覆盖选项创建清单和媒体，已启用或已暂停版本控制的桶会忽略该选项。[阻止公共访问](https://www.alibabacloud.com/help/en/oss/user-guide/block-public-access)、[PutObject](https://www.alibabacloud.com/help/en/oss/developer-reference/putobject)

电视和发布工具使用桶所在地域的默认公网 HTTPS 端点。阿里云自 2025 年 3 月 20 日起要求新 OSS 用户通过自定义域名访问中国内地地域桶的数据 API。若你的账号适用这项限制，首次建桶可选支持默认公网端点的地域，例如中国香港 `cn-hongkong` 或新加坡 `ap-southeast-1`。选定前查看从电视所在地访问的延迟和资费。[OSS 地域与端点](https://www.alibabacloud.com/help/en/oss/user-guide/regions-and-endpoints)

OSS 费用通常包括存储容量、请求次数和公网下行流量。视频较多或多台电视频繁刷新时，在阿里云账单里查看这些项目，按所选地域查价。[OSS 计费说明](https://www.alibabacloud.com/help/en/oss/billing-overview)

## 2. 分开电脑和电视的权限

把策略中的 `your-private-wallpaper-bucket` 全部换为同一个桶名。在 RAM 分开创建策略与身份。只给电视读取权限。[OSS RAM 授权](https://www.alibabacloud.com/help/en/oss/user-guide/access-control-base-on-ram-policy)

| 使用方 | 策略 | 范围 |
| --- | --- | --- |
| 每台电视 | [只读策略](ram-tv-read.json) | 列出指定前缀，读取作品清单、图标清单和媒体 |
| 发布电脑 | [发布策略](ram-publisher.json) | 列出同一前缀，读写允许的清单与媒体 |
| 发布电脑 | [桶检查](ram-publisher-init.json) | 写入前检查私有权限和版本控制状态 |

这三份策略都不授予 `oss:DeleteObject`。工具对已有媒体做内容核对并禁止覆盖。发布身份有写权限，请只交给可信发布机，限制同一时间只有一个发布者。配置文件只填写本机 CLI 的 profile 名称等非密钥字段。

为每台电视创建独立的只读 RAM 用户及 AccessKey，方便只撤销某一台设备的访问。当前电视协议接收长期 RAM AccessKey ID 和 Secret。为电脑的阿里云 CLI 设置独立登录配置，电视配对时输入对应电视的读权限凭据。账号主密钥保留在账号管理侧。[RAM 用户安全设置](https://www.alibabacloud.com/help/en/ram/user-guide/manage-security-settings-of-ram-users)

## 3. 发布第一套图库

电脑安装 Node.js 22+ 和带 `aliyun ossutil` 的[阿里云 CLI 3.0.304 或更高版本](https://www.alibabacloud.com/help/en/cli/use-alibaba-cloud-cli-to-manage-oss-data)。在仓库根目录复制[示例](../tools/cloud.example.json)为 `cloud.json`。填入实际地域、桶名和 profile 名称。账号受中国内地新用户域名限制时，当前版本不能直接对接该默认端点。请勿在代码中用 IP 替换域名。

```sh
aliyun configure --profile cooltv
node tools/cooltv.mjs check examples/library
node tools/cooltv.mjs seed examples/library --config ./cloud.json --json
node tools/cooltv.mjs seed examples/library --config ./cloud.json --apply --json
node tools/cooltv.mjs list --config ./cloud.json --json
```

[seed](seed-oss.md) 在空的 `tv/live/` 前缀首次发布。可以把 `examples/library` 换成[自己的图库](import.md)。也可以选择从空清单开始，执行 `node tools/cooltv.mjs init --config ./cloud.json` 检查计划，核对后加 `--apply`，随后用 [sync](sync.md) 发布媒体。两条初始化路径选一条，已有清单后只用 `sync`。缺作品清单但已有媒体时，先核对和恢复缺失的清单。

首次和增量发布默认只处理壁纸。需要图标时另用 [sync-icons](sync.md)，也可以在同一批发布时显式加 `--icons`。电视上「图标 → 自动更新」控制图标库同步。普通 HTTPS 订阅和本地包不会改变私有配对。

## 4. 在电视添加 OSS

在「图库」或「图标」打开「来源 → OSS → 添加 OSS」。可同时使用多个地址。

| 访问方式 | 填写内容 | 同步范围 |
| --- | --- | --- |
| 公开链接 | 壁纸填 `https://example.org/art/index.json`，图标填 `https://example.org/pixel.coolicons` | 仅该链接 |
| 添加访问凭证 | 填桶的外网域名，如 `my-bucket.oss-cn-hangzhou.aliyuncs.com`，再填只读 AccessKey ID 和 Secret | 同一个桶在两页共用授权，读取 `tv/live/` |

仅在可信的电视和输入法中输入电视专用只读凭证。电视先校验桶的访问权限，再保存加密后的凭证。已有配对会继续使用。单从图标页添加带凭证的桶时，只先下载图标，新桶的壁纸自动更新保持关闭。想看该桶的壁纸，可到「图库 → 来源 → OSS」点「更新」或打开自动更新。图标使用全局自动更新开关。

### 从电脑配对

也可在电脑上通过 ADB 配置只读凭证。

电脑需要 JDK 17+ 和 [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools)。在电视安装 CoolTV 并打开一次，打开系统开发者选项下的 ADB 调试并授权自己的电脑。按设备支持的方式连接 USB 或无线调试，用 `adb devices` 确认目标状态是 `device`，记下该行左侧的序列号。[Android ADB 文档](https://developer.android.com/tools/adb#devicestatus)

从仓库根目录执行。把 `TV_SERIAL`、桶名和地域换成实际值。工具默认操作正式包 `io.github.logres.cooltv`。本地调试安装若使用 `.debug` 后缀，追加 `--package io.github.logres.cooltv.debug`。ADB 程序不在 PATH 时，通过 `--adb` 指定其路径。若用指定端口启动了本机 ADB 服务，为各命令追加相同的 `--adb-server-port`。

```sh
java tools/PairTv.java pair --serial TV_SERIAL --bucket your-private-wallpaper-bucket --region ap-southeast-1
java tools/PairTv.java status --serial TV_SERIAL
node tools/cooltv.mjs tv refresh --serial TV_SERIAL --apply --json
```

默认配对后同步壁纸和图标。只想连接仓库时，在上面的 `pair` 命令后加 `--manual`（需 1.6 或更新版本），跳过示例中的 `tv refresh`。这样首次配对不会下载资源，之后可在电视上或用 [CLI](adb.md) 单独导入或订阅。已有配对无需重做。

1.7 起可追加私有桶。把新桶的只读凭据交给配对工具，每个桶保留独立的加密凭据、作品清单和同步开关。同一个桶再次配对会被拒绝。

```sh
java tools/PairTv.java add --serial TV_SERIAL --bucket another-private-bucket --region ap-southeast-1
```

追加时 `--manual` 关闭新桶的壁纸自动更新。图标沿用全局自动更新设置。如需暂缓所有图标同步，先关闭「图标 → 自动更新」。

对于公开的 OSS 静态站点，用 [export](sharing.md) 生成 `index.json` 和相对路径媒体，再打开「图库 → 来源 → OSS → 添加 OSS」。公开链接使用 HTTPS，不接收 AccessKey 或带签名参数的临时地址。

配对会向指定电视取得一次公钥，在终端隐藏输入电视的只读 AccessKey ID 和 Secret，再把加密信封交给该电视，由 Android Keystore 保管解密密钥。请在已授权且确认序列号的电视上执行。无交互终端时，才显式使用 `--credentials-from-env`，由可信进程为该次调用设置 `COOLTV_OSS_KEY_ID` 和 `COOLTV_OSS_KEY_SECRET`，用完清除。子进程启动前会移除这两个环境变量。

`PAIRED` 表示已保存配对，`BOUND` 表示电视上已有配对，`tv refresh` 会等待并返回任务结果。随后在电视壁纸库检查刚发布的作品。若 OSS 读失败，检查电视联网和系统时间，核对桶的地域、默认公网端点与电视身份的 RAM 权限。仅在调试这台电视所需的时间开启 ADB。

## 5. 在电视上更新

「壁纸 → 图库 → 来源 → OSS」按封面列出已添加的图集。打开一行可只看该来源的壁纸。「管理」中可核对地址、改名或断开。自动更新关闭后仍可手动更新。

「图标」展示所有可用库。库内可单独更新或「存到本地」，外层可「全部更新」和切换「自动更新」。多库发布用 [sync-icons --name](sync.md)。若沿用早期 RAM 策略，发布命名库前先核对 `tv/live/icons/*.coolicons` 的读写范围。默认库仍用 `tv/live/_icons.v1.json`。

电视回到桌面、打开图库时会检查启用的订阅，并申请联网时运行的 30 分钟周期任务。该任务在其他应用或 HDMI 画面下也能运行。实际执行时间由 Android 调度，网络和待机可能使它推迟。所有持续同步都关闭后取消周期任务。要立刻看到更新可选「更新」。

电视按作品清单、对象键和 ETag 比较变更，复用已通过检查的本地文件。清单缺失、网络中断或暂时没有可用作品时，离线图库可以继续使用。上传新媒体后记得发布作品清单。图标使用独立的图标清单。要在电脑上核对电视实际可用的版本，执行 `node tools/cooltv.mjs tv list --serial TV_SERIAL --json`。平时自动刷新无需 ADB。

## 6. 更换密钥或解绑

在阿里云 RAM 停用该电视专用的 AccessKey，然后在电视选择「壁纸 → 图库 → 来源 → OSS → 管理 → 断开」。这会停止该桶的壁纸和图标同步，移除访问凭证，保留预设与独立本地图标库。未被引用的订阅壁纸进入 7 天回收期。需要保留该桶中的图标时，先到「图标」打开这套库并选择「存到本地」。轮换密钥时只解绑对应仓库，再用 `add` 重新配对。新增其他桶可直接用 `add`。电视遗失时，可直接在 RAM 停用对应密钥。[停用 RAM AccessKey](https://www.alibabacloud.com/help/en/ram/user-guide/disable-an-accesskey-pair-of-a-ram-user)

## 离线测试配对工具

用 JDK 17+ 从仓库根目录编译并运行测试。将 `TEMP_CLASSES` 换成一处临时输出目录。

```sh
javac --release 17 -encoding UTF-8 -d TEMP_CLASSES tools/PairTv.java tools/PairTvTest.java
java -cp TEMP_CLASSES PairTvTest
```

测试使用生成的 RSA 密钥和合成凭据，验证 `TVOSS1` 信封能按电视端的 SHA-256 OAEP 和 MGF1-SHA1 参数解开，并检查广播回执和子进程参数。
