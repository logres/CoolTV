<h1 align="center"><img src="docs/media/cooltv.svg" width="40" alt=""> CoolTV</h1>

<p align="center"><strong>换张壁纸，Android TV 桌面跟着换布局和配色。</strong></p>

<p align="center"><a href="https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Intro.mp4">▶ 36 秒操作视频</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-1.20.0.apk">下载 CoolTV 1.20.0</a>　<a href="#用-agent-接入">用 Agent 接入</a></p>

<a href="https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Intro.mp4">
  <picture>
    <source media="(prefers-reduced-motion: reduce)" srcset="docs/media/home.jpg">
    <img src="docs/media/desktop.webp" alt="海岸微光的应用栏在灯塔左侧。换成星环天文台后，时钟和应用移到底部。按返回键收起菜单。" width="100%">
  </picture>
</a>

灯塔在右边，时钟和应用就靠左。换到星空，应用栏落到底部，给行星和极光留出整片天空。**按一下返回键，只看壁纸。再按一下，回到桌面。**

CoolTV 会比较画面四个区域的明暗和细节，优先把菜单放在留白处，再从画面中取色。壁纸自带推荐布局时直接沿用。你也可以逐张调整，电视会记住你的选择。

## 拿起遥控器

在桌面按一次**菜单键**打开壁纸栏，双击打开快捷侧栏。如果遥控器没有菜单键，可以直接选桌面上的「壁纸」。

桌面快捷侧栏无需额外权限。想在其他应用里也能双击唤出它，可以到「桌面设置」的「扩展」分组开启[跨应用侧栏](docs/device-adapters.md)。

| 选一张壁纸 | 挪一挪应用栏 |
| :--- | :--- |
| ![星环天文台的图片和视频放在同一件作品里](docs/media/versions.jpg) | ![在侧边栏预览左侧、右侧、左下和右下四种布局](docs/media/layout.jpg) |
| 在「壁纸 → 图库」按**确定**预览，按 **↓** 展开操作。可以切换图片和视频，再选「用作壁纸」。 | 打开「布局」，用方向键预览四个位置。图片和视频可以各用一套布局，也能随时恢复推荐。 |
| **排一组轮换** | **换一套图标** |
| ![预设左侧选图，右侧同步预览](docs/media/presets.jpg) | ![像素图标库，预览整套图标后可设为主用](docs/media/pixel.jpg) |
| 在「壁纸 → 轮换 → 编辑预设」里选一个编号，按**确定**加图。到「已选」按**确定**拿起，上下排序，再按**确定**放下。 | 在「图标」里打开一套图标，按**确定**看深浅底预览。选「设为主用」整套切换，缺少的图标沿用应用原图。 |
| **切换静态图和视频** | **从轮换中移出** |
| ![星环天文台的大图预览，绿勾表示已选版本，白框表示当前预览](docs/media/version-rail.jpg) | ![在已选中按左，整行滑开，下方显示再按左移出或按右取消](docs/media/slide-out.jpg) |
| 编辑预设时，在「图库」或「已选」长按**确定**。左右翻作品，上下看版本，按**确定**选用。换版不改变播放顺序。 | 在「已选」按 **←** 滑开，再按 **←** 移出。按 **→** 或返回收回。移错了可以在顶部[撤销](docs/local.md#在电视上编辑预设)，图库原件保留。 |

常用的应用可以长按**确定**，选「固定到桌面」。剩余位置优先显示最近打开的应用。

## 用 Agent 接入

在 Android TV 8.0 及以上设备安装 [CoolTV](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-1.20.0.apk)，打开一次。新装时图库为空，图标使用应用原图。

1. **连接电视**　电脑装好 Node.js 22+ 和 [ADB](https://developer.android.com/tools/releases/platform-tools)，在电视上允许这台电脑调试。
2. **打开仓库**　让 Agent 在本仓库里工作。[Skill 操作指南](.agents/skills/cooltv/SKILL.md)、[命令行工具](tools/cooltv.mjs)和[样例素材](examples/)都在里面。
3. **试试这段话**

```text
请使用 $cooltv，按仓库里的 .agents/skills/cooltv/SKILL.md 操作。
列出已授权的电视。如果有多台，先让我选。
用自带素材打包并导入「远行」壁纸和「像素」图标。遇到同名图标库先问我。
保留当前壁纸、图标和预设，完成后核对 4 件壁纸、5 个版本和 10 枚图标。
```

导入后，在「壁纸 → 图库」选《海岸微光》或《星环天文台》，就能试试视频里的两种桌面。电脑可以关掉。

也可以[只下载独立 Skill](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Skill-1.20.0.zip)。把解压出的 `cooltv` 目录放进工作区的 `.agents/skills/`，里面已包含 CLI 和样例。

<details>
<summary>自己动手导入两套样例</summary>

下载 [CLI](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-CLI-1.20.0.zip)，把[远行壁纸包](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Samples.cooltv)和[像素图标包](https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Icons.coolicons)放进解压后的 `CoolTV` 目录。在该目录运行第一条命令，再用目标电视的序列号替换 `TV_SERIAL`。

```sh
node tools/cooltv.mjs tv devices --json
node tools/cooltv.mjs tv push CoolTV-Samples.cooltv --name 远行 --serial TV_SERIAL --apply
node tools/cooltv.mjs tv push CoolTV-Icons.coolicons --name 像素 --serial TV_SERIAL --apply
```

去掉 `--apply` 可以先看导入计划。支持系统文件选择器的电视还可以[从 U 盘导入壁纸](docs/local.md)。

</details>

## 换成自己的壁纸

- **本地导入**　[整理照片和视频](docs/import.md)，[发到电视](docs/adb.md)。导入后电视保存独立副本。
- **长期订阅**　用[自己的 HTTPS 站点](docs/sharing.md)或[私有 OSS](docs/oss.md)。电视会主动检查更新，复用已缓存的文件。
- **精调桌面**　[用 CLI 编辑](docs/cli.md) · [壁纸与图标格式](docs/formats.md) · [同步机制](docs/sync.md)

「远行」含四幅 4K 插画，《星环天文台》另有 1080p 有声循环版。「像素」含十枚图标。视频用这两套样例在 Android TV 14 模拟器上录制并剪辑。壁纸栏和预设编辑器来自 1.14.0，桌面、布局和图标沿用原有演示片段。演示桌面只保留「设置」和「应用」，实际显示的应用取决于设备。

## 开发与适配

[架构](docs/architecture.md) · [设备适配](docs/device-adapters.md) · [构建](docs/build.md) · [小米电视背光实验](docs/research/tv-backlight.md) · [全部下载](https://github.com/logres/CoolTV/releases/latest)

基于 [CleanYourTV](https://github.com/Gathin23/cleanyourtv) 开发，采用 [MIT 许可](LICENSE)。[第三方声明](THIRD_PARTY.md)
