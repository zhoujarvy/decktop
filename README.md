# Decktop

> Windows 11 桌面小组件套件：一叠贴在桌面上的毛玻璃卡片。基于 [zebar](https://github.com/glzr-io/zebar) v3.3.1。

Windows 11 桌面常驻小组件，基于开源框架 [zebar](https://github.com/glzr-io/zebar) v3.3.1。
贴桌面置底、深色毛玻璃卡片风、插件化卡片注册表、可视化设置面板（中英双语）、卡片可拖动磁吸排列。

## 卡片一览

| 卡片 | 内容 | 数据源 | 刷新 |
|---|---|---|---|
| 本机状态 | 主机名 / CPU / 内存 / 实时网速 | zebar 内置 provider | 2-3s 推送 |
| 时钟 | 时间（24h/秒可配）+ 日期 + 农历/生肖/节气 | 内置 solarlunar | 每秒 / 跨天 |
| 日历 | 月历网格（周一起）+ 今日高亮 + 点击日期查农历 + 翻月 | 内置 solarlunar | 交互即时 |
| 天气 | 当前天气（图标+温度）+ 7 天预报（图标 + 最高/最低温） | [open-meteo](https://open-meteo.com)（免 Key，CORS 直连） | 30 分钟 |
| GLM · Code Plan | 用量进度条 + **窗口时间进度条**（倒计时，h:mm）+ 重置时间 + 余额 | 智谱 `/api/monitor/usage/quota/limit` + `/api/biz/account/query-customer-account-report` | 10 分钟 + 每分钟走字 |
| NAS 状态 | CPU/内存/磁盘卷/Docker 容器存活，离线自动探活恢复 | 飞牛 fnOS 上的 [FNOS-API](https://github.com/heijiangangqin/FNOS-API)（REST :9932） | 10s / 60s |
| 拓竹打印 | 状态徽标（空闲/准备/打印中/暂停/完成/失败）+ 任务名 + 进度条 + 剩余时间/层数 + 喷头/热床温度 + HMS 报错提醒 | NAS `aggregator/` 内置 MQTT 直连（:8900 顶层扁平字段兼容） | 10s |
| 设置 | 卡片开关（即时）/ 语言（即时）/ 时钟样式 / 城市 / GLM Key / NAS 配置 / 拓竹桥配置 / 恢复自动排列 | localStorage（同 pack 共享） | 即时 |

## 核心机制

- **插件化**：卡片登记在 `pack/shared/cards.js`（纯 JSON 注册表），`python tools/build-pack.py` 据此生成 `zpack.json`。**新增卡片 = 建目录（index.html + app.js）+ 注册表加一行 + 跑构建脚本 + 重启 zebar**
- **共享配置**：同 pack 的 widget 同源共享 localStorage（`dw.config`），设置面板写入后各卡片经 storage 事件 + 3s 轮询双通道热生效
- **动态布局**：`pack/shared/boot.js` 按启用卡片自动堆叠右列（放不下自动换列）；卡片可按住标题行拖动，松手磁吸对齐，位置持久化，设置里可一键恢复自动排列
- **禁用即关闭**：取消勾选的卡片由 boot.js 自关闭，重新勾选立即拉起
- **零外网框架依赖**：zebar 客户端 API 与 solarlunar 农历库均内置本地（`shared/zebar.bundle.js` / `shared/solarlunar.min.js`）

## 目录结构

```
├─ pack/                      ← junction 映射到 ~/.glzr/zebar/decktop
│  ├─ zpack.json              ← 构建产物（勿手改）
│  ├─ config.js               ← 出厂默认值（gitignore，含密钥）
│  ├─ config.example.js       ← 配置模板
│  ├─ shared/
│  │  ├─ cards.js             ← 卡片注册表（插件入口）
│  │  ├─ boot.js              ← 布局/拖动磁吸/配置热更新/多语言/打开卡片
│  │  ├─ i18n.js              ← 中英文字典（加语言=加一个对象）
│  │  ├─ style.css            ← 统一深色毛玻璃样式
│  │  ├─ zebar.bundle.js      ← zebar API 本地打包（esbuild 产物）
│  │  └─ solarlunar.min.js    ← 农历库（ISC，1900-2100）
│  ├─ system/ clock/ calendar/ weather/ glm-balance/ nas/ bambu/
│  ├─ settings-bar/           ← 列底设置入口细条
│  └─ settings/               ← 设置面板（居中悬浮，头部固定 + 内容滚动）
├─ bridge/                    ← 拓竹 MQTT→HTTP 桥（独立可选；功能已被 aggregator 内置 MQTT 吸收）
│  ├─ bambu_bridge.py         ← 纯标准库单文件：手写 MQTT 3.1.1 + HTTP 端点
│  ├─ docker-compose.yml      ← python:3.12-alpine 挂载运行（无构建）
│  └─ README.md               ← 协议/部署/坑位
├─ aggregator/                ← 状态聚合服务（GLM/NAS/拓竹 → 一个 JSON；内置拓竹 MQTT 直连）
│  ├─ status_aggregator.py    ← 纯标准库单文件：内置 MQTT + /status 结构化 + /kwgt 扁平
│  ├─ docker-compose.yml      ← python:3.12-alpine 挂载运行（无构建）
│  ├─ .env.example            ← 凭证模板（含 BAMBU_HOST/SN/ACCESS_CODE）
│  └─ README.md               ← 部署/KWGT 公式/HTTPS/字段表
├─ app/                       ← 原生 Android APP（状态面板 + 桌面小部件）
│  ├─ build.ps1               ← 无 Gradle 直出 APK（aapt2/javac/d8/apksigner）
│  ├─ src/main/AndroidManifest.xml
│  ├─ src/main/res/           ← 布局/drawable/widget 配置（全 XML）
│  ├─ src/main/java/com/decktop/status/   ← 主页/设置/Widget/调度
│  └─ status-panel.apk        ← 构建产物（构建后生成）
└─ tools/build-pack.py        ← 注册表 -> zpack.json 构建
```

## 配置

首次使用：复制 `pack/config.example.js` 为 `pack/config.js` 填默认值。日常修改直接用设置面板（点击桌面右下"设置"条）：

- 卡片开关 / 界面语言 / 24 小时制 / 显示秒 —— 即时生效
- 天气城市（保存时经 open-meteo geocoding 自动解析经纬度）
- GLM API Key（`{id}.{secret}`，open.bigmodel.cn）
- NAS：FNOS-API 地址 / Token / 关注容器（逗号分隔，空=全部）
- 拓竹打印：状态桥地址（在 NAS 上部署 [bridge/](bridge/README.md) 后填，如 `192.168.0.100:8899`）/ 访问令牌（可选）

用户设置持久化在 localStorage，优先级高于 config.js；重置方法：设置面板改回，或浏览器 DevTools 清 `dw.config`。

## 构建与更新

```bash
python tools/build-pack.py          # 改注册表/白名单后重新生成 zpack.json
# 重启 zebar：托盘退出 -> 重新打开 -> zebar.exe startup（或勾选开机自启）
```

**新增 widget 的上线清单**（缺一卡片窗口不会出现）：
1. `cards.js` 注册 + `python tools/build-pack.py`
2. `~/.glzr/zebar/settings.json` 的 `startupConfigs` 数组加一行 `{pack, widget, preset}`
3. 重启用 **`zebar.exe startup`**——它读 startupConfigs 拉起全部窗口；**无参启动只恢复上次会话的窗口集合**，新 widget 不会出现

改动前端文件后若未生效，是 WebView 缓存——把对应 html 里 `?v=N` 版本号 +1。

重建 zebar 本地包（升级 zebar 版本时）：

```bash
npm i zebar @tauri-apps/api esbuild
printf "import * as zebar from 'zebar';\nimport { LogicalPosition, PhysicalPosition } from '@tauri-apps/api/window';\nimport { invoke } from '@tauri-apps/api/core';\nwindow.ZEBAR = Object.assign({}, zebar, { LogicalPosition, PhysicalPosition, rawInvoke: invoke });\n" > entry.mjs
npx esbuild entry.mjs --bundle --minify --format=iife --outfile=../pack/shared/zebar.bundle.js
```

## 安装（给其他用户）

前置：Windows 10/11 + [zebar](https://github.com/glzr-io/zebar)（`winget install glzr-io.zebar`）

**方式一：克隆本仓库**

```bat
git clone https://github.com/zhoujarvy/decktop
cd decktop
install.bat
```

**方式二：zebar Marketplace**（上架后）

zebar 托盘 → Marketplace → 搜索 `decktop` → Install。

各卡片数据源可选：时钟/日历/本机状态开箱即用；天气在设置面板改城市即可；GLM 卡需智谱 API Key；NAS 卡需飞牛 fnOS + FNOS-API（卡片和设置面板内有引导文案）。升级：`git pull` 后重启 zebar。

## 开发部署（换机器/源码方式）

```bat
mklink /J "%USERPROFILE%\.glzr\zebar\decktop" "<repo>\pack"
```

## 手机端查看（原生 APP / KWGT / HA / 小爱）

桌面卡片的三路数据可以聚合成一个只读 JSON 给手机用，见 [aggregator/README.md](aggregator/README.md)。

- 部署：`cd aggregator && cp .env.example .env && vi .env && docker compose up -d`
- 端点：`/status`（分组结构）、`/kwgt`（KWGT 直接按路径取）、`/healthz`
- **必须 HTTPS**：Android 9+ 默认禁明文 HTTP，KWGT 自身的网络配置改不了；推荐 Tailscale MagicDNS + HTTPS 证书
- 凭证（GLM Key / FNOS Token / 桥 Token）只留服务端，手机只拿 `?token=` 或 Bearer 令牌
- 巴法云只适合做"问小爱"的语音出口（米家 App 里看不到读数卡片）；看数值本身用 APP 或 KWGT/HA

### 原生 Android APP（`app/`）

小米/HyperOS 手机用的原生 APP，**零第三方依赖、无 Gradle**。两种数据源模式（设置页切换）：

| | 聚合服务器模式 | 设备直连模式 |
|---|---|---|
| 前置条件 | 部署 aggregator（NAS/任意常开机器） | 无，装了就填参数 |
| 配置项 | 服务器地址 + API Token | GLM Key + 飞牛地址/Token + 拓竹 IP/SN/访问码 |
| 拓竹数据 | 常驻 MQTT 连接，实时 | 刷新时短连接查询，通知延迟≈刷新间隔 |
| 打印通知 | 实时（常驻连接检测状态转变） | 延迟一拍 |
| 网络要求 | 任意可达（含 Tailscale 外网） | 须与 NAS/打印机同一局域网 |
| 适用人群 | 有 NAS/服务器的用户 | 零部署用户 |

- **直连模式实现**：aggregator 三路采集（GLM 额度/余额双接口、FNOS-API 四接口、拓竹 MQTT 3.1.1 手写报文短连接）移植为纯 Java（`app/src/main/java/com/decktop/status/direct/`），产出与 `/status` 同构 JSON——渲染层/widget 层零改动；MQTT 报文已与 Python 实测版逐字节比对一致
- **⚠ 拓竹直连互踢**：A1 仅容忍 1 条局域网 MQTT 连接（踩坑13）。NAS 已部署 aggregator 或正用 Bambu Studio 的用户**不要**开拓竹直连（会互踢，aggregator 5 秒退避自动重连也救不回 APP 那边）——拓竹直连只适合没有桥的用户，设置页有此警告
- **主页**：GLM（已用%大字 + 用量条 + 窗口时间条 + 重置倒计时 + 余额）、NAS（CPU/内存条 + 存储卷条 ×3 + 容器存活点阵）、拓竹（6 色状态徽标 + 进度大条 + 层数/剩余 + 喷头/热床温度条 + HMS 报警）
- **桌面小部件 4 个，全部 4x2**：状态总览 + GLM / NAS / 拓竹三个横向布局独立卡，进度条程序位图着色；更新走实例级+provider 级双通道（MIUI 桌面兼容）
- **设置页**：数据源模式切换（聚合/直连）+ 双模式各自配置 + 测试连接（逐模块报状态）+ 模块开关 + 通知开关
- **打印完成/失败通知**：检测到拓竹打印结束发系统通知（Android 13+ 首次启动请求通知权限）
- **自动刷新**：打印中每 5 分钟、空闲每 30 分钟（AlarmManager 精确闹钟——这是定时刷新机制而非提醒闹钟）；打开 APP 即刷；断网显示缓存
- 构建产物：`app/status-panel.apk`，构建：`powershell app/build.ps1`（构建链内置 `.build/`：aapt2 + JDK17 + d8，Windows 中文路径会踩 aapt2/JVM 编码坑，脚本已自动镜像到 ASCII 临时目录处理）
- HyperOS 手动设置（系统限制）：给 APP 开「自启动」+ 省电策略「无限制」，否则锁屏后 widget 停止刷新；设置页可查「上次小部件刷新时间」「桌面绑定实例」判断系统是否拦截

## 踩坑记录（重要，都是实测踩出来的）

## 踩坑记录（重要，都是实测踩出来的）

1. **includeFiles 必填**：zpack.json 每个 widget 必须配 `includeFiles` glob 白名单，否则 zebar 资源服务器对所有文件 404。globset 的 `*` 不跨目录，子目录必须 `**/*.js`
2. **自定义 API 走 curl 而非 fetch**：widget 内 fetch 受 CORS 限制；在 `privileges.shellCommands` 声明白名单后用 `zebar.shellExec('C:\\Windows\\System32\\curl.exe', [...])`（绝对路径防 PATH 里 Git 的 curl 抢先）。`argsRegex` 匹配的是**参数数组 join 后的整串**（部分匹配），必须 `^...$` 全串锚定
3. **setPosition 必须用类型对象**：Tauri v2 的 `setPosition` 不接受裸 `{x,y}`，要用 `LogicalPosition`/`PhysicalPosition`（本地包已暴露在 `ZEBAR.LogicalPosition`）
4. **invoke 参数风格不确定**：widget 内调用 `start_widget_preset` 等命令时 camelCase/snake_case 的接受度不稳定，`DW.openWidget()` 内置三级回退（snake → camel → 包装函数）
5. **zebar 资源服务器（127.0.0.1:6124）可能随进程异常挂掉**：所有卡片变"无法访问此页面"时，重启 zebar 进程即恢复
6. **offsetX 方向**：`top_right` 锚点下正值向屏幕外，内缩要写负值
7. **GLM 官方余额接口已下线**：`/api/paas/v4/users/balance_info` 404；可用替代为 `/api/biz/account/query-customer-account-report`（余额）与 `/api/monitor/usage/quota/limit`（额度池，含 5 小时窗口用量与 nextResetTime），API Key 直接 Bearer 无需 JWT
8. **WebView 缓存**：改 js/css 后旧内容可能被缓存，`?v=N` 版本号强制刷新
9. **Tailscale Docker 默认 userspace 网络**（无法被外部主动连接），必须显式 `TS_USERSPACE=false`；`TS_AUTH_ONCE=true` 无 authkey 时会超时退出进入重启循环
10. **FNOS-API**：响应结构为 `{success, data}`；CPU 在 `data.cpu.busy.all`，内存 `data.mem.total/used`，存储 `data.storage/overview` 的 `array[]`（fssize=总量, frsize=空闲），容器 `data.docker/container/ls`（docker API 风格）
11. **拓竹 A1 的 MQTT 用户名是 `bblp`**（P1/X1 系列社区文档写 `bblb`，A1 实测会拒 rc=5）；且 report 字段直接挂在 `print` 下（`print.gcode_state`、`print.nozzle_temper`），没有云端 API 那层 `print.print_status` 嵌套
12. **手写 MQTT 收包循环的纪律**：每条报文的 body 必须消费（含 SUBACK/PINGRESP），否则字节流失步；半包读超时必须重连同步而非当空闲；Python SSL socket 读超时抛 `SSLError("The read operation timed out")` 而非 `socket.timeout`
13. **A1 仅容忍 1 条 MQTT 局域网连接**：Bambu Studio 直连时会与桥互踢（桥自动重连）；两个桥同时跑也会互踢，只能部署一个
14. **compose 项目名撞车**：飞牛 `/vol2/docker/<app>/app` 部署约定下 compose 默认项目名都是 `app`，`down` 会误删别的应用容器——compose 里显式写 `name:` 隔离
15. **zebar 无参启动 ≠ startup**：`zebar.exe`（无参）只恢复上次会话打开的窗口；`zebar.exe startup` 才按 `~/.glzr/zebar/settings.json` 的 `startupConfigs` 拉起全部卡片。新 widget 必须补进 startupConfigs 再用 startup 启动，否则永远不出现（本机排查时用 WebView2 调试端口 `WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS=--remote-debugging-port=9222` + CDP 可直接连进 widget 页面看 console/执行 JS，是诊断 widget 白屏/无数据的一锤定音手段）
16. **Windows 中文路径 × Android 构建链**（`app/build.ps1`）：① aapt2 无法打开含中文的路径（报 `error: failed to open directory (2)`），res/manifest/android.jar 须镜像到纯 ASCII 目录再喂给 aapt2；② javac 按 GBK 读 `@sources.txt` 参数文件，中文源码路径要用 `WriteAllLines(..., Encoding.GetEncoding(936))` 写入；③ apksigner（JVM）对中文路径 `canonicalize` 抛 `Bad pathname`，签名须在 ASCII 目录内完成后拷出；④ PowerShell 5.1 按 ANSI 读无 BOM 的 UTF-8 脚本（中文注释/中文字符串会乱码炸解析），build.ps1 保持纯 ASCII、APK 产物名也用 ASCII
17. **RemoteViews 无法给 ProgressBar 动态着色**：`setProgressTintList` 不存在于 RemoteViews API；widget 里的进度条用 ImageView + 程序绘制圆角位图（`setImageViewBitmap`）实现任意着色
18. **RemoteViews 支持反射式 `setInt`**：`rv.setInt(id, "setColorFilter", color)` 可给 ImageView 的 shape 点着色（`setColorFilter(int)` 是 ImageView 本身的 int 参数方法，ColorStateList 参数的方法不行）
19. **PowerShell 5.1 × 构建工具 stderr**：javac/aapt2 的**警告**（如"使用或覆盖了已过时的 API"）走 stderr，会被 PS 包装成 ErrorRecord；`$ErrorActionPreference="Stop"` 时直接中止脚本。build.ps1 用 `Continue` + `$LASTEXITCODE` 判错；外层调用更不要 `2>&1`（会把整次构建误报成失败，实际产物已生成）
20. **MIUI/HyperOS 桌面 widget 更新**：`updateAppWidget(ComponentName, rv)` provider 级更新在部分小米桌面上不可靠，须叠加 `updateAppWidget(int id, rv)` 实例级更新（onUpdate 传入的 appWidgetIds）；未开自启动的 APP 在 MIUI 上收不到任何广播（含 widget 的 APPWIDGET_UPDATE），widget 会停留在占位内容——在 APP 设置页内置"上次小部件刷新时间"作为可观测指标
21. **桌面卡片 localStorage 压制 config.js**：zebar 的 dw.config 优先级高于 config.js 初始默认值；用户曾在设置面板保存过的项（如拓竹地址），改 config.js 无效，须 CDP 直改页面 localStorage（`WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS=--remote-debugging-port=9222` 启动后连 /devtools/page 执行 JS）
22. **HyperOS widget 卡"绿色机器人+下载箭头"占位**：这是小米桌面（com.miui.home）的 widget 加载中状态，说明绑定后从未完成首次渲染——旁加载（sideload）APK 尤其常见。代码侧三层兜底：① `updatePeriodMillis` 不要写 0，给系统级每 30 分钟兜底广播（自启动闹钟被杀也有一层）；② 覆写 `onAppWidgetOptionsChanged` 抓住"widget 添加/调整大小完成"时机主动刷一次；③ APP 打开时主动 `updateAll` 推全部实例。用户侧解锁（按序）：系统设置→应用→开「自启动」+ 省电策略「无限制」→ 删除桌面上卡占位的 widget 重新添加 → 看设置页「上次小部件刷新时间」是否走动。另注意 `onAppWidgetOptionsChanged` 官方签名第 3 参是**单数 `int appWidgetId`**（不是 `int[]`），写错签名 `@Override` 直接编译失败；用 `javap` 反编译 android.jar 里的 `AppWidgetProvider` 核对方法签名
23. **HyperOS 4（Flutter 版桌面）widget 卡占位：aapt2 不给 versionCode 装出来是 0，launcher 判 provider invalid（本案真凶）**：无 Gradle 构建链（aapt2 link）不会自动补 versionCode/versionName，APK 装出来 `versionCode=0 versionName=null`。HyperOS 4 桌面（com.miui.home，Flutter+Rust 实现）冷启动加载 launcher 数据库时对这种包直接报 `load_pending_app_widget invalid provider or missing component`，把 widget 条目打入 restore 死循环（`load_app_widget: restore widget` + `mark_deletes: {条目id}` + item_flags=8）——之后**widget 绑定成功、views 推送成功**（`dumpsys appwidget` 显示 views 非空、bitmap memory 有值，logcat 有 `Host updateAppWidgetView`），**但 Flutter 渲染树永不为其创建 `LauncherAppWidgetHostView`**（搜 `LauncherAppWidgetHostViewState initState` 没有我们的 id），UI 停留"绿色机器人+下载箭头"（MIUI 云 widget 未就绪占位）。**修复：manifest 加 `android:versionCode/versionName` → 重装 → 删除桌面上所有旧占位 widget 重新添加**（旧条目已中毒不可救活）。对照实验验证法：临时加一个应用商店第三方 widget 看渲染管线本身好坏（本例通义千问正常，证明管线没坏、锅在包信息）。完整诊断链：`dumpsys appwidget`（views 送达系统?）→ `uiautomator dump`（widget 区域有无 AppWidgetHostView）→ logcat 搜 `initState`（进没进渲染管线）/ `mark_deletes`（条目被判死）。系统自家时钟/天气走 `rust_maml_sdk` maml 直渲不经此管线，不能作对照
24. **RemoteViews 布局白名单不含 `Space`/`ProgressBar` 等控件**：widget 布局里用 `Space` 做弹性占位，launcher 端 inflate 直接抛异常，widget 显示系统级错误占位「载入窗口小部件时出现问题」（APP 内同布局正常，只炸桌面端）。弹性空位改用空 `TextView` + `layout_weight`。同理 `setInt(viewId, "setBackgroundColor", color)` 可给纯色块着色（ImageView/TextView 均可），用于程序化的竖条标识色

## 许可

- solarlunar：ISC License（yize），内置未改动
- 其余代码：随意使用
