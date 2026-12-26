# 拾信 · Shixin

拾信是一款 Android 多账户邮箱客户端，界面基于 [COUI-Kit](https://github.com/ItosEO/COUI-Kit)。支持 QQ 邮箱、网易 163 与 Gmail，采用本地缓存优先：打开先看已缓存邮件，下拉手动刷新；不接入 FCM／厂商推送，每个邮箱可单独设置同步频率（默认手动）。Android 12 及以上，ARM64。

## 主要功能

### 收件箱与账户

- 多账户（QQ、163、Gmail），查看全部邮箱或单个邮箱；按日期分组，本地搜索，未读／星标／VIP 邮件筛选。
- 下拉刷新，上拉加载更早邮件；可选「按主题聚合邮件」，同主题邮件合并为一组，点击进入主题二级页。
- 左滑星标／删除，右滑切换已读／未读，长按进入多选批量操作。
- 远程筛选：已发送、草稿、回收站、垃圾箱，本地加密缓存、按需刷新。
- 每账户同步频率可选：手动、实时，或每 15 分钟／1 小时／4 小时／12 小时；实时账户由前台服务收信并写入本地缓存。
- 刷新不阻塞操作：打开邮件、星标、删除等操作会立即中断进行中的刷新。

### 阅读

- 横向滑动切换上一封／下一封，切页保留各自滚动位置与翻译状态。
- WebView 渲染原始 HTML（保留样式与响应式布局），支持远程图片、CID／Base64 内嵌图片；深色模式自动反色适配。
- 自动识别邮件中的验证码，一键复制。
- 有附件时正文下方自动加载附件列表，可预览或另存。
- 底栏：回复／转发（紧凑菜单 + 半屏写信）、收藏、删除、翻译；顶栏右上角为导出入口。
- 阅读模式本地切换「原文｜译文｜双语」，不重新发起翻译。

### 写信与联系人

- 写信、回复、转发、草稿；可切换发件账户，支持抄送／密送与附件；顶栏「存稿」「发送」，返回时可选择是否保存草稿。
- 收件人输入时点通讯录图标进入本地联系人选择页：搜索、A–Z 字母索引、多选、自动去重。
- 本地联系人簿（不读取系统通讯录）：VIP、通知标记，按姓名／邮箱／公司／拼音搜索，可手动新建与编辑。

### 翻译

- Google 在线翻译（无需 Key，10 种常用语言）或自选 AI 供应商：支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages 协议，内置 DeepSeek、Xiaomi MiMo 等预设，可自定义基础 URL、模型与请求头。
- 可配置默认模型、思考强度与翻译风格；翻译结果逐块增量显示并缓存到本机。

### 导出

- 长图导出：原文／原文 + 翻译／仅翻译，标准或高清 PNG，可选「显示拾信标志」，保存到相册（`Pictures/拾信`）或分享。
- 原始邮件导出：先显示主题、发件人、时间、大小（IMAP `RFC822.SIZE`／Gmail `sizeEstimate`，约估标「约」），点「下载」才把 EML 保存到 `Download/拾信`；打开面板时只查询大小元数据，不下载原件。

### 数据与隐私

- 邮箱凭据、AI 配置、翻译缓存、附件、草稿与联系人数据加密保存在本机，不上传；仓库不包含任何真实邮件、密钥或账号数据。
- 打开邮件时默认加载的外部图片可能向图片服务器发起请求，可在设置中改为手动／仅 WLAN／不加载。
- 点击翻译会把待翻译内容发送到所选翻译服务（Google 或你配置的 AI 供应商）。

## 工程结构

| 路径 | 内容 |
| --- | --- |
| `app/src/main/kotlin/app/shixin/mail/` | Kotlin、Jetpack Compose、COUI 界面，邮件协议、阅读器与本地存储 |
| `app/src/check/` | 离线逻辑测试与 Android ART 冒烟测试源码 |
| `core/src/` | Rust `no_std` JNI 模块：分页和附件限制 |
| `gradlew`、`gradle/wrapper/` | Gradle 9.6.0 Wrapper |
| `app/build.gradle.kts`、`settings.gradle.kts`、`gradle.properties` | 构建配置 |

## 构建

环境要求：JDK 21 或更新、Android SDK Platform 37（API 37.1）与 Build Tools 37.0.0、Rust 工具链（`rustc` 与 `ld.lld`，用于 `libshixin.so`）。用 `ANDROID_HOME` 或 `local.properties` 里的 `sdk.dir` 指定 SDK 位置。

```bash
# 1. 生成原生库 app/src/main/jniLibs/arm64-v8a/libshixin.so（该目录不入库）
rustc --crate-type lib -C panic=abort -O --emit=obj core/src/lib.rs -o output/core.o
ld.lld -shared -z defs -z max-page-size=16384 -soname libshixin.so output/core.o \
  -o app/src/main/jniLibs/arm64-v8a/libshixin.so

# 2. 构建 Release（未签名）
./gradlew :app:assembleRelease
```

- 产物：`app/build/outputs/apk/release/app-release-unsigned.apk`，用你自己的 keystore 和 `apksigner` 签名后安装。
- 加 `-PshixinDeviceApk=true` 只影响 debug 构建（设为不可调试），正式 Release 不需要。
- `app/src/check/` 里是纯 JVM 逻辑测试与 ART 冒烟源码，可在 IDE 中运行或自行用 `kotlinc` 编译执行；不访问真实邮箱。

## 账户与配置

- QQ、163 使用邮箱服务商提供的 IMAP 授权码；Gmail 可使用 Google 官方授权或应用专用密码。
- 自行构建时，Google 登录需为包名 `app.shixin.mail` 和自己的签名证书配置 Android OAuth 客户端，并启用 Gmail API。
- 不要在仓库、提交记录或 Issue 中粘贴真实邮箱、账户导出、API Key、OAuth 凭据、签名文件或密码。

## 已知限制

- Gmail 官方授权受 OAuth 测试用户范围限制；其他用户可使用应用专用密码。
- IMAP 归档和移动需要服务器支持 MOVE，且能唯一确定目标文件夹；暂不支持永久删除。
- 暂不支持任意自定义服务器文件夹浏览、移回收件箱、服务器草稿续写，以及其他客户端移动邮件后的完整旧缓存校准。
- 真实邮箱的发送、附件收发、服务器移动、多端同步与在线翻译需按服务商分别验证；三种 AI 协议需用真实 Key 端到端核对。
- 联系人「通知」标记为本地启发式，不保证完全准确，可在联系人详情手动纠正。

本项目尚未指定开源许可证。
