<p align="center"><img src="docs/media/cooltv.svg" width="88" alt="CoolTV"></p>

<h1 align="center">CoolTV</h1>

<p align="center">跟着壁纸换布局的 Android TV 桌面</p>

<p align="center"><a href="https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-Intro.mp4">看 36 秒演示</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-1.8.0.apk">安装包</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-CLI-1.8.0.zip">CLI</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-Skill-1.8.0.zip">Agent Skill</a>　<a href="https://github.com/logres/CoolTV/releases/tag/v1.8.0">全部下载</a></p>

[![海岸微光，菜单在左侧，右侧留给灯塔](docs/media/home.jpg)](https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-Intro.mp4)

海岸的灯塔在右边，应用栏就留在左边。换到星空，菜单可以落到底部。按一下返回，整块屏幕留给画面。

CoolTV 支持图片和视频。可以固定一个版本，也可以挑一组轮换。每幅壁纸都有推荐布局、配色和明暗，手动调整只保存在这台电视上。壁纸明暗只影响背景，系统背光和其他应用照常工作。

## 从两套样例开始

在 Android TV 8.0 及以上设备安装 [CoolTV 1.8.0](https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-1.8.0.apk)，从应用列表打开一次。新装默认使用应用原图，图库为空。两套样例可以分开导入。

| 下载 | 在电视上打开 | 里面有什么 |
| --- | --- | --- |
| [远行](https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-Samples.cooltv) | 壁纸 → 图库 → 来源 → 本地图集 | 四幅 4K 插画，《星环天文台》另有一个 1080p 有声视频版本 |
| [像素](https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-Icons.coolicons) | 图标 → 像素 | 10 枚像素图标，按确定可对照深浅两种背景 |

### 用电脑导入

解压 [CLI](https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-CLI-1.8.0.zip)，在 `CoolTV` 目录打开终端。准备 Node.js 22+ 和 [ADB](https://developer.android.com/tools/releases/platform-tools)，在电视授权这台电脑。把两个下载文件放在当前目录，用第一条命令列出的目标序列号替换 `TV_SERIAL`。

```sh
node tools/cooltv.mjs tv devices --json
node tools/cooltv.mjs tv push CoolTV-Samples.cooltv --name 远行 --serial TV_SERIAL --apply
node tools/cooltv.mjs tv push CoolTV-Icons.coolicons --name 像素 --serial TV_SERIAL --apply
```

去掉 `--apply` 可先看计划。导入后在图库选一张，按确定预览，按下展开操作，再选「用作壁纸」。图标要在库里选「设为主用」才会切换。电脑无需常驻。

### 用 Agent 导入

[下载独立 Skill](https://github.com/logres/CoolTV/releases/download/v1.8.0/CoolTV-Skill-1.8.0.zip)，将解压出的 `cooltv` 文件夹放进 Agent 的技能目录。Codex 可以放在工作区的 `.agents/skills/` 下。已在本仓库或 CLI 包根目录工作的 Agent 可以直接使用[项目 Skill](.agents/skills/cooltv/SKILL.md)。两种方式都包含 CLI 和可打包的示例素材。

> 用 $cooltv 列出已授权的电视。选定目标后，把「远行」和「像素」两套样例导进去。不要更换当前壁纸和图标，完成后核对数量。

## 图库看作品，图标按套换

| 壁纸来源 | 图标库 |
| --- | --- |
| ![本地、HTTPS 和 OSS 来源](docs/media/sources.jpg) | ![应用原图、内置和像素图标](docs/media/icons.jpg) |

- **壁纸**集中显示在图库，可按类型、作品集和来源筛选。点开来源封面只看这一套。选择「全部壁纸」回到全部作品。同一作品的图片、视频和其他版本放在一起。
- **图标**一次启用一套。缺少的图标回退到应用原图，换壁纸时保留主用库。图标包只提供图形，应用和服务需另行安装。
- **布局**可选左侧、右侧、左下或右下。相同作品的不同版本可以分开微调，也可随时恢复推荐。
- **常用应用**从桌面或「全部应用」长按确定，选择「固定到桌面」。四个位置优先显示固定应用，其余按最近打开补齐。「全部应用」还会按次数和最近使用分组。

| 为灯塔留出右侧 | 为星空留出上方 |
| --- | --- |
| ![四种布局，随时恢复推荐](docs/media/layout.jpg) | ![星环天文台，菜单在左下](docs/media/night.jpg) |

## 用自己的内容

| 来源 | 怎样接入 | 更新方式 |
| --- | --- | --- |
| 本地文件 | [ADB 导入](docs/adb.md)，也可在支持文件选择器的电视上[从 U 盘导入壁纸](docs/local.md) | 保存独立副本，原件变化后重新导入 |
| HTTPS | 在对应页面打开「来源 → HTTPS 订阅 → 添加链接」，填[壁纸清单或图标文件](docs/sharing.md) | 按链接更新，保留可用缓存 |
| OSS | 「来源 → OSS → 添加 OSS」，公开链接直接填，私有桶展开[添加访问凭证](docs/oss.md) | 电视主动检查变更，复用已有文件 |

## 排一组轮换

![在左侧选壁纸，右侧看预览](docs/media/presets.jpg)

在「壁纸 → 预设」里选一个编号。图库里短按确定加入，长按预览。切到「已选」后短按移出，长按拿起，方向键排序，再按确定放下。修改自动保存。

演示在 Android TV 14 模拟器录制，使用本页两套样例。为展示壁纸，桌面只保留「设置」和「应用」。日常使用会显示电视上实际安装的应用。

## 维护和开发

- [离线包、HTTPS 与图标](docs/sharing.md)　[整理和编辑图库](docs/cli.md)　[图库格式与图标](docs/formats.md)　[增量更新](docs/sync.md)
- [数据流和代码入口](docs/architecture.md)　[适配其他电视](docs/device-adapters.md)　[构建与验证](docs/build.md)
- [小米电视 SDR 背光实验记录](docs/research/tv-backlight.md)　[第三方声明](THIRD_PARTY.md)　[MIT 许可](LICENSE)

基于 [CleanYourTV](https://github.com/Gathin23/cleanyourtv) 开发。系统面板、默认桌面和按键支持随设备而异。图库、预设和桌面可独立使用，无需启用无障碍服务。
