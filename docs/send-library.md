# 只传文件，稍后用遥控器导入

想让 Agent 在一次调用里完成传输、导入和回执核对，请看 [tv push](adb.md)。本页保留了手动扫描导入目录的做法。

如果电视的文件选择器不好用，可以用电脑将本地 v1 图库发送到 CoolTV 的导入目录。准备 Node.js 22 或更新版本、Android SDK Platform-Tools，以及一台已安装 CoolTV 并授权这台电脑调试的电视。

先用 `adb devices` 找到电视的序列号，确认状态是 `device`。从仓库根目录运行以下命令，用电视的实际序列号替换 `TV_SERIAL`。

```sh
node tools/send-library.mjs examples/library --serial TV_SERIAL --dry-run
node tools/send-library.mjs examples/library --serial TV_SERIAL
```

可传入 [v1 图库](formats.md) 的根目录或 `tv/live`。预演在电脑上检查图库，并列出计划发送的文件及字节数，全程只读本地文件。发送同样先检查图库，然后只写入作品清单和清单明确列出且仍在订阅的媒体。图标请用 [tv push](adb.md) 单独发送 `.coolicons`。其他文件、已退订作品和版本都会跳过。

## 发送到指定电视

| 参数 | 用途 |
| --- | --- |
| `--serial <序列号>` | 必填，使用 `adb devices` 显示的序列号 |
| `--package io.github.logres.cooltv.debug` | 仅本地调试安装使用。默认正式包 `io.github.logres.cooltv` |
| `--adb <路径>` | 指定 ADB 可执行文件，默认使用 PATH 中的 `adb` |
| `--adb-server-port <端口>` | 指定本机 ADB 服务端口，默认为 `5037` |

文件发送到 Android TV 的 `/sdcard/Android/data/<包名>/files/inbox/tv/live/`。工具先在设备建好子目录，然后逐文件校验 SHA-256。电视和电脑都需要留出暂存最大单个文件的空间。

发送成功后，在电视选择「图库 → 来源 → 本地导入 → 扫描导入目录」。重新运行同一批命令会校验电视上的文件，内容相同时直接完成。若目录中已有不同文件或上一次发送中断，请先确认并手动整理 `files/inbox`，或改用电视上的 U 盘目录选择或 [OSS](oss.md)。

## 离线测试

```sh
node --test tools/send-library.test.mjs
```

测试用合成图片、临时目录和模拟 ADB 检查文件选择、传输顺序、校验以及重复执行。
