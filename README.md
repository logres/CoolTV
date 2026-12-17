<p align="center"><img src="docs/media/cooltv.svg" width="88" alt="CoolTV"></p>

<h1 align="center">CoolTV</h1>

<p align="center">跟着壁纸换布局的 Android TV 桌面</p>

<p align="center"><a href="https://github.com/logres/CoolTV/releases/download/v1.1.0/CoolTV-Intro.mp4">看 1.1 桌面演示</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-1.2.0.apk">安装包</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-Samples.cooltv">示例壁纸包</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.2.0/CoolTV-Toolkit-1.2.0.zip">工具包与 Skill</a></p>

![海岸微光，应用栏避开右侧灯塔](docs/media/home.jpg)

*上方演示和下载对应早期版本。以下操作以 1.8 源码构建为准。Android TV 14 模拟器录制。演示时只保留「设置」和「应用」。日常使用会显示设备上已安装的应用。*

把照片、插画或短片交给电视。CoolTV 从画面里选一个适合放菜单的位置，再配上文字、图标和选中颜色。喜欢哪一张就固定它，或者把几张排成一组轮换。遥控器按返回可以收起桌面，专心看画面。

## 第一次打开

适用于 Android TV 8.0 及以上。安装后先从应用列表打开，确认遥控器可用，再按机型选择是否设为默认桌面。媒体和示例独立于 APK。新装的图库为空，可以从下面任选一条路开始。

| 手上的东西 | 第一步 | 以后怎样更新 |
| --- | --- | --- |
| 照片、视频或 U 盘 | [图库 → 来源 → 本地图集](docs/local.md) | 复制到电视并自动生成配置，拔掉 U 盘后仍可用 |
| 一个 `.cooltv` 文件 | [用 CLI 导入壁纸包](docs/sharing.md) | 直接导入，保留多版本和推荐构图 |
| 一个静态网址 | [添加 HTTPS 订阅](docs/sharing.md) | 电视检查清单，只取新增或变化的文件 |
| 电脑或 Agent | [从 ADB 发送图库](docs/adb.md) | 指定序列号，导入、查结果、切换壁纸或预设 |
| 自己的私有 OSS | [发布并配对只读订阅](docs/oss.md) | 电脑发布变更，电视主动刷新并缓存媒体 |

示例图库含 4 幅 4K 插画。《星环天文台》还带一段有声视频。下载后用 `tv push` 发到电视。视频有静音、仅全屏有声和始终有声三种选择。

## 常用应用

从 1.3 起，在桌面或「全部应用」长按确定，选择「固定到桌面」。四个应用位先放固定的应用，再按最近使用补齐。「全部应用」入口始终保留。有使用记录时，应用列表先显示「常用」。上排按次数，下排按最近打开时间，不重复。

## 图库和图标库

「壁纸 → 图库」直接浏览全部作品。按确定预览，下键展开操作，选择「用作壁纸」。在「筛选」按类型、作品集或来源找图。「来源」用封面、名称和数量区分图集。点进一套只看这套作品，选「全部壁纸」回到原位置。

首页「图标」按库显示。新装使用「应用原图」，也可以预览「CoolTV 内置」的实心图标，或打开导入、订阅的库。选「设为主用」后生效。一次只用一套，未覆盖的应用显示原图。换壁纸会保留所选的库。

两页都能从「来源」添加 [OSS](docs/oss.md) 和 [HTTPS 订阅](docs/sharing.md)。公开链接直接填，私有桶展开「添加访问凭证」。[图标库](docs/sharing.md)可逐套更新、全部更新或自动更新。电脑通过 [CoolTV CLI](docs/adb.md) 导入[本地样例](docs/local.md)。按返回键可收起桌面看纯壁纸。

## 用 Agent 试一遍

在仓库或解压出的 `CoolTV` 根目录打开 Agent，加载 [cooltv Skill](.agents/skills/cooltv/SKILL.md)。可以直接这样说。

> 看一下 ADB 连接了哪些电视。把示例图库发到我指定的那台，固定《星环天文台》的视频版，最后核对当前版本。不连接 OSS。

也可以直接运行。需要 Node.js 22+、[Platform-Tools](https://developer.android.com/tools/releases/platform-tools) 和已经授权的 ADB 连接。把 `TV_SERIAL` 换成第一条命令列出的目标序列号。新安装时用 `open` 打开一次桌面，这一步会切换画面。

```sh
node tools/cooltv.mjs tv devices --json
node tools/cooltv.mjs tv open --serial TV_SERIAL --apply
node tools/cooltv.mjs tv push examples/library --serial TV_SERIAL --json
node tools/cooltv.mjs tv push examples/library --serial TV_SERIAL --apply --json
node tools/cooltv.mjs tv use star-watch --variant motion --source local --serial TV_SERIAL --apply
node tools/cooltv.mjs tv status --serial TV_SERIAL --json
```

`cooltv.mjs` 的写操作默认预演，加入 `--apply` 才执行。工具包包含同一份示例。要使用自己的散图或短片，先按[导入说明](docs/import.md)生成图库。电脑上无需常驻服务。

## 摆在合适的位置

![四种位置和推荐构图](docs/media/layout.jpg)

菜单可放左侧、右侧、左下或右下。按版本保存的本机调整优先于订阅推荐，随时可恢复推荐。壁纸明暗只作用于壁纸层，电视的背光、HDR 和其他应用仍由系统处理。

![在图库添加作品，右侧预览](docs/media/presets.jpg)

在「壁纸 → 预设」里选择一个编号。图库里短按确定加入，长按预览。切到「已选」后短按移出，长按拿起，方向键排序，按确定放下。修改自动保存。

## 维护和开发

- [离线包、HTTPS 与图标](docs/sharing.md)　[整理和编辑图库](docs/cli.md)　[图库格式与图标](docs/formats.md)　[增量更新](docs/sync.md)
- [数据流和代码入口](docs/architecture.md)　[适配其他电视](docs/device-adapters.md)　[构建与验证](docs/build.md)
- [小米电视 SDR 背光实验记录](docs/research/tv-backlight.md)　[第三方声明](THIRD_PARTY.md)　[MIT 许可](LICENSE)

基于 [CleanYourTV](https://github.com/Gathin23/cleanyourtv) 开发。系统面板、默认桌面和按键支持随设备而异。图库、预设和桌面可独立使用，无需启用无障碍服务。
