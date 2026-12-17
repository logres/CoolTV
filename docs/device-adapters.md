# 设备适配与桌面配置

CoolTV 可以作为普通应用启动。先确认方向键、确定、返回和视频播放正常，再决定是否把它选为默认桌面。有的电视会保留厂商桌面或拦截 Home 键，这类设备依然可以从应用列表打开。不要禁用原桌面。

## 应用入口从哪里来

[AppAdapter](../app/src/main/java/com/gathin/tvhome/AppAdapter.java) 向 Android 查询可启动的应用，读取显示名并按设备设置排列。[PosterHome](../app/src/main/java/com/gathin/tvhome/PosterHome.java) 把这些应用放入桌面。应用图标可以用[单色图标清单](formats.md)替换。应用本身需要另外安装，第三方的内容与账号服务由相应应用提供。

桌面和应用列表通过 [PosterIcon](../app/src/main/java/com/gathin/tvhome/PosterIcon.java) 读取来源。默认保留应用原图，缺失时用[内置图形](../app/src/main/java/com/gathin/tvhome/BuiltinAppIcons.java) 兜底。从首页「图标」[预览和切换主用库](sharing.md)。没有匹配的应用沿用原图。

在桌面或「全部应用」长按确定，可固定、取消固定或查看应用信息。固定两项后可以调整位置，固定四项后再添加会让你选择替换对象。剩余位置按最近使用、旧手排和配置补位。取消固定后，最近用过的应用仍可能留在桌面。

「常用」排在「全部」上方，有记录时默认打开。上排「使用最多」取最近 64 次从 CoolTV 启动的应用，至少两次才上榜，同次数时最近打开的靠前。下排「最近打开」按时间倒序补充，打开一次就能出现。每排最多五个，两排不重复。没有重复使用时只显示最近一排，全新安装先打开「全部」。旧版的最近使用记录可直接沿用，未记录的次数不做推算。

项目图片和视频在 Android TV 14 模拟器录制。录制时在模拟器的 `config.json` 中用 `hidden_apps` 隐藏了预装内容应用，仅展示系统设置和应用入口。默认配置不会把这些应用隐藏，也不会下发演示用的设置。

## 桌面和快捷侧栏

在桌面双击遥控器菜单键可打开快捷侧栏。上下键移动，确定或向右进入，返回或向左退出。遥控器缺少菜单键时，可从时钟旁的齿轮进入设置和输入源。

跨应用快捷键为可选项。仅在需要时到系统无障碍设置里开启 CoolTV 的快捷侧栏服务。它能接收按键事件，不记录按键，也没有读取窗口内容的能力。部分系统会优先处理菜单键。关闭服务后，在系统把菜单键交给桌面的前提下，桌面仍能响应双击。

| 功能 | 入口显示的条件 |
| --- | --- |
| 信号源 | 系统输入源选择器、小米原生入口或 Android TV Input Framework 能提供输入列表 |
| 图像与声音 | 有系统显示或声音设置页 |
| 蓝牙、网络和系统设置 | 有对应的可调用系统设置页，分别检查 |
| 手柄 | 小米设置开放手柄配对页，同时可用时合并到蓝牙子菜单 |
| 氛围灯 | 小米设置提供灯效面板，设备能报告受支持的灯效状态 |
| 电视亮度 | 固件提供可调用的原生亮度浮窗接收器 |

侧栏每次打开时检查设备能力。系统页面不可调用时会尝试当前功能的其他已知入口。广播送达也可能被厂商忽略，适配新型号时要以实际打开面板为准。系统背光、自动亮度与灯效由固件管理。桌面的「壁纸明暗」只调画面层，时钟和应用按钮保持原有亮度。

## 可选的 config.json

大多数设置可以在电视上完成。需要预先指定应用或遥控器默认值时，参考 [config.json](../examples/desktop/config.json)。这个文件是桌面设置，壁纸独立使用 [v1 图库格式](formats.md)。

正式版的默认配置路径为 `/sdcard/Android/data/io.github.logres.cooltv/files/config.json`。调试版把包名换成 `io.github.logres.cooltv.debug`。首次启动应用后检查目录。复制前检查目标文件是否已存在，保留已有设置，并在完成编辑后重新启动应用。电视端已保存的选项在对应字段上优先生效。

| 字段 | 作用 |
| --- | --- |
| `dock_apps`、`fill_dock` | 固定项和最近使用之后的候选包名顺序，是否用已安装的应用补足空位 |
| `hidden_apps` | 从列表隐藏指定的应用，不卸载应用 |
| `app_library` | 应用库入口 |
| `animations`、`advanced_effects`、`reduced_motion` | 桌面动效、增强效果和减少运动 |
| `home_idle_clock_minutes` | 桌面空闲多少分钟后显示时钟，0 表示关闭 |
| `input_key_keycodes`、`settings_key_keycodes` | 厂商遥控器的输入和设置按键码数组，仅在已核实按键时配置 |

## 增加新的厂商适配

1. 查看 [SidebarDestinations](../app/src/main/java/com/gathin/tvhome/SidebarDestinations.java)，优先使用 Android 公开设置 Intent。再检查系统应用是否启用、导出，CoolTV 是否有权调用。
2. 专属功能可参考 [XiaomiSidebar](../app/src/main/java/com/gathin/tvhome/XiaomiSidebar.java) 分离到单独的适配类。相同组件如果也会出现在缺少硬件的型号上，再加一项能力探测。只在 [Manifest](../app/src/main/AndroidManifest.xml) 声明需要查询的包或动作。
3. 检查新机型能否选文件、识别移动存储、播放示例视频。文件选择器缺失时保留文件管理器打开和[电脑发送](send-library.md)的方案。
4. 在通用 Android TV 上验证不支持的入口隐藏，再在目标型号上实际打开各面板，直接返回并核对焦点。分别确认未启用和启用快捷侧栏服务时的按键行为。记录设备型号、系统版本、可用入口和未通过项，去除序列号、网络地址和账户信息。

开发环境见[构建指南](build.md)。历史亮度实验及局限见[小米电视背光记录](research/tv-backlight.md)。
