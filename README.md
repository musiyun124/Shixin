# 拾信 · Shixin

拾信是一款在 Android 手机上开发和编译的多账户邮箱客户端，界面基于 [COUI-Kit](https://github.com/ItosEO/COUI-Kit)。应用采用本地缓存优先的方式：打开先看已缓存邮件，下拉才手动刷新；没有邮件推送、常驻收信服务或定时轮询。

当前开发基线为 `0.6.38-provider-crashfix`（versionCode 58）· Android 12 及以上 · ARM64 · Release 测试版。每次构建交付前递增 versionCode 与 versionName。

## 功能

### 收件箱与账户

- 支持 QQ 邮箱、网易 163、Gmail 多账户；可查看全部邮箱或单个邮箱，按日期分组，支持本地搜索、未读和星标筛选。
- 手动下拉刷新，每个账户默认单次收取 50 封，可继续加载更早邮件；单次收取数量可在设置中调整。
- 底部导航为收件箱、联系人、设置，写信按钮位于左侧。
- 筛选栏左侧为范围入口「所有邮箱／当前邮箱 ⌄」，后接「未读」「星标」；未读和星标再次点击可取消。只有一个邮箱时显示「全部」且不显示下拉。长邮箱在入口中保留域名并省略中间部分，菜单与无障碍描述仍使用完整地址。
- 「更多」菜单固定按已发送、草稿、回收站、垃圾箱排序，按需只读加载对应分类，支持分页和搜索已加载的邮件头。本地草稿也在「草稿」中，可继续编辑或删除。
- 长按邮件进入多选，支持全选当前已加载的筛选结果或按日期选择，批量标记已读、未读、星标、取消星标和移入回收站。
- 从右向左滑动邮件露出星标、删除按钮（移入回收站前请求确认）；从左向右滑动邮件切换已读／未读：前导露出与星标/删除同款的蓝色 45dp 圆形信封按钮（未读→空心打开信封表示标为已读，已读→带点信封表示标为未读），跟手回弹，滑过约 38% 宽度或快速右甩松手即生效，反向甩动取消；已读状态同样写回服务器。
- 「联系人」从本地缓存邮件中提取近期发件人并自动去重，支持搜索和点选写信，不读取系统通讯录。顶栏与收件箱一致：COUI `CollapsingTopAppBar` 大标题「联系人」+ 常驻搜索 `SearchBar`（悬浮胶囊，API 34+ 带模糊材质，展开后分裂出取消按钮），挂 `contactHeader.nestedScrollConnection` 与 `contactHeader.contentPadding`；即使只有两三条联系人，上拉也能折叠大标题、松手回弹，效果与收件箱相同。不再有「所有邮箱 · 近期发件人」灰字分组标题。收起键盘后若短列表停在旧的滚动偏移（顶部联系人被搜索栏遮住、下方留白），页面会在视口变大时自动回正。联系人列表为单张分组卡片（首尾圆角 + 行间分隔线），与收件箱一致。
- 「我的邮箱」位于设置二级页，是纯账号管理页：添加邮箱、进入对应账号收件箱、更新授权和移除账户；收件箱空状态可跳转到此页。

### 阅读与撰写

- HTML 与纯文本阅读，保留原始排版；支持远程图片、CID/内嵌图片、Base64 图片、CSS 背景图、常见响应式布局以及固定宽度图文缩放。
- 附件、写信、回复、转发、抄送、密送和本地草稿；附件与草稿加密存储。
- 翻译使用自选的 AI 供应商配置（不使用微软/Google 网页翻译或本地离线模型）：一条配置保存供应商名称、协议、基础 URL、API Key、模型列表与默认模型、可选模型列表 URL 和自定义请求头。支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages 三种协议；内置预设：自定义供应商、OpenAI（`https://api.openai.com/v1`）、DeepSeek（`https://api.deepseek.com`）、Xiaomi MiMo（`https://api.xiaomimimo.com/v1`）、OpenCode Go（`https://opencode.ai/zen/go/v1`），选择预设自动填入协议、基础 URL 和默认模型列表 URL。服务类型固定为「文字翻译」。
- 供应商配置页可编辑已有配置、测试连接（拉取模型列表探测）、手动添加模型、获取并保存模型列表（写入当前配置的模型列表与默认模型）、选择默认模型、自定义模型列表 URL（留空使用 `基础 URL/models`）以及自定义请求头（每行 `Name: value`，同名覆盖内置头，允许覆盖 `Authorization`）。编辑时 API Key 留空保留已保存密钥；Key、请求头与配置均加密保存在本机。支持手动翻译与双语对照并缓存结果；支持本地 AI 网关，其他外部地址要求 HTTPS，翻译缓存指纹包含协议与请求头。
- 阅读器会从主题和正文里识别验证码（支持中英文常见提示语、全角数字与 `483 920`／`483-920` 写法），在标题下方提供一键复制；电话、订单号、快递单号、金额、日期与编号类数字不会被当成验证码，未出现验证码提示语时不显示。
- 阅读器「更多」可归档、移动到服务器文件夹或 Gmail 用户标签、移入回收站。操作写回服务器并确认成功后，才清理对应账户的本地收件箱记录；失败时保留本地记录并提示。
- 更改已读和星标状态会分别写回服务器；刷新时用服务器返回状态校准本次取回的邮件。

### 设置

- 「设置 → 收信与缓存」：每个账户单次收取数量、加载远程图片、显示邮件摘要、打开邮件时标为已读等。
- 远程图片策略提供手动、WLAN、始终、不加载等选项。
- 「设置 → 正文字号」提供较小（15sp）、标准（17sp）、较大（20sp）三档，配有独立中英文预览区和固定位置的分段选择器。
- 邮箱凭据、AI 配置和偏好设置只保存在本机。

## 数据与隐私

邮箱凭据、AI 配置、签名密钥和邮件数据均不入库。打开邮件时默认加载的外部图片可能向图片服务器发起请求，可在设置中修改策略；点击翻译会将待翻译内容发送至所选翻译服务。登录、付款等敏感操作始终由用户本人完成。

## 工程结构

| 路径 | 内容 |
| --- | --- |
| `app/src/main/kotlin/app/shixin/mail/` | Kotlin、Jetpack Compose、COUI 界面，邮件协议、阅读器与本地存储 |
| `app/src/check/` | 离线逻辑测试、桌面检查与 Android ART 冒烟测试源码 |
| `core/src/` | Rust `no_std` JNI 模块：分页和附件限制 |
| `build.sh`、`verify.sh` | 手机本地构建与 APK 校验 |
| `check-mail.sh` | 账户、列表、筛选、多选、排版、发信、附件、草稿和翻译逻辑回归 |

## 本地构建与验证

构建脚本面向手机上的 ARM64 Linux 环境，不是通用桌面交叉编译脚本。Rust 对象按当前主机架构生成；不要在 x86 主机上直接将主机对象当作 ARM64 库。官方 x86_64 AAPT2 通过 QEMU 运行，仅用于构建。

当前已使用 JDK 25、Rust 1.85、LLD、Gradle 9.6.0、Android Gradle Plugin 9.4.1、Kotlin Compose 2.4.20、Android SDK 37.1、Build Tools 37.0.0；早期构建曾使用 JDK 17、Rust 1.75。还需 Bash、curl、unzip、QEMU 用户态、`libc6-amd64-cross`、`libgcc-s1-amd64-cross` 等工具。

1. 将工程放在 `/workspace/shixin`，或把 `gradle.properties` 中的 `android.aapt2FromMavenOverride` 改为当前目录下 `aapt2` 脚本的绝对路径。
2. 准备 `.tools/gradle-9.6.0/` 和 `.tools/sdk/`。已有环境无需重装；新环境可先创建 `.tools/` 并阅读 `prepare.sh`、`sdk.sh`、`repair-sdk.sh`。仅在阅读并同意 Android SDK 许可后使用涉及许可确认的脚本。
3. 将本机 SDK 路径写入不入库的 `local.properties`，再运行：

```bash
printf 'sdk.dir=%s/.tools/sdk\n' "$PWD" > local.properties
./build.sh
./verify.sh
./check-mail.sh
```

首次构建需联网下载依赖。`build.sh` 输出 `output/Shixin-debug.apk`，用于本机源码复现和开发测试（设备测试构建关闭运行时调试）；它不是正式 Release 流程。依赖已缓存但 Lint 工具暂不可用时，可用 `SHIXIN_OFFLINE_DEVICE=1 ./build.sh` 跳过 `lintVitalDebug`，此模式不用于正式发布。

当前交付的 Release 测试版使用 `-PshixinDeviceApk=true :app:assembleRelease` 构建未签名包，再由开发环境用隔离保存的 Release 密钥通过 `apksigner` 签名并校验后分发。签名密钥、密码和 APK 均不在仓库中；不同签名的安装包无法直接覆盖安装。`release.sh` 是旧开发环境的归档脚本，需要 `.last-release` 指向上一版同签名 APK，不代表当前 Release 签名流程。

`check-mail.sh` 覆盖收件箱、筛选、多选、排版、发信、附件、草稿、翻译（含三种协议端点、预设、请求头解析）和验证码识别（`VerifyCodeCheck`）。`app/src/check/VerifyCodeSmoke.java` 用于在 ART 上核对 Android ICU 的正则行为，`ProviderSmoke.java` 覆盖配置编解码与旧配置迁移。这些检查只运行离线模拟数据，不访问真实邮箱，不能替代真机授权、收发信或性能测试。

## 账户与配置

- QQ、163 使用邮箱服务商提供的 IMAP 授权码；Gmail 可使用 Google 官方授权或应用专用密码。「使用 Google 账号」添加新邮箱时每次都会弹出 Google 账号选择器（`AuthorizationRequest.Prompt.SELECT_ACCOUNT`），不会自动沿用上次已授权或已移除的账号；授权请求 30 秒超时并区分配置错误、网络/测试账号失败与超时提示。
- 自行构建时，Google 登录需为包名 `app.shixin.mail` 和自己的签名证书配置 Android OAuth 客户端，并启用 Gmail API。读取与发送权限按操作申请。
- 当前开发签名证书 SHA-1：`6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`。此证书仅用于当前开发版，不代表可复用的发布凭据。
- 不要在仓库、提交记录或 Issue 中粘贴真实邮箱、账户导出、API Key、OAuth 凭据、签名文件或密码。

## 已知限制

- Gmail 官方授权受 OAuth 测试用户范围限制；其他用户可使用账号支持的应用专用密码。
- IMAP 归档和移动需要服务器支持 MOVE，且能唯一确定目标文件夹；暂不支持永久删除。
- 暂不支持任意自定义服务器文件夹浏览、移回收件箱、服务器草稿续写，以及其他客户端移动邮件后的完整旧缓存校准。
- 真实邮箱的发送、附件收发、服务器移动、多端同步和在线翻译仍需按服务商分别验证；三种 AI 协议（尤其 OpenAI Responses、Anthropic Messages）需用真实 Key 端到端核对。

本项目尚未指定开源许可证。
