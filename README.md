<h1 align="center"><img src="docs/media/cooltv.svg" width="40" alt=""> CoolTV</h1>

<p align="center"><strong>换张壁纸，Android TV 桌面跟着换布局和配色。</strong></p>

<p align="center"><a href="https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Intro.mp4">▶ 36 秒看懂 1.20.0</a>　<a href="https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-1.20.0.apk">下载 CoolTV 1.20.0</a>　<a href="#用-agent-接入">用 Agent 接入</a></p>

<a href="https://github.com/logres/CoolTV/releases/download/v1.20.0/CoolTV-Intro.mp4">
  <picture>
    <source media="(prefers-reduced-motion: reduce)" srcset="docs/media/home.jpg">
    <img src="docs/media/desktop.webp" alt="海岸微光的应用栏在灯塔左侧。换成星环天文台后，时钟和应用移到底部。按返回键收起菜单。" width="100%">
  </picture>
</a>

灯塔在右边，时钟和应用就靠左。换到星空，应用栏落到底部，给行星和极光留出整片天空。**按一下返回键，只看壁纸。再按一下，回到桌面。**

CoolTV 会比较画面四个区域的明暗和细节，优先把菜单放在留白处，再从画面中取色。壁纸自带推荐布局时直接沿用。你也可以逐张调整，电视会记住你的选择。

## 拿起遥控器

桌面按一次**菜单键**打开壁纸栏，再按一次收起。双击打开快捷侧栏。没有菜单键，也可以直接选桌面上的「壁纸」。

| 固定一张 | 轮换一组 |
| :--- | :--- |
| ![星环天文台的版本和设为固定壁纸按钮](docs/media/versions.jpg) | ![轮换页中的全部、预设和管理预设入口](docs/media/wallpaper-bar.jpg) |
| 在「固定」页选「更换壁纸」，或在「轮换」页选「图库」。按**确定**看大图，按 **↓** 展开操作栏，选「设为固定壁纸」。 | 切到「轮换」。上下选预设，左右试看，按**确定**应用。想自己组一套，选「管理预设」，再选一个编号。 |
| **换一个版本** | **调整播放顺序** |
| ![图库左侧选图，右侧同步预览](docs/media/presets.jpg) | ![在已选中按左，整行滑开，再按左移出或按右取消](docs/media/slide-out.jpg) |
| 编辑预设时，按**确定**加图。长按**确定**看大图，左右翻作品，上下切版本，按**确定**选用。换版不改变顺序。 | 在「已选」按**确定**拿起，上下移动，再按**确定**放下。按 **←** 滑开，再按 **←** 移出。按 **→** 取消，移错了可以[撤销](docs/local.md#在电视上编辑预设)。 |
| **挪一挪应用栏** | **换一套图标** |
| ![桌面在左边实时预览，右侧选择布局](docs/media/layout.jpg) | ![像素图标库里的十枚图标](docs/media/pixel.jpg) |
| 选「布局」，用方向键预览四个位置。图片和视频可以各用一套布局，随时能恢复推荐。 | 选「图标」，打开一套图标，按**确定**看深浅底预览。选「设为主用」切换整套，没覆盖的应用沿用原图。 |

常用应用可以长按**确定**，选「固定到桌面」。位置满了就选「替换桌面应用」。其余位置优先显示从 CoolTV 最近打开的应用。

<details>
<summary>快捷侧栏、动效和存储空间</summary>

| 双击菜单键 | 齿轮 → 桌面设置 |
| :--- | :--- |
| ![桌面快捷侧栏](docs/media/sidebar.jpg) | ![桌面设置中的常规与扩展分组](docs/media/settings.jpg) |
| 桌面双击无需额外权限。想在其他应用里也能用，到「扩展」分组开启[跨应用侧栏](docs/device-adapters.md#桌面和快捷侧栏)。 | 「界面动效」统一控制转场和焦点动画。「存储空间」可查看占用。退订后，无引用的订阅副本满 7 天自动回收。 |

输入源、图像与声音等入口会随设备变化。全屏播放 4K 视频时，可以在「壁纸 → 调节」里试用[全屏 4K](docs/local.md#全屏视频)。静图保持原来的显示方式。

</details>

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

导入后，打开「壁纸」，从「更换壁纸」或「图库」选《海岸微光》或《星环天文台》，就能试试视频里的两种桌面。电脑可以关掉。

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

想参考其他画面的摆法，可以翻一翻[25 件作品的来源和布局](docs/collection.md)。

- **本地导入**　[整理照片和视频](docs/import.md)，[发到电视](docs/adb.md)。导入后电视保存独立副本。
- **长期订阅**　用[自己的 HTTPS 站点](docs/sharing.md)或[私有 OSS](docs/oss.md)。电视会主动检查更新，复用已缓存的文件。
- **精调桌面**　[用 CLI 编辑](docs/cli.md) · [壁纸与图标格式](docs/formats.md) · [同步机制](docs/sync.md)

「远行」含四幅 4K 插画，《星环天文台》另有 1080p 有声循环版。「像素」含十枚图标。视频全程使用 CoolTV 1.20.0 公开版和这两套样例，在 Android TV 14 模拟器上实录并剪辑，部分操作已加速。演示桌面只保留「设置」和「应用」，实际显示的应用取决于设备。

## 开发与适配

[架构](docs/architecture.md) · [设备适配](docs/device-adapters.md) · [构建](docs/build.md) · [小米电视背光实验](docs/research/tv-backlight.md) · [全部下载](https://github.com/logres/CoolTV/releases/latest)

基于 [CleanYourTV](https://github.com/Gathin23/cleanyourtv) 开发，采用 [MIT 许可](LICENSE)。[第三方声明](THIRD_PARTY.md)
