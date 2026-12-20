# 拾信交接说明

本文件用于在更换开发助手或开发环境时快速接续项目。它记录项目现状、已确定的决策和未完成事项，不包含聊天记录或敏感凭据。

## 接手步骤

1. 阅读 `README.md`，了解功能介绍、构建方式和工程结构。
2. 确认本机环境：手机上的 ARM64 Linux 环境，当前使用 JDK 25、Rust 1.85、Gradle 9.6.0、Android Gradle Plugin 9.4.1、Kotlin Compose 2.4.20、Android SDK 37.1、Build Tools 37.0.0；工具链位于 `.tools/`（不入库，已被忽略）。
3. 运行 `bash check-mail.sh`，确认离线回归通过。它不访问真实邮箱。
4. 需要核对 Android 特有行为时运行 `app/src/check/` 中的 ART 冒烟测试。用 `javac --release 11` 编译，用 SDK 的 D8 以 `--min-api 31` 打成测试 jar，在 Android 应用私有目录中把测试 jar 和签名 APK 的测试副本设为只读，再以 `CLASSPATH="测试jar绝对路径:APK绝对路径" app_process /system/bin <测试类>` 运行。测试使用模拟邮件；至少保留 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`FolderSourceSmoke`、`ImapMoveSmoke`、`MoveSmoke` 的验证路径。桌面 JVM 测试不能替代 Android ICU 正则等行为验证。
5. 当前开发交付统一使用**新签名 Release**，不再交付 Debug APK。构建步骤见下文。
6. 从 `main` 分支继续开发；每次交付前递增 `versionCode` 和 `versionName`。Git 提交不要把密钥、工具链、APK 或真实邮箱数据加入版本库。

如果新环境无法访问原工作区，需要重新准备 `.tools/` 下的 Gradle 和 Android SDK，并使用新的本机签名。**签名不同或没有原签名密钥时，不能覆盖安装原版本**，也不能假称与原版签名一致。

## 当前状态

- 仓库：https://github.com/musiyun124/Shixin （公开）
- 当前源码版本：`0.6.97-cache-pager-verify-ui`（versionCode 117），包名 `app.shixin.mail`，最低 Android 12（API 31），ARM64。
- 远端已发布的最新 GitHub Release：v0.6.9-icon（注意其签名证书与当前新签名不同）。v0.6.10–v0.6.85 的开发内容已汇总在本地源码中，发布前先确认 GitHub 分支状态，不要重复打已发布标签或擅自上传 APK。
- 当前交付 APK：本机 `output/Shixin-release.apk`（不入库），SHA-256 为 `a2cb40b3f4ab36270a706d50cf1dd136e337d092da0789f1234c36c9451bc507`；手机 `Download/Shixin-release.apk` 为同一文件的交付副本（SHA-256 一致）。未确认用户是否已安装此确切版本。
- Android OAuth 包名 `app.shixin.mail`，当前新证书：
  - SHA-1：`6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`
  - SHA-256：`8C:4B:56:31:53:BA:9C:0D:C8:82:AD:31:47:06:72:41:12:7C:47:5E:3C:63:AC:A9:95:9C:75:94:3C:3D:C4:17`
- 原签名密钥丢失；当前新密钥保存在本机被 Git 忽略的 `.signing/`：`shixin-release.jks`、`password.txt`、`apksigner-passwords.txt`。目录权限 700，文件权限 600。后续 Release 必须继续用它签名。用户尚未明确确认已将密钥另行离线备份；换环境前务必安全备份，禁止提交或粘贴密码。
- Gmail 使用 `gmail.modify`；后续发送需要申请 `gmail.send`。Google OAuth 尚未投入正式生产发布。
- Google 授权依赖 `com.google.android.gms:play-services-auth:21.5.0`（v0.6.33 从 21.3.0 升级，21.3.0 没有 `AuthorizationRequest.Builder.setPrompt`；升级需联网拉取一次依赖并同步 `play-services-basement 18.9.0` 等）。D8 对 Google 混淆 jar 的 stack map 会打印警告但不影响产物，ART 类加载已验证。
- v0.6.33 修复「使用 Google 账号」的两个问题：`googleRequest(address, send, selectAccount)` 在新增邮箱（`addr == null`）时设置 `setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)`，每次弹出 Google 账号选择器，不会 silent 复用上次已授权/已移除的账号；`authorize()` 改为 `scope.launch` + `Tasks.await(..., 30s)`（IO 线程），超时给出「Google 授权超时」提示，`ExecutionException` 里的 `ApiException.DEVELOPER_ERROR` 提示 OAuth 客户端/签名配置错误（原实现用 `addOnCompleteListener`，任务失败/挂起时没有任何反馈，表现为「没反应」）。`googleRequest(acc.address, send = true)` 的发送路径不加 prompt。移除账户只清本地数据，不会撤销 Google 云端授权；重新添加同一 Google 账号时 Play 服务会直接复用已有同意，属预期。

## Release 构建与签名

当前环境实际可用的流程（Linux 终端）：

```bash
bash check-mail.sh
.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 \
  -PshixinDeviceApk=true :app:assembleRelease
```

产物为 `app/build/outputs/apk/release/app-release-unsigned.apk`。随后使用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar` 与 `.signing/shixin-release.jks` 签名，密码通过 `.signing/apksigner-passwords.txt` 文件读取，避免在命令行明文传参；签名时关闭 v4 以避免本机环境阻塞。输出 `output/Shixin-release.apk` 后，用 `apksigner verify`、`zipalign -c` 和 `aapt2 dump badging` 核对签名证书、对齐、包名、versionName/versionCode 与 SHA-256。

本机 `build.sh` 仍是旧的手机本地 Debug 构建脚本，输出 `output/Shixin-debug.apk`；`release.sh` 是旧归档流程，依赖 `.last-release` 并会调用 Debug 构建，不能当作当前新签名 Release 流程。不要启用 `SHIXIN_OFFLINE_DEVICE=1` 的跳 Lint 模式作为正式发布验证；只有缺失 Lint 工具时才用于开发测试。

## 已验证范围

- `bash check-mail.sh` 离线回归通过。
- v0.6.75 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.75 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.75 改动：收件箱邮箱范围按钮和菜单项改为读取设置的 `accountName`；空名称回退邮箱地址；无障碍标签在有名称时同时包含名称与地址。
- v0.6.74 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.74 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.74 改动：修复添加邮箱/编辑器/文件夹/阅读器返回多退一级——backFrom 先 pop 再清状态，所有空状态兜底 LaunchedEffect 增加 stack.lastOrNull()==当前路由 守卫，account-form 返回箭头不再提前清空 accountForm。
- v0.6.73 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.73 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.73 改动：手动配置「高级配置/收起配置」改 15sp 蓝字；添加邮箱邮箱输入框改下划线 Field、去掉清除 ×；后缀补全列表每行只显示补全后的完整邮箱预览。
- v0.6.72 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.72 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.72 改动：外观页「返回效果」菜单选项名由 跟手平移/系统默认 改为 AOSP/ChatGPT（顺序 AOSP、ChatGPT，默认 ChatGPT）。
- v0.6.71 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.71 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.71 改动：外观页完整回退到 v0.6.67（返回手势分组：预测性返回手势开关，开启时显示「返回效果」菜单：跟手平移 / 系统默认），不再保留 v0.6.69 的界面切换动画效果拆分。
- v0.6.70 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.70 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.70 改动：按要求将预测性返回行为回退到 v0.6.67——`rememberDecoratedNavEntries` 改回 `entries = stack.map{...}` 重载；外观页保留 v0.6.69 的「预测性返回手势」开关与「界面切换动画效果 AOSP/ChatGPT」分离。
- v0.6.69 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.69 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.69 改动：外观页拆成互不绑定的两组——「返回手势」预测性返回开关，与「界面切换动画效果」AOSP/ChatGPT 菜单（始终显示）；preset 只由动画效果菜单决定，开关只控制 usePredictiveTransition。
- v0.6.68 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.68 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.68 改动：修复预测性返回不生效的根因——`rememberDecoratedNavEntries` 误用 `entries=` 重载（不生成 previousEntries/previousScenes，COUI handler 的 isBackEnabled 永为 false），改为官方 Demo 同款 `backStack = stack` 重载，侧滑跟手预览（CHATGPT 水平错开淡入淡出 / AOSP 圆角卡片缩放）现在生效。
- v0.6.67 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.67 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.67 改动：外观页在预测性返回开关开启时增加「返回效果」右侧菜单（跟手平移=CHATGPT 默认 / 系统默认=AOSP），保存 prefs backPreset 并传给 PredictiveBackNavDisplay preset。
- v0.6.66 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.66 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.66 改动：MailConfig 扩充 EMAIL_PROVIDERS 30+ 常见邮箱与 defaults/providerFor/suffixSuggestions；AccountSetup 改为大圆角输入框+清除×+后缀补全列表，任意域名可添加（未收录显示手动服务器/端口/安全类型/密码）；submitAccount 接受任意有效邮箱并按配置保存后收信；设置新增「外观」二级页与「预测性返回手势」开关（默认开，控制 PredictiveBackNavDisplay usePredictiveTransition）；manifest enableOnBackInvokedCallback=true；backFrom 不再清 accountSlot，修复返回动画一闪。
- v0.6.65 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.65 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过；`Download/Shixin-release.apk` 已同步（SHA-256 一致）。注：Android 终端 identity=root 时曾报“无法启动进程”，改用 identity=user 可正常执行。
- v0.6.65 改动：返回账号设置后返回我的邮箱不再多退一级（backFrom 中先 pop 再清 accountSlot，仅 account-settings 清理，LaunchedEffect 增加当前路由守卫）；手动配置「账号」「密码」分开展示；账号设置开关保存改为局部异步刷新不整页 busy；译文转换加载时不再重复显示两处「正在转换…」。
- v0.6.64 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.64 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.64 改动：账号名称/发件昵称弹窗改下划线输入框（计数/清除，打开自动聚焦唤起输入法）；手动配置页改用 MailForm+Field 修复错位，折叠服务器行改为展示值；修复从手动配置返回时清空 accountSlot 导致退回主设置，改为仅离开账号设置时清空；手动配置登录成功自动返回账号设置。
- v0.6.63 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.63 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.63 修复：AccountSettingsPage 与 ManualConfigPage 内部重复使用 verticalScroll 与 DetailPage 的滚动嵌套导致点击邮箱账号闪退，改为普通 Column。
- v0.6.62 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.62 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.62 改动：新增 MailConfig.kt/AccountStore.kt/AccountSettingsUi.kt；我的邮箱点击账户进账号设置页（去筛选跳转与…菜单）；账号名称/发件昵称/发件密送自己/每账户自动缓存正文/手动配置/删除账号；手动配置独立 IMAP/SMTP 配置（SSL/TLS 与 STARTTLS）测试通过才保存；收发信与文件夹按账户配置（MailRouting）；删除新建供应商灰字提示。已知限制：添加新邮箱仍只支持 QQ/163/Gmail 域名入口，手动配置页面向已有账户；IMAP 路径前缀仅作用于 INBOX。
- v0.6.61 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.61 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.61 改动：移除 SlidingBottomBar 外层 Box/clipToBounds 包裹，改为 bottomBarOffset 返回 IntOffset 并通过各底栏组件（NavigationBar、BatchBar、FolderBatchBar、阅读器 Row）的 Modifier.offset 平移，底栏直接位于 Scaffold bottomBar 槽，消除底栏范围虚影。
- v0.6.60 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.60 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.60 改动：SlidingBottomBar 从 graphicsLayer{translationY} 改为 offset{IntOffset} 平移，避免离屏图层截断/破坏 COUI 底栏模糊材质导致底栏周围出现矩形虚影。
- v0.6.59 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.59 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.59 改动：菜单触发区改为浅蓝圆角胶囊按钮（蓝字 + 双箭头，按下/展开浅蓝背景 alpha .12，clip 18dp 圆角、水平 12dp/垂直 8dp 对称内边距，不再用灰色 couiButtonFeedback）；菜单项文字通过 CouiMenuDefaults.style copy(itemTextStyle=...) 设为强调蓝色。
- v0.6.58 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.58 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.58 改动：COUI 菜单去掉展开箭头，couiMenuAnchor 与点击手势挂在右侧当前值文字区域，按下文字即从文字位置弹出菜单（对齐官方示例）；涉及 AnchorMenuRow 与 SettingsControls 加载远程图片菜单。
- v0.6.57 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.57 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.57 改动：COUI 菜单改为 couiMenuAnchor 与 clickable 都只挂在行尾 40dp 箭头按钮 Box 上，值文本仅展示、行左侧/中间不可点，菜单按箭头按钮位置从右侧展开（v0.6.56 清除触摸位置导致菜单回退到屏幕左侧锚点，已回退该做法）；涉及 AnchorMenuRow 与 SettingsControls 加载远程图片菜单。
- v0.6.56 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.56 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.56 改动：COUI 菜单锚点 `couiMenuAnchor` 从整行/值区移到行尾 24dp 箭头 Box 上，并在 clickable 中用 Handler.post 延迟到触摸抬起后再 `anchor.open`，使 `pendingTouchPosition` 清空、菜单按按钮（箭头）位置弹出，不再跟随手指按下位置；涉及 AnchorMenuRow（协议、预设、思考强度、翻译风格）与 SettingsControls 的加载远程图片菜单。
- v0.6.55 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.55 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.55 改动：译文转换原文输入框去掉灰色背景与额外内边距，与下方译文左右对齐。
- v0.6.54 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.54 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.54 改动：译文转换从「模型」分组移出，改为独立「译文转换」分组卡片（位于模型分组下方、清除译文缓存上方）。
- v0.6.53 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.53 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.53 改动：翻译风格改为右侧锚定 COUI 菜单（默认/简洁直译/口语自然/幽默轻松/游戏风格/二次元/自定义），预设显示只读提示词预览、自定义行内编辑；思考强度移到外层「模型」分组当前模型下方并全局保存（loadThinking，loadCurrentSelection 应用）；供应商配置去掉默认模型行与思考强度行，改为列出已获取模型并支持删除单个模型；测试连接移到 API Key 下方并改为检测模型数量；获取并保存模型列表也移到 API Key 下方（测试连接之下）。
- v0.6.52 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.52 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.52 改动：翻译提示词改为卡片内行内多行输入框（移除弹出 Dialog），停止输入约 450ms 自动保存，清空回退默认提示词。
- v0.6.51 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.51 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.51 改动：测试连接改回列表行（右侧箭头）并保留在获取并保存模型列表下方；供应商列表移除按钮删除（删除统一走配置页底部红色「移除此服务」）；邮件翻译页「模型」分组新增「译文转换」卡片（多行输入框 + 转换按钮 + 译文/错误显示，不读写缓存，使用当前模型与当前风格，默认预填 stardust 英文示例）。
- v0.6.50 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.50 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`（含混合中英文语言检测断言）、`NavSmoke` 在新 APK 上全部通过。
- v0.6.50 改动：detectLanguage 改按字符占比修复英文夹中文误判；邮件翻译页新增「模型」分组（当前模型跨供应商聚合选择、翻译风格默认/自定义与可编辑提示词卡片），供应商列表显示基础 URL 与协议/模型数摘要、扁平移除按钮，供应商配置页底部红色「移除此服务」；供应商配置顺序调整为默认模型→思考强度→获取并保存模型列表→整行蓝色测试连接；测试短语固定 hello, world；翻译风格提示词与当前模型进入请求和缓存指纹。
- v0.6.49 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.49 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`（含 detectLanguage 英语/简体中文断言）、`NavSmoke` 在新 APK 上全部通过。
- v0.6.49 改动：远程筛选列表去掉顶部栏目名与重复数量；底栏自动隐藏改为上下滑入/滑出；阅读器翻译前检测原文语言同语言跳过并去掉纯文本/显示排版按钮；供应商新增思考强度 7 档（默认/关闭/低/中/高/极高/最高）并接入三种协议请求参数与缓存指纹；删除默认模型数量提示、获取模型成功改 Toast；删除正文字号设置；修复 Gmail 远程列表滑动状态串行（RevealedMail 改为 String 键 + FolderMessage.key）；草稿箱统一卡片并支持点击本地草稿直接编辑、左滑删除、长按多选；回收站新增还原；垃圾箱右滑移回收件箱、左滑星标+删除、去掉已读未读；新增 FolderCache.kt 本地加密缓存（FolderPage 邮件头 + 游标，200 条上限，操作后同步更新）。
- v0.6.48 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.48 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.48 改动：获取并保存模型列表移到默认模型下方；API Key 眼睛图标按当前状态显示；弹窗内容底部留白；协议/预设/默认模型/加载远程图片菜单锚点移到右侧；所有底栏统一并新增设置「自动隐藏底栏」（滚动隐藏/显示）；阅读器顶栏只显示译文语言并保持上次语言；远程筛选列表改为日期分组卡片、支持滑动与多选（已发送/回收站/垃圾箱/服务器草稿动作区分，彻底删除二次确认，IMAP/Gmail 写操作已实现）；编辑器去掉舍弃与自动存稿，仅点「存稿」保存并返回，直接返回丢弃本次修改且旧草稿保留。
- v0.6.47 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.47 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.47 改动：基础 URL/模型列表 URL 折叠区改纵向排列修复输入框与按钮重叠；所有 COUI 弹窗启用 `CouiDialogDefaults.material(CouiTheme.isDark)` 模糊材质，弹窗内容水平内边距改为官方 24dp；删除「服务类型」行；测试连接成功译文/失败提示移到「测试连接」行下方；阅读器底栏「翻译」一键直译且只显示译文，顶栏居中「原文 → 语言 ▾」切换常用 10 种语言并保存默认语言，缓存按语言保存。
- v0.6.46 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.46 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.45 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.45 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.44 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.44 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.43 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.43 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.42 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.42 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`（新渲染断言）、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.41 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.41 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.40 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.40 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke` 在新 APK 上全部通过。
- v0.6.39 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.39 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke` 在新 APK 上全部通过。
- v0.6.38 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.38 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke` 在新 APK 上全部通过。
- v0.6.37 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.37 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke` 在新 APK 上全部通过。
- v0.6.36 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.36 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke` 在新 APK 上全部通过。
- v0.6.35 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.35 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`（含右滑 shouldToggleRead/readSwipeOffset）、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke` 在新 APK 上全部通过。
- v0.6.34 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.34 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke` 在新 APK 上全部通过。
- v0.6.33 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.33 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke` 在新 APK 上全部通过；ART 上核对过 `AuthorizationRequest$Prompt.SELECT_ACCOUNT=2` 与 `Builder.setPrompt(int)` 存在。
- v0.6.32 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查通过；签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`。
- v0.6.32 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke` 在新 APK 上全部通过。
- v0.6.31 的 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke` 在当时的 APK 上全部通过。
- v0.6.30 的 ART 冒烟 `VerifyCodeSmoke` 通过（Android ICU 下的验证码关键词、分隔符、全角数字与电话／订单／金额排除）。
- Android ART 模拟测试 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke` 已通过；更早版本中 `FolderSourceSmoke`、`ImapMoveSmoke`、`MoveSmoke` 曾通过。
- 实际邮件排版经过用户多轮真机确认；没有使用真实测试邮箱完成服务商端到端验证。因此不能宣称 QQ/163/Gmail 的真实移动、标记、发送、附件、OAuth 回调和多端同步都已验证通过。
- 离线测试使用合成邮箱地址和模拟数据，不包含真实凭据或真实邮件内容。

## 已实现功能

### 收件箱与导航

- QQ、网易 163、Gmail 多账户；全部邮箱或当前邮箱查看；按日期分组、本地搜索、未读与星标筛选。
- 底部为收件箱、联系人、设置，写信按钮位于左侧。
- v0.6.40 导航：新增依赖 `androidx.navigation3:navigation3-ui:1.2.1`（传递 navigation3-runtime、navigationevent-compose 等；首次需联网拉取）。`MainActivity` 用 `SnapshotStateList<String>` 作为返回栈（`home/mailboxes/account-form/translation/provider/reader/folder/editor`），`rememberDecoratedNavEntries(entries = stack.map { NavEntry(it) { render(it) } }, entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<String>()))` 每次重组重建 entries 以拿到最新状态，再交给 `PredictiveBackNavDisplay(entries, preset = CouiBackPreset.AOSP, onBack = { backFrom(top) })`。`backFrom` 按栈顶清理对应状态（reader→open=0、folder→feed.current=null、editor→editor=null、account-form→accountForm=null、provider→providerEdit=null）再 pop。二级/三级页统一用 `DetailPage(title,onBack,ime)`（`LargeTopAppBar` + 折叠滚动 + `RoundBack` 放顶栏 navigationIcon）。供应商编辑器由二级「邮件翻译」push 成三级页 `provider`，`ProviderEditor` 去掉自绘返回行，保存后 `backFrom("provider")` 回二级；未保存返回直接丢弃。设置根/联系人/收件箱留在 `home` 路由；`open` 阅读器、`folder` 详情、`editor` 编辑器都是独立路由并带 COUI 转场。注意 `rememberDecoratedNavEntries` 的 entryProvider 重载会缓存条目导致捕获旧状态，这里故意用 entries 列表重载。`ComponentActivity` 1.13 已实现 `NavigationEventDispatcherOwner`，`PredictiveBackNavDisplay` 可直接用。
- 筛选栏（v0.6.41 起）左侧范围入口 = 邮箱图标 `scopeIcon`（18dp）+ 文案（`ALL_MAILBOXES = "全部邮箱"`，单账号也是「全部邮箱」但无下拉箭头）+ 实心三角 `scopeArrow`（14dp，展开旋转 180°），普通灰色无下划线不加粗、按压 11dp 浅底；右侧筛选入口同规格（`ControlPadding`、18dp 漏斗、14sp 文字）。用户确认的方案：文案「全部邮箱」配「全部邮件」，左右视觉平行。长邮箱首项显示保留域名并省略中间（`compactMailboxLabel`），菜单及无障碍使用完整地址；切换范围后回到收件箱。旧的 `TabContent`/`FilterTab` 下划线页签已删除。右侧是唯一的筛选入口（`FilterButton`，漏斗图标 + 当前筛选名）：默认显示「全部邮件」，选中其它筛选后按钮文字**直接替换**为当前筛选名（未读邮件／星标邮件／已发送／草稿／回收站／垃圾箱），不再显示「筛选」二字（用户明确要求）；非「全部邮件」时文字与漏斗用 `colors.accentOnSurface` 蓝色，漏斗填充 `filterFilledIcon`，默认灰色空心 `filterOutlineIcon`。`MailTab.filterLabel` 保持这些显示名（ALL="全部邮件"、UNREAD="未读邮件"、STARRED="星标邮件"、DRAFTS="草稿"）。
- 筛选菜单（COUI `Menu`，`showSelectionCheckmark=true`，单选）：`FILTER_TABS = ALL, UNREAD, STARRED, SENT, DRAFTS, TRASH, SPAM`（远端四项前有 `dividerBefore = tab == MailTab.SENT` 分隔线）。选「全部邮件」即取消筛选；旧的「未读」「星标」独立 Tab、再点取消及「更多」菜单已移除（`MailTabLayout` 改为 `items/menuSelection/hasSelection/buttonLabel`）。`MAIL_MORE_TABS` 仍为已发送、草稿、回收站、垃圾箱，按需只读加载；支持分页与搜索已加载邮件头。本地草稿仍在草稿中，可继续编辑与删除。
- 筛选栏沿用现有按压反馈（`TabPressShape` 11dp 圆角浅底、48dp 触达），范围入口仍为文字加短下划线；不要再引入 ChipTab 或 `list=true` 灰色块。
- 收件箱长按进入多选；点击切换勾选，支持当前筛选内全选、按日期组选择、批量已读/未读/星标/取消星标/移入回收站。失败保留勾选并显示进度。
- 从右向左滑动露出星标和删除圆按钮，带跟手、回弹、48dp 触达与删除前确认；从左向右滑动切换已读／未读（v0.6.35，用户明确要求，取代旧「不要加右滑展开」约定）：`readSwipeOffset(position, width)` 限制 0..width，`shouldToggleRead(position, velocity, width)` 与 `shouldReveal` 镜像（≥38% 宽度或向右速度 >4×width 触发，反向甩动 >-4×width 取消）。`SwipeMailRow` 新增 `toggleRead` 回调，由 `MainActivity` 走 `update(x.copy(unread = !x.unread))` 写回服务器；v0.6.37 改为与星标/删除同款的蓝色 `Color(0xFF2B6CF6)` 45dp 圆形 `SwipeButton`（52dp 触达），未读显示空心打开信封 `mailOpenIcon`（标为已读），已读显示带点信封 `mailUnreadIcon`（标为未读），`graphicsLayer` 做 p 驱动的淡入/缩放/平移，不再画整条蓝色底；右滑仅在行收回状态起手，已露出左侧托盘时右拖仍是收起；语义 `customActions` 增加标为已读/标为未读。
- 联系人从当前收件箱本地缓存提取近期发件人，自动去重并排除自己地址，按姓名/地址搜索；点联系人写信时再单选或多选发件账户，不申请系统通讯录权限。
- 联系人页顶栏与收件箱同构（v0.6.36 用户明确要求「联系人界面跟收件箱界面一样的效果」）：`contactHeader=rememberCouiCollapsingAppBarState(contactList)`，`CollapsingTopAppBar(state=contactHeader,searchState=contactState,title="联系人"){ SearchBar(...) }`；`Scaffold` 的 `modifier` 在 `page==1` 时接 `Modifier.nestedScroll(contactHeader.nestedScrollConnection)`，正文传 `contactInset=remember(contactHeader,pad,density){contactHeader.contentPadding(pad,density)}`。这样即使只有两三条联系人，上拉也能折叠大标题、松手因 `canScroll()` 为 false 而回弹，与收件箱一致。不要再退回 v0.6.32–v0.6.35 的静态 `TopAppBarSurface` + 自组合标题行（不会折叠也不会回弹）。搜索状态为 `contactSearching`/`contactState=rememberCouiSearchBarState(contactSearching)`，`onExpandedChange` 收起时清空 `contactQuery`，`BackHandler(page==1 && (contactSearching||contactQuery.isNotEmpty()))` 只关搜索不返回上一页；离开联系人页时 `remember(page)` 自动复位。
- 联系人页列表必须铺满正文视口并让内容从悬浮栏下方滚过：`LazyColumn(Modifier.fillMaxSize().padding(horizontal=16.dp), contentPadding = 委托 PaddingValues)`；`ContactsPage` 的 contentPadding 必须用委托对象在 `calculateTopPadding()` 里现算 `pad.calculateTopPadding() + 8.dp`（不要 `remember` 里快照，折叠 header 的 top padding 含动画 translationY，快照会卡住不动），底部 `+12dp`。总高度 = top 8dp + `contactHeader.contentPadding` 的动画值。
- v0.6.34 联系人「卡住」根因：联系人少时列表总高仍可能小于视口；键盘打开、列表被滚过之后收起键盘，视口恢复原高度而 LazyList 保留旧滚动偏移，顶部联系人半藏、底部留白且无法滚回。修复：`LaunchedEffect(list)` 用 `snapshotFlow { list.layoutInfo.viewportSize.height }.distinctUntilChanged()`，只在视口「变大」（键盘收起/窗口变大）时检查最后一项下方留白 > 8px，先 `list.scrollBy(-blank)` 收回，下一帧仍留白则 `list.scrollToItem(0)` 兜底。v0.6.36 改成只在视口变大时触发，避免把折叠 header 的 padding 动画误判为留白（不要在折叠顶部时持续监视留白）。
- 联系人页不再显示「所有邮箱 · 近期发件人」灰字分组标题；`ContactsPage` 不再接收 `changeQuery`，`MailTabStrip` 之类的范围文案只出现在收件箱。
- 联系人行是单张分组卡片：`ContactSingle/ContactFirst/ContactLast` 圆角常量为文件级，行间用 `Divider(startIndent=16.dp,endIndent=16.dp)`，与收件箱 `InboxSingle/First/Last` 一致；不要再为每行新建 `RoundedCornerShape`。v0.6.37 起首尾/单行用 `Modifier.clip(Contact*).background(colors.card)`，否则 COUI `Item` 按压高亮会按直角灰块溢出圆角。
- 联系人页顶栏是 `CollapsingTopAppBar` 折叠大标题（与收件箱同）；`behavior`（`exitUntilCollapsedScrollBehavior`）只服务设置页 `page==2`，`Scaffold` 的 `nestedScroll` 按页选择：`when(page){1->contactHeader.nestedScrollConnection; 2->behavior.nestedScrollConnection; else->Modifier}`。
- 联系人重算用 `contactSignature(accounts, slot)`（`slot:messages.size:last` 串联）作 key，刷新返回新 `InboxSnapshot` 而数据未变时不再重算整表；`MailContact.key` 预存小写地址，列表 key 不再每帧 `lowercase()`。
- 「我的邮箱」位于设置二级页，只负责添加、进入对应账号收件箱、更新授权、移除账户；空状态可跳转添加。添加邮箱页不显示旧提示「QQ 和网易 163 邮箱请使用 IMAP 授权码。」实际支持服务商仍仅 QQ、163、Gmail，不宣称通用 IMAP。

### 邮件操作与同步

- 阅读器改已读、星标分别写回服务器：IMAP `SEEN`/`FLAGGED`，Gmail `UNREAD`/`STARRED`；打开未读邮件可同步已读；刷新时按服务器返回状态校准。
- 单封「更多」支持归档、移动到服务器文件夹或 Gmail 用户标签、移入回收站。IMAP 仅使用安全的 UID MOVE，无法确认时拒绝，不回退普通复制删除；核对 UIDVALIDITY、UID 和删除标记，移动后确认不再位于 INBOX。Gmail 使用 `messages.modify` 去 INBOX/加标签，回收站用 `messages.trash`；禁止永久删除。
- 服务器操作确认成功后才删除对应本地缓存；失败保留本地记录并提示；部分本地写入失败需明确提示。批量失败不自动重放移动。
- 缓存页、搜索已加载邮件头、不同分类源：`MailTab` / `FolderSource` 支持 Gmail 标签、IMAP 特殊目录及回退，模糊时不能猜测。当前未实现移回收件箱和服务器草稿续写。

### 阅读、排版与设置

- HTML/纯文本、附件、远程图片、CID/内嵌、CSS 背景图。
- **v0.6.42 阅读器重构（重要）**：不再用 `applySheet`/`prepareFlow` 逐元素改写 HTML/CSS，改为保留发件人原始 HTML、`<style>`、`class`/`id` 和 `@media` 规则，交给 WebView 原生渲染（其他邮箱 App 的做法）。`MailBody.parseBody` 只做安全清理：移除 `script/iframe/object/embed/form/template/svg/...`、`on*` 事件、`srcdoc`、`javascript:`/`vbscript:`/`data:text/html`/`file:` URL，去掉 `<style>` 的 `@import`，并把 Jsoup 移到 `<head>` 的 `<style>` 移回 body 开头；仍用 `retainPictures` 标记 `data-sx` 图片/CID/背景。`MAIL_HTML_VERSION` 升到 `<!--sx6-->`，旧缓存打开时按需重渲染。`FlowMail.kt` 已删除（`check-mail.sh` 不再编译它）；`MailLayout.kt` 只剩 `needsMailLayout` 与 `mailDesignWidth(doc)`（无 `@media max-width` 时取 320..1200 的固定 px 宽度，否则 null）。`Reader` 根据 `designWidth > maxWidth` 使用 `<meta name="viewport" content="width=600">` 整体缩放固定宽度模板，响应式邮件用 `width=device-width,initial-scale=1`；注入的最小 CSS 只做 body 字体/边距、`img{max-width:100%;height:auto}`、`table{max-width:100%!important}`、`td,th{overflow-wrap:anywhere}`、`pre` 换行、链接色。不要再加回逐元素宽度改写（pixiv 三列表格被压成 1/3 宽就是旧 `table-layout:fixed` + 清空 `td` 宽度导致）。
- **历史踩坑**：Android ICU 曾拒绝 CSS 正则中未转义的 `}` 导致打开闪退；v0.6.42 起 CSS 不再由正则解析（只保留简单的 `@media max-width` 与 `width: Npx` 检测），不要再把 CSS 交给复杂正则。
- 远程图片下载（`Pictures.kt`）与 AI 翻译/模型列表请求（`Translate.kt`）统一使用移动端 Chrome UA `MOBILE_UA`（定义在 `TextPlan.kt`，通用 Android 13 标识，不含真实机型），图片下载额外带 `Accept` 与 `Accept-Language`。
- **v0.6.43 阅读器布局与缓存（重要）**：阅读器顶栏左侧返回、右上角铅笔 `readerPencilIcon` 回复（`TopIconAction`）；底栏 FloatingToolbar 固定 4 项：转发 `readerForwardIcon`、收藏（`readerIcon(1, star)`）、删除 `readerTrashIcon`（走 `toTrash` 确认后批量 TRASH）、翻译（最右，`readerIcon(2)`，切换 TranslationPanel/原文）；无「更多」菜单，原菜单项（标为已读、查看附件开关、纯文本/排版、重新获取图文、归档、移动到…、移入回收站）均已移除；`MoveDialogs`/`listMoveTargets`/`moveFromInbox` 不再被阅读器调用（相关类和测试保留）。附件 `IncomingFiles` 改为进入邮件自动加载列表（`LaunchedEffect(mail.identity, enabled, attempt)`，去掉「查看附件/收起附件」开关，空列表不显示，出错可重试）。阅读器左右滑切邮件：`pointerInput` + `awaitEachGesture` 在 Initial pass 累积位移，超过 `viewConfiguration.touchSlop` 判定水平并 `consume()`，松手超过 80dp 触发；范围 `snapshot.rowsFor(-1)` 全部已接收邮件（时间倒序），`index-1` 为上一封（右滑）、`index+1` 为下一封（左滑），不循环；`switchTo` 设置 `open` 并按需 `sync`/标已读；`readerScroll=key(open){rememberScrollState()}` 保证切邮件回顶部。渲染缓存：`HtmlReader(html,size,owner,vault,fallback)` 用 `renderCacheKey=fingerprint("sx-render-v1",html,"remote"/"local")` 读写 `LocalVault.RENDER`（JSON `{c,m,w}`，≤3.5M 字符才写，`LocalVault.write` 增加 `max` 参数允许 4MB），只调用一次 `pictures(html,remote)`，不再先发布无图内容再替换。`openMail`/`switchTo` 对 `needsMailLayout(x.html)`（sx5 及更早）总是触发 `sync(id=uid)` 一次重新下载原始 HTML，阅读器在 `busy && note=="下载正文…"` 时显示「正在下载正文…/正在更新排版…」占位，避免先闪旧版再刷新。
- **v0.6.44 阅读器分页与供应商表单**：阅读器正文改 `HorizontalPager`（`rememberPagerState(initialPage=startIndex, pageCount={mailList.value.size})`，`mailList` 用 `mutableStateOf` 包裹以让 pageCount/页面内容始终读到最新 snapshot 列表；`pageSpacing=12.dp`、`beyondViewportPageCount=0`）；`snapshotFlow{pagerState.settledPage}` 同步 `open` 并触发未下载/旧排版的 `sync` 与标已读；翻译状态用 `translatingIds` 列表按邮件 identity 记录；删除仍走 `toTrash` 确认。附件缓存：`LocalVault.FILES`、`fileRef=fingerprint("sx-files-v1",owner,slot,uid,messageId,time)`，`IncomingFiles` 先读缓存，缺失才 `source().list()` 并写回，400ms 后才显示拉取提示，重试会删除缓存。`TranslationUi.ProviderEditor`：`AnchorMenuRow`（`rememberCouiMenuAnchor` + `couiMenuAnchor` + `Menu(anchor=...)`）用于协议/预设；API Key 行打开 `Dialog` 内白色圆角 `TextField` + 眼睛切换 + 取消/确认（留空保留旧 Key）；请求头状态由文本改为 `List<Pair<String,String>>`，折叠卡片「未设置/已设置 N 项」，逐项名称/值（可切换明文、删除）+「＋ 添加请求头」，校验走 `validAiHeaderName/validAiHeaderValue`，仍允许覆盖 Authorization。注意 TranslationUi.kt 曾因替换 import 丢失 `package` 行导致编译失败，改动文件头时保留 package。
- **v0.6.45 阅读器半屏/悬浮与供应商 URL/请求头交互**：`Reader.HtmlReader` 的 `webHeight` 初值从 180dp 改为整屏 `height`（`LocalConfiguration.screenHeightDp`），`onPageFinished` 在 300ms 与 1000ms 各测量一次 `contentHeight` 更新；`MainActivity` 阅读器 `TopAppBar` 用 `CouiTopAppBarDefaults.colors(backgroundColor = Color.Transparent)`，`HorizontalPager` 去掉 `padding(pad)`，每页 `Column` 的 `padding` 放在 `verticalScroll` 之后（top=pad.top+8、bottom=pad.bottom+16），让正文从透明顶栏和悬浮底栏下方滚过，恢复毛玻璃悬浮观感。`TranslationUi` 新增 `FoldRow`（折叠标题行+旋转箭头）与 `RoundedField`（`colors.card` 圆角底 + COUI `TextField`）：基础 URL / 模型列表 URL 展开后行内「编辑」`Field` + 「默认」「确认」；基础 URL 默认取 `aiPreset(preset)?.base.orEmpty()`，模型列表 URL 默认清空；确认用 `aiEndpoint/aiModelsEndpoint` 校验。自定义请求头改为页面行 + `Dialog`：`headersDraft` 列表编辑，名称/值用 `RoundedField` 占位「请求头名称」「请求头值」，逐行垃圾桶删除，`＋ 添加请求头`，确认时校验 `validAiHeaderName/validAiHeaderValue` 并过滤空行，取消丢弃。注意：用户明确要求只有其说「动手」后才可改代码/构建，上一轮越界构建已被用户提醒，务必先确认再动手。
- **v0.6.46 供应商页收尾**：`Translate.kt` 新增 `translateProbe(engine)`（固定 `hello, world`→简体中文，直接调 `request`，不读写缓存）；`ProviderEditor.test()` 改用 `buildEngine()+translateProbe`，成功显示「连接成功 · 译文：…」。移除「手动添加模型」及 `addOpen/newModel`；「获取并保存模型列表」移到 API Key 行后；「默认模型」改用 `AnchorMenuRow` 与其它行同规格；无模型时提示先获取模型列表。`FoldRow` 用 `AnimatedVisibility`（240ms `expandVertically+fadeIn` / 220ms `shrinkVertically+fadeOut`）+ `animateFloatAsState` 箭头 + `BringIntoViewRequester` 展开后 180/480ms 滚入可视区。两个 `Dialog` 改为 `Dialog(visible=...)` 常驻组合（COUI 材质模糊/按钮材质，需根 `ProvideCouiMenuBackdrop`），确认 `CouiDialogActionStyle.Primary`。`RoundedField`/API Key 输入框改为 `colors.card` 圆角 + 1px `outlineVariant` 描边；`＋ 添加请求头` 居中；删除模型列表 URL 的 `默认：…` 提示行；`MailControls.Field` 占位符 `–` 改为空字符串（全局生效）。
- 远程图片策略、自动缓存正文、显示摘要、打开时标为已读、单次收取数量等设置项使用当前中文命名；正文字号三档 `15sp/17sp/20sp`，使用中英文预览和固定高度测量，`previewMeasurePolicy` 根据字体缩放测量取最高，仅渲染当前项；旧 `textSize` 非标准值回退标准。
- 验证码识别与一键复制：`VerifyCode.kt` 从主题与正文中按关键词（验证码、校验码、动态码、安全码、verification／security／login code、one-time password、OTP、passcode 等）在关键词后 48 字符窗口内取候选，支持全角数字和 `483 920`／`483-920` 写法；电话、订单号、快递单号、金额、日期、版本号与同位重复数字会被排除，未命中提示语时不显示。`VerifyCodeUi.kt` 在阅读器（含「更多」分类里的只读详情）标题区显示「邮件中的验证码 + 复制」，只把验证码本身写入剪贴板，不复制上下文；识别完全在本机进行，不写入缓存、不发送给翻译服务。
- 写信、回复、转发、抄送、密送、附件与本地草稿，附件和草稿加密存储。
- v0.6.37 翻译 AI 供应商完整配置（`TextPlan.kt` 的 `AI_CHAT/AI_RESPONSES/AI_ANTHROPIC`、`AI_PROTOCOLS`、`AI_PRESETS`、`aiEndpoint(base, protocol)`、`aiModelsEndpoint`、`parseAiHeaders/cleanAiModels`，`Translate.kt` 的 `Engine`、`fetchModels`、`request`，`TranslationUi.kt` 的 `TranslationSettings`/`ProviderEditor`）：
  - 协议：OpenAI Chat Completions（`base+/chat/completions`）、OpenAI Responses（`base+/responses`，请求 `instructions`+`input`，解析 `output_text` 或 `output[].content[].text`）、Anthropic Messages（`base+/messages`，`x-api-key`+`anthropic-version: 2023-06-01`，`max_tokens=8192`，`system`+`messages`，解析 `content[].text`）。
  - 预设与默认值：自定义供应商（空）、OpenAI `https://api.openai.com/v1`、DeepSeek `https://api.deepseek.com`、Xiaomi MiMo `https://api.xiaomimimo.com/v1`、OpenCode Go `https://opencode.ai/zen/go/v1`；模型列表 URL 默认是各自 `base+/models`，选择预设会填协议/基础 URL/模型列表 URL 与默认名称（可改）。服务类型固定显示「文字翻译」。
  - 一条 `Engine` 保存：`preset/protocol/base/modelsUrl/key/model(默认)/models(多模型)/headers`，`encode()` 写 `v=2`；`decode` 兼容旧配置（默认 `chat`/`custom`/无 headers/单模型），旧配置翻译缓存指纹仍用 `sx-translate-v1` 公式不失效；有协议/请求头时用 `sx-translate-v2` 并在指纹中纳入协议与 headers。
  - 模型列表 URL 可选覆盖；`fetchModels(base,key,protocol,modelsUrl,headers)` 兼作「测试连接」与「获取并保存模型列表」，拉取结果与已有模型合并去重，若默认模型不在列表取第一个；编辑时 Key 留空使用 `current.key`。自定义请求头 `Name: value` 每行一个、同名后者覆盖（大小写不敏感），保存/拉取/翻译都后置设置以覆盖内置头（允许覆盖 `Authorization`），并做名称/控制字符校验。
  - 注意 Kotlin 泛型后直接 `=` 会与 `>=` 冲突：写 `List<Pair<String,String>> = emptyList()` 要留空格；v0.6.37 曾因此编译失败。
  - **v0.6.37 闪退教训（v0.6.38 已修）**：`ProviderEditor` 曾把 `RoundBack` 放进正文 Row；API 34+ 时 `RoundBack` 是 COUI `TopAppBarButton`，只有顶栏/底栏/悬浮栏等 backdrop 作用域内可用，放进 Scaffold 正文取不到背景源会在组合时抛异常（点击「添加 AI 服务」即闪退）。正文内返回按钮改用普通可点击文字 `‹ 返回`；不要在正文里复用 `RoundBack`/`TopAppBarButton`。
- COUI-Kit 界面和用户绘制的方形、圆形、自适应、单色主题图标。

## 用户已确定的决定

- 尽可能使用 COUI-Kit 官方组件和官方示例布局，不自行仿制或改成 Material 默认样式。
- 功能优先，界面细节后续调整；界面调整后要对照官方示例检查相关页面。
- 邮件显示以还原原始内容为先，不因防护过度精简排版。
- 外部图片默认自动加载，可在设置中调整。
- 翻译只保留 AI 大模型方式，不做微软、Google 网页翻译入口，不使用本地离线模型。
- 翻译不需要二次确认，点击即开始。
- 支持本地 AI 网关，例如 `http://127.0.0.1:3425/v1`；其他外部地址要求 HTTPS。
- 下拉刷新进度环融入页面背景，不使用悬浮圆盘；刷新成功不提示，失败才提示。
- 列表中不显示邮箱来源标识；收件箱保留三行式布局。
- 每次成功构建后自动清理旧 APK 和临时文件，保留源码备份、签名密钥和邮箱数据。
- 发布到 GitHub 时不上传签名密钥、邮箱数据、API Key、工具链、APK 或真实邮件。
- 公开仓库目前没有指定开源许可证。
- 后续所有真机交付使用新签名 Release，不再使用 Debug；每次交付前递增 versionCode 与 versionName。

## 关键源码

- 收件箱与筛选：`MainActivity.kt`、`MailTabsUi.kt`、`MailTabs.kt`、`AccountFlow.kt`、`InboxScopeUi.kt`、`FolderSource.kt`、`FolderView.kt`。
- 多选、侧滑、批量：`InboxGestures.kt`、`InboxSelection.kt`、`BatchServer.kt`、`ServerFlags.kt`。
- 服务器移动：`MovePlan.kt`、`MoveDialogs.kt`、`ServerMoves.kt`、`ImapMoves.kt`、`GoogleMail.kt`、`Qq.kt`。
- 阅读与排版：`Reader.kt`、`MailBody.kt`、`MailLayout.kt`、`MailImages.kt`、`Pictures.kt`、`Cache.kt`（`FlowMail.kt` 已于 v0.6.42 删除）。
- 验证码：`VerifyCode.kt`（纯逻辑，可离线测试）、`VerifyCodeUi.kt`（复制卡片与剪贴板）。
- 账户、联系人、设置：`Accounts.kt`、`AccountUi.kt`、`MailContacts.kt`、`ContactsUi.kt`、`SettingsControls.kt`、`ComposeMail.kt`。
- 测试：`check-mail.sh`、`app/src/check/*Check.kt`、`*Smoke.java`、`PreviewSmoke.kt`。`VerifyCodeCheck.kt` 已接入 `check-mail.sh`。

## 未完成事项

- 服务器任意自定义文件夹浏览、移回收件箱、服务器草稿续写、其他客户端移出邮件后的完整旧缓存校准。
- 用测试邮箱逐项验证各服务商 IMAP/Gmail 的移动、已读/星标、发送、附件和授权流程及多端同步。
- 继续真机检查长按/侧滑手感、不同字号下 COUI 工具栏布局、批量进度与失败反馈、设置/我的邮箱/添加邮箱逐级返回，以及联系人选取发件账户。
- 联系人页、收件箱和设置页的滚动帧率需在真机复核：本机 `dumpsys gfxinfo` 不可用，v0.6.31 的掉帧结论来自代码路径推导，尚未实测。
- 真实账号上验证 Google 授权：账号选择器、同意页、移除后重新添加另一个 Google 账号、授权超时/DEVELOPER_ERROR 提示。
- 真实邮箱的发信、附件收发和在线翻译仍需更多端到端验证；三种 AI 协议尤其 OpenAI Responses / Anthropic Messages、自定义请求头覆盖与模型列表端点需用真实 Key 真机核对。
- 正式发布前的发布签名管理、隐私说明、开源许可选择和生产 OAuth 配置。
- 当前开发环境没有配置 Git HTTPS/SSH 推送凭据；如在新环境推送，先由用户在终端、凭据助手或 SSH 中完成授权，不要把 token 或密码写入仓库或聊天记录。

## 已知限制

- `SHIXIN_OFFLINE_DEVICE=1` 会跳过 Android Lint Vital，仅用于开发测试，不用于正式发布。
- Google 官方授权受 OAuth 测试用户范围限制；其他用户可使用应用专用密码（如账号支持）。
- IMAP 需要服务器支持 MOVE，归档和回收站需唯一确定目标文件夹；Gmail OAuth 使用 `gmail.modify`；暂不支持永久删除。
- 桌面启动器可能缓存旧图标，覆盖安装后如未刷新，重启启动器或设备。
- `release.sh` 和 `.last-release` 不代表当前新签名 Release 归档流程。

## 提交与发布

```bash
git add -A
git diff --cached --name-status   # 确认没有密钥、APK、工具链或真实数据
git diff --cached --check
git commit -m "描述本次修改"
git push origin main
```

发布 GitHub Release 前，先递增版本号并完成构建、签名、Lint、离线回归和必要的 Android ART 冒烟验证。不要提交 `.signing/`、`output/`、`.tools/`、`local.properties`、`app/src/main/jniLibs/`、APK 或真实邮箱数据。未经用户明确要求，不创建新标签、不发布 Release、不上传 APK。

## v0.6.76 本次交付

- 我的邮箱右侧手柄拖拽排序，独立 mailbox-order 偏好持久保存 slot:address 身份，不修改数据库槽位或邮件归属。收件箱菜单固定全部邮箱在首，随后用户顺序，选中项不再提到第二位；新增末尾、删除清理。支持无障碍上移/下移。
- 稳定拖拽 State，排序写入 Mutex 串行化，Accounts.load/reorder 同步避免归一化写回竞态。
- 获取模型成功完整覆盖旧列表，空/失败不替换；旧默认失效回退新首项；全局当前模型失效保持同供应商。
- 切换供应商预设同步基础URL和模型列表URL已展开编辑草稿。
- 离线check-mail、Release构建/lintVital、v3签名证书、zipalign、ZIP完整性、非debuggable、9项ART测试均通过。新增模型替换/失效选择和排序身份测试。
- 未自动安装，未使用真实Key请求，未完成真机UI拖拽/展开交互验证，不宣称已测手感。跨屏边缘自动滚动暂未实现，可分次拖动。


## v0.6.77 Google 在线翻译

- 新增 GoogleTextPlan.kt、GoogleTranslate.kt、GoogleCacheKey.kt、GoogleCache.kt、GoogleTranslationUi.kt；修改 MainActivity/TranslationUi/LocalVault/Cache/MailBody/版本、check-mail 及测试。
- 默认引擎 Google，可在邮件翻译设置切回 AI。固定 zh-CN；首次同意后才上传，请求仅由用户点击且当前阅读页可见时触发。仅当前可见页、非滚动、栈顶 reader 才可继续，开始翻页/离开/覆盖取消并退出翻译模式；重建后不自动续传。安全纯文本主题和正文分开展示；部分结果保留并标记。
- GTX 通过 Android Uri.Builder 编码 HTTPS 请求，无 Key、不跟随重定向、无代理、正常 TLS；独立 HttpsURLConnection IO + 取消断连。串行、有限重试指数退避、429 Retry-After，固定中文分型错误不泄露 URL/原文。正文计划保守编码预算分块，URL/邮箱/代码 literal 不上传，HTML jsoup 离线提取；隐藏 CSS 不确定时拒绝整封翻译。移除 MailBody 64K 静默截断。
- LocalVault.TRANSLATION 加密缓存，账户/邮件/内容隔离，邮件删除和账户清理及清除缓存 generation 防回写。未引入 HTTP 正文日志或外部中转。
- 已验证：check-mail 全部离线测试（GoogleTextPlan/GoogleTranslate/GoogleCacheKey），Release 构建/Lint、v3签名证书、zipalign/ZIP/badging/version 97；ART 旧 9 项 + GoogleAndroidSmoke Uri编码与错误JSON检查通过；Linux 用无敏感短文本 Hello, world! 请求非正式 GTX 端点返回 HTTP200/你好世界！，未验证真实邮件网络、UI 快速滑动/旋转/断连与 SQLite/Keystore 缓存端到端。不是 Google 官方 Cloud API，无永久无限量保证。


## v0.6.78 Google 翻译 CSS 尽力而为

- 用户反馈 v0.6.77 对含媒体查询等复杂 CSS 的邮件一律拒绝翻译。GoogleTextPlan.kt 改为不再抛 GoogleUnsafeHtmlException：googleCssWithoutComments 容错（转义原样保留、未闭合注释/引号不抛错）；googleStyleHidden 不再对 var()/calc()/transform/filter/clip 未知值抛错，仅识别明确隐藏值；googleTopLevelRules 跳过 @-规则（含无花括号的 @import 分号形式）与畸形块；外部样式表 link 直接忽略不下载；带状态伪类选择器或无效选择器跳过。
- 明确隐藏规则（hidden、aria-hidden、display:none 含注释写法、visibility:hidden、opacity:0、mso-hide:all、零宽高、clip:rect(0..)、clip-path:inset(50%/100%)、屏幕外 left/top/text-indent、关闭的 details 仅 summary）仍会移除，不发送隐藏跟踪内容。
- GoogleTextPlanCheck 中原「不确定 CSS 必须抛异常」断言改为「最佳努力仍输出可见正文且上传 SECRET」。
- 验证：check-mail 离线回归（Google 分块/请求/缓存测试）通过；Release 构建、Lint Vital、v3 签名证书、zipalign、ZIP 完整性、badging versionCode 98 通过；ART 10 项（含 GoogleAndroidSmoke）通过；APK 已同步 Download。
- 限制：CSS 非完整计算样式引擎，被复杂 CSS 隐藏的内容可能被翻译上传；仍需用户同意后才发送。


## v0.6.79 Google 翻译不屏蔽正文 + 逐块展示

- 用户反馈：v0.6.78 翻译期间正文被替换成空白（只有进度文字），且「翻译没成功」。原因：Google 翻译分支把 HtmlReader 换成了纯文字组件，且 GoogleResult 只显示「主题译文/正文译文」文字；现改为：翻译期间原邮件正文照常显示（HtmlReader 或纯文本），Google 翻译 UI 追加在正文下方，按分块完成实时更新译文；顶部保留「Google · 简体中文」，底栏仍可切回原文。
- GoogleTranslationUi：去掉「翻译期间隐藏原文」的行为，仅展示主题译文（有变化时）、正文译文、进度、部分译文提示、错误与取消/重试/查看原文按钮；空译文不渲染「正文译文」标题。
- 排查「没翻译成功」：GoogleTranslate 增加脱敏日志（仅异常类名/HTTP 状态/分块数，不含原文与 URL），并在缓存写入失败时记录；修复点：解析异常统一归为 MALFORMED 并提示重试，避免静默。
- 验证：check-mail 全部离线测试通过；Release 构建、Lint Vital、v3 签名、zipalign、ZIP 完整性、badging versionCode 99 通过；ART 10 项（含 GoogleAndroidSmoke）通过；APK 已同步 Download。



## v0.6.80 Google 翻译失败改 Toast + 备用端点

- 用户反馈截图只显示「当前为部分译文」与大量【尚未翻译】占位；实测手机网络访问主端点 `translate.googleapis.com/translate_a/single?client=gtx` 返回 HTTP 429（Google 限流页），导致第一块即失败。
- GoogleTranslationUi：移除邮件内全部提示文字（标题说明、进度、部分译文提示、失败说明、已暂停说明、主题译文/正文译文标题）；翻译区只渲染已完成的译文与取消/重试/查看原文按钮；失败/异常通过 Toast 提示具体原因。
- GoogleTranslate：`googleResult` 不再插入【尚未翻译】…【原文结束】占位，未译块留空；新增 Google 直接备用端点 `clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=zh-CN&q=…`（`googleFallbackRequestUri` / `googleFallbackHttpRequest` / `parseGoogleFallback`），`googleTranslateRequest` 在主端点 429/非 2xx/网络异常时自动尝试备用端点，成功解析 `[["译文","lang"]]`。仍是 Google 直连，不引入代理、中转或付费服务。
- 测试：check-mail 全部通过（新增备用解析/备用响应断言、去掉占位断言）；JsonAdapter 补齐测试用 JSONArray(String)/opt/optString 重载；GoogleAndroidSmoke 增加备用端点 URI 与解析断言。
- 验证：Release 构建、v3 签名证书、zipalign、ZIP 完整性、badging versionCode 100 通过；ART 10 项（含 GoogleAndroidSmoke）全部通过；APK 已同步 Download。Linux 实测备用端点返回 HTTP 200（hello → 你好）。
- 未验证：真机点击翻译后的完整 UI/Toast 交互、长邮件多分块限流表现、备用端点长期可用性。



## v0.6.81 冷启动不再闪现空邮箱提示

- 用户反馈完全退出应用后重新打开，会一瞬间闪过「收件箱 / 请到「设置 → 我的邮箱」添加邮箱。」再显示邮件。原因：首帧使用空 InboxSnapshot(emptyList())，账户与本地缓存在 LaunchedEffect 中异步读取，读取完成前被当成无账户渲染空状态。
- MainActivity：在 setContent 前同步 runCatching{stores.load()} 读取本地缓存，首帧直接以真实账户/邮件初始化 snapshot；若首帧前读取失败则保持原有异步「读取缓存…」流程。新增 ready 状态，空状态提示仅在缓存读取完成后显示，job 完成/失败 finally 均置 ready=true，避免异步刷新时再次误闪。
- 验证：check-mail 离线测试通过；Release 构建、v3 签名、zipalign、ZIP 完整性、badging versionCode 101 通过；ART 10 项冒烟通过；APK 已同步 Download。



## v0.6.82 冷启动隐藏「读取本地缓存…」残留提示

- 用户反馈完全退出重开后收件箱已显示邮件，但顶部「读取本地缓存…」长时间不消失。原因：v0.6.81 同步预读 `initialAccounts` 后首帧直接用真实账户渲染，但 `note` 初始值仍为「读取本地缓存…」，`LaunchedEffect` 在 `initialAccounts != null` 时只设 `busy=false; ready=true`，从未清空 `note`；收件箱 `headline` 与设置等页面在 `!busy` 时持续显示该 `note`。
- MainActivity：`note` 初始值改为空字符串；`LaunchedEffect` 在首帧已有缓存（`initialAccounts != null`）时置 `busy=false`、`ready=true`、`note=""`；若首帧读取失败走异步兜底，改为 `job(""){""}` 不显示加载文字，完成后仍以结果刷新并置 `ready`。初始 `busy` 仍为 `true`，直到本地缓存就绪，保持按钮／下拉刷新门控与「正在收信…」等其他操作提示不变。排查其他页面 `note` 初始值均为空，无需修改。
- 版本：versionCode 101→102，versionName `0.6.81-cold-start-inbox`→`0.6.82-hide-cache-note`。
- 验证：check-mail 离线测试通过；Release 构建（含 Lint Vital）、v3 签名证书 `8c4b5631...3dc417`、zipalign、ZIP 完整性、badging versionCode 102 通过；ART 10 项冒烟通过；APK 已同步 Download（SHA-256 `5b7e93ecc6e8216eae604434784cc2412d8b337a7e7bc49cdeb0b028be2fb879`）。
- 未验证：真机冷启动首帧与异步兜底路径的实际观感（未重新安装运行 APK）。


## v0.6.83 修复 Google 翻译默认 UA 被拦截

- 根因：`GoogleTranslate.kt` 的 `googleGet()` 用 `HttpsURLConnection` 请求主端点 `translate.googleapis.com/translate_a/single` 与备用端点 `clients5.google.com/translate_a/t`，未显式设置 `User-Agent`，Android 默认发送 `Dalvik/2.1.0 (...)`；Google 对 Dalvik/空 UA 均返回 HTTP 302 跳转 `https://www.google.com/sorry/index` 人机验证页。App 不跟随重定向且把非 2xx 归为 `GoogleFailure.HTTP`，因此始终提示「Google 翻译服务暂时不可用，请稍后重试」。诊断见 `output/diag/`（不入库）。
- 改动：`GoogleTranslate.kt` 新增 `configureGoogleConnection()` 统一设置请求方法、禁重定向、超时、缓存、`Accept: application/json` 与 `User-Agent: MOBILE_UA`（复用 `TextPlan.kt` 既有移动端浏览器 UA 常量），`googleGet()` 调用它；`GoogleHttpResponse` 增加 `blocked: Boolean`，仅检测 3xx/4xx 的 `Location` 是否包含 `/sorry`（不保存/不记录 Location，避免回显查询原文），被拦截时归类为 `GoogleFailure.RATE`（仍保留无 Location 的 302/403 为 `HTTP`）。`GoogleTranslateCheck.kt` 新增连接属性断言（含 UA 为 `MOBILE_UA` 且非 `Dalvik`）及 `/sorry` 拦截归类断言。
- 版本：versionCode 102→103，versionName `0.6.82-hide-cache-note`→`0.6.83-google-ua-fix`；README 同步版本基线与 Google 翻译 UA/限流说明。
- 验证：`bash check-mail.sh` 全部离线测试通过；Release 构建（含 Lint Vital）、v3 签名证书 `8c4b5631...3dc417`、zipalign、ZIP 完整性、badging versionCode 103 / versionName `0.6.83-google-ua-fix` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）通过。真机 ART 探测（app_process64 加载签名 APK 内编译代码，仅公开短文本 `Hello, world!`）：`googleTranslateRequest`、`googleHttpRequest`、`googleFallbackHttpRequest` 均返回 HTTP 200（fallback=false/true 各自 200，blocked=false），主/备用解析均为「你好世界！」；设备默认 `http.agent` 仍为 Dalvik，但请求显式携带 `MOBILE_UA`。APK 已同步 Download（SHA-256 `886f2f9dfbe3389581198fd5424911ff7fb2fdbf8b11b90881a0b214d7442ce6`）。
- 未验证：真机安装后点击翻译的完整 UI/Toast/缓存流程；Google 后续若调整非正式端点或要求额外校验，仍可能返回限流/人机验证（此时提示限流，不保证长期可用）。


## v0.6.84 Google 翻译改为原位替换显示

- 用户问题：v0.6.79–v0.6.83 的 Google 译文追加在邮件正文下方，阅读时需在原文和译文之间来回滚动；用户要求译文直接原位替换原文。
- 方案：新增 `GoogleHtmlTranslation.kt`，`googleTranslatedHtml` 用 jsoup 重新解析当前渲染 HTML，按 `GoogleTextPlan` 的 TextNode 切片把已完成译文写回原节点（跨行内标签的块写入首切片并清空其余切片，保留标签、属性、样式、链接、图片与未译内容，TextNode 转义防注入）；节点数/切片源文本/偏移不匹配时整封回退原文。`googleDisplayPlain` 按原段落替换纯文本译文（未译保留原文），`googleDisplaySubject` 仅在主题全部可译块完成后替换标题，否则保留原标题。
- 改动文件：`GoogleTextPlan.kt`（HTML 计划记录正文 TextNode 数量与每块 TextNode 切片映射）、新增 `GoogleHtmlTranslation.kt`、`GoogleTranslate.kt`（引擎指纹 `google-gtx-v1`→`google-gtx-v2`）、`GoogleCacheKey.kt`/`GoogleCache.kt`（缓存前缀升级 `gtx-v2:`，清理兼容旧 `gtx-v1:` 追加式缓存）、`GoogleTranslationUi.kt`（新增 `GoogleReaderState` 提升 plan/result/running/localError，译文区只保留取消/重试/查看原文控件，取消清空结果恢复原文）、`Reader.kt`（`HtmlReader` 接收 googlePlan/googleResult，在 Default 线程调用 `googleTranslatedHtml` 更新内容）、`MainActivity.kt`（Google 模式标题用 `googleDisplaySubject`，HTML 正文经 `HtmlReader` 原位写回，纯文本用 `googleDisplayPlain`，仍仅当前可见阅读页触发请求）、`app/build.gradle.kts`（versionCode 104 / versionName `0.6.84-google-inplace`）、`check-mail.sh` 与 `GoogleTextPlanCheck.kt`/`GoogleTranslateCheck.kt`/`GoogleCacheKeyCheck.kt`，新增 `GoogleHtmlTranslationCheck.kt`。
- 验证：`bash check-mail.sh` 全部离线测试通过（含新增 `GoogleHtmlTranslationCheckKt`）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名证书 `8c4b5631...3dc417`、zipalign、ZIP 完整性、badging versionCode 104 / versionName `0.6.84-google-inplace` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部通过。设备真机 ART 探测（app_process64 加载签名 APK，仅合成公开 HTML `<p>Hello, world!</p><p>Second paragraph.</p>`）：两段均 HTTP 200（primary、fallback=false、blocked=false），译文「你好世界！」「第二段。」，`googleTranslatedHtml` 输出 `<p>你好世界！</p><p>第二段。</p>`，中文均位于原 `<p>` 节点内、无底部追加（inPlace=true、noAppended=true）。APK 已同步 Download（SHA-256 `8f91438f598fb850a9018656ee12040690211daf0cb116282ebab752c8128297`）。
- 限制/未验证：未安装 APK 做真机点击翻译的完整 UI/WebView 刷新/缓存流程验证；复杂邮件（嵌套表格、跨块分片、动态样式）的真机渲染仅由离线切片测试覆盖；Google 非正式端点仍可能限流或调整。


## v0.6.85 修复 font-size:0 布局容器导致正文被误删

- 根因：`GoogleTextPlan.kt` 的 `googleStyleHidden()` 将 `font-size` 与 `width`/`height` 等一同视为零值即隐藏；Patreon/Dyspatch 等邮件模板用 `<td style="direction:ltr;font-size:0px;...">` 包裹整段正文，子元素再以 `font-size:18px/14px/12px` 恢复可见。`googleVisibleHtml()` 对每个元素检查隐藏样式后 `element.remove()`，整个 `td` 子树被删除，`googleTextPlan` 只保留标题可译块、正文可译块为 0；翻译仅请求标题并成功，无 Toast，正文自然无译文。
- 改动：`googleStyleHidden(raw, leaf)` 从通用零值隐藏属性中移除 `font-size`，仅当元素无任何子元素（纯文本叶子）时把零 `font-size` 判为隐藏，布局容器不再整棵删除；CSS 顶层规则调用保持 `leaf=false`（不会因 `font-size:0` 规则删除匹配元素）。`googleVisibleHtml()` 按 `element.children().isEmpty()` 传入叶子标志，原有 `display:none`、`visibility:hidden`、`opacity:0`、`mso-hide:all`、`width`/`height` 零值及隐藏属性判断保持不变；TextNode 编号仍在过滤前统一收集，与 `googleTranslatedHtml()` 的节点顺序规则一致。
- 测试：`GoogleTextPlanCheck.kt` 新增 Patreon 式外层 `td` 零字号 + 内层 `div` 18px 结构，断言正文进入可译块、叶子零字号文本仍被过滤；`GoogleHtmlTranslationCheck.kt` 新增对应结构下原位写回断言（正文替换、外层 `td`/内层 `div` 样式与表格结构不变、叶子零字号文本保持原样）。`bash check-mail.sh` 全部离线测试通过。
- 版本：versionCode 104→105，versionName `0.6.85-google-fontsize-fix`；README 更新版本基线并补充 `font-size:0` 布局容器说明。
- 构建与校验：Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名证书 `8c4b5631...3dc417`、zipalign `-c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 105 / versionName `0.6.85-google-fontsize-fix` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部通过。APK 已同步 Download/Shixin-release.apk（SHA-256 `73b3543ea40e749fd2fbcd8a877c9accb623f6120a2d4884aa9144c3e930d1fe`），两端 sha256 一致。
- 限制/未验证：真机安装后对 Patreon 邮件点击翻译的完整 UI/WebView 流程未验证；样例邮件 `/storage/emulated/0/Download/Devlog 6.2 - 3.eml` 在 `identity=user` 下无读取权限（文件权限不允许当前应用 uid 读取），未能执行离线 .eml 探测，结构行为由上述合成回归测试覆盖；复杂模板若通过外部 CSS/其他属性实现隐藏仍按原有尽力而为策略处理。


## v0.6.86 修复 Google 译文闪回原文

- 用户反馈：v0.6.85 在阅读页进行 Google 翻译时，滑动、拖拽或翻页抖动会让译文闪回原文，甚至清空译文、中断进行中的翻译。
- 根因：`MainActivity` 用 `pagerState.isScrollInProgress` 与 `pagerState.currentPage` 判断阅读页能否继续翻译，并把 `!pagerState.isScrollInProgress` 传入 `GoogleReaderTranslation(active=...)`；拖拽/滑动一开始 `active` 就变为 false，旧的 `LaunchedEffect(active)` 将 `requested` 置 false，请求 `finally` 在 `!requested` 时清空 `state.result`/`localError`，已显示的译文随即退回原文；`currentPage` 在拖拽过程中提前变化也会误判。同时 `GoogleTranslationUi` 在 IO 线程直接写 Compose 状态，取消/重试/离开后旧协程的迟到进度仍可能回写；`Reader.HtmlReader` 异步重算译文 HTML 时未校验代次，旧结果可能覆盖新内容；底栏翻译动作缺少 `busy` 保护。
- 修复：
  - 新增 `GoogleReaderGate.kt`：`googleReaderPageActive(route, settledPage, page)` 仅在阅读器位于栈顶且分页稳定在 `pagerState.settledPage` 时视为活动，拖拽抖动/纵向滚动不取消；`googleTranslatingIdsToClear()` 在离开阅读器时清空全部 Google 翻译 id，翻到另一封稳定邮件时仅清掉不属于当前邮件的 id；`GoogleRequestGeneration` 单调代次用于作废旧协程回写。
  - `MainActivity`：翻译活动判断改用 `pagerState.settledPage`；清理 effect 由 `settledPage`、稳定邮件 identity、栈顶路由和翻译引擎驱动，拖拽中不清除当前邮件 id；底栏统一 `itemEnabled(i)`（`!busy` 且正文可用）并拦截禁用点击，翻译动作也检查 `!busy`。
  - `GoogleTranslationUi`：每次请求 `generation.start()`，仅在 `Dispatchers.Main.immediate` 且代次仍有效时写入 `state.plan`/`state.result`/错误/Toast；`onProgress` 改为 suspend（`GoogleTranslate.googleTranslate` 同步调整）以便切回主线程；取消、查看原文、拒绝同意统一走 `clearTranslation()` 作废代次并清空状态；`DisposableEffect.onDispose` 作废代次并清理共享状态；请求 `finally` 仅清理当前代次的 `running`，不再因取消或 active 抖动清空已成功译文。
  - `Reader`：`HtmlReader` 为译文 HTML 重算增加 `renderGeneration`，异步结果仅当代次仍为当前时才写回 `shownContent`。
- 版本与测试：versionCode 105→106，versionName `0.6.85-google-fontsize-fix`→`0.6.86-google-no-flashback`；`check-mail.sh` 加入 `GoogleReaderGate.kt` 与新增 `GoogleReaderGateCheck.kt`（活动判定、id 清理、请求代次断言）；README 同步版本基线与翻译行为说明。
- 验证：`bash check-mail.sh` 全部离线测试通过（含 `GoogleReaderGateCheckKt`）；Release 构建与签名已完成，`output/Shixin-release.apk` 校验通过：v3 签名证书 `8c4b5631...3dc417`、`zipalign -c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 106 / versionName `0.6.86-google-no-flashback`；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `66bd0af7b36fe198158429a565dc537716278ee516edf2c3ea47799e2a77950f`，两端一致）。
- 未验证：未安装 APK 在真机上实测翻译过程中滚动/翻页/拖拽抖动的 UI 观感、完整点击翻译流程与长邮件分块取消/重试；相关逻辑由离线 `GoogleReaderGateCheck`、编译及 ART 冒烟覆盖。


## v0.6.87 Google 翻译状态栏与阅读器高度修复

- 用户反馈：Google 翻译控件（取消/重试/查看原文按钮行）位于正文下方，阅读时需滚到底部操作且缺少翻译进度/状态提示；短邮件（如 Cloudflare）WebView 固定整屏高度并在页脚后留下半屏空白。
- 改动：
  - 新增 `GoogleStatusBar.kt` 纯逻辑：`googleStatusModel(running, result, localError, requested, consent)` 推导四态（TRANSLATING/COMPLETE/FAILED/PAUSED）的文案、进度与右侧动作，进度仅在 `result.total > 0` 时显示「已完成 X/Y 块」，重试/继续按钮沿用旧行为 `enabled = consent != null`，`requested && consent != false` 时保持翻译中避免闪「已暂停」。
  - `GoogleTranslationUi.kt`：`GoogleReaderState` 增加 `consent/requested/attempt` 状态及 `onCancel/onRetry/onOriginal` 回调；`GoogleTranslationContent` 改用共享状态字段，`clearTranslation()` 置 `requested=false` 并清空 plan/result/running/localError，`SideEffect` 注册状态栏回调，`onDispose` 重置全部状态与回调；删除正文下方按钮 Row，保留 Confirm 同意弹窗与 Toast；新增 `GoogleTranslationStatusBar(state, active)` 单行状态栏（约 40dp 高、12dp 圆角、深浅色配色区分，翻译中转圈 + 进度 + 红色取消，完成「文A 已翻译 ✓ 完成」+「查看原文 >」，失败/暂停「翻译失败」/「已暂停」+「重试」/「继续翻译」）。
  - `MainActivity.kt`：阅读页页头（标题/发件人/时间/验证码/提示）之后、正文分支之前插入 `if(googleActive) GoogleTranslationStatusBar(googleState, googlePageActive)`，复用 `googlePageActive = googleReaderPageActive(...)`；`GoogleReaderTranslation` 保留原位仅做副作用与弹窗。
  - `Reader.kt`：删除 `webHeight` 状态及 `onPageFinished` 的 300ms/1000ms `contentHeight` 写回（只设 `ready=true`）；WebView 设置 `MATCH_PARENT × WRAP_CONTENT` 布局参数，外层用 `Box(heightIn(min=80.dp, max=(height*8).dp))` 包裹 `AndroidView(Modifier.fillMaxWidth())`，由 WebView 自适应真实内容高度；保留 key/page 复用、增量 loadDataWithBaseURL、安全设置、CSP、链接确认与 renderGeneration。
  - 新增 `app/src/check/GoogleStatusBarCheck.kt` 覆盖四态、部分完成按失败、进度文案、consent 三种值与 requested 开关；`check-mail.sh` 加入 `GoogleStatusBar.kt` 与 `GoogleStatusBarCheck.kt`。README 更新版本基线、Google 翻译状态栏与阅读器自适应高度说明。
- 版本：versionCode 106→107，versionName `0.6.86-google-no-flashback`→`0.6.87-google-status-bar`。
- 验证：`bash check-mail.sh` 全部离线测试通过（含新增 `GoogleStatusBarCheckKt`）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名证书 `8c4b5631...3dc417`、`zipalign -c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 107 / versionName `0.6.87-google-status-bar` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部通过；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `c1e74bd459c0fcfe1909c7ecaf8d1da98f92b32c8eb17773e8f34525c75c4965`，两端一致）。
- 限制/未验证：未安装 APK 在真机上实测状态栏四态切换观感（转圈动画、点击取消/重试/继续/查看原文、深色模式配色）与 WebView wrap_content 在各类邮件模板/图片延迟加载/译文逐块刷新下的真实高度变化；逻辑由离线 `GoogleStatusBarCheck`、编译与 ART 冒烟覆盖。


## v0.6.88 优化翻译状态栏与阅读切换过渡

- 用户反馈：v0.6.87 翻译完成状态栏的「文A」字样与预期不符；点击「翻译」或「查看原文」时正文闪一下、像重新加载。
- 改动：
  - `GoogleStatusBar.kt` / `GoogleStatusBarCheck.kt`：完成态文案改为「已翻译 · 完成」，不再使用「文A」字样。
  - `GoogleTranslationUi.kt`：状态栏左侧改为自绘矢量图标（`ImageVector` + `PathParser` 线性描边）：完成态勾选圆、失败错误圆、暂停暂停圆，翻译中保留 `CircularProgressIndicator` 转圈；文字标签与右侧动作保持不变。
  - `Reader.kt` + 新增 `ReaderTransition.kt`：阅读器改为双层 WebView 交叉淡入——新 HTML 在后台 WebView 加载完成（`onPageFinished`）后以 220ms 淡入覆盖旧层，旧层保持可见直到新层加载完成并淡入后才释放；译文流式更新通过 `snapshotFlow` + `conflate` 按 350ms 节流合并，完成/失败/终态立即刷新；WebView 安全设置（禁 JS、禁网络、禁文件访问、CSP、白底）保持不变。
  - `MainActivity.kt`：合并 Google 翻译开启/关闭两套 `HtmlReader` 调用为同一 `HtmlReader`（按 `googleActive` 传 `null` 或当前 plan/result），纯文本正文同样统一分支，避免切换翻译时 Composable 分支变化导致 WebView 销毁重建。
  - 新增 `app/src/check/ReaderTransitionCheck.kt` 覆盖终态判定与 350ms 节流计算；`check-mail.sh` 加入 `ReaderTransition.kt` 与 `ReaderTransitionCheck.kt`；README 同步版本基线、状态栏图标文案与阅读器交叉淡入说明。
- 版本：versionCode 107→108，versionName `0.6.87-google-status-bar`→`0.6.88-google-ux`。
- 验证：`bash check-mail.sh` 全部离线测试通过（含新增 `ReaderTransitionCheckKt`）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名证书 `8c4b5631...3dc417`、`zipalign -c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 108 / versionName `0.6.88-google-ux` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `fe64e6795b7f87e304232cde836f009e8e3f1ba67f9741f2af6db6e4fcc32622`，两端一致）。
- 限制/未验证：未安装 APK 在真机上实测状态栏矢量图标观感与四态切换、双 WebView 交叉淡入观感、层叠 WebView 的高度与滚动位置/长邮件性能，以及点击翻译/查看原文无闪烁的实际体验；逻辑由离线 `GoogleStatusBarCheck`、`ReaderTransitionCheck`、编译与 ART 冒烟覆盖。


## v0.6.89 消除 Google 翻译逐块与原文切换闪烁

- 用户反馈：v0.6.88 翻译逐块刷新时正文仍出现闪烁；点击「翻译」/「查看原文」切换时页面像重新加载并闪白。
- 根因：逐块 partial 结果触发旧层可见内容反复重载与白底 alpha 交叉淡入，新旧层透明混合露出白底；旧 `readerTranslationEngine == null` 等待分支导致 `HtmlReader` 分支重建；切换瞬间异步 partial 可能覆盖终态结果。
- 改动：
  - `Reader.kt` + `ReaderTransition.kt`：逐块更新仅刷新状态栏进度，正文保持旧译文直到终态再一次性切换；移除白底 alpha 交叉淡入，改为旧层保持不透明覆盖在上方，新层在下方加载，`onPageCommitVisible` 后经 `postOnAnimation` 硬切并复制旧层 `scrollY`，避免露白与跳动；新增 `renderGeneration` 与 `readerResultCurrent` 守卫，防止过期/迟到 partial 覆盖最新结果；保持 WebView 禁用 JS、禁网络、禁文件访问、CSP 与安全设置不变。
  - `MainActivity.kt`：移除 `readerTranslationEngine == null` 的等待分支，统一同一 `HtmlReader` 调用路径，避免切换翻译/原文时重建；状态栏使用 `AnimatedVisibility` 平滑过渡，标题使用 `animateContentSize`。
  - `GoogleTranslationUi.kt`：配合状态栏逐块进度与终态切换。
  - `ReaderTransitionCheck.kt`：更新离线逻辑覆盖；README 同步版本基线与 v0.6.89 翻译说明。
- 版本：versionCode 108→109，versionName `0.6.88-google-ux`→`0.6.89-google-no-flash`。
- 验证：`bash check-mail.sh` 全部离线测试通过；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名证书 `8c4b5631...3dc417`、`zipalign -c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 109 / versionName `0.6.89-google-no-flash` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `526a5209aa26dcf91b97f78740f1ad7c82dfd3d1a64d7853595219e27be8a609`，两端一致）。
- 限制/未验证：未安装 APK 在真机上人工实测点击「翻译」/「查看原文」、逐块翻译过程与终态切换的实际视觉体验（滚动位置保持、无闪白、状态栏与标题过渡）；逻辑由离线测试、编译与 ART 冒烟覆盖。


## v0.6.90 Google 翻译多语言与逐块增量原位替换

- 用户需求：Google 在线翻译支持与 AI 相同的 10 种常用语言，阅读页顶栏只显示当前语言名并可下拉切换；翻译过程逐块把译文增量写回原位置，不再等终态整页切换/重载闪烁。
- 多语言：
  - `GoogleTranslate.kt`：新增 `googleLanguageCode(label)` 映射（简体中文 `zh-CN`、繁体中文 `zh-TW`、英语 `en`、日语 `ja`、韩语 `ko`、法语 `fr`、德语 `de`、西班牙语 `es`、意大利语 `it`、葡萄牙语 `pt`）；`GooglePlan` 增加 `targetLanguage`；主/备端点 `tl` 参数化；`googlePlanSignature` 纳入目标语言；保留旧单参重载兼容。
  - `GoogleCacheKey.kt` / `GoogleCache.kt`：`googleCacheRef` 按语言隔离（`googleCacheLanguagePrefix`），`writeGoogleTranslation` 按当前语言与旧版前缀清理同邮件旧缓存，不互相覆盖其它语言缓存。
  - `GoogleTranslationUi.kt` / `MainActivity.kt`：语言切换纳入 `key`/`LaunchedEffect` 与 `GoogleReaderState` 记忆键，切换自动重译；Google 与 AI 共用 `MailChoices` 语言弹窗与 `TRANSLATION_LANGUAGE_KEY`；Google 顶栏只显示当前语言名 + 下拉箭头（移除「Google · 简体中文」）；`TranslationUi.kt` 更新设置说明。
- 逐块增量原位替换：
  - 新增 `GoogleIncremental.kt`：由已完成分块生成 `TextNode` 编辑（UTF-16 区间 + 原文字符串校验），JSON payload 额外转义 `<`/`>`/`&`/U+2028/U+2029，每页随机 CSP nonce 与固定 helper 脚本（仅写 `TextNode.nodeValue`，支持 apply/reset/stale/wait/fail），并提供纯 Kotlin 校验镜像 `googleApplyEdits`。
  - `Reader.kt`：同一 WebView 内通过 CSP `script-src 'nonce-…'` 仅允许 helper 脚本逐块原位写回，不整页重载；清空计划/查看原文优先用 reset 脚本原地恢复；节点结构不符、脚本失败/超时、纯文本正文等自动回退现有 `ReaderLayers` 整页替换；保留 `wrap_content` 高度自适应、状态栏与 `renderGeneration` 防旧结果覆盖；保持无 `addJavascriptInterface`、禁网络/文件/domStorage 等安全设置。
  - `ReaderTransition.kt`：新增 `readerIncrementalCommit`，区分增量提交与整页回退终态提交。
  - 测试：新增 `GoogleIncrementalCheck.kt`；更新 `GoogleAndroidSmoke.java`、`GoogleCacheKeyCheck.kt`、`GoogleHtmlTranslationCheck.kt`、`GoogleTextPlanCheck.kt`、`GoogleTranslateCheck.kt`、`ReaderTransitionCheck.kt`、`check-mail.sh`。
- 版本：versionCode 109→110，versionName `0.6.89-google-no-flash`→`0.6.90-google-multi-incremental`；`app/build.gradle.kts`、`README.md` 同步。
- 验证：`bash check-mail.sh` 全部离线测试通过（含新增 GoogleIncrementalCheckKt、多语言相关断言）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL（未修改代码即通过，无编译错误需修复）；v3 签名证书 `8c4b5631...3dc417`、`zipalign -c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 110 / versionName `0.6.90-google-multi-incremental` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0。真机 ART 探测（app_process64 加载签名 APK，仅公开短文本 `Hello, world!`）：`googleTranslateRequest(text, lang)` 对 ja / en / zh-TW 均 HTTP 200（fallback=false、blocked=false），译文分别为「こんにちは世界！」「Hello, world!」「你好世界！」；合成 HTML 日语计划 `googleIncrementalEdits` + `googleApplyEdits` + payload 生成校验通过（editsOk=true）。APK 已同步 `Download/Shixin-release.apk`（SHA-256 `d66d16fa12b78d30a9d3c76a08ed9c8ad6dd1aef195671337da40aaf970717f5`，两端一致）。
- 限制/未验证：未安装 APK 在真机上人工实测多语言顶栏菜单切换、逐块增量原位替换的实际视觉/WebView helper 执行、reset 原地恢复与回退整页替换流程；逻辑由离线测试、编译、ART 冒烟与纯函数探测覆盖。增量 payload 未在真机 WebView 内执行 JS 验证（仅用 Kotlin 镜像与 payload 生成校验）。


## v0.6.91 AI 翻译流式输出与逐块原位显示

- 用户需求：AI 翻译时看不到原文且整页等待，改为流式输出、逐块原位显示译文，未完成部分保留原文。
- 实现方案：
  - 翻译期间保留原文 HtmlReader / 纯文本渲染，不再整页替换为空白；AI 翻译状态栏复用并泛化 Google 翻译的四态单行状态栏（翻译中进度与取消、完成与查看原文、失败重试 / 暂停继续、原文已是目标语言关闭）。
  - 新增 `AiStream.kt`：OpenAI Chat Completions、OpenAI Responses、Anthropic Messages 三种协议均请求 `stream: true` 并通过 SSE 流式解析可见译文增量（忽略思考内容）；网关忽略 `stream` 返回整段 JSON、SSE 解析失败或流中断时自动回退一次非流式请求。`TranslationHttp` 移至 `AiStream.kt`。
  - 新增 `AiIncremental.kt`：增量扫描模型返回的 JSON 字符串数组（跳过代码块标记与说明文字，支持转义、`\uXXXX` 与跨分块代理对），每完成一个字符串立即回调；复用 Google 翻译受限 CSP nonce helper 脚本逐块写回 `TextNode.nodeValue`。
  - `TextPlan.kt` 新增 DOM 递归节点索引与 `aiIncrementalEdits` / `aiTranslatedHtml` / `aiDisplayPlain`。
  - `Reader.kt` 复用受限 nonce helper 脚本逐块写回 TextNode，失败 / 终态回退整页替换；plan 清空时用 reset 脚本恢复原文。
  - `GoogleReaderGate.kt` 清理翻译 id 的逻辑泛化到 AI 翻译；`MainActivity.kt` / `Translate.kt` / `TranslationUi.kt` 接入 AI 流式翻译状态与界面；新增 `AiTranslationUi.kt`。
  - 测试：新增 `AiStreamCheck.kt`、`AiIncrementalCheck.kt`；`JsonAdapter.kt` 测试适配器扩展；更新 `GoogleReaderGateCheck.kt`、`GoogleStatusBarCheck.kt`、`check-mail.sh`；`README.md` 同步版本基线、阅读器说明与「AI 翻译（v0.6.91）」章节。
- 版本：versionCode 110→111，versionName `0.6.90-google-multi-incremental`→`0.6.91-ai-stream-incremental`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/build.gradle.kts`、`README.md`、`check-mail.sh`；`app/src/main/kotlin/app/shixin/mail/` 下 `AiStream.kt`（新增）、`AiIncremental.kt`（新增）、`AiTranslationUi.kt`（新增）、`GoogleReaderGate.kt`、`GoogleStatusBar.kt`、`MainActivity.kt`、`Reader.kt`、`TextPlan.kt`、`Translate.kt`、`TranslationUi.kt`；`app/src/check/` 下 `AiStreamCheck.kt`（新增）、`AiIncrementalCheck.kt`（新增）、`GoogleReaderGateCheck.kt`、`GoogleStatusBarCheck.kt`、`JsonAdapter.kt`。
- 验证：`bash check-mail.sh` 全部离线测试通过；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名证书 `8c4b5631...3dc417`、`zipalign -c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 111 / versionName `0.6.91-ai-stream-incremental` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `f65074f346e390eff996e5d6fe9f3d4b1c168ff6cd731d7629950d0b0a002214`，两端一致）。
- 限制/未验证：未安装 APK 在真机上人工验证流式逐块原位显示的视觉与滚动体验、各 AI 网关的 SSE 流式兼容性与实际译文质量，以及取消 / 断开请求的实际网络行为；逻辑由离线测试、编译与 ART 冒烟覆盖。


## v0.6.92 修复极短邮件阅读页空白

- 用户反馈：极短 HTML 邮件（如登录验证码邮件）在阅读页只显示约 80dp 白色空矩形，内容加载不出来；较长邮件正常。
- 根因：v0.6.87 删除 `webHeight` 状态与 `onPageFinished` 内容高度写回后，阅读器仅依赖 WebView `MATCH_PARENT × WRAP_CONTENT` 在自定义 `Layout` 中测量高度；对极短内容 WebView 实测高度为 0 或未上报，`targetHeight` 被夹在下限 80dp 成为空白占位。初始层 `visible=true`、`ready=true`，`LaunchedEffect(layer.id, layer.ready)` 直接返回，`onReady` 也无状态变化，不触发 Compose 重测；`MainActivity` 传入的 `fallback` 是空 lambda，加载失败静默空白。
- 修复：
  - `ReaderTransition.kt` 新增纯逻辑 `readerHeightDp(cssScrollHeight, scale, density, minDp, maxDp)`（按 `WebView.scale` / 屏幕密度换算 CSS px 为 dp，异常与不可用值回退密度并限制在 80dp..8 倍屏高）与 `parseReaderCssHeight(raw)`（解析 `evaluateJavascript` 数值结果，异常返回 null）。
  - `Reader.kt`：`ReaderLayer` 增加 `measuredHeightDp` Compose 状态，初始 `ready=false` 由 `onReady` 置 true；WebView 在 `onPageCommitVisible` / `onPageFinished` / 绘制两帧 `onReady` 后，以及增量译文写回与 reset 恢复后，通过受限 `evaluateJavascript` 读取 `document.body` 的 `scrollHeight/offsetHeight/getBoundingClientRect().height`（避免 `documentElement.scrollHeight` 被视口垫高），按 `view.scale` 与密度换算为 dp 写回并 `layoutTick++`、`requestLayout()`、`invalidate()` 触发 Compose 重测；WebView 根据测量高度使用显式 `Modifier.height(dp)`，外层 `Layout` 的 `targetHeight` 取可见层显式测量高度与 placeable 高度中的合理值并限制在 80dp..8 倍屏高，可随内容收缩或增长；保留双层 `ReaderLayers` 硬切与 `onReady` 竞争保护、`onPageCommitVisible+postOnAnimation` 切换、滚动位置复制、Google/AI CSP nonce helper 增量脚本、`renderGeneration` 防旧结果覆盖、12 秒超时、安全设置（无 `addJavascriptInterface`、禁文件/网络/domStorage、`blockNetworkLoads/blockNetworkImage`）。
  - 失败/空内容兜底：主帧 `onReceivedError`、12 秒超时或页面加载完成 600ms 后测量仍为空且无其它可见就绪层时丢弃失败层并显示回退；`HtmlReader` 新增可选参数 `fallbackContent`，`MainActivity` 传入 `mail.body`，失败或排版结果为空时显示「排版加载失败，已显示纯文本」+ `SelectionContainer` 纯文本正文 + 「重试排版」按钮（重建页面重新加载），不再静默留下 80dp 空白；其它调用点保持原有纯文本切换回调。
  - 测试：`ReaderTransitionCheck.kt` 新增高度换算边界（缩放/密度/最小最大/异常/NaN）、JS 返回值解析与合成极短 HTML `parseBody` 非空断言；`check-mail.sh` 已包含该测试。
- 版本：versionCode 111→112，versionName `0.6.91-ai-stream-incremental`→`0.6.92-reader-height-fix`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/Reader.kt`、`ReaderTransition.kt`、`MainActivity.kt`、`app/src/check/ReaderTransitionCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（含新增高度换算与合成极短 HTML 断言）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名证书 `8c4b5631...3dc417`、`zipalign -c 4`、`unzip -tq` 完整性、`aapt2 dump badging` versionCode 112 / versionName `0.6.92-reader-height-fix` 通过；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `df6f65d3f8576e712fec7cd0cd3651fcb6284f7cbfcad7fe2abe45b83439e702`，两端一致）。
- 限制/未验证：未安装 APK 在真机上实测极短 HTML 邮件（登录验证码）阅读页的 WebView 真实高度测量、`WebView.scale` 换算、极短/极长邮件高度收缩增长与回退纯文本重试 UI 的视觉观感；未读取或使用用户验证码邮件内容，仅使用合成极短 HTML 做离线校验；逻辑由离线测试、编译与 ART 冒烟覆盖。


## v0.6.93 修正阅读器高度换算与测量失败回退

- 用户反馈：v0.6.92 出现两个严重回归——① 极短 HTML 验证码邮件仍显示约 80dp 白色空矩形、无「排版加载失败」回退提示；② 普通 HTML 邮件正文被硬截断（只显示前约 3 段，下面空白）。
- 根因：
  - `ReaderTransition.readerHeightDp` 把 JS 返回的 CSS px 高度多除了一次 density：`cssScrollHeight * scale / density`。Android WebView 在 `width=device-width,initial-scale=1` 下 1 CSS px 约等于 1dp（物理像素 = CSS px × density），`view.scale` 是页面缩放比例（默认 1.0，固定宽度页面才约 0.6）。在 density≈3 设备上高度被缩成 1/3，外层 `Modifier.height(measuredHeightDp.dp)` + `clipToBounds` 把普通邮件截断在约 600dp；极短邮件高度被夹到 80dp。
  - `measureWebViewContentHeight` 在 `evaluateJavascript` 回调为 null/`"null"`/空、解析失败且 `view.contentHeight<=0` 时既不回调也不报失败，`measuredHeightDp` 永远为 0；`onReady` 已把 `layer.ready=true`，`LaunchedEffect(layer.id, layer.ready)` 的 12 秒超时被取消，`onPageFinished` 600ms 空检查又依赖回调与 `visible && ready`，导致永不 `failLayer`，Layout 停在下限 80dp 空白且无回退。`onPageCommitVisible` 过早 `postReady` 置 ready 也提前废掉失败超时；`ReaderLayers.onReady` 的 `items.any{it!==layer && !it.visible}` return 可能留下 ready=true 但不可见的死锁层。
- 修复：
  - `ReaderTransition.kt`：重写纯函数 `readerHeightDp(cssHeight, cssViewportWidth, viewWidthDp, minDp, maxDp, bufferDp=0)`，按 `h * viewWidthDp / w` 换算 dp（density 不再作为参数，响应式页面 w≈viewWidthDp 比例≈1，固定宽度页面按视口比例缩放），加 2dp 缓冲后 clamp 到 `minDp..maxDp`；h/w/viewWidthDp 非正或非有限返回 minDp，超大值 clamp 到 maxDp。新增 `parseReaderCssSize(raw)` 轻量解析 `{"h":...,"w":...}`（兼容 `JSON.stringify` 经 `evaluateJavascript` 返回的带引号 JSON 字符串），处理 null/undefined/NaN/Infinity/负数/缺字段/非法 JSON 返回 null。
  - `Reader.kt`：`READER_HEIGHT_SCRIPT` 改为返回 `JSON.stringify({h: Math.ceil(max(body.getBoundingClientRect().height, body.scrollHeight, body.offsetHeight)), w: documentElement.clientWidth || innerWidth})`，body 缺失或高度<=0 时退回 documentElement，异常返回 null；`measureWebViewContentHeight` 使用 `view.width（或 measuredWidth/displayMetrics.widthPixels）/ density` 得到 viewWidthDp 并调用新换算函数，所有失败分支（返回 null/解析失败/1.5 秒无回调/异常）均通过一次性 `AtomicBoolean` 回调 `onMeasured(0, true)`，不再静默，也不再使用单位不确定的 `view.contentHeight` 兜底；测量成功写回高度并 `requestLayout/invalidate`。`onPageCommitVisible` 只提前测量不再 `postReady`；`onPageFinished` 触发两帧 `postReady` 并安排 0/160/600ms 测量（600ms 为最终空检查）；`LaunchedEffect(layer.id)` 12 秒超时不再因 `ready` 取消，若层仍在且 `!ready || measuredHeightDp<=0` 则 `failLayer`；`requestMeasure` 在最终检查时若测量为空/失败且无有效高度则 `failLayer(layer)`，有效高度不会被瞬时失败清零；`ReaderLayers.onReady` 仅最新层可切换可见，`discard` 在无可见层时提升已就绪隐藏层，消除不可见死锁；保留双层硬切、`renderGeneration`、滚动位置复制、Google/AI 增量 helper 与写回后重新测量、CSP nonce、安全设置、8 倍屏高上限、纯文本回退 + 「重试排版」。
  - 测试：`ReaderTransitionCheck.kt` 删除 density 换算旧断言，新增 density 无关的视口比例换算、最小/最大/非法/NaN/无穷/超大值、2dp 缓冲以及 JS JSON 解析各种情况断言。
- 版本：versionCode 112→113，versionName `0.6.92-reader-height-fix`→`0.6.93-reader-height-fix2`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/Reader.kt`、`ReaderTransition.kt`、`app/src/check/ReaderTransitionCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，无 error）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；`zipalign -c 4` exit 0；`unzip -tq` 无错误；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 113 / versionName `0.6.93-reader-height-fix2`；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `9236afec0e09661e2e402e04d47d27b8883c2358f5127d97d51ec415719efdc9`，两端一致）。
- 限制/未验证：未在真机上安装新 APK 实测极短 HTML 验证码邮件与普通长邮件的 WebView 实际高度、固定宽度 viewport 缩放、测量超时/失败后回退纯文本与「重试排版」的视觉和交互；未读取或使用用户验证码/邮件正文，仅用合成数据做离线与 ART 冒烟校验。

## v0.6.94 回退阅读器高度测量恢复稳定渲染

- 用户反馈：v0.6.92/v0.6.93 引入严重回归——极短 HTML 验证码邮件直接显示「排版加载失败」+「重试排版」（无纯文本回退），普通 HTML 邮件（如测试3）正文被硬截断，只显示前三段、下面大片空白。
- 根因：v0.6.92/93 试图用 `evaluateJavascript` 显式测量内容高度并通过 `Modifier.height(measuredHeightDp.dp)` 写回 WebView 高度，换算/空值/回调失败分支导致普通邮件高度被缩小截断，并把正常加载或极短页面误判为测量失败而进入失败 UI；同时 `onPageCommitVisible`/600ms 空检查与 12 秒超时把失败逻辑接入正常加载路径。
- 回退方案：
  - `Reader.kt` 恢复 v0.6.89（bcce628）稳定渲染路径：WebView `MATCH_PARENT × WRAP_CONTENT`，外层 `Layout` 取可见层 placeable 高度并限制在 80dp..8 倍屏高（`clipToBounds`）；删除 `READER_HEIGHT_SCRIPT`、`measureWebViewContentHeight`、`requestMeasure`、`measuredHeightDp`、`Modifier.height(...)`、`failLayer`/`failed`/600ms 空检查/「重试排版」UI。
  - `onPageCommitVisible` 与 `onPageFinished` 设置 `scriptReady` 并复用两帧 `postOnAnimation` 后 `onReady`；保留主帧 `onReceivedError` 时 `layers.discard(layer); failure()` 与 12 秒未就绪层丢弃；保留 v0.6.90/91 的 Google/AI 逐块增量脚本、CSP nonce、`renderGeneration` 防旧结果覆盖、双层 `ReaderLayers` 硬切、`onReady` 仅最新层切换、`discard` 提升已就绪隐藏层、滚动位置复制、安全设置（无 `addJavascriptInterface`、禁文件/网络/domStorage、`blockNetworkLoads/blockNetworkImage`）。增量写回与 reset 后只触发 `requestLayout`/`layoutTick` 重排，不再测量高度。
  - 保留 `fallbackContent` 纯文本回退，但仅当排版结果为 `null` 且 `loading=false`（解析抛异常/空结果）时显示，WebView 正常加载路径不再判失败。
  - 极短邮件低风险兜底：层就绪后触发一次重排；若 WebView 实测高度仍为 0，则读取 `WebView.contentHeight`（物理像素 ÷ density，+2dp 缓冲，限制 80dp..8 倍屏高）写入该层 `fallbackHeightDp`，Layout 仅对该层使用精确高度约束重排；正常邮件 placeable 高度不受影响，若 `contentHeight` 也为 0 则保持 80dp 容器且不报错；增量 DOM 更新后同步刷新兜底高度。
  - `ReaderTransition.kt` 删除 `readerHeightDp`/`parseReaderCssSize`/`ReaderCssSize` 等显式测量函数，新增纯函数 `readerFallbackHeightDp` 并更新 `ReaderTransitionCheck.kt` 断言（保留 terminal/incremental/result-current/content-changed 与合成极短 HTML 校验）。
- 版本：versionCode 113→114，versionName `0.6.93-reader-height-fix2`→`0.6.94-reader-stable`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/Reader.kt`、`ReaderTransition.kt`、`app/src/check/ReaderTransitionCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；`zipalign -c 4` exit 0；`unzip -tq` 无错误；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 114 / versionName `0.6.94-reader-stable`；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `dc4f839b46f6cad98c108bfa409d14b81359ba6b722e9b94152d1fc40fad6e00`，两端一致）。
- 限制/未验证：未在真机上安装新 APK 实测普通长邮件完整显示、极短 HTML 验证码邮件（WebView `WRAP_CONTENT` 实测为 0 时 `contentHeight` 兜底是否生效）以及 Google/AI 逐块增量更新后的高度变化；未读取或使用用户验证码/邮件正文，仅使用合成数据做离线与 ART 冒烟校验。


## v0.6.95 修复空白正文与首帧白块

- 用户反馈：① 极短验证码邮件（如「Your Login Code」）正文区域是约 80dp 白色空矩形，无文字也无回退；② 普通邮件（如测试3）打开时先显示约 80dp 白色空块，再跳到完整高度（「先半屏再全屏」观感）。
- 根因：
  - 空白正文：`MailBody.parseBody(raw, true)` 对空白 raw 返回 `MailBody("", "<!--sx6-->")`；`needsMailLayout` 仅检查版本前缀，导致空白 sx6 被当作有效缓存永久保留；`HtmlReader` 中 `pictures("<!--sx6-->")` 返回非 null 的仅注释内容，绕过 `rendered == null` 的纯文本回退；WebView DOM 无可见节点，高度为 0，外层 `Layout` 的 80dp 下限变成白色空矩形。接收层 `Qq.kt` 与 `GoogleMail.kt` 也会把空白 text/html 固化进缓存。
  - 首帧白块：WebView 初始 `WRAP_CONTENT` 首次测量高度为 0，外层 `Layout` 先以 80dp 下限显示白色 WebView 背景，`onReady` 后 `requestLayout` + `layoutTick++` 才重测到真实高度。
- 修复：
  - `MailLayout.kt` 新增 `hasRenderableMailHtml(html)`：Jsoup 解析 body，移除 `script/style/noscript/template/head/title/meta/link/base` 后，若仍有可见文本，或存在 `img[src]/img[srcset]/picture`、`[data-sx]`、`[background]`、`<hr>`、`style` 含 `background-image` 则视为有内容；纯注释、纯空白、仅样式/脚本判空。`needsMailLayout(html)` 对 `null` 返回 true，对空白字符串（纯文本无 HTML）返回 false，旧版本前缀返回 true，sx6 但无可渲染内容（如 `<!--sx6-->`）返回 true，使历史空白缓存自动重下。
  - `Reader.kt` `HtmlReader` 新增 `onRedownload: (() -> Unit)? = null`（位于 `fallback` 之前以保持现有尾随 lambda 调用兼容），对 `rendered.content` 用 `hasRenderableMailHtml` 判定为空时不渲染 WebView：`fallbackContent` 非空白显示「排版为空，已显示纯文本」+ `SelectionContainer` 纯文本；`fallbackContent` 也为空白显示「正文为空或尚未下载」+「重新下载」按钮。`MainActivity.kt` 传入 `onRedownload = { sync(id = mail.uid) }`。
  - 接收层防固化：`Qq.kt` `text(p)` 对 `text/html` 且 raw 空白直接返回 null（`text/plain` 行为不变），`GoogleMail.kt` 解码后对空白 HTML 同样返回 null，避免空白 HTML 写入缓存并让多部分逻辑回退纯文本或稍后重试。
  - 首帧白块：`ReaderLayer` 新增 `revealed` 状态；WebView `AndroidView` 增加 `graphicsLayer { alpha = if (layer.visible && layer.revealed) 1f else 0f }` 与 `zIndex(if (layer.visible) 1f else 0f)`（pending 隐藏层保持 alpha 0、zIndex 0）；`onReady` 只置 `ready=true`，`LaunchedEffect` 在 `requestLayout()` + `layoutTick++` 之后调用 `layers.reveal(layer)` 复制滚动位置、切换可见层并置 `revealed=true`；`discard` 提升已就绪隐藏层时同步置 `visible/revealed=true`。外层 `Layout` 背景改为 `colors.background`，并在可见层尚未 reveal 时于同位置显示「正在排版…」文字，不再出现白色空块。保留 v0.6.94 的 `WRAP_CONTENT` + placeable 高度 + `contentHeight` 兜底路径，未恢复 `evaluateJavascript` 高度测量、`Modifier.height` 或失败判定。
  - 测试：`MailLayoutCheck.kt` 新增空内容判定与 `needsMailLayout` 空白 sx6/空字符串/正常 HTML 断言；`ReaderTransitionCheck.kt` 新增合成极短 HTML（`<p>Hello</p><p>Code: 123456</p>`，非用户数据）经 `parseBody` + `pictures` 非空及空白 HTML 判空断言；`check-mail.sh` 将 `Pictures.kt` 加入离线编译源。
- 版本：versionCode 114→115，versionName `0.6.94-reader-stable`→`0.6.95-empty-body-fix`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/MailLayout.kt`、`Reader.kt`、`MainActivity.kt`、`Qq.kt`、`GoogleMail.kt`；`app/src/check/MailLayoutCheck.kt`、`ReaderTransitionCheck.kt`；`check-mail.sh`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0）；Gradle `:app:assembleRelease` BUILD SUCCESSFUL（首次编译因 `T()` 参数名应为 `m` 报错，修正后通过）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；`zipalign -c 4` exit 0；`unzip -tq` 无错误；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 115 / versionName `0.6.95-empty-body-fix`；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `891b7e648f9a4ee00ebfa32db5e8bec2396fdb3cc84dd7caed8ffa8d7b9e1cb3`，两端一致）。
- 限制/未验证：未在真机上安装新 APK 实测空白验证码邮件自动重下与「正文为空或尚未下载」+「重新下载」回退、历史空白缓存自动重下、以及普通邮件打开时首帧透明占位到完整高度硬切的视觉观感；未读取或使用用户验证码/邮件正文，仅使用合成数据做离线与 ART 冒烟校验。

## v0.6.96 修复 QQ 单部分 HTML 正文与阅读器首帧高度

- 用户反馈：重新下载后验证码邮件仍空白；普通邮件仍先半屏再全屏。
- 根因：
  - QQ 对单部分 7bit `text/html` 的 BODYSTRUCTURE size 异常（常为 0 或异常值），JavaMail `IMAPInputStream` 上限为 0/异常导致取回空串；v0.6.95 的空白守卫使 `receive(one>0)` 直接返回 skipped 且旧空白缓存不动；全量同步 `prior.cached()` 继续复用空白缓存；`receive(one>0)` 使用 `old.getValue(one)` 在缓存 reset/缺失行时有崩溃风险；`GoogleMail` 同链路缺少不可渲染正文过滤与缺失行/映射安全返回；阅读器 `onPageCommitVisible` 过早 `postReady`，`reveal` 在最终高度前发生。
- 修复：
  - `Qq.kt`：设置 `$prefix.ignorebodystructuresize=true`；单部分 text 大小检查改为仅拒绝 `p.size > 524288` 并限制解码后 `raw.length > 524288`；`receive(one>0)` 安全查找旧行（缺失时从邮件头构造 `Letter`），正文为空白且无可渲染 HTML 时返回 1 且不改缓存；全量同步对抓取正文过滤空白/不可渲染内容并计入 skipped。
  - `MailBody.kt`：`Letter.cached()` 过滤空白或不可渲染的旧缓存。
  - `GoogleMail.kt`：`read` 过滤不可渲染正文；`sync(one>0)` 在缺失行或 uid 映射时安全返回 1。
  - `Reader.kt` / `ReaderTransition.kt`：`onPageCommitVisible` 只标记脚本就绪不再 `postReady`；`onPageFinished` 后等待高度连续 3 次 50ms 采样稳定（最大 1.4 秒），超时或稳定后如有需要写 `contentHeight` 兜底高度，最终重排并等待一帧再 `reveal`；新增纯逻辑 `ReaderHeightStability` / `readerHeightWaitExpired`。
  - `MailLayoutCheck.kt` / `ReaderTransitionCheck.kt`：新增对应测试断言。
- 版本：versionCode 115→116，versionName `0.6.95-empty-body-fix`→`0.6.96-qq-body-reader-reveal`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/Qq.kt`、`MailBody.kt`、`GoogleMail.kt`、`Reader.kt`、`ReaderTransition.kt`；`app/src/check/MailLayoutCheck.kt`、`ReaderTransitionCheck.kt`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（2m 46s，含 `lintVitalRelease`，无编译修正）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 116 / versionName `0.6.96-qq-body-reader-reveal` 且非 debuggable；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `4be6661063ffc479713176dd09e3f4bd3d3973f9f3c8032e0ef2185df981e0c7`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测 QQ IMAP 重新下载该单部分 HTML 邮件与普通邮件首帧视觉过渡；未读取或使用用户验证码/邮件正文，仅使用合成数据做离线、编译与 ART 冒烟校验。


## v0.6.97 阅读器渲染缓存、横滑预加载与验证码卡片 Toast

- 用户反馈：看过的邮件每次进入仍闪「正在排版…」；横滑切换邮件卡顿、下一页出现正在排版半截页面；验证码复制按钮不好看，复制成功希望改用目标图样式的底部 Toast。
- 根因：
  - `HtmlReader` 初值 `loading=true`、`result=null`，每次进入都从磁盘缓存重新读取/解码并在组合主线程处理图片与编码，即使命中缓存也先显示「正在排版…」。
  - 阅读器高度稳定采样最少约 200ms，期间无条件显示「正在排版…」，快速加载与缓存命中也会闪烁提示。
  - 阅读页 `HorizontalPager` 的 `beyondViewportPageCount=0`，相邻页滑入后才创建 WebView 并开始加载/排版，滑动时看到下一页半截「正在排版」。
  - 验证码卡片仅有一个 Action 文本按钮，复制成功把提示写到顶部 `note` 文字；系统 Toast 无法自定义成目标图样式（深灰胶囊 + 白色对勾与白字）。
- 修复：
  - 新增 `RenderCache.kt`：`renderCacheKey(html, remote)` 移至纯文件（保持 `sx-render-v1` 前缀与 local/remote 分离）；新增线程安全 `RenderMemoryCache` LRU（默认 8,000,000 字符/16 条，按 `owner` + 缓存键隔离，支持 `get`/`put`/`removeOwner`/`clear`，单封超过总预算不保留，替换更新不重复计数）。
  - `Reader.kt`：组合早期同步命中内存缓存作为 `produceState` 初值与 `loading` 初值，命中后直接返回不再读盘/解析；磁盘缓存读取/解码、`pictures`、编码与写入全部包在 `withContext(Dispatchers.IO)`；写入前按 UTF-8 字节数 `<3_800_000` 判断（替代原字符数阈值）；两处「正在排版…」（结果加载占位与 WebView awaitingReveal 占位）改为 `rememberDelayedLoadingHint` 延迟 300ms 显示，键变化重置计时、取消立即清除；空白/失败/重新下载回退立即显示逻辑保持不变。
  - `ReaderTransition.kt`：新增 `READER_LOADING_HINT_DELAY_MS=300L` 与纯函数 `readerLoadingVisible(elapsedMs, delayMs)`。
  - `MainActivity.kt`：阅读页 `mailList` 去掉组合期 `mutableStateOf` 写入，改为 `remember(snapshot)` + `rememberUpdatedState`；`HorizontalPager` 设置 `beyondViewportPageCount=1` 预组合相邻页，使相邻邮件 WebView 提前加载与高度稳定；`IncomingFiles` 仅在 `!busy && page == pagerState.settledPage` 时加载；删除账号时同步调用 `RenderMemoryCache.shared.removeOwner(acc.owner)`；`MailWindow` 提供全局 `LocalShixinToast` 并挂载底部 `ShixinToastHost`；阅读页验证码复制成功改弹全局 Toast（清除旧顶部提示文字），失败保留原因提示。
  - 新增 `ToastUi.kt`：`ShixinToastState`、`LocalShixinToast`、`ShixinToastHost`；底部居中深灰胶囊（`0xE6333333`）、白色对勾矢量图标与白字，`navigationBarsPadding` + 底部 88dp 避开底栏，1800ms 自动消失，180ms 淡入/240ms 淡出。
  - `VerifyCodeUi.kt`：验证码卡片重设计为白卡圆角、左侧小灰字「邮件中的验证码」+ 24sp 蓝色自适应验证码（`BasicText` + `TextAutoSize.StepBased`，最小 12sp）、竖分隔线、右侧浅蓝胶囊「复制」按钮带复制图标，48dp 最小触控、禁用态与无障碍描述。
  - `FolderView.kt`：文件夹详情验证码复制成功改用全局 Toast，不再写顶部 `note`；失败保留原提示。
  - 新增 `RenderCacheCheck.kt`，更新 `ReaderTransitionCheck.kt`、`check-mail.sh`：覆盖缓存键隔离、LRU 字符预算与条目淘汰、同键更新、owner 前缀隔离、removeOwner/clear、超大邮件不保留，以及 300ms 延迟提示边界断言，均纳入离线测试。
- 版本：versionCode 116→117，versionName `0.6.96-qq-body-reader-reveal`→`0.6.97-cache-pager-verify-ui`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/RenderCache.kt`（新增）、`ToastUi.kt`（新增）、`Reader.kt`、`ReaderTransition.kt`、`MainActivity.kt`、`VerifyCodeUi.kt`、`FolderView.kt`；`app/src/check/RenderCacheCheck.kt`（新增）、`ReaderTransitionCheck.kt`；`check-mail.sh`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，含新增 `RenderCacheCheckKt`）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（5m 42s，含 `lintVitalRelease`，无编译修正）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 117 / versionName `0.6.97-cache-pager-verify-ui` 且非 debuggable；ART 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `a2cb40b3f4ab36270a706d50cf1dd136e337d092da0789f1234c36c9451bc507`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测已看邮件缓存首帧无闪烁、相邻页 WebView 预组合的内存占用与横滑帧率、延迟 300ms 提示观感，以及 Toast 与验证码卡片在浅色/深色主题下的视觉与触控体验；相关逻辑由离线 `RenderCacheCheck`、`ReaderTransitionCheck`、编译与 ART 冒烟覆盖。
