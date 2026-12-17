#!/usr/bin/env node
import { pathToFileURL } from 'node:url';

const help = `CoolTV 1.6.0    node tools/cooltv.mjs <命令> [参数]

电视
  tv devices                                 列出已连接设备
  tv open                                    在前台打开 CoolTV
  tv status | dock | list                    读取状态、桌面应用顺序、作品与版本
  tv icons [--app 包名] [--source 来源]       查看或设置整套、单独应用图标
  tv oss <icons|wallpapers> --mode <once|sync|pause>  从已配对的 OSS 导入一次、持续同步或暂停
  tv push <目录或单个资源包>                   发送图库、.cooltv 或 .coolicons
  tv subscribe <HTTPS 地址>                   新增一个静态图库订阅
  tv unsubscribe https                       停止 HTTPS 订阅，保留缓存
  tv use <作品 ID> | preset <编号>            固定壁纸或切换预设
  tv refresh | result <任务 ID>              刷新订阅或查询进度
  除 devices 外均需 --serial <序列号>。OSS 配对用 java tools/PairTv.java pair。

电脑
  import <文件或目录...> --library <图库>      生成或追加媒体与构图
  list --library <图库> | --config <配置>     查看本地或 OSS 图库
  edit <作品 ID> --library <图库>             调整订阅、版本和构图
  icon <包名> --library <图库>                新增、替换或停用图标
  check <图库>                               校验清单和媒体
  pack <图库> --out <文件.cooltv>             分享可离线导入的壁纸包
  export <图库> --out <新目录>                导出静态 HTTPS 图库
  pack-icons <图库或图标清单> --out <文件.coolicons>  单独导出图标包

私有 OSS
  seed <图库> --config <配置>                 首次发布到空前缀
  init --config <配置>                       只补缺少的空清单
  sync <图库> --config <配置>                 合并增量更新
  sync-icons <图库或图标包> --config <配置>    只按包名合并图标

写操作默认预演。--apply 执行，--json 输出结构化结果，<命令> --help 查看参数。`;

export async function run(args) {
  const [command, ...rest] = args;
  if (!command || command === '--help' || command === '-h') return console.log(help);
  if (command === '--version') return console.log('1.6.0');
  switch (command) {
    case 'pack': case 'export': case 'pack-icons':
      return (await import('./pack.mjs')).runPack(args);
    case 'tv': return (await import('./tv.mjs')).runTv(rest);
    case 'import': return (await import('./import.mjs')).runImport(rest);
    case 'sync': return (await import('./sync.mjs')).runSync(rest);
    case 'check': case 'list': case 'edit': case 'icon': case 'init': case 'seed': case 'sync-icons':
      return (await import('./manage.mjs')).runManage(command, rest);
    default: throw Error('未知命令。运行 node tools/cooltv.mjs --help 查看用法');
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const args = process.argv.slice(2);
  try {
    await run(args);
  } catch (error) {
    // Keep stdout usable for a TV receipt even when the job only partially succeeded.
    let message = error.message || '操作失败';
    if (error.code?.startsWith('ERR_PARSE_ARGS')) message = '启动参数无效，请用 --help 核对参数';
    else if (error.code && error.syscall) message = '操作失败（' + error.code + '）';
    console.error(args.includes('--json') ? JSON.stringify({ ok: false, error: message, token: error.token, next: error.next }) : message);
    process.exitCode = 1;
  }
}
