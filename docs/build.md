# 构建和验证

发行版使用包名 `io.github.logres.cooltv`，调试版以 `.debug` 结尾。Java 源文件保留上游命名空间 `com.gathin.tvhome`。可以并排安装。面向 Android 8.0（API 26）及以上设备，编译与目标 SDK 为 34。

## Android

安装 JDK 17 和 Android SDK，准备 Platform 34、Build Tools 34.0.0 与 Platform-Tools。将 `JAVA_HOME` 与 `ANDROID_HOME` 指向安装位置，或用未纳入版本控制的 `local.properties` 指定 `sdk.dir`。仓库附带 Gradle 8.9 Wrapper 并固定发行包摘要。首次构建需要访问 Gradle 与 Maven 软件源。

在仓库根目录执行，Windows PowerShell 使用 `.\gradlew.bat`。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
./gradlew :app:assembleRelease :app:testReleaseUnitTest :app:lintRelease
```

调试包在 `app/build/outputs/apk/debug/`。发行包在 `app/build/outputs/apk/release/`，默认不签名。需要签名时用本机凭据管理工具提供以下环境变量。不要把密码写入脚本、命令行或仓库。

| 变量 | 用途 |
| --- | --- |
| `COOLTV_KEYSTORE` | 密钥库绝对路径，建议放在项目目录外 |
| `COOLTV_STORE_PASSWORD` | 密钥库口令 |
| `COOLTV_KEY_ALIAS` | 签名别名，默认 `cooltv` |
| `COOLTV_KEY_PASSWORD` | 私钥口令，未设置时沿用密钥库口令 |

发行版会运行 R8 和资源收缩。用 `apksigner verify --print-certs` 检查实际产物。升级需保持同一应用 ID、签名和递增的版本号。发布者的私钥不随源码分发。二次开发优先使用调试包或独立的应用 ID。

## 保留已有安装的配置

已经用自己的签名维护过同源桌面时，可以在同一份源码上保留安装身份。只在构建进程里指定 `COOLTV_APPLICATION_ID` 为原应用 ID、`COOLTV_VERSION_CODE` 为比已安装包更大的正整数，签名使用原证书。默认构建仍使用发行版标识。构建前核实原安装的数据格式与本版兼容。不要更改其他应用的身份或尝试跨签名覆盖。

先用 `apksigner verify --print-certs` 核对新旧签名，安装时使用 `adb -s TV_SERIAL install -r APK_PATH`。配置、预设、密钥和已缓存的媒体保存在原安装的应用目录。核对电视的桌面关联、快捷键服务和 `tv status`，不需要导出 OSS 密钥。系统提示签名冲突时停止操作，卸载可能导致数据丢失。

自定义安装使用 [ADB 工具](adb.md)、`send-library.mjs` 和 `PairTv.java` 时，要在当前进程设置相同的 `COOLTV_APPLICATION_ID` 并明确传入 `--package`。只设置环境变量不会改变命令默认目标。配置和签名材料保存在仓库外。

## 电脑工具

使用 Node.js 22+，FFmpeg 和 FFprobe 位于 PATH 时可运行媒体集成测试。构建工具之外没有 npm 运行时依赖。以下检查使用本地或合成数据。

```sh
node --test tools/core/test/*.test.cjs tools/*.test.mjs
node tools/cooltv.mjs check examples/library
node docs/research/backlight.mjs --check
javac --release 17 -encoding UTF-8 -d app/build/pair-test tools/PairTv.java tools/PairTvTest.java
java -cp app/build/pair-test PairTvTest
```

Android Studio 外也能在专用 Android TV 模拟器上验收。用 `node tools/cooltv.mjs tv devices --json` 识别模拟器，给后续命令指定 `--serial`。新安装先运行一次 `tv open`，再按 [ADB 指南](adb.md) 检查导入数量、重复任务回执、选择图片或视频后的 `active` 字段。独立 ADB 服务可传 `--adb-server-port`。

## 只用电脑试用

在 Android Studio 的 Device Manager 创建 Android TV 14 虚拟设备，例如 `cooltv_api34`。打开模拟器窗口就能用方向键和确定键操作。需要 Agent 在后台验收时，也可从 Android SDK 的 `emulator` 目录运行下面的命令，将名称换成你的虚拟设备名。

```sh
emulator -avd cooltv_api34 -no-window -no-audio -no-snapshot -no-boot-anim
adb devices
adb -s TV_SERIAL install -r CoolTV-1.2.0.apk
```

把 `TV_SERIAL` 换成列表里该模拟器的序列号，APK 使用实际下载路径。然后按 [ADB 指南](adb.md) 的 `open` 和 `push` 顺序导入示例。结束时用 `adb -s TV_SERIAL emu kill` 关闭这台模拟器。演示在 Windows 主机直接运行，使用 WHPX 加速。模拟器的预装应用取决于镜像，无法替代实机验证背光或厂商菜单。

## 验收要点

1. 在空数据的 Android TV 上打开「壁纸」，检查「本地导入」「HTTPS 订阅」和「OSS 订阅」。拒绝或取消文件选择后应能返回。
2. 导入两张图片和视频，移走导入源并重启应用。检查本地预览和播放，重新导入时核对数量和手动配置。
3. 使用 [v1 示例](../examples/library)，核对四件、五个版本。切换《星环天文台》的图片与视频，检查声音、全屏和返回焦点。
4. 在已选列表按左滑开，按右收回，再分两次按左移出。短按确定拿起，上下排序，再按确定放下。两页分别长按确定查看大图，上下选版，返回后检查焦点，重启后检查顺序。关闭无障碍服务时，普通应用入口和壁纸操作仍可用。
5. 需要验证 OSS 时，用独立测试桶和独立只读身份。离线配对测试只验证协议与工具。实际发布和流量可能产生费用，按 [OSS 指南](oss.md)检查权限、增量刷新、断网与解绑。
6. 在目标机型上另行验证厂商面板、按键分发、文件选择器和视频解码。见[设备适配](device-adapters.md)。
