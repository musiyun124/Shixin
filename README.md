# 拾信 · Shixin

拾信是一款在 Android 手机上开发和编译的多账户邮箱客户端，界面使用 [COUI-Kit](https://github.com/ItosEO/COUI-Kit)。打开应用先看本地缓存，下拉才刷新收件箱。没有邮件推送、常驻收信服务或定时轮询。

当前基线：`0.6.8-scroll` · Android 12 及以上 · ARM64 · 开发测试版。

## 功能

- QQ 邮箱、网易 163、Gmail；统一收件箱和分账户查看，按日期分组，支持本地搜索、未读与星标筛选。
- 手动刷新，默认每账户每页 50 封，点击加载更早的邮件。正文按需获取或随刷新缓存。
- HTML 与纯文本阅读、附件、写信、回复、转发、抄送、密送和本地草稿。
- 用户自选 OpenAI 兼容翻译服务，支持拉取模型、手动翻译与双语对照。

已读与星标主要保存在本地，不等同于服务器状态同步。打开邮件时，默认加载的外部图片可能向图片服务器发起请求，可在设置中调整。点击翻译会将待翻译内容发送至所选服务。

## 工程结构

| 路径 | 内容 |
| --- | --- |
| `app/src/main/kotlin/app/shixin/mail/` | Kotlin、Jetpack Compose、COUI 界面，邮件协议、阅读器和存储 |
| `app/src/check/` | 离线测试与合成数据 |
| `core/src/` | Rust `no_std` JNI 模块：分页和附件限制 |
| `build.sh`、`verify.sh` | 手机本地构建与 APK 校验 |
| `check-mail.sh` | 账户、列表、发信、附件、草稿和翻译逻辑回归 |

## 手机本地构建

脚本面向 **ARM64 Ubuntu 24.04**，不是通用桌面交叉编译脚本。Rust 对象按当前主机架构生成；不要在 x86 主机上直接将主机对象当作 ARM64 库。官方 x86_64 AAPT2 通过 QEMU 运行，仅用于构建。

已使用的组合：JDK 17、Rust 1.75、LLD、Gradle 9.6.0、Android Gradle Plugin 9.4.1、Android SDK 37.1、Build Tools 37.0.0。还需 Bash、curl、unzip、qemu-user、libc6-amd64-cross、libgcc-s1-amd64-cross 等工具。

1. 将工程放在 `/workspace/shixin`，或把 `gradle.properties` 中的 `android.aapt2FromMavenOverride` 改为当前目录下 `aapt2` 脚本的绝对路径。
2. 准备 `.tools/gradle-9.6.0/` 和 `.tools/sdk/`。已有环境无需重装。新环境可先创建 `.tools/` 并阅读 `prepare.sh`、`sdk.sh`、`repair-sdk.sh`。仅在阅读并同意 Android SDK 许可后使用涉及许可确认的脚本。确保 SDK 平台和 Build Tools 均已注册。
3. 将本机 SDK 路径写入不入库的 `local.properties`，再运行：

```bash
printf 'sdk.dir=%s/.tools/sdk\n' "$PWD" > local.properties
./build.sh
./verify.sh
./check-mail.sh
```

首次构建需联网下载依赖。输出为 `output/Shixin-debug.apk`，使用本机 debug 签名，设备测试构建关闭运行时调试。`check-mail.sh` 使用构建缓存，不访问真实邮箱，不能替代真机授权、收发信或性能测试。

当依赖已缓存、只有 Lint 工具暂不可用时，可用 `SHIXIN_OFFLINE_DEVICE=1 ./build.sh` 构建本地测试包。此模式跳过 `lintVitalDebug`，不用于正式发布。

`release.sh` 是已有开发环境的本地归档脚本，需要 `.last-release` 指向上一版同签名 APK。新克隆请先使用上面的构建步骤。归档脚本会在校验后清理上级目录中符合条件的旧版拾信安装包，不会自动发布到 GitHub。

## 账户与配置

- QQ、163 使用邮箱服务商提供的 IMAP 授权码。Gmail 可使用 Google 官方授权或应用专用密码。
- 自行构建时，Google 登录需为应用包名 `app.shixin.mail` 和自己的签名证书配置 Android OAuth 客户端，启用 Gmail API。读取与发送权限按操作申请。
- 邮箱凭据、密钥和 AI 配置只在本机设置。不要提交签名文件、真实邮件、账户导出、API Key 或 OAuth 凭据。不同签名的 APK 无法直接覆盖安装。

本仓库不包含原开发环境的签名密钥、工具链、安装包及邮箱数据。第三方依赖遵循各自的许可条款。
