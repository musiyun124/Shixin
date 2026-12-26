# 拾信交接说明

本文件用于在更换开发助手或开发环境时快速接续项目。它记录项目现状、已确定的决策和未完成事项，不包含聊天记录或敏感凭据。

## 接手步骤

1. 先阅读 `AGENTS.md`、`MEMORY.md`，再按需阅读 `README.md`；涉及构建、签名、校验或 APK 交付时，必须阅读 `BUILD.md`（完整 Release 构建技术规范唯一事实来源）。
2. 确认本机环境：手机上的 ARM64 Linux 环境，当前使用 JDK 25、Rust 1.85、Gradle 9.6.0、Android Gradle Plugin 9.4.1、Kotlin Compose 2.4.20、Android SDK 37.1、Build Tools 37.0.0；工具链位于 `.tools/`（不入库，已被忽略）。
3. 运行 `bash check-mail.sh`，确认离线回归通过。它不访问真实邮箱。
4. 需要核对 Android 特有行为时运行 `app/src/check/` 中的 ART 冒烟测试。用 `javac --release 11` 编译，用 SDK 的 D8 以 `--min-api 31` 打成测试 jar，在 Android 应用私有目录中把测试 jar 和签名 APK 的测试副本设为只读，再以 `CLASSPATH="测试jar绝对路径:APK绝对路径" app_process /system/bin <测试类>` 运行。测试使用模拟邮件。当前 `app/src/check/` 实际有 14 个 Smoke 源码；最近 v0.6.90–v0.6.97 固定执行的 10 项为 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`。`FolderSourceSmoke`、`ImapMoveSmoke`、`MoveSmoke`、`PreviewSmoke` 为其他既有补充源码，不在最近固定 10 项中，涉及对应模块时才执行，不能写成最近已通过。桌面 JVM 测试不能替代 Android ICU 正则等行为验证。
5. 当前开发交付统一使用**新签名 Release**，不再交付 Debug APK。构建步骤见下文。
6. 从 `main` 分支继续开发；每次交付前递增 `versionCode` 和 `versionName`。Git 提交不要把密钥、工具链、APK 或真实邮箱数据加入版本库。

如果新环境无法访问原工作区，需要重新准备 `.tools/` 下的 Gradle 和 Android SDK，并使用新的本机签名。**签名不同或没有原签名密钥时，不能覆盖安装原版本**，也不能假称与原版签名一致。

## 当前状态

- 仓库：https://github.com/musiyun124/Shixin （公开）
- 当前源码版本：`0.6.141-reader-export-polish`（versionCode 161，正式 Release 已构建、签名并校验；APK 33,125,136 bytes，SHA-256 `38955d88563efa1b211b58581bf70b1abb02a5f07d6a78b329a8803650cdd02c`），包名 `app.shixin.mail`，最低 Android 12（API 31），ARM64。阅读页状态栏／分段栏块单独收紧上下间距（净约 0dp 上方 + 约 2dp 下方，其它列表项仍 10dp），并在阅读页渲染前裁掉原邮件首块顶部留白（上限 22dp，导出与原始邮件不动），分段栏上下各约 8–10dp；导出面板高度改为按运行时实测内容（头部块 + 滚动体自然高度 + 真实页脚 + 导航栏预留 − 页脚下移量）贴合内容，并校准静态预算（长图选项 339→310dp、原始邮件信息卡 214→182dp）；原始邮件面板每个状态只留一个主按钮（下载／取消下载／重试下载／分享），EML 流程文案统一由「保存」改为「下载」；打开原始邮件面板时按需只查一次大小元数据（IMAP `RFC822.SIZE`／Gmail `sizeEstimate` 标「约」，绝不下载 EML），写回 `Letter` 与文件夹缓存。限制与验证见文末 v0.6.141 章节。阅读页底栏去掉展开时的蓝色圆形装饰，并去掉固定 200dp 宽度约束——删除与翻译不再被 COUI `FloatingToolbar` 收进「更多 ⋮」，底栏恢复 4 个按钮直接显示；回复／转发菜单按实测胶囊节点定位（左缘对齐可见胶囊左缘、底缘在胶囊可见上沿上方 10dp）；导出（下载）面板贴底页脚按手势导航栏高度下移，面板高度同步扣减同样高度（按钮上方不留空白），最靠下按钮底边距屏幕底边约 8dp（三键导航不下移）。限制与验证见文末 v0.6.140 章节。
- 远端已发布的最新 GitHub Release：v0.6.9-icon（注意其签名证书与当前新签名不同）。v0.6.10–v0.6.85 的开发内容已汇总在本地源码中，发布前先确认 GitHub 分支状态，不要重复打已发布标签或擅自上传 APK。
- 当前交付 APK：v0.6.141 正式 Release，`output/ref161-build/Shixin-0.6.141-release.apk`、`output/Shixin-release.apk`、`/var/minis/shared/Shixin/Shixin-release.apk` 与 `/var/minis/attachments/Shixin-0.6.141-release.apk` 四份一致。沙箱不可见 `/storage/emulated/0/Download`，未同步手机 Download。上一交付为 `0.6.140-reader-bar-export-fixes`（versionCode 160，基线 `b9968da`，SHA-256 `dbac090fba4bb615b35f8a9da1b9cc6abeea18f44c3f4988b87d5cedfadb6ded`），原包备份 `/var/minis/shared/Shixin/Shixin-0.6.140-release.apk`。本版代码、版本号、README 与本发布记录在基线 `b9968da` 之上的单个提交内（见 `git log -1`，未 amend），本地 bundle 路径 `/var/minis/shared/Shixin/shixin-v0.6.141.bundle`。未安装、未打 tag、未推送、未上传 Release。
- Android OAuth 包名 `app.shixin.mail`，当前新证书：
  - SHA-1：`6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`
  - SHA-256：`8C:4B:56:31:53:BA:9C:0D:C8:82:AD:31:47:06:72:41:12:7C:47:5E:3C:63:AC:A9:95:9C:75:94:3C:3D:C4:17`
- 原签名密钥丢失；当前新密钥保存在本机被 Git 忽略的 `.signing/`：`shixin-release.jks`、`password.txt`、`apksigner-passwords.txt`。目录权限 700，文件权限 600。后续 Release 必须继续用它签名。用户尚未明确确认已将密钥另行离线备份；换环境前务必安全备份，禁止提交或粘贴密码。
- Gmail 使用 `gmail.modify`；后续发送需要申请 `gmail.send`。Google OAuth 尚未投入正式生产发布。
- Google 授权依赖 `com.google.android.gms:play-services-auth:21.5.0`（v0.6.33 从 21.3.0 升级，21.3.0 没有 `AuthorizationRequest.Builder.setPrompt`；升级需联网拉取一次依赖并同步 `play-services-basement 18.9.0` 等）。D8 对 Google 混淆 jar 的 stack map 会打印警告但不影响产物，ART 类加载已验证。
- v0.6.33 修复「使用 Google 账号」的两个问题：`googleRequest(address, send, selectAccount)` 在新增邮箱（`addr == null`）时设置 `setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)`，每次弹出 Google 账号选择器，不会 silent 复用上次已授权/已移除的账号；`authorize()` 改为 `scope.launch` + `Tasks.await(..., 30s)`（IO 线程），超时给出「Google 授权超时」提示，`ExecutionException` 里的 `ApiException.DEVELOPER_ERROR` 提示 OAuth 客户端/签名配置错误（原实现用 `addOnCompleteListener`，任务失败/挂起时没有任何反馈，表现为「没反应」）。`googleRequest(acc.address, send = true)` 的发送路径不加 prompt。移除账户只清本地数据，不会撤销 Google 云端授权；重新添加同一 Google 账号时 Play 服务会直接复用已有同意，属预期。

## Release 构建与签名

完整 Release 构建、签名、校验、ART 冒烟、交付和故障处理规范以 [`BUILD.md`](BUILD.md) 为唯一事实来源。本节只保留历史状态说明：

- `build.sh` 是旧的手机本地 Debug/开发测试构建脚本，输出 `output/Shixin-debug.apk`，不属于正式 Release。
- `release.sh` 是旧归档流程，依赖 `.last-release` 并调用 Debug 构建，不能当作当前新签名 Release 流程。
- `verify.sh` 只校验旧 Debug 输出；正式 Release 的签名证书、对齐、完整性、badging 与 SHA-256 校验按 `BUILD.md` 执行。
- 不要启用 `SHIXIN_OFFLINE_DEVICE=1` 的跳 Lint 模式作为正式发布验证。

## 历史验证记录（v0.6.30–v0.6.75，去重整理）

以下内容整理自旧版「已验证范围」：保留每版独有改动与特殊验证说明，移除重复的 Release/Lint/签名/完整性/对齐套话；v0.6.76 起的详细发布记录见本文件后文对应版本章节。

- 公共验证基线：v0.6.32–v0.6.75 的 Release 构建、Lint Vital、签名校验、APK 完整性与对齐检查均通过，签名证书仍为新证书 SHA-1 `6C:7D:49:...:49`；各版本 ART 冒烟集合随源码增加，v0.6.75 为 9 项（`ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`）。
- 当前完整 ART 固定 10 项清单与补充源码说明统一见 `BUILD.md` 第 7 节和本文件「接手步骤」。
- v0.6.65 备注：Android 终端 `identity=root` 时曾报“无法启动进程”，改用 `identity=user` 可正常执行。
- v0.6.42 `ReaderSmoke` 额外包含新渲染断言。
- v0.6.35 `SelectionSmoke` 额外覆盖右滑 `shouldToggleRead`/`readSwipeOffset`。
- v0.6.33 额外在 ART 上核对：`AuthorizationRequest$Prompt.SELECT_ACCOUNT=2` 与 `Builder.setPrompt(int)` 存在。
- v0.6.30：`VerifyCodeSmoke` 通过（Android ICU 下的验证码关键词、分隔符、全角数字与电话/订单/金额排除）。
- 更早版本中 `FolderSourceSmoke`、`ImapMoveSmoke`、`MoveSmoke` 曾通过；它们属于现有补充源码，不在最近固定 10 项清单中。
- 实际邮件排版经过用户多轮真机确认；没有使用真实测试邮箱完成服务商端到端验证。因此不能宣称 QQ/163/Gmail 的真实移动、标记、发送、附件、OAuth 回调和多端同步都已验证通过。
- 离线测试使用合成邮箱地址和模拟数据，不包含真实凭据或真实邮件内容。
- v0.6.75 改动：收件箱邮箱范围按钮和菜单项改为读取设置的 `accountName`；空名称回退邮箱地址；无障碍标签在有名称时同时包含名称与地址。
- v0.6.74 改动：修复添加邮箱/编辑器/文件夹/阅读器返回多退一级——backFrom 先 pop 再清状态，所有空状态兜底 LaunchedEffect 增加 stack.lastOrNull()==当前路由 守卫，account-form 返回箭头不再提前清空 accountForm。
- v0.6.73 改动：手动配置「高级配置/收起配置」改 15sp 蓝字；添加邮箱邮箱输入框改下划线 Field、去掉清除 ×；后缀补全列表每行只显示补全后的完整邮箱预览。
- v0.6.72 改动：外观页「返回效果」菜单选项名由 跟手平移/系统默认 改为 AOSP/ChatGPT（顺序 AOSP、ChatGPT，默认 ChatGPT）。
- v0.6.71 改动：外观页完整回退到 v0.6.67（返回手势分组：预测性返回手势开关，开启时显示「返回效果」菜单：跟手平移 / 系统默认），不再保留 v0.6.69 的界面切换动画效果拆分。
- v0.6.70 改动：按要求将预测性返回行为回退到 v0.6.67——`rememberDecoratedNavEntries` 改回 `entries = stack.map{...}` 重载；外观页保留 v0.6.69 的「预测性返回手势」开关与「界面切换动画效果 AOSP/ChatGPT」分离。
- v0.6.69 改动：外观页拆成互不绑定的两组——「返回手势」预测性返回开关，与「界面切换动画效果」AOSP/ChatGPT 菜单（始终显示）；preset 只由动画效果菜单决定，开关只控制 usePredictiveTransition。
- v0.6.68 改动：修复预测性返回不生效的根因——`rememberDecoratedNavEntries` 误用 `entries=` 重载（不生成 previousEntries/previousScenes，COUI handler 的 isBackEnabled 永为 false），改为官方 Demo 同款 `backStack = stack` 重载，侧滑跟手预览（CHATGPT 水平错开淡入淡出 / AOSP 圆角卡片缩放）现在生效。
- v0.6.67 改动：外观页在预测性返回开关开启时增加「返回效果」右侧菜单（跟手平移=CHATGPT 默认 / 系统默认=AOSP），保存 prefs backPreset 并传给 PredictiveBackNavDisplay preset。
- v0.6.66 改动：MailConfig 扩充 EMAIL_PROVIDERS 30+ 常见邮箱与 defaults/providerFor/suffixSuggestions；AccountSetup 改为大圆角输入框+清除×+后缀补全列表，任意域名可添加（未收录显示手动服务器/端口/安全类型/密码）；submitAccount 接受任意有效邮箱并按配置保存后收信；设置新增「外观」二级页与「预测性返回手势」开关（默认开，控制 PredictiveBackNavDisplay usePredictiveTransition）；manifest enableOnBackInvokedCallback=true；backFrom 不再清 accountSlot，修复返回动画一闪。
- v0.6.65 改动：返回账号设置后返回我的邮箱不再多退一级（backFrom 中先 pop 再清 accountSlot，仅 account-settings 清理，LaunchedEffect 增加当前路由守卫）；手动配置「账号」「密码」分开展示；账号设置开关保存改为局部异步刷新不整页 busy；译文转换加载时不再重复显示两处「正在转换…」。
- v0.6.64 改动：账号名称/发件昵称弹窗改下划线输入框（计数/清除，打开自动聚焦唤起输入法）；手动配置页改用 MailForm+Field 修复错位，折叠服务器行改为展示值；修复从手动配置返回时清空 accountSlot 导致退回主设置，改为仅离开账号设置时清空；手动配置登录成功自动返回账号设置。
- v0.6.63 修复：AccountSettingsPage 与 ManualConfigPage 内部重复使用 verticalScroll 与 DetailPage 的滚动嵌套导致点击邮箱账号闪退，改为普通 Column。
- v0.6.62 改动：新增 MailConfig.kt/AccountStore.kt/AccountSettingsUi.kt；我的邮箱点击账户进账号设置页（去筛选跳转与…菜单）；账号名称/发件昵称/发件密送自己/每账户自动缓存正文/手动配置/删除账号；手动配置独立 IMAP/SMTP 配置（SSL/TLS 与 STARTTLS）测试通过才保存；收发信与文件夹按账户配置（MailRouting）；删除新建供应商灰字提示。已知限制：添加新邮箱仍只支持 QQ/163/Gmail 域名入口，手动配置页面向已有账户；IMAP 路径前缀仅作用于 INBOX。
- v0.6.61 改动：移除 SlidingBottomBar 外层 Box/clipToBounds 包裹，改为 bottomBarOffset 返回 IntOffset 并通过各底栏组件（NavigationBar、BatchBar、FolderBatchBar、阅读器 Row）的 Modifier.offset 平移，底栏直接位于 Scaffold bottomBar 槽，消除底栏范围虚影。
- v0.6.60 改动：SlidingBottomBar 从 graphicsLayer{translationY} 改为 offset{IntOffset} 平移，避免离屏图层截断/破坏 COUI 底栏模糊材质导致底栏周围出现矩形虚影。
- v0.6.59 改动：菜单触发区改为浅蓝圆角胶囊按钮（蓝字 + 双箭头，按下/展开浅蓝背景 alpha .12，clip 18dp 圆角、水平 12dp/垂直 8dp 对称内边距，不再用灰色 couiButtonFeedback）；菜单项文字通过 CouiMenuDefaults.style copy(itemTextStyle=...) 设为强调蓝色。
- v0.6.58 改动：COUI 菜单去掉展开箭头，couiMenuAnchor 与点击手势挂在右侧当前值文字区域，按下文字即从文字位置弹出菜单（对齐官方示例）；涉及 AnchorMenuRow 与 SettingsControls 加载远程图片菜单。
- v0.6.57 改动：COUI 菜单改为 couiMenuAnchor 与 clickable 都只挂在行尾 40dp 箭头按钮 Box 上，值文本仅展示、行左侧/中间不可点，菜单按箭头按钮位置从右侧展开（v0.6.56 清除触摸位置导致菜单回退到屏幕左侧锚点，已回退该做法）；涉及 AnchorMenuRow 与 SettingsControls 加载远程图片菜单。
- v0.6.56 改动：COUI 菜单锚点 `couiMenuAnchor` 从整行/值区移到行尾 24dp 箭头 Box 上，并在 clickable 中用 Handler.post 延迟到触摸抬起后再 `anchor.open`，使 `pendingTouchPosition` 清空、菜单按按钮（箭头）位置弹出，不再跟随手指按下位置；涉及 AnchorMenuRow（协议、预设、思考强度、翻译风格）与 SettingsControls 的加载远程图片菜单。
- v0.6.55 改动：译文转换原文输入框去掉灰色背景与额外内边距，与下方译文左右对齐。
- v0.6.54 改动：译文转换从「模型」分组移出，改为独立「译文转换」分组卡片（位于模型分组下方、清除译文缓存上方）。
- v0.6.53 改动：翻译风格改为右侧锚定 COUI 菜单（默认/简洁直译/口语自然/幽默轻松/游戏风格/二次元/自定义），预设显示只读提示词预览、自定义行内编辑；思考强度移到外层「模型」分组当前模型下方并全局保存（loadThinking，loadCurrentSelection 应用）；供应商配置去掉默认模型行与思考强度行，改为列出已获取模型并支持删除单个模型；测试连接移到 API Key 下方并改为检测模型数量；获取并保存模型列表也移到 API Key 下方（测试连接之下）。
- v0.6.52 改动：翻译提示词改为卡片内行内多行输入框（移除弹出 Dialog），停止输入约 450ms 自动保存，清空回退默认提示词。
- v0.6.51 改动：测试连接改回列表行（右侧箭头）并保留在获取并保存模型列表下方；供应商列表移除按钮删除（删除统一走配置页底部红色「移除此服务」）；邮件翻译页「模型」分组新增「译文转换」卡片（多行输入框 + 转换按钮 + 译文/错误显示，不读写缓存，使用当前模型与当前风格，默认预填 stardust 英文示例）。
- v0.6.50 改动：detectLanguage 改按字符占比修复英文夹中文误判；邮件翻译页新增「模型」分组（当前模型跨供应商聚合选择、翻译风格默认/自定义与可编辑提示词卡片），供应商列表显示基础 URL 与协议/模型数摘要、扁平移除按钮，供应商配置页底部红色「移除此服务」；供应商配置顺序调整为默认模型→思考强度→获取并保存模型列表→整行蓝色测试连接；测试短语固定 hello, world；翻译风格提示词与当前模型进入请求和缓存指纹。
- v0.6.49 改动：远程筛选列表去掉顶部栏目名与重复数量；底栏自动隐藏改为上下滑入/滑出；阅读器翻译前检测原文语言同语言跳过并去掉纯文本/显示排版按钮；供应商新增思考强度 7 档（默认/关闭/低/中/高/极高/最高）并接入三种协议请求参数与缓存指纹；删除默认模型数量提示、获取模型成功改 Toast；删除正文字号设置；修复 Gmail 远程列表滑动状态串行（RevealedMail 改为 String 键 + FolderMessage.key）；草稿箱统一卡片并支持点击本地草稿直接编辑、左滑删除、长按多选；回收站新增还原；垃圾箱右滑移回收件箱、左滑星标+删除、去掉已读未读；新增 FolderCache.kt 本地加密缓存（FolderPage 邮件头 + 游标，200 条上限，操作后同步更新）。
- v0.6.48 改动：获取并保存模型列表移到默认模型下方；API Key 眼睛图标按当前状态显示；弹窗内容底部留白；协议/预设/默认模型/加载远程图片菜单锚点移到右侧；所有底栏统一并新增设置「自动隐藏底栏」（滚动隐藏/显示）；阅读器顶栏只显示译文语言并保持上次语言；远程筛选列表改为日期分组卡片、支持滑动与多选（已发送/回收站/垃圾箱/服务器草稿动作区分，彻底删除二次确认，IMAP/Gmail 写操作已实现）；编辑器去掉舍弃与自动存稿，仅点「存稿」保存并返回，直接返回丢弃本次修改且旧草稿保留。
- v0.6.47 改动：基础 URL/模型列表 URL 折叠区改纵向排列修复输入框与按钮重叠；所有 COUI 弹窗启用 `CouiDialogDefaults.material(CouiTheme.isDark)` 模糊材质，弹窗内容水平内边距改为官方 24dp；删除「服务类型」行；测试连接成功译文/失败提示移到「测试连接」行下方；阅读器底栏「翻译」一键直译且只显示译文，顶栏居中「原文 → 语言 ▾」切换常用 10 种语言并保存默认语言，缓存按语言保存。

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
- 翻译保留应用内 AI 大模型翻译与 Google 在线翻译两种入口（v0.6.90 起实现 Google 在线翻译）；不接入微软翻译、本地离线模型等其他入口。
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

## v0.6.98 阅读器正文去白底与紧凑复制按钮

- 用户反馈：验证码卡片里的复制按钮偏大、突兀；邮件正文出现白色矩形背景与边界，希望像另一款邮箱 App 一样直接铺在页面背景上。
- 根因：
  - `Reader.kt` 的 WebView 固定 `setBackgroundColor(Color.WHITE)`，注入样式 `mobileStyle` 写死 `body{background:white}` 与 `color:#202124`、`a{color:#0868cb}`，导致正文在阅读页浅灰背景上显示为一块白色矩形，深色模式下也不跟随主题。
  - `VerifyCodeUi.kt` 把 48dp 最小触控高度直接做成胶囊背景高度，视觉按钮偏大；验证码 24sp、分隔线 32dp、图标 15dp 也偏重。
- 修复：
  - 新增 `ReaderStyle.kt`：`ReaderPalette` + `readerPalette(dark)` + `readerMobileStyle(size,dark)`；`html` 与 `body` 使用 `background:transparent!important`（覆盖发件人 `<style>` 中 body 白色背景），浅色正文 `#202124`、链接 `#0868cb`，深色正文 `#E6E8EB`、链接 `#8AB4F8`。
  - `Reader.kt`：`HtmlReader` 读取 `isSystemInDarkTheme()`，WebView 背景改 `Color.TRANSPARENT`，`key`/`remember` 与 `mailHtml` 参数加入 `dark`，主题切换时重建页面；删除旧 `mobileStyle`。
  - `VerifyCodeUi.kt`：复制按钮外层保留 48dp 触控热区，视觉胶囊缩到 32dp 高、水平内边距 12dp、图标 14dp、文字 12.5sp、间距 4dp；分隔线 32→24dp、水平间距 12→10dp；验证码字号 24→23sp（行高 28sp，自适应范围 12..23sp）。文件夹详情共用同一张卡片同步生效。
  - 阅读器页面容器、加载占位与纯文本回退继续保持原主题背景；发件人 HTML 自带的白色卡片/背景不强行去除。
- 版本：versionCode 117→118，versionName `0.6.97-cache-pager-verify-ui`→`0.6.98-reader-flat-verify-compact`；`app/build.gradle.kts`、`README.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/ReaderStyle.kt`（新增）、`Reader.kt`、`VerifyCodeUi.kt`；`app/src/check/ReaderTransitionCheck.kt`、`check-mail.sh`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，新增 Reader 基础样式透明背景/主题配色断言）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 118 / versionName `0.6.98-reader-flat-verify-compact` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `25b92bc33692c8e37fe35df5e7837b1839b4e486459acee7f6f66ef2c1cac912`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测浅色/深色主题阅读器去白底后的实际视觉、发件人自带白底卡片与深色内联文字邮件表现、紧凑复制按钮在验证码卡片中的触控与观感，以及翻译/文件夹详情复用 `HtmlReader` 的透明效果；上述改动由离线断言、Release 编译、签名校验与 ART 冒烟覆盖，未读取或使用用户真实邮件内容。

## v0.6.99 暗色模式正文反色适配（发件人内联颜色/背景）

- 用户反馈：暗色模式下部分邮件看不见字（如 Google 安全提醒中的内联 `rgba(0,0,0,0.87)` 黑色正文铺在黑底上不可见）；另有邮件发件人 HTML 自带的白色/浅色背景（如 pixiv 登录通知白色卡片）在暗色模式下不会变暗。
- 根因：v0.6.98 仅去掉 WebView/body 白底并把默认文字改成浅色，但发件人 HTML 内联 `color`/`background-color`/`bgcolor` 与 `<style>` 规则优先级更高，未做暗色映射：深色文字保持深色不可见，浅色背景保持浅色形成白色区块。
- 修复：
  - `ReaderStyle.kt`：新增 `READER_DARK_FILTER = "invert(1) hue-rotate(180deg)"`；`readerMobileStyle(size, dark)` 浅色模式保持原样式，深色模式追加 `body{filter:invert(1) hue-rotate(180deg)}`，对整个正文做一致反色（白色背景→黑、深色内联文字→亮、浅色灰底→暗灰、蓝色链接保持蓝色系），并追加 `img,picture,video,canvas,svg{filter:invert(1) hue-rotate(180deg)}` 对图片/媒体二次反色还原原始色彩；`html`/`body` 继续 `background:transparent!important`，页面仍透明铺在阅读页背景上。
  - `Reader.kt` 无需额外改动（已按主题将 `dark` 传入 `readerMobileStyle` 并随主题重建页面）；验证码卡片等原生 UI 不受反色影响。
  - `ReaderTransitionCheck.kt`：更新 Reader 样式断言，覆盖浅色不含反色滤镜、深色包含 body 反色与媒体二次反色、背景透明与基础配色。
- 验证样本：以用户提供的 `[pixiv] 请输入验证码进行登录.eml`（`#474747` 文字 + `#ffffff` 背景）与 `安全提醒.eml`（`rgba(0,0,0,0.87)` 内联正文 + `#FFFFFF` body）做离线预览，确认反色后黑色背景、亮色正文、蓝色链接与图片原色正常。
- 版本：versionCode 118→119，versionName `0.6.98-reader-flat-verify-compact`→`0.6.99-reader-dark-invert`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/ReaderStyle.kt`、`app/src/check/ReaderTransitionCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（1m 52s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 119 / versionName `0.6.99-reader-dark-invert` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `4472ac60ed8d039ab7046b4d04bdcd8420df98a4218a051ff82d1b15cd9bb42f`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测暗色反色在真实 WebView 中的视觉与性能、使用 CSS `background-image` 的图标/背景会被整体反色（对应元素未单独二次还原）、黑字透明 PNG 图标在反色后仍偏暗、以及自带 `prefers-color-scheme: dark` 样式的邮件可能被再次反色；离线预览用浏览器模拟，真机效果待用户安装确认。

## v0.6.100 已缓存邮件不再显示「正在排版…」

- 用户反馈：从收件箱再次进入已经看过的邮件（渲染缓存已命中）时仍会显示「正在排版…」，截图显示正文区域空白、仅顶部出现提示文字。
- 根因：v0.6.97 的内存/磁盘渲染缓存只避免重复解析与 `pictures()`，但每次进入邮件仍会新建 WebView 并调用 `loadDataWithBaseURL`；WebView 的 `onPageFinished` 与高度稳定采样通常超过 300ms，因此 reveal 阶段仍会触发 `rememberDelayedLoadingHint` 的「正在排版…」提示，与是否已缓存无关。
- 修复：
  - `Reader.kt`：新增 `fromCache` 状态，区分渲染结果来源——内存缓存命中（`memoryHit != null`）初始即 true；磁盘 `RENDER` 缓存解码命中时置 true；首次执行 `pictures()` 排版时置 false。`produceState` 的 IO 结果改为返回 `RenderedMail to Boolean`（是否缓存命中），失败回退保持原逻辑。
  - 两处「正在排版…」提示统一使用 `readerPendingHintActive(loading && result==null, fromCache)` / `readerPendingHintActive(awaitingReveal!=null, fromCache)`，并作为 `rememberDelayedLoadingHint` 的 key 之一；缓存命中邮件再次进入时不再显示该提示，首次排版且超过 300ms 仍照常显示。WebView 加载、高度稳定、硬切 reveal 与缓存读写逻辑保持不变。
  - `ReaderTransition.kt`：新增纯函数 `readerPendingHintActive(pending, fromCache) = pending && !fromCache`；`ReaderTransitionCheck.kt` 增加 4 条断言（缓存命中不提示、首次排版仍提示）。
- 版本：versionCode 119→120，versionName `0.6.99-reader-dark-invert`→`0.6.100-reader-cache-no-hint`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/Reader.kt`、`ReaderTransition.kt`；`app/src/check/ReaderTransitionCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（3m 15s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 120 / versionName `0.6.100-reader-cache-no-hint` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `0ee18548ec530aaffb9ead9fd63f3a98a95ba298de0abdceba405790e25f4630`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测再次进入缓存邮件时不再出现提示、WebView 首次加载耗时与空白间隔的视觉体验；缓存命中时仅隐藏提示文字，WebView 仍需短暂加载 HTML 后才会 reveal 正文。

## v0.6.101 邮件按主题聚合

- 需求：新增「邮件按主题聚合」功能并在设置里添加开关；用户确认默认关闭、只做收件箱聚合、跨邮箱聚合。
- 实现：
  - `InboxRows.kt`：新增 `subjectKey()`（循环剥离 `Re:`、`Fwd:`、`Fw:`、`回复:`、`转发:`、`答复:` 等前缀，兼容全角冒号与大小写，空白主题返回空串不参与合并）、`InboxThread`、`inboxThreadGroups()`（先按筛选/搜索过滤，再跨邮箱按主题合并，组按最新邮件归入今天/昨天/更早，组内时间倒序）与 `selectedThreadMail()`；原有 `inboxGroups()`、`selectedMail()` 签名与行为保持不变。
  - `MainActivity.kt`：收件箱列表改用 `InboxThread` 渲染；新增 `InboxThreadSummary`（未读圆点、主题、星标、`N 封` 胶囊、时间、发件人、展开/收起提示与摘要）；点击组行展开/收起，成员行缩进显示并打开阅读器；左滑星标/删除、右滑已读/未读（组内有未读则全部标为已读，否则全部标为未读）、长按多选与按日期全选本组均作用于整组；展开状态按 `scopeSlot/filter/search/groupBySubject` 记住，进出阅读器不丢。设置「收信与缓存」在「打开邮件时标为已读」下方新增「按主题聚合邮件」开关（默认关闭，`sample` 键 `groupBySubject`，说明「同一主题的邮件合并为一组，可跨邮箱」）。
  - `InboxRowsCheck.kt`：新增 17 条断言（前缀剥离、跨邮箱合并、按最新邮件归日、无主题不合并、未读筛选、搜索、勾选成员映射）。
- 版本：versionCode 120→121，versionName `0.6.100-reader-cache-no-hint`→`0.6.101-subject-thread`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/InboxRows.kt`、`MainActivity.kt`；`app/src/check/InboxRowsCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，InboxRowsCheck 32 项含新增断言）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（3m 8s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 121 / versionName `0.6.101-subject-thread` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `44ecf04627e2eb6674cbb3002bcda8ee75b325013767675d8b9be788209d14c4`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测主题聚合列表的展开/收起、滑动与多选视觉；仅收件箱本地列表聚合，远程筛选（已发送/草稿/回收站/垃圾箱）不聚合。

## v0.6.102 主题聚合改为二级页面

- 用户反馈：要的不是收件箱聚合行的展开／折叠，而是点击聚合主题进入独立二级页面（参考截图：顶栏返回＋主题标题＋右侧清单全选图标，卡片列表与底部悬浮回复／删除按钮）。
- 实现：
  - `InboxRows.kt`：新增 `subjectDisplay()`（保留原大小写、仅剥离回复／转发前缀，作为页面标题）与 `threadRowsFor(rows, key)`（按规范化主题取整组邮件，跨邮箱生效）；`subjectKey()` 复用同一剥离逻辑。
  - `MainActivity.kt`：移除聚合行展开／折叠与内嵌成员及 `expandedThreads`，点击聚合行设置 `threadKey` 并 `push("thread")`；`backFrom("thread")` 先 pop 再清 `threadKey`。新增 `thread` 路由主题页：顶栏 `TopAppBar` 返回＋主题标题（单行省略）＋`selectAllIcon` 全选清单按钮（进入多选并全选／取消全选）；多选时顶栏换 `SelectionBar`、底栏换 `BatchBar`（批量已读／未读、星标／取消星标、删除）；成员卡片 `SwipeMailRow` + 新增 `ThreadMailSummary`（未读圆点、发件人、星标、时间、原始主题、两行摘要），按时间倒序，点击 `openMail` 进阅读器并返回主题页，支持左右滑与长按多选；非多选时底部常驻 `FloatingToolbar`（API 34+，旧版为 `Action`）提供「回复」（回复组内最新一封，`respond(latest,false)`，正文未下载时禁用）与「删除」（整组走现有确认弹窗与批量回收站）；组内邮件清空时 `LaunchedEffect` 守卫当前路由后自动 `backFrom("thread")`；`InboxThreadSummary` 去掉展开／收起提示。
  - `InboxRowsCheck.kt`：新增 5 条断言（`subjectDisplay` 保留大小写、`threadRowsFor` 跨邮箱取整组、无主题与空 key 返回空），共 37 项通过。
- 版本：versionCode 121→122，versionName `0.6.101-subject-thread`→`0.6.102-subject-page`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/InboxRows.kt`、`MainActivity.kt`；`app/src/check/InboxRowsCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，InboxRowsCheck 37 项）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（2m 15s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 122 / versionName `0.6.102-subject-page` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `b66269fcd30c3fbe790a7f5d1e6e8a1228b673c30116e487b935ad93d178225e`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测二级页的视觉（标题省略、卡片间距、悬浮工具条）与返回转场、多选与左右滑手势；主题页只显示当前收件箱范围（全部邮箱或当前邮箱）内的同主题邮件；仅收件箱本地列表聚合，远程筛选不聚合。

## v0.6.103 收件箱细节与乐观状态同步

- 用户反馈：聚合数量移到日期下面居中、仅未读时蓝色已读时灰色；二级页移除底栏；多选按钮难看；已读／未读、星标、删除等要先等服务器同步才更新界面，希望本地实时更新、后台同步。
- 实现：
  - `InboxThreadSummary`（收件箱聚合行）：右侧改为 `Column(horizontalAlignment = CenterHorizontally)`，时间在上、`N 封` 胶囊在下（间距 3dp）；未读（组内任一未读）用强调蓝底 12% + 蓝字，全部已读用 `onSurfaceVariant` 12% + 灰字。
  - 主题页：`bottomBar` 仅在多选时显示 `BatchBar`，移除非多选的回复／删除 `FloatingToolbar` 与旧版 `Action` 分支；`selectAllIcon` 重画为描边圆角方框＋圆角对勾（1.75 与 1.9 线宽、圆角端点）。
  - 乐观更新：`InboxRows.kt` 新增 `InboxSnapshot.withUpdated()`（按 slot+uid 替换，不存在则插入，用于恢复被移出的邮件）与 `InboxSnapshot.optimisticBatch()`（按 `Letter.afterBatch` 应用批量动作并移除回收站项）；`MainActivity.kt` 新增 `syncMutex`，`update()` 立即写 `snapshot` 后协程串行同步：锁内取最新本地状态与 `cache.list()` 持久状态比对，无差异直接跳过，有差异时构造包含持久邮件的 owner 账户调用 `setServerFlags` 并 `cache.save(latest)`，失败仅在该封本地状态未被再次修改时按持久状态回滚并显示 `stateSyncHint()`；`batch()` 立即应用 `optimisticBatch`、清空 `selection`／`threadSelection`，后台串行调用 `runMailBatch`（传入操作前 `baseAccounts`），部分失败时按缓存恢复失败邮件、保留失败选择并提示「N 封未完成」，成功后提示回收站数量；单封与批量共用一个 `Mutex` 保证服务器写入顺序，快速连续切换自动合并为最新状态。
  - `InboxRowsCheck.kt`：新增 6 条断言（单封乐观替换、批量已读、批量移除顺序、回滚恢复已移除邮件），共 43 项通过。
- 版本：versionCode 122→123，versionName `0.6.102-subject-page`→`0.6.103-optimistic-state`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/InboxRows.kt`、`MainActivity.kt`；`app/src/check/InboxRowsCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，InboxRowsCheck 43 项）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（1m 29s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 123 / versionName `0.6.103-optimistic-state` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `828e9472f5ab1e26db884fb22e641131e407f07912aff04d93ac0cfb47299d1a`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测乐观更新在真实 IMAP/Gmail 网络下的即时反馈、失败回滚提示与连续快速切换；乐观更新仅覆盖收件箱本地列表、聚合主题页与阅读器操作，远程筛选（已发送／草稿／回收站／垃圾箱）仍保持服务器优先；后台同步与手动下拉刷新同时发生时以服务器返回校准，极端竞态下可能短暂显示旧状态并随后被同步结果覆盖。

## v0.6.104 聚合行右侧居中与多选按钮材质

- 用户反馈：聚合数量不在右侧居中位置；多选按钮仍用多个勾的图标更直观，且要和左上角返回图标一样的外观材质。
- 实现：
  - `InboxThreadSummary` 改为外层 `Row(verticalAlignment = CenterVertically)`：左侧 `Column(weight(1f))` 放主题行（未读圆点＋主题＋星标）、发件人与摘要；右侧独立 `Column`（时间在上、`N 封` 胶囊在下并 `CenterHorizontally`）在整行高度内垂直居中。未读用强调蓝、全已读用 `onSurfaceVariant` 灰色保持不变。
  - `selectAllIcon` 重画为双勾图标（两个圆头描边对勾，1.7 线宽、圆角端点）；`TopIconAction` 在 API 34+ 改用 COUI `TopAppBarButton` 承载图标（与 `RoundBack` 返回按钮同款圆形材质与按压反馈，禁用时图标 38% 透明度且点击不触发），API <34 回退原 48dp 点击区；阅读器回复按钮同步使用该材质。
- 版本：versionCode 123→124，versionName `0.6.103-optimistic-state`→`0.6.104-thread-ui-polish`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/MainActivity.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，InboxRowsCheck 43 项）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（3m 18s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 124 / versionName `0.6.104-thread-ui-polish` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `4531951aea6816358508693a92c1afc7a546b6be03edf072d3f0fdcafa3924af`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测聚合行右侧竖列在长短摘要下的视觉居中、双勾图标与 `TopAppBarButton` 圆形材质在浅色／深色主题下的观感；仅在 API 34+ 使用新材质，旧系统保留原点击反馈。

## v0.6.105 聚合行发件人主标题与上下多勾清单图标

- 用户反馈：聚合行主标题应是发件人（如 Cloudflare），而不是主题；多选按钮应是图二那种上下多勾清单图标，而不是左右双勾。
- 实现：
  - `InboxThreadSummary`：左侧列改为第一行发件人（16sp，未读 Bold／已读 Medium，配未读圆点与星标）、第二行主题（14sp 半粗 `ink.copy(alpha=.86f)`）、第三行摘要；右侧时间与 `N 封` 胶囊竖列布局不变。单封 `InboxSummary` 不变。
  - `selectAllIcon`：改为上下多勾清单图标——左侧竖排三个对勾（`M3.2 7.1L5.4 9.3L9 5.1` 等三组）＋右侧三条横线（`M11.8 7.1H20.8` 等，第三行到 17.2），圆头描边 1.6 线宽，仍由 `TopAppBarButton` 圆形材质承载。
- 版本：versionCode 124→125，versionName `0.6.104-thread-ui-polish`→`0.6.105-thread-header-icon`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/MainActivity.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，InboxRowsCheck 43 项）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（1m 55s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 125 / versionName `0.6.105-thread-header-icon` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `36e7f893bd6741f201fb3c7c4d8189365bac3c4e8493d0798df25936bc3e98b8`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测聚合行发件人主标题的视觉层级与上下多勾清单图标在浅色／深色主题下的观感。

## v0.6.106 列表摘要过滤 logo alt 文本

- 用户反馈：聚合行／主题页摘要显示「Cloudflare logo」而无实际内容，参考其他邮箱应显示正文文字；另多选图标三条横线需等长。
- 根因：`parseBody` 把 HTML `<img alt="...">` 注入纯文本正文，Cloudflare 营销邮件的 logo alt 排在最前，`inboxSnippet` 直接取其开头，导致摘要只有「Cloudflare logo」。
- 修复：
  - `InboxText.kt`：新增 `isImageAltBoilerplate()`（≤60 字、以 ` logo` 结尾且空白 ≤3 处的文本视为 logo alt）；`inboxSnippet(body, subject, html = null)` 先按行过滤 logo 与「view in browser／view online／email not displaying correctly／having trouble viewing this email／if you can't see/view this email」等模板行并剥离开头 logo 短语，保留原有主题前缀去重与 600 字上限；纯文本无可用内容时解析 `html`（去掉 `<!--sx6-->` 注释及 script/style/noscript/template/svg/head）取可见文本作为摘要。
  - `MailBody.parseBody`：生成纯文本时跳过 `isImageAltBoilerplate` 的 `img[alt]`，新下载邮件不再注入 logo alt；历史缓存由摘要回退覆盖。
  - `InboxRows.kt`：`InboxRow` 构造时传 `mail.html` 给 `inboxSnippet`。
  - `MainActivity.kt`：`selectAllIcon` 第三条横线终点由 17.2 改为 20.8，三条横线等长。
  - `InboxRowsCheck.kt`：新增 4 条断言（logo alt 识别、纯文本过滤、HTML 回退、parseBody 纯文本不含 logo alt），共 47 项通过。
- 版本：versionCode 125→126，versionName `0.6.105-thread-header-icon`→`0.6.106-snippet-logo-fix`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/InboxText.kt`、`MailBody.kt`、`InboxRows.kt`、`MainActivity.kt`；`app/src/check/InboxRowsCheck.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，InboxRowsCheck 47 项）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（1m 46s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 126 / versionName `0.6.106-snippet-logo-fix` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `6db86f61046dca8e172d7ed968c32ced3d053e20630c5e7e0814d68c9a515b3e`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 核对真实 Cloudflare 邮件的摘要；logo alt 识别基于「≤60 字且以 logo 结尾」启发式，可能漏掉其他模板化 alt（如 `brand image`）或误滤真实正文中以 logo 结尾的短句；HTML 摘要回退对单条可疑摘要最多解析前 20,000 字符且仅在纯文本过滤后为空时触发。

## v0.6.107 刷新可被邮件操作中断

- 用户反馈：刷新时不能点进邮件不合理；进一步明确邮件操作为首要目标——允许左右滑、进入邮件立即自动下载并中断刷新，不要中断或禁用邮件操作。
- 实现：
  - `InboxGestures.kt`：`SwipeMailRow` 新增 `tapEnabled` 参数，点击可用性与手势开关分开（刷新期间点击可用、左右滑等改由上层 `mailReady` 控制）。
  - `MainActivity.kt`：新增 `activeKind`（0 空闲／1 收信刷新／2 单封正文下载／3 其它任务）、`activeJob`、`activeSeq`、`interruptSync(cancelDownload)` 与 `mailReady = !busy || activeKind in 1..2`；`job(message, kind, done, action)` 记录任务句柄，取消时立即清 `busy`/`loadingOlder`，用 `activeSeq` 丢弃迟到结果并避免旧 `finally` 覆盖新状态；`sync()` 按 `id>0` 区分正文下载与刷新；`update()`、`batch()`、`openMail()`、`write()` 与阅读器切页先中断刷新，打开/删除/切页同时取消旧正文下载；`update`/`batch` 在正文下载期间（kind 2）仍可立即执行并走乐观更新。
  - UI：收件箱普通行/聚合行、主题页成员行以 `mailReady` 启用，刷新期间可点击、左右滑、长按多选；选择栏、批量栏、邮箱范围与筛选菜单、底部写信按钮同样在刷新期间可用；`openMail` 立即 `sync(id=x.uid, mark=…)` 自动下载正文，不再等刷新结束；阅读器底部收藏/删除在正文下载期间也可用。
  - `bash check-mail.sh` 离线回归通过（exit 0，InboxRowsCheck 47 项）。
- 版本：versionCode 126→127，versionName `0.6.106-snippet-logo-fix`→`0.6.107-interruptible-refresh`；`app/build.gradle.kts`、`README.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/InboxGestures.kt`、`MainActivity.kt`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，InboxRowsCheck 47 项）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（9m 13s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 127 / versionName `0.6.107-interruptible-refresh` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `3267d3b0905b8645a278c9bef555a90b0490b530c3acb27f62a4256ba89cb457`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测刷新中被邮件操作打断的体验；底层阻塞中的 IMAP/Gmail 网络请求线程无法被协程取消立即中止，其结果会被丢弃且不再影响界面/缓存（`stores.fetch` 可能短暂继续完成原请求）；远程筛选（已发送／草稿／回收站／垃圾箱）仍保持原加载逻辑。

## v0.6.108 本机新邮件通知（无服务器；FCM 方案评估后改本机监测）

- 背景：用户希望接入 Gmail/QQ/163 新邮件推送并显示发件人＋主题＋摘要；因无服务器、无 Firebase/GCP/厂商推送资质，确认改为本机后台收信＋本地通知，设置三档「实时（含定时兜底）／仅定时检查／关闭」。
- 实现：
  - `MailAlerts.kt`（新增）：`NotifyMode`、`AlertMail`、`alertSender/alertSubject/alertSnippet/alertMailWithBody/alertMailFromSnippet`、`imapScan`（UIDVALIDITY/UID 基线，首次不补发）、`gmailNewMessageIds`、`gmailAlertLabels`、`gmailAlertMail` 纯逻辑。
  - `MailWatch.kt`（新增）：`MailWatchService`（`specialUse` 前台服务＋低优先级常驻通知；IMAP 用 `IMAPFolder.idle(true)` 长连接、断线 15 秒重连、不支持 IDLE 时 60 秒轮询；Gmail 每 60 秒 `history.list` 增量，首次只记录 historyId；每账户锁与 `watchKey` 避免重复重连）、`MailCheckJobService`（JobScheduler 15 分钟周期、`setPersisted(true)` 跨重启）、`MailBootReceiver`（BOOT_COMPLETED/MY_PACKAGE_REPLACED 恢复）、`MailAlertController`、通知渠道 `new_mail`/`mail_watch`、BigText 通知（发件人/主题/摘要）、点击通知打开拾信并切到对应邮箱收件箱并刷新、`openBackgroundSettings`；`notifyNewMail` 内联 `POST_NOTIFICATIONS` 检查。
  - `GoogleMail.kt`：新增 `authorizedBackground`（`Identity` 后台授权失败回退 `GoogleAuthUtil`）、`GmailDelta`、`checkNew(prevHistoryId,max)` 与 `historyRequest`（400/404 重置 historyId；401/403 NeedsConsent）。
  - `AndroidManifest.xml`：新增 POST_NOTIFICATIONS、FOREGROUND_SERVICE、FOREGROUND_SERVICE_SPECIAL_USE、RECEIVE_BOOT_COMPLETED、REQUEST_IGNORE_BATTERY_OPTIMIZATIONS；`MailWatchService` 声明 `specialUse` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`，`MailCheckJobService`（BIND_JOB_SERVICE），`MailBootReceiver`，`MainActivity` `launchMode=singleTop`；新增 `res/drawable/ic_stat_mail.xml`。
  - `SettingsControls.kt`：新增 `NotifyPreference` 三档菜单（关闭／仅定时检查／实时（含定时兜底））与说明。
  - `MainActivity.kt`：设置新增「新邮件通知」分组（三档菜单＋「后台运行设置」入口）、Android 13+ 通知权限申请；启动时应用 `MailAlertController`；`onNewIntent`/`pendingOpen`/`pendingRefresh` 处理通知点击跳转对应邮箱收件箱并刷新。
  - `check-mail.sh` + `app/src/check/MailAlertsCheck.kt`（新增）：离线覆盖模式解析、发件人/主题/摘要格式化、IMAP UID 标记边界、Gmail history 解析/标签过滤/头解码。
- 版本：versionCode 127→128，versionName `0.6.107-interruptible-refresh`→`0.6.108-mail-notify`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md` 同步。
- 改动文件：新增 `app/src/main/kotlin/app/shixin/mail/MailAlerts.kt`、`MailWatch.kt`、`app/src/main/res/drawable/ic_stat_mail.xml`、`app/src/check/MailAlertsCheck.kt`；修改 `GoogleMail.kt`、`SettingsControls.kt`、`MainActivity.kt`、`AndroidManifest.xml`、`check-mail.sh`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，新增 MailAlertsCheck OK）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（2m 29s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 128 / versionName `0.6.108-mail-notify` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `2f5b7e8357808f905dfdf63d5e1c235ea2de5a155af0077078dcb6fbccf02337`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 验证 `specialUse` 前台服务在 Android 17/realme 上的存活、真实 QQ/163 的 IMAP IDLE、Gmail 后台静默授权/通知与通知点击跳转刷新；需授予通知权限并允许自启动、关闭电池优化；Gmail API 在国内需代理；监听不写入收件箱本地缓存，点击通知后需联网刷新才能看到新邮件；通知点击仅打开对应邮箱收件箱并刷新，不直接定位单封邮件；默认关闭（`notifyMode=off`）。

## v0.6.109 每账户同步频率与定时缓存同步

- 需求：同步频率从设置根全局控制移到每个邮箱的「账号设置 → 数据使用」独立控制（对齐参考 App 的 手动／每隔 15 分钟／每隔 1 小时／每隔 4 小时／每隔 12 小时，另保留拾信已有的实时模式）；默认手动；后台检查发现新邮件时也要写入本地收件箱缓存；设置根保留「后台运行」分组与「后台运行设置」入口。
- 实现：
  - `MailAlerts.kt`：`NotifyMode` 替换为 `SyncMode`（`manual`／`realtime`／`15m`／`1h`／`4h`／`12h`，标签「手动、实时、每隔 15 分钟、每隔 1 小时、每隔 4 小时、每隔 12 小时」）与 `periodMillis()`（手动 0；实时 15 分钟兜底；定时 15/60/240/720 分钟），缺省/未知值回退 `manual`。
  - `MailConfig.kt`：`AccountSettings` 新增 `syncMode`（默认 `manual`），`encode`/`from` 读写加密元数据。
  - `AccountSettingsUi.kt`：「数据使用」分组新增 `AnchorMenuRow("同步频率", ...)`，下方保留「自动缓存邮件正文」。
  - `MailWatch.kt`：移除全局 `notifyMode` 偏好；`MailAlertController.apply(ctx)` 按账户同步模式调度——为每个非手动账户创建独立 JobScheduler 周期任务（`0x6000+slot`，周期按 `SyncMode.periodMillis()`，`setPersisted(true)`，失配取消重建），任意账户实时时启动 `MailWatchService`、全部非实时时停止；`MailCheckJobService` 按 `JobParameters.getJobId()` 解析 slot 只检查该账户；`MailWatchService` 仅监听实时账户，取消时关闭打开的 IMAP 连接；`alertAccount(slot)` 轻量读取单个账户元数据。
  - 后台写缓存：`scanImap` 发现新 UID 后调用 `receive(cache, address, secret, count, false, autoCache)`；`checkGmail` 在 `history.list` 有新增时调用 `api.sync(cache, address, count, false, autoCache, 0, false)`；随后仍按原逻辑发通知（发件人＋主题＋摘要、点击打开对应邮箱收件箱并刷新）。首次建立各账户 UID/historyId 基线仍不补发历史邮件；通知权限缺失时仍会写缓存。
  - `MainActivity.kt`：移除设置根全局「新邮件通知」三档菜单与状态，替换为 `Group(title="后台运行")` 下「后台运行设置」+ 说明「管理后台活动、电池优化和自启动权限，确保邮件及时同步。」；账号设置保存后按新 `syncMode` 申请 Android 13+ 通知权限（非手动且未授权）并应用 `MailAlertController.apply`；删除账户后取消其定时任务并停止无用的前台服务。
  - `SettingsControls.kt`：删除不再使用的 `NotifyPreference`。
  - `MailAlertsCheck.kt`：更新为 SyncMode 解析/标签/周期断言，并新增旧账户缺省 `manual`、`AccountSettings` 编解码 `syncMode` 往返断言。
  - README 同步更新功能说明与 v0.6.109 章节。
- 版本：versionCode 128→129，versionName `0.6.108-mail-notify`→`0.6.109-per-account-sync`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/MailAlerts.kt`、`MailConfig.kt`、`AccountSettingsUi.kt`、`MailWatch.kt`、`MainActivity.kt`、`SettingsControls.kt`；`app/src/check/MailAlertsCheck.kt`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，MailAlertsCheck OK）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（3m 25s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 129 / versionName `0.6.109-per-account-sync` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `db94127cfe99f94707bc3dc1e932cc7199240c92fa822eaf45c4cbf192662cf8`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装新 APK 实测每个账户的实时/多档定时调度、后台写缓存与通知联动、账户设置同步频率菜单与删除账户清理；JobScheduler 周期受系统 Doze/厂商后台策略影响可能延迟；实时模式仍需通知权限、常驻通知与电池/自启动白名单；后台写缓存与前台刷新并发时依赖 SQLite/`GoogleCacheLock` 串行写入，极端并发下以最后写入的 meta 为准（新增邮件行仍保留）；升级后所有旧账户默认变为手动，需要手动到各账户选择同步频率。

## v0.6.110 权限状态页面

- 需求：设置根的「后台运行」卡片改成参考截图的「运行与权限」分组（条目「权限状态」＋副标题「检查后台运行、通知等权限授权情况」＋箭头），点击进入二级界面检测电池优化、自启动、后台活动、通知权限。
- 实现：
  - `MainActivity.kt`：设置根新增 `Group(title="运行与权限")` 卡片，点击 `push("permission-status")`；新增 `permission-status` 路由 `DetailPage("权限状态") { PermissionStatusPage() }`。
  - `PermissionStatusUi.kt`（新增）：`PermissionStatusPage` 使用 Lifecycle ON_RESUME 自动刷新，展示四项状态与点击跳转：
    - 通知权限：`POST_NOTIFICATIONS` 权限与 `NotificationManager.areNotificationsEnabled()`，显示已开启／未开启；点击打开系统应用通知设置（失败回退应用详情）。
    - 电池优化：`PowerManager.isIgnoringBatteryOptimizations`，显示已忽略／未忽略；已忽略打开电池优化列表，未忽略请求忽略电池优化（失败回退列表／应用详情）。
    - 自启动：优先尝试调用 ColorOS `content://com.oplus.startup.provider` 的 `getStartupState`（传入 `packageList` 查询当前包名）；异常或无数据时回退到开机广播证据（本次开机已收到 BOOT_COMPLETED 显示「已允许」，否则「未确认」并提示系统未开放查询）；点击依次尝试 ColorOS 自启动管理页（无权限自动跳过）并回退应用详情。
    - 后台活动：综合 `ActivityManager.isBackgroundRestricted()` 与 AppOps `android:run_any_in_background`／`android:run_in_background`，显示已允许／已限制；点击打开应用详情。
  - `PermissionState.kt`（新增）：`CheckState`（OK／LIMITED／UNKNOWN）与 `bootAutostartEvidence(lastBootAt, currentBootTime)` 纯逻辑。
  - `MailWatch.kt`：`MailBootReceiver` 收到 `BOOT_COMPLETED` 时记录 `sample` 偏好 `lastBootAt`，供自启动兜底检测使用。
  - `check-mail.sh` + `MailAlertsCheck.kt`：新增自启动开机证据边界断言（0／提前 5 秒内／同刻／未来时间）。
  - README 同步更新功能说明与 v0.6.110 章节。
- 版本：versionCode 129→130，versionName `0.6.109-per-account-sync`→`0.6.110-permission-status`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md` 同步。
- 改动文件：新增 `app/src/main/kotlin/app/shixin/mail/PermissionStatusUi.kt`、`PermissionState.kt`；修改 `MainActivity.kt`、`MailWatch.kt`、`app/src/check/MailAlertsCheck.kt`、`check-mail.sh`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，MailAlertsCheck OK）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（2m 8s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 130 / versionName `0.6.110-permission-status` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `ad18dbf89eff94fed0eef69b187a1a532cb7bbe55be6c30b5c4869772be59d40`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装验证权限状态页视觉与从各系统页面返回自动刷新；ColorOS 自启动查询接口受 `oplus.permission.OPLUS_COMPONENT_SAFE` 保护，普通应用通常无法读取，故可能显示「未确认」并依赖本次开机广播证据；ColorOS 自启动管理页同样受该权限保护，点击可能回退到应用详情；后台活动采用系统 `isBackgroundRestricted` 与 AppOps 判断，可能与 ColorOS 自有耗电管理开关不完全一致；电池优化/通知页跳转以系统实际可用页面为准。

## v0.6.111 权限状态改为「后台数据」

- 反馈：删除权限状态页的「后台活动」条目（与电池管理、自启动功能重叠，且 ColorOS 未必提供可靠的公开检测接口），改为「后台数据」权限。
- 实现：
  - `PermissionStatusUi.kt`：移除 `ActivityManager.isBackgroundRestricted()` 与 AppOps `run_any_in_background`／`run_in_background` 检测、`AccessSnapshot.backgroundAllowed` 与「后台活动」行；新增「后台数据」行，使用 `ConnectivityManager.getRestrictBackgroundStatus()`（仅 `RESTRICT_BACKGROUND_STATUS_ENABLED` 显示「已限制」，`DISABLED`／`WHITELISTED` 显示「已允许」），摘要「允许应用在后台使用移动数据同步邮件」；点击优先打开 `Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS`（`package:` URI），失败回退应用详情。
  - `PermissionState.kt`：新增 `backgroundDataAllowed(restrictStatus, restrictedStatus)` 纯函数。
  - `MailAlertsCheck.kt`：新增三种 `getRestrictBackgroundStatus` 值映射断言。
  - README 同步更新 v0.6.111 章节。
- 版本：versionCode 130→131，versionName `0.6.110-permission-status`→`0.6.111-background-data`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md` 同步。
- 改动文件：`app/src/main/kotlin/app/shixin/mail/PermissionStatusUi.kt`、`PermissionState.kt`；`app/src/check/MailAlertsCheck.kt`；`app/build.gradle.kts`、`README.md`、`HANDOFF.md`、`MEMORY.md`。
- 验证：`bash check-mail.sh` 全部离线测试通过（exit 0，MailAlertsCheck OK）；Gradle `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` BUILD SUCCESSFUL（5m 4s，含 `lintVitalRelease`，无编译错误）；v3 签名校验通过（v1/v2/v4=false，v3=true，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`）；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` 无错误且包含 `lib/arm64-v8a/libshixin.so`；`aapt2 dump badging` 为 `app.shixin.mail` versionCode 131 / versionName `0.6.111-background-data` 且非 debuggable；ART 固定 10 项冒烟（ScopeSmoke、MailTabsSmoke、SelectionSmoke、MenuPositionSmoke、ReaderSmoke、SettingsSmoke、VerifyCodeSmoke、ProviderSmoke、NavSmoke、GoogleAndroidSmoke）全部 exit 0；APK 已同步 `Download/Shixin-release.apk`（SHA-256 `778ab4e038502286bd5283eb4cb35f3242570633ab3676e47f76156fef59919c`，`cmp` 与两端 `sha256sum` 一致）。
- 限制/未验证：未在真机安装验证「后台数据」状态与跳转；`getRestrictBackgroundStatus()` 反映系统 Data Saver／后台数据限制，ColorOS 自有联网管理开关若未映射到该系统接口，状态可能显示与实际 ColorOS 设置不完全一致；跳转失败会回退应用详情。

## v0.6.112 后台同步可靠性与两个竞态修复（正式稳定版）

- 版本：versionCode 131→132，versionName `0.6.111-background-data`→`0.6.112-sync-reliability`；正式稳定版，版本名不带 debug／beta／rc。本次发布准备修改 `app/build.gradle.kts`（仅 versionCode／versionName）、`README.md`、`HANDOFF.md`；交付同步另更新 `README.md` 验证状态、`HANDOFF.md` 本记录与 `output/` 交付记录。
- 本轮目标：在既有后台收信／通知链路上补强并发协调、账户代际保护、元数据所有权、持久通知队列与 Gmail 错误分类，并修复两个竞态（UI 缓存重载快照竞态、后台监听批次／Job worker 竞态）。
- 实现与模块：
  - 账户协调与代际保护（`MailSync.kt`、`MailMeta.kt`、`Cache.kt`、`Accounts.kt`、`AccountStore.kt`、`MainActivity.kt`）：`MailSyncCoordinator` 按大小写不敏感 owner 维护 `ReentrantLock`，支持 `WAIT`／`SKIP_IF_BUSY`、等待超时与中断转 `CancellationException`；`AccountIdentity(user, oauth, gen)` 与 `newAccountGeneration()` 标识账户代际，`Cache.requireIdentity`／`commit`／`saveFor`、`Accounts.fetch`、设置保存、手动配置改密、删除账户与后台监听等主要路径在读写前后核对预期身份，账户删除或重建后旧任务抛出 `AccountChanged` 并停止（不表示所有账户设置路径都做严格代际校验）；`MailDataBus` 使用 `AtomicLong` 单调递增版本。
  - 只合并同步 meta 字段（`MailMeta.kt`、`Cache.kt`）：`mergeSyncMeta` 只从同步结果复制 `SYNC_META_KEYS = {v, last, more, next, paged, seq, ids}`，保留当前身份、凭据 `key`、全部账户设置与未知字段；结果为深拷贝，`Cache.commit` 在事务中按预期身份合并并写回，同步不会覆盖密码／授权码、身份或设置。
  - 持久通知队列与 Gmail 分类（`MailQueue.kt`、`MailAlerts.kt`、`MailSyncState.kt`、`GmailErrors.kt`、`GoogleMail.kt`、`MailWatch.kt`）：队列复用现有加密 `LocalVault` 的 `pending_alert`／`notified_alert`／`alert_summary`／`discovery_receipt` kind，未新增 SQLite 表、未修改现有 `entries(id,data)` 表结构或数据库版本；`markNotifiedAndRemovePending` 等在 `vault.atomic` 中原子迁移终态，`posted` 标志与去重账本降低重复通知风险（不保证严格恰好一次通知），`discovery_receipt` 防止同一发现范围重复入队；待处理队列上限 200、已通知账本上限 1000、单次最多 10 封单独通知、超过 20 封时汇总其余为「另有 N 封新邮件」，失败最多重试 6 次并指数退避；损坏密文／解析失败仅清理坏条目，临时存储故障或 KeyStore 故障保留队列并抛 `AlertStorageException`；`MailSyncStatusStore` 的持久字段先 `commit` 成功再推进游标，旧 JSON 缺字段可兼容解码。`GmailErrors.kt` 将 Gmail HTTP 结果细分为 `OK`／`CONSENT`／`RATE_LIMITED`／`NOT_FOUND`／`HISTORY_EXPIRED`／`HISTORY_PAGE_FAILED`／`OTHER`（401、403 非限流归授权，403 限流标记与 429 归限流，400/404 仅 history 首页归过期、后续页归分页失败）；`discoverNew` 分页最多 10 页、每页 100 条，达到页数上限时只推进到最后一条已处理 history 条目，不吞掉未处理区间；history 首页过期时以 `recentInboxAlerts(sinceMillis, max=20)` 补偿最近最多 20 封 INBOX 新邮件并强制同步缓存，游标提交失败不推进。
  - 竞态修复一：UI 快照版本与 epoch 保护（`MailDataBus.kt`、`MailReloadGate.kt`、`MainActivity.kt`）：`MailReloadGate` 分别跟踪 `appliedVersion`／`pendingVersion`／进行中请求与乐观 epoch，`tryApplySnapshot` 拒绝早于已应用版本、乐观操作进行中（`optimisticOps > 0`）、epoch 变化、加载期间总线版本继续推进或已有更新请求在途的旧快照，并保留待重载版本；`job`／排序／账户设置保存统一经过该校验；后台任务快照可用 `markApplied` 标记覆盖范围且不清除更新的待处理版本；加载失败最多重试 3 次后放弃，后续版本仍可恢复；初始加载失败时 gate 以 `-1` 启动，回退快照与待重载仍可恢复；`MainActivity` 的乐观更新通过 `optimisticEpoch` 递增与 `optimisticOps` 计数阻止迟到快照覆盖本地乐观状态。
  - 竞态修复二：服务批次 token 与迟到注册栅栏（`MailServiceGeneration.kt`、`MailWatch.kt`、`MailJobWorkers.kt`）：`MailWatchGeneration` 批次 token 提供 `isClosed`／`markClosed`／`ifOpen`（封口与状态写入原子），`MailWatchRegistry` 在锁内封口并按 token 摘除句柄、锁外关闭网络连接，`register` 拒绝已关闭 token 的迟到注册，`unregister` 仅按精确连接身份移除；`MailWatchService` 每次启动／切换批次生成新 token，取消旧 watcher 任务、关闭旧 token 连接并最多等待旧任务 5 秒（新旧批次可能短暂重叠；JavaMail 阻塞调用的取消只在阻塞返回后检查），批次内关键状态写入经 `ifOpen` 校验（`MailAlertEngine` 内部仍有正常串行写入），`onDestroy` 只捕获并关闭自己的 token；`JobWorkerRegistry` 按 jobId＋worker 精确登记／移除／`finish`，先登记再启动线程，`onStopJob` 仅中断对应 worker，旧 worker 不能清理或结束新任务。
  - 测试与脚本：新增 `app/src/check/MailSyncCheck.kt`、`MailReloadGateCheck.kt`、`MailMetaCheck.kt`、`MailQueueStoreCheck.kt`、`QueueTestSupport.kt`、`check-sync-storage.sh`，并扩充 `MailAlertsCheck.kt` 与 `check-mail.sh`。
- 改动文件（本轮工作区源码，非本次发布准备新增）：新增 `MailSync.kt`、`MailMeta.kt`、`MailQueue.kt`、`MailReloadGate.kt`、`MailServiceGeneration.kt`、`MailJobWorkers.kt`、`MailDataBus.kt`、`MailSyncState.kt`、`MailAlerts.kt`、`GmailErrors.kt`、`MailWatch.kt` 及对应离线检查；修改 `Cache.kt`、`Accounts.kt`、`AccountStore.kt`、`GoogleMail.kt`、`MainActivity.kt`、`check-mail.sh` 等。本次发布准备只修改 `app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 构建前验证（本次构建前已完成，证据保存于 `output/two-race-validation/`）：
  - `bash check-mail.sh`：exit 0，输出包含 `MailSyncCheck OK: account lock serialization/parallelism, skip/timeout/interrupt, reactive data bus, job worker isolation and service generation cleanup passed`、`MailReloadGate: initial bump, blocked pending, epoch discard, coalescing, abandon, job mark, bounded failure, snapshot race guards, sorting bump, initial fallback recovery, stale/same-version guard OK`、`MailMeta: identity, sync-only merge, setting/credential preservation and generation checks OK`、`MailAlertsCheck OK` 等。
  - `bash check-sync-storage.sh`：exit 0，`MailQueueStoreCheck OK`。
  - Gradle `:app:compileReleaseKotlin`：exit 0，`BUILD SUCCESSFUL in 1m 2s`（6 tasks: 1 executed, 5 up-to-date；仅 `MainActivity.kt:81` 参数名警告）。
  - `git diff --check`：exit 0。
  - 以上均为构建前验证，不等同于正式 Release 构建或真机验证。
- 正式 Release 构建与校验（证据保存于 `output/stable-132-build/`，交付证据保存于 `output/stable-132-delivery/`）：
  - `bash check-mail.sh`：exit 0（`02-check-mail.log`，含 `MailSyncCheck`、`MailReloadGate`、`MailMeta`、`MailAlertsCheck` 等通过）；`bash check-sync-storage.sh`：exit 0（`02-check-sync-storage.log`，`MailQueueStoreCheck OK`）。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0，`BUILD SUCCESSFUL in 1m 43s`（elapsed_seconds=104，含 `:app:lintVitalRelease`，`03-assembleRelease.log`）。
  - `apksigner` v3 签名校验：exit 0，`Verified using v3 scheme: true`，v1／v2／v3.1／v3.2／v4 为 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`（`05-apksigner-verify.log`、`05-signature-assertions.log`）。
  - QEMU `zipalign -c -P 16 4`：exit 0；`unzip -tq`：exit 0；`lib/arm64-v8a/libshixin.so` 存在：exit 0；`aapt2 dump badging`：exit 0，`package app.shixin.mail`、`versionCode=132`、`versionName=0.6.112-sync-reliability`、非 debuggable 断言全部通过（`05-zipalign.log`、`05-unzip-test.log`、`05-native-lib.log`、`05-badging-assertions.log`、`release-badging.txt`）。
  - ART 固定 10 项冒烟：`ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke` 全部 exit 0（`art/art-*.exit`、`art/art-*.log`；编译与 D8 退出码亦为 0）。
  - APK：`output/stable-132-build/Shixin-0.6.112-release.apk`，31408516 bytes，SHA-256 `9b83c066c04e2b8dda9cceab86ee7ae156d4db98a6b5b92b69cbd5a7ce981fc9`。
  - 交付同步：临时文件写入后原子 `rename` 到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`；三份 APK `cmp` 均 exit 0，`sha256sum` 均为上述 SHA-256；`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-verify.txt` 已同步；旧版 v0.6.111 包已备份到 `output/stable-132-delivery/backup-v131/`。未安装或卸载应用。
- 限制／未验证：
  - 正式稳定版指正式 Release 渠道（非 Debug／测试通道），不等于已完成真实邮箱／ColorOS 长期真机可靠性验证。
  - 两个竞态修复仅在 JVM 离线回归、Release 构建与 ART 冒烟中验证，未在真机安装、真实后台进程切换、系统杀进程／重启／断网重连场景验证，不能声称端到端真机通过；本轮不声称所有历史问题均已解决。
  - Gmail history 过期补偿仅查询最近最多 20 封 INBOX（`recentInboxAlerts(sinceMillis, max=20)`），更早的新邮件可能不单独通知；history 分页最多 10 页（每页 100 条），达到上限只推进到最后已处理条目；首次建立基线不补发历史邮件；Gmail 后台授权与 API 在国内可能需代理。
  - ColorOS 后台存活不能保证：前台服务（`specialUse`）、JobScheduler、自启动、电池优化、后台数据与通知权限均可能被系统限制或延迟；应用被强制停止后需下次启动或系统调度恢复。
  - `MailWatchService` 切换批次时最多等待旧任务 5 秒，新旧任务可能短暂重叠；JavaMail 阻塞调用的取消只在阻塞返回后检查；`MailAlertEngine` 内部仍有正常串行写入，不表示所有状态写入都经批次 token 校验。
  - 队列复用现有加密 `LocalVault`，已确认未新增 SQLite 表或修改现有 `entries` 表结构／数据库版本；真实邮箱 IMAP IDLE／重连、Gmail history／通知、后台写缓存与前台并发仍待真实环境验证。

## v0.6.113 设置交互与列表细节（正式稳定版）

- 版本：versionCode 132→133，versionName `0.6.112-sync-reliability`→`0.6.113-settings-interaction`；正式稳定版，版本名不带 debug／beta／rc。本次发布准备修改 `app/build.gradle.kts`（仅 versionCode／versionName 两行）、`README.md`（当前基线版本与本轮说明）、`HANDOFF.md`（当前源码状态与本章节）；交付同步阶段更新 `README.md` 验证状态、`HANDOFF.md` 本章节与 `output/` 交付记录，未改动应用源码。
- 本轮实现：
  - 加载更早邮件 footer（`MailControls.kt`、`MainActivity.kt`、`FolderView.kt`）：新增共享 `LoadOlderFooter`，收件箱与远程筛选列表底部入口改为卡片内居中的向下箭头 + 灰字「加载更早邮件」，最小高度 56dp、无胶囊底色、可点击角色与无障碍描述；footer 与最后一张邮件卡片衔接并保留底部圆角（`InboxLast`／`InboxSingle`）；加载中显示「正在读取…」，`enabled = !busy`／`enabled && !feed.loading` 时置灰并禁用点击，本地收件箱在选择模式下隐藏 footer，远程筛选列表按原条件显示。
  - 权限状态邮箱通知行（`PermissionStatusUi.kt`、`MainActivity.kt`）：「邮箱通知设置」由静态 `InfoRow` 改为 `PermissionRow`，与其它权限行状态对齐、带右侧箭头并可点击进入「我的邮箱」；`PermissionStatusPage` 新增 `onOpenMailboxes`、`isTop`、`accountNotifyKey`，从我的邮箱／账号设置返回或账户通知开关变化时重新查询，页面不在栈顶时不做状态查询 IO；底部提示改为「点击各项前往对应设置，返回后自动刷新状态」。
  - 账号设置乐观交互（`AccountSettingsOptimism.kt`、`AccountSettingsUi.kt`、`AccountStore.kt`、`MainActivity.kt`、`AccountSettingsOptimismCheck.kt`）：发件密送自己、自动缓存邮件正文、新邮件通知三开关点击后立即乐观显示；`SettingsPatch` 为 typed 单字段 patch（`AccountName`／`SenderNick`／`BccSelf`／`AutoCache`／`NotifyNewMail`／`SyncModeValue`），仅写对应偏好字段，不触碰凭据、身份、同步游标与未知字段；`AccountSettingsSaveRunner` 对每个账户按 FIFO 串行保存；`saveAccountSettingsPatch` 校验账户身份与代际（gen），失败时回滚该次乐观修改并提示；保存确认后通过快照 ack 与 `reconcile` 防止迟到的旧快照把已确认值闪回；同步频率、通知关闭等副作用依据当前持久配置判断后执行，同一 owner 的副作用使用局部互斥锁串行（不等同于全 App 同步，也不承诺严格恰好一次）。
  - 测试与脚本：新增 `AccountSettingsOptimismCheck.kt` 并接入 `check-mail.sh`，覆盖单字段 patch、即时显示、不同字段 FIFO、同开关快速切换、失败回滚、快照 ack 与 gen 校验等。
- 改动文件（本轮工作区源码，非本次发布准备新增）：`MailControls.kt`、`MainActivity.kt`、`FolderView.kt`、`PermissionStatusUi.kt`、`AccountSettingsOptimism.kt`、`AccountSettingsUi.kt`、`AccountStore.kt`、`app/src/check/AccountSettingsOptimismCheck.kt`、`check-mail.sh` 等；发布准备阶段只修改 `app/build.gradle.kts`、`README.md`、`HANDOFF.md`，交付同步阶段未再改动源码。
- 构建前验证（证据保存于 `output/load-older-footer-validation/` 与 `output/settings-interaction-validation/`）：
  - `output/load-older-footer-validation/`：`check-mail.sh` exit 0，`:app:compileReleaseKotlin` exit 0，`git diff --check` exit 0。
  - `output/settings-interaction-validation/`：`bash check-mail.sh` exit 0（输出含 `Account settings optimism: immediate UI, FIFO patch saves, rollback, snapshots, generations and cancellation OK`、`MailSyncCheck OK`、`MailReloadGate`、`MailMeta`、`MailAlertsCheck OK` 等）；`bash check-sync-storage.sh` exit 0（`MailQueueStoreCheck OK`）；Gradle `:app:compileReleaseKotlin` exit 0（`BUILD SUCCESSFUL in 1m 18s`，6 tasks: 1 executed, 5 up-to-date）；`git diff --check` exit 0；前后关键源码 SHA-256 一致，验证后未再改动源码。
  - 以上均为构建前验证，不等同于正式 Release 构建或真机验证。
- 正式 Release 构建与校验（证据保存于 `output/stable-133-build/`，交付证据保存于 `output/stable-133-delivery/`）：
  - `bash check-mail.sh`：exit 0（`02-check-mail.log`，含 `Account settings optimism: immediate UI, FIFO patch saves, rollback, snapshots, generations and cancellation OK`、`MailSyncCheck OK`、`MailReloadGate`、`MailMeta`、`MailAlertsCheck OK` 等）；`bash check-sync-storage.sh`：exit 0（`02-check-sync-storage.log`，`MailQueueStoreCheck OK`）。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0，`BUILD SUCCESSFUL in 1m 45s`（elapsed_seconds=107，47 actionable tasks: 17 executed, 30 up-to-date，含 `:app:lintVitalRelease`，`03-assembleRelease.log`）。
  - `apksigner` v3 签名校验：exit 0，`Verified using v3 scheme: true`，v1／v2／v3.1／v3.2／v4 为 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`（`05-apksigner-verify.log`、`05-signature-assertions.log`）。
  - QEMU `zipalign -c -P 16 4`：exit 0；`unzip -tq`：exit 0；`lib/arm64-v8a/libshixin.so` 存在：exit 0；`aapt2 dump badging`：exit 0，`package app.shixin.mail`、`versionCode=133`、`versionName=0.6.113-settings-interaction`、非 debuggable 断言全部通过（`05-zipalign.log`、`05-unzip-test.log`、`05-native-lib.log`、`05-badging-assertions.log`、`release-badging.txt`）。
  - ART 固定 10 项冒烟：`ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke` 全部 exit 0（`art/art-*.exit`、`art/art-*.log`）。ART 测试 `javac` 首次因测试 classpath 缺少 `kotlin-stdlib` 未通过，仅调整测试 classpath 后重新编译成功，未修改源码；随后 `javac`／D8／jar 退出码均为 0（`art/06-*.exit`、`06-javac.log` 仅有 `NavSmoke.java` unchecked 提示，不是功能缺陷）。
  - APK：`output/stable-133-build/Shixin-0.6.113-release.apk`，31490436 bytes，SHA-256 `184d925b58ed9ccf61bff33f7349242d89d4da7ee1f3a7ccbd33ef7a46ce18da`。
  - 交付同步（`output/stable-133-delivery/sync.log`、`records.log`）：临时文件写入后原子 `rename` 到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`；三份 APK `cmp` 均 exit 0，`sha256sum` 均为上述 SHA-256（31490436 bytes）；`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-verify.txt`（并另存 `release133-badging.txt`、`release133-verify.txt`）已同步；旧版 v0.6.112 包已从 `output/Shixin-release.apk` 备份到 `output/stable-133-delivery/backup-v132/Shixin-release-v132-output.apk`（交付前 Download 目录不存在旧包）。交付前后 133 个源码／构建清单文件 SHA-256 一致（`source-sha256-before-delivery.txt` 与 `source-sha256-after-delivery.txt`），`git diff --check` exit 0，README／HANDOFF 前后精确 diff 保存于 `output/stable-133-delivery/`。未安装或卸载应用。
- 限制／未验证：
  - 正式稳定版指正式 Release 渠道（非 Debug／测试通道），不等于已完成真实邮箱／ColorOS 长期后台验证。
  - 加载更早邮件 footer 的卡片衔接、圆角、灰字禁用态与「正在读取…」加载中文案（无动画）仅经离线编译与 ART 类检查，未在真机验证视觉、动画与导航真实点击；权限状态行跳转到我的邮箱及返回刷新、账号设置三开关的真机点击反馈／失败回滚／迟到快照防闪回均未在真机验证。
  - 真实邮箱（IMAP／Gmail）收发与通知、ColorOS 长期后台存活与权限行为仍未验证；本轮不声称所有历史问题均已解决。

## v0.6.114 加载更早指示器内联适配（正式稳定版）

- 版本：versionCode 133→134，versionName `0.6.113-settings-interaction`→`0.6.114-coui-loading`；正式稳定版，版本名不带 debug／beta／rc。发布准备仅修改 `app/build.gradle.kts`（仅 versionCode／versionName 两行）、`README.md` 与 `HANDOFF.md`；交付同步阶段更新 `README.md`、`HANDOFF.md` 与 `output/` 交付记录，未改应用源码。
- 本轮实现：
  - 内联适配 COUI-Kit v17.0.1 官方 `LoadingDialog.kt` 中的私有 `LoadingIndicator`（`CouiLoadOlderIndicator.kt`）：保留官方周期、缓动曲线、trim／旋转计算与 `drawArc` 绘制，抽取为可传入 `color`／`modifier` 的独立内联 Composable，不含弹窗外壳；仅在 `LoadOlderFooter` 加载中替换原向下箭头，尺寸 18dp，保留「正在读取…」文案、禁用点击与无障碍进度语义。不是直接调用 COUI 公开指示器 API；随包附带许可与来源 `app/src/main/assets/licenses/coui-load-older/`（`MPL-2.0.txt`、`NOTICE.txt`、`CouiLoadOlderIndicator.kt.txt`）。
  - 同范围分页状态与远程禁重复（`FolderView.kt`、`MailTabs.kt`、`MainActivity.kt`、`MailControls.kt`）：`FolderLoadState` 用请求序号与 `acceptReload`／`finish(expected)` 防止加载中重复发起、旧请求结束误清新状态，并区分首次加载与「加载更早」；`LocalOlderScope(slot, filter)` 限定本地分页加载态只作用于发起它的邮箱范围与筛选，避免切换范围后误显示或重复；远程筛选列表与本地收件箱 footer 只在对应 `olderLoading` 时显示指示器。
  - 失败取消与恢复：本地同步开始前由 `canStartLocalSync` 拦截忙碌重复发起；`finally`、中断同步与取消路径复位 `loadingOlder`／`olderScope`，失败后恢复可点击重试；`FolderFeed.fetch` 捕获分页异常并在 `finish(expected)` 复位加载态，旧结束回调不会清新请求的加载态。`MailTabsCheck` 补充分页状态与范围匹配断言。
- 构建前验证（记录于 `output/coui-footer-validation/`、`output/coui-footer-scope-validation/`、`output/coui-footer/check-mail.log`、`output/coui-footer-scope/check-mail.log`）：离线回归 `check-mail.sh` 含 `Mail tabs OK: ... footer loading transitions`，`:app:compileReleaseKotlin` exit 0，`git diff --check` exit 0；均为构建前记录，不替代正式 Release 构建与真机验证。
- 正式 Release 构建与校验（证据保存于 `output/stable-134-build/`，交付证据保存于 `output/stable-134-delivery/`）：
  - `bash check-mail.sh`：exit 0（`02-check-mail.log`）；`bash check-sync-storage.sh`：exit 0（`02-check-sync-storage.log`，`MailQueueStoreCheck OK`）。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0，`BUILD SUCCESSFUL in 2m 9s`（elapsed_seconds=130，47 actionable tasks: 19 executed, 28 up-to-date，含 `:app:lintVitalRelease`，`03-assembleRelease.log`）。
  - `apksigner` v3 签名校验：exit 0，`Verified using v3 scheme: true`，v1／v2／v3.1／v3.2／v4 为 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`（`05-apksigner-verify.log`、`05-signature-assertions.log`）。
  - QEMU `zipalign -c -P 16 4`：exit 0；`unzip -tq`：exit 0；`lib/arm64-v8a/libshixin.so` 存在：exit 0；`aapt2 dump badging`：exit 0，`package app.shixin.mail`、`versionCode=134`、`versionName=0.6.114-coui-loading`、非 debuggable 断言全部通过（`05-zipalign.log`、`05-unzip-test.log`、`05-native-lib.log`、`05-badging-assertions.exit`、`release-badging.txt`）。
  - 许可与 DEX：APK 内含 `assets/licenses/coui-load-older/MPL-2.0.txt`、`NOTICE.txt`、`CouiLoadOlderIndicator.kt.txt`（`05-license-entries.log`、`05-license-check.log`）；DEX 检查 `classes2.dex: Lapp/shixin/mail/CouiLoadOlderIndicatorKt; FOUND`（`05-dex-class.log`、`05-dex-class.exit`）。
  - ART 固定 10 项冒烟：`ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke` 全部 exit 0（`art/art-*.exit`、`art/art-*.log`）。ART 测试 `javac`：首次 javac 测试类路径不完整，调整测试 classpath 后通过，未改源码；随后 `javac`／D8／jar 退出码均为 0（`art/06-*.exit`，`06-javac.log` 仅有 `NavSmoke.java` unchecked 提示）。
  - APK：`output/stable-134-build/Shixin-0.6.114-release.apk`，31515296 bytes，SHA-256 `e0a832e3fe14d5aeb7a0f842a4186903b14b0ec03604a35b821960c2f5d9173a`。
  - 交付同步（`output/stable-134-delivery/sync.log`、`records.log`）：临时文件写入后原子 `rename` 到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`；三份 APK `cmp` 均 exit 0，`sha256sum` 均为上述 SHA-256（31515296 bytes）；`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-verify.txt`（并另存 `release134-badging.txt`、`release134-verify.txt`）已同步。旧版 v0.6.113 包已从 output 与 Download 分别备份到 `output/stable-134-delivery/backup-v133/Shixin-release-v133-output.apk`、`Shixin-release-v133-download.apk`（均为 31490436 bytes，SHA-256 `184d925b58ed9ccf61bff33f7349242d89d4da7ee1f3a7ccbd33ef7a46ce18da`）。构建前后 152 个源码／构建清单文件 SHA-256 一致（`01-source-sha256-before.txt` 与 `07-source-sha256-after.txt`），交付前后 150 个非文档源码／构建清单文件 SHA-256 一致（`source-sha256-before-delivery.txt` 与 `source-sha256-after-delivery.txt`），`git diff --check` exit 0，README／HANDOFF 前后精确 diff 保存于 `output/stable-134-delivery/`。未安装或卸载应用。
- 限制／未验证：
  - 正式稳定版指正式 Release 渠道（非 Debug／测试通道），不等于已完成真实邮箱／ColorOS 长期后台验证。
  - 指示器的视觉、动画、真机点击、分页与失败／取消恢复仅经离线回归、Release 构建与 ART 类检查，未在真机验证，不是端到端验证。
  - 真实邮箱（IMAP／Gmail）收发与通知、ColorOS 长期后台存活与权限行为仍未验证；本轮不声称所有历史问题均已解决。

## v0.6.115 上拉加载更早邮件（正式稳定版）

- 版本：versionCode 134→135，versionName `0.6.114-coui-loading`→`0.6.115-pull-up`；正式稳定版，版本名不带 debug／beta／rc。交付阶段仅更新 `README.md`、`HANDOFF.md` 与 `output/` 交付记录，未改应用源码、版本号、规范或测试。
- 本轮实现与改动文件：
  - 手势与门控（新增 `OlderPull.kt`，更新 `MailTabs.kt`）：到达列表底部后继续上拉，达到 64dp 阈值并在真实指针 `ACTION_UP` 松手时才加载下一页更早邮件，每次只加载一页，不是滚动触底自动无限加载；未达阈值、反向拖动或 `ACTION_CANCEL` 复位不加载。仅响应真实按下期间的垂直用户滚动，忽略横向滑动、惯性、滚轮／键盘及顶栏下拉刷新已拉出时的上拉；短列表（不可上下滚动）同样可上拉；加载中、选择模式、忙碌、列表未到底或范围／筛选不匹配时门控关闭。
  - 浮层与动效（`OlderPull.kt`、`MainActivity.kt`、`MailControls.kt`）：移除收件箱与远程筛选列表底部常驻 `LoadOlderFooter`，不显示底部常驻按钮；上拉时列表跟手上移，底部 52dp 浮层按 0.75 阻尼、最大 56dp 露出并以弹簧回弹，箭头在阈值处旋转 180°，文案依次为「上拉加载更早邮件」「松开加载更多」「正在读取…」「加载失败，上拉重试」「已全部加载」；加载中复用内联 COUI 旋转指示器并保留无障碍进度语义，失败／完成提示约 1.8 秒后自动收起；保留自定义无障碍操作「加载更早邮件」。
  - 取消、重试与多邮箱（`MainActivity.kt`、`MailTabs.kt`、`FolderView.kt`）：本地分页按 `LocalOlderScope(slot, filter)` 与请求 token 隔离，切换邮箱范围或筛选后旧结果不会串入；中断同步按 `Cancelled` 回到空闲且不显示失败，可再次上拉重试；失败显示「加载失败，上拉重试」；多邮箱下只要任一可见邮箱仍有更早邮件即可继续上拉，全部完成且有内容才显示「已全部加载」，未知／部分失败／首屏为空不误报完成。远程筛选 `FolderFeed` 用请求号防重复与丢弃迟到结果，按 `initialized` 与 `more` 区分继续／失败／完成。
  - 失败回调（`Accounts.kt`）：`Accounts.fetch` 增加可选参数 `onFailure: (() -> Unit)? = null`，同步跳过／账户变化／授权失败／网络异常时回调，供上拉失败态与重试提示使用；默认空值保持旧调用兼容。
  - 测试（`MailTabsCheck.kt`）：补充 64dp 阈值、反向拖动／取消、重复上拉、失败重试、无更多／全部加载完成、范围匹配、无障碍门控与多邮箱完成判断断言。
- 正式 Release 构建与校验（构建证据 `output/stable-135-build/`，交付证据 `output/stable-135-delivery/`）：
  - 离线回归：`bash check-mail.sh` exit 0（`02-check-mail.log`，含 `Mail tabs OK: ... pull-up older transitions`）；`bash check-sync-storage.sh` exit 0（`02-check-sync-storage.log`，`MailQueueStoreCheck OK`）。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0，`BUILD SUCCESSFUL in 3m 39s`（2026-12-23T01:50:41Z→01:54:21Z，47 actionable tasks: 17 executed, 30 up-to-date，含 `:app:lintVitalRelease`，`03-assembleRelease.log`、`03-assembleRelease.exit`）。
  - `apksigner` v3 签名校验：exit 0，`Verified using v3 scheme: true`，v1／v2／v3.1／v3.2／v4 为 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（`05-apksigner-verify.log`、`05-signature-assertions.exit`）。
  - QEMU `zipalign -c -P 16 4`：exit 0；`unzip -tq`：exit 0；`lib/arm64-v8a/libshixin.so` 存在：exit 0；`aapt2 dump badging`：exit 0，`package app.shixin.mail`、`versionCode=135`、`versionName=0.6.115-pull-up`、不出现 `application-debuggable`（`05-zipalign.exit`、`05-unzip-test.exit`、`05-native-lib.exit`、`05-badging-assertions.exit`、`release-badging.txt`）。
  - 许可与 DEX：APK 内含 `assets/licenses/coui-load-older/MPL-2.0.txt`、`NOTICE.txt`、`CouiLoadOlderIndicator.kt.txt`（`05-license-entries.log`、`05-license-check.exit`）；DEX 检查 `classes2.dex` 中 `Lapp/shixin/mail/OlderPullController;`、`Lapp/shixin/mail/OlderPullKt;`、`Lapp/shixin/mail/CouiLoadOlderIndicatorKt;` 均 FOUND（`05-dex-class.log`、`05-dex-class.exit`）。
  - ART 固定 10 项冒烟：`ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke` 全部 exit 0；额外 `PullOlderSmoke` 合成控制器测试 exit 0（`ART: synthetic pull-up below-threshold, reverse cancel, release-once, failure retry and no-more transitions OK`）；共 11 项均见 `art/art-*.exit`、`art/art-*.log`。ART 测试 `javac`／D8／jar 退出码均为 0（`art/06-*.exit`，`06-javac.log` 仅有 `NavSmoke.java` unchecked 提示）。
  - APK：`output/stable-135-build/Shixin-0.6.115-release.apk`，31564448 bytes，SHA-256 `78ce88f4c7e618c3623d3d9c4f9b548239b2bba7903e50013a07beeb491fe589`。
  - 交付同步（`output/stable-135-delivery/`）：临时文件写入后原子 `rename` 到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`；三份 APK `cmp` 均 exit 0，`sha256sum` 均为上述 SHA-256（31564448 bytes）；`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-verify.txt` 已同步。旧版 v0.6.114 包已分别备份到 `output/stable-135-delivery/backup-v134/Shixin-release-v134-output.apk` 与 `Shixin-release-v134-download.apk`（均为 31515296 bytes，SHA-256 `e0a832e3fe14d5aeb7a0f842a4186903b14b0ec03604a35b821960c2f5d9173a`）。交付前后 3023 个源码／构建清单文件 SHA-256 一致（`source-sha256-before-delivery.txt` 与 `source-sha256-after-delivery.txt`），`git diff --check` exit 0，README／HANDOFF 前后精确 diff 保存于 `output/stable-135-delivery/`。未安装或卸载应用，未提交／tag／push／GitHub 发布。
- 限制／未验证：
  - 正式稳定版指正式 Release 渠道（非 Debug／测试通道），不等于已完成真实邮箱／ColorOS 长期后台验证。
  - 上拉手势、浮层视觉与动画、短列表上拉、失败／取消恢复仅经离线回归、正式 Release 构建与 ART 合成控制器测试验证，未在真机实际触摸或视觉确认；合成测试不等于端到端。
  - 上拉手势与下拉刷新、顶栏折叠、LazyColumn 嵌套滚动在真机上的优先级与观感未验证；短列表上拉与顶栏折叠并存未真机验证；多邮箱部分失败会整体提示失败；远程筛选完成态依赖 `initialized`；移除底部常驻入口后无手势用户依赖无障碍自定义操作；真实邮箱（IMAP／Gmail）分页收发与通知、ColorOS 长期后台仍未验证。

## v0.6.116 列表内嵌上拉提示（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 135 → 136，versionName `0.6.115-pull-up` → `0.6.116-inline-footer`。
- 原因：原提示依靠独立屏底浮层，不拖动时看不到入口；拉动过程中列表让出的空间不足时，文字可能覆盖邮件。
- 改动：`MainActivity.kt`、`FolderView.kt`、`OlderPull.kt`、`MailTabs.kt` 共用列表末尾的内嵌页脚。提示行最小 48dp，承接末组卡片底部圆角，本地草稿独立。拖动只利用末尾 16dp 间距伸展，松手即回弹，不改变列表滚动范围。保留 64dp 阈值、反向撤销、一次一页、无障碍操作及原下拉刷新；加载、重试和完成提示在页脚内切换。
- 回归：`MailTabsCheck.kt` 增补可见条件、文案状态、卡片圆角与伸展边界断言。`:app:compileReleaseKotlin`、`bash check-mail.sh`、`bash check-sync-storage.sh` 均 exit 0。
- 正式构建：`.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` 含 `lintVitalRelease`，exit 0（9m 38s）。构建与检查日志在 `output/stable-136-build/`，`07-exits.txt` 中的 32 项退出码均为 0。
- 签名与内容：按 `BUILD.md` 签名，`apksigner verify --verbose --print-certs` 通过，v3 true，v1/v2/v4 false，唯一证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`。`zipalign -c -P 16 4`、`unzip -tq`、ARM64 `libshixin.so` 和 `aapt2 dump badging` 校验通过；包名 `app.shixin.mail`、136／`0.6.116-inline-footer`、非 debuggable。三项 COUI 许可及源码资产与源文件一致；`classes2.dex` 中存在 `OlderPullKt.OlderPullFooter` 方法，全部 DEX 均未检出旧 `OlderPullOverlay`。
- Android ART：用签名包和合成数据执行固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，另执行 `PullOlderSmoke`（阈值、反向取消、松手一次、失败重试、无更多）与 `InlineFooterSmoke`（可见条件、五种文案、单行及多行圆角、不同密度下的伸展范围），12 项均 exit 0。附加测试源码及各项日志在 `output/stable-136-build/art/`。
- 交付：两处旧包分别备份到 `output/stable-136-delivery/backup-v135/` 的 `Shixin-release-v135-output.apk` 与 `Shixin-release-v135-download.apk`。新旧包均为 31564448 bytes，但旧包 SHA-256 为 `78ce88f4c7e618c3623d3d9c4f9b548239b2bba7903e50013a07beeb491fe589`，新包为 `a23bd30085c1865eb8448c27abd4ec22fc5cefb59d7e3e3febca3c2f1e380b23`。通过同目录临时文件重命名同步至 `output/Shixin-release.apk` 和 `/storage/emulated/0/Download/Shixin-release.apk`。原签名包与两份交付包逐对 `cmp`、三份哈希及 `sha256sum -c output/release-SHA256SUMS` 均通过；验签及包信息已同步，见 `output/stable-136-delivery/sync.log`。
- 限制：未安装应用，未做界面、手势、短列表回弹、字体放大、TalkBack 或真实邮箱分页的端到端验证；合成测试不代表实际渲染与触摸结果。

## v0.6.117 邮件列表底部间距（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 136 → 137，versionName `0.6.116-inline-footer` → `0.6.117-bottom-spacing`。
- 原因：底部导航栏仅通过位移滑出屏幕，Scaffold 仍按完整栏高为邮件列表预留空间。
- 改动：`MainActivity.kt`、`MailTabs.kt`、`OlderPull.kt` 仅在普通邮件页自动隐藏动画完成、手指抬起、滚动和上拉回弹结束后释放底栏占位。Scaffold 回退到系统安全区；内嵌页脚或末尾占位二选一，额外间距为 8dp。导航栏重显时恢复实际测量栏高和原 16dp 间距。多选不释放操作栏占位，短列表不吸底。
- 回归：`MailTabsCheck.kt` 增补底栏释放条件、间距与上拉伸展边界断言。改版号前 `bash check-mail.sh` 和 `:app:compileReleaseKotlin` 均 exit 0，日志见 `output/gap137-dev/`、`output/gap137-compile/`。改版号后 `bash check-mail.sh` 和 `bash check-sync-storage.sh` 均 exit 0。
- 正式构建：`.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` 含 `lintVitalRelease`，exit 0（1m 30s）。`output/stable-137-build/07-exits.txt` 与 33 个退出码文件一致，均为 0。
- 校验：按 `BUILD.md` 完成签名。`apksigner verify --verbose --print-certs` 通过，v3 true，v1/v2/v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`。`zipalign -c -P 16 4`、`unzip -tq`、ARM64 `libshixin.so` 和 `aapt2 dump badging` 均通过，包名 `app.shixin.mail`，版本 `137 / 0.6.117-bottom-spacing`，非 debuggable。三份 COUI 资产与源码一致，`classes2.dex` 包含 `MailBottomSpace` 和内嵌 `OlderPullFooter`，无旧浮层。
- ART 合成测试：签名 APK 上执行固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，以及 `PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`，共 13 项均 exit 0。新增用例覆盖 16 种隐藏资格组合、动画与手势状态、回弹后释放、恢复条件和 8dp/16dp 伸展边界，见 `output/stable-137-build/art/`。
- 交付：两份 v136 旧包分别备份为 `output/stable-137-delivery/backup-v136/Shixin-release-v136-output.apk`、`Shixin-release-v136-download.apk`，SHA-256 均为 `a23bd30085c1865eb8448c27abd4ec22fc5cefb59d7e3e3febca3c2f1e380b23`。经同目录临时文件复核和重命名，正式签名包、项目交付包、手机 Download 包逐对 `cmp` 一致，大小 31580832 bytes，SHA-256 `b2e0b6fc0f72d2548e5758f0f9dd6b3182adbdddbf8e291ee132b7b4d7590c5d`。`sha256sum -c output/release-SHA256SUMS` 通过，见 `output/stable-137-delivery/sync.log`。
- 限制：未安装或卸载应用；未实测真机视觉与系统安全区、底栏隐藏与唤回、临界一屏、横屏、键盘及上拉手势，未访问真实邮箱。合成测试不代表实际渲染或触摸结果。

## v0.6.118 VIP 联系人（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 137 → 138，versionName `0.6.117-bottom-spacing` → `0.6.118-vip-contacts`。发布准备阶段仅修改 `app/build.gradle.kts`（仅版本两行）、`README.md`、`HANDOFF.md`，准备与离线回归记录在 `output/vip-138-prep/`；工作区既有未提交源码改动全部保留。
- 功能与改动文件（均为已有工作区源码，非本轮发布准备新增）：
  - 本地联系人簿（`MailContacts.kt`、`ContactStore.kt`）：纯逻辑 CRUD 与校验，姓名／公司／电话／备注及最多 20 个邮箱；首个邮箱为默认写信地址；禁止联系人内重复邮箱、跨联系人占用邮箱、非法／控制字符；同一联系人的多个邮箱互为别名，合法单地址 From 按小写邮箱解析到同一联系人；近期发件人去重、排除本机地址与无效头、合并保存姓名并支持隐藏；独立加密 `LocalVault` 行（owner `local-contacts`、kind `contact_book`、ref `book`，上限 900000 字节）原子保存，数据损坏或版本不支持时报错并保留旧数据；拼音转写与首字母索引。
  - 联系人页面与详情（`ContactsUi.kt`、`ContactDetailUi.kt`、`ContactEditUi.kt`、`ContactIcons.kt`）：分「VIP 联系人」「最近联系」（默认 5 人，可展开全部／收起／隐藏）、按首字母分组的「全部联系人」；搜索姓名／邮箱／公司／备注／拼音全拼与首字母；新建、编辑、设为默认邮箱、增删邮箱、追加到已有联系人、删除联系人（不删邮件）与确认；皇冠设为／取消 VIP；详情列出本地收件箱关联邮件（匹配全部别名、去重、按时间倒序，先显示 3 封可展开，点击打开阅读器），并逐邮箱写信／复制。
  - 收件箱／阅读器／文件夹联动（`MainActivity.kt`、`InboxRows.kt`、`MailTabs.kt`、`FolderView.kt`、`SettingsControls.kt`）：筛选菜单新增「VIP邮件」，仅匹配合法单地址发件人（含已保存别名）对应的 VIP 联系人；阅读器、邮件预览与文件夹详情仅对合法单地址且非本机的发件人（已发送／草稿为对手方）提供联系人详情跳转，展示保存姓名与 VIP 皇冠；阅读器打开时冻结 VIP 范围，避免取消 VIP 后阅读页收缩自动关闭；撰写联想（`Outbox.kt`、`RecipientUi.kt`、`ComposeMail.kt`）按 VIP 已保存联系人 > 其他已保存联系人 > 近期联系人排序、小写去重、过滤隐藏的近期地址，匹配姓名／邮箱／拼音全称与首字母，支持「搜索多选」一次添加多个地址，只插入邮箱地址，保存联系人芯片显示姓名与 VIP 皇冠。
- 范围边界：不提供独立联系人通知，不向邮件服务器全量同步或上传联系人，不读取系统通讯录；全部仅基于本地缓存邮件与本地联系人簿。
- 回归（记录于 `output/vip-138-prep/`）：改前副本在 `before/`（`app/build.gradle.kts`、`README.md`、`HANDOFF.md`）；`bash check-mail.sh` exit 0（`check-mail.log`、`check-mail.exit`，含 `Contacts: local VIP CRUD, labels, aliases, normalization, hiding, injection, vault reload/corruption checks OK`、`Outbox 40 checks OK (local only)`、`Inbox: 47 checks OK`、`Mail tabs OK` 等）；`git diff --check` exit 0（`git-diff-check.log`、`git-diff-check.exit`）。以上仅为构建前离线回归（合成数据，不访问真实邮箱），不等同于正式 Release 构建、签名、ART 冒烟或真机验证。
- 正式构建：`.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` 含 `lintVitalRelease`，exit 0（2m 40s）。`output/vip-138-build/07-exits.txt` 中 javac/D8/jar 与 14 项 ART 退出码，以及构建、签名与校验退出码均为 0。
- 校验：按 `BUILD.md` 完成签名。`apksigner verify --verbose --print-certs` 通过，v3 true，v1/v2/v4 false，唯一证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`；`zipalign -c -P 16 4`、`unzip -tq`、ARM64 `libshixin.so`（仅 `lib/arm64-v8a/libshixin.so`）和 `aapt2 dump badging` 均通过；包名 `app.shixin.mail`，版本 `138 / 0.6.118-vip-contacts`，非 debuggable；`assertions.log` 全部 PASS。验签记录见 `output/release-138-verify.txt`，完整日志在 `output/vip-138-build/`。
- ART 合成测试：签名 APK 上执行全部 14 项——固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，以及 `PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`、`VipContactsSmoke`——全部 exit 0。新增 `VipContactsSmoke` 覆盖新联系人 UI／Store 类在 ART 加载、Android ICU 拼音转写、多邮箱别名解析与非法多地址／头注入拒绝、VIP 筛选及撰写联想排序去重隐藏，初次因合成夹具问题修正后通过；源码与日志见 `output/vip-138-build/art/`。
- 交付：两份 v0.6.117 旧包分别备份为 `output/vip-138-delivery/backup-v137/Shixin-release-v137-output.apk`、`Shixin-release-v137-download.apk`，SHA-256 均为 `b2e0b6fc0f72d2548e5758f0f9dd6b3182adbdddbf8e291ee132b7b4d7590c5d`。经同目录临时文件复核和重命名，正式签名包、项目交付包、手机 Download 包逐对 `cmp` 一致，大小 31924896 bytes，SHA-256 `4968d71d1f8ec0b42a1d9799fd4e1534ea99d566960826143fabac55abbe02ff`。`sha256sum -c output/release-SHA256SUMS` 通过，见 `output/vip-138-delivery/sync.log`。
- 限制：未安装或卸载应用；未实测真机 UI 与联系人页布局／折叠与索引、拼音 ICU 转写、编辑输入与输入法、确认框与返回栈、阅读器／文件夹／预览点击跳转、VIP 收件箱筛选、撰写联想与搜索多选、Android Keystore 下联系人加解密读写及升级兼容性；真实邮件头复杂格式下的别名解析兼容性未全面验证；未访问真实邮箱。合成测试不代表实际渲染或触摸操作结果。

## v0.6.119 联系人 Dialog 返回崩溃修复（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 138 → 139，versionName `0.6.118-vip-contacts` → `0.6.119-contact-dialog-fix`。版本与文档准备阶段的改前副本及 diff 留存于 `output/fix139-prep/`；工作区既有未提交源码改动全部保留；交付阶段仅同步交付文件、校验文件与本记录，未安装、卸载或推送。
- 问题与证据：API 37 上 v0.6.118 的联系人 Dialog 实际崩溃（打开联系人详情 3 次、新建联系人 1 次），堆栈 `RoundBack` → `TopAppBarButton`，原因为 Dialog 内缺少 COUI 顶栏背景源。v0.6.118 的离线回归与 ART 合成测试（含 `VipContactsSmoke`）未实际渲染 Compose UI，未能暴露该组合崩溃。
- 实际修复文件与改动（3 处独立返回）：
  - `app/src/main/kotlin/app/shixin/mail/SettingsControls.kt`：新增独立 `StandaloneRoundBack(back)`，使用 48dp `Box` + `couiButtonFeedback` + `clickable`（`Role.Button`、无障碍描述「返回」）和返回图标，不依赖 COUI 顶栏背景源；`RoundBack` 保留 API 34+ 的 `TopAppBarButton` 分支供真实顶栏路径使用，低版本 fallback 改为调用 `StandaloneRoundBack`。
  - `app/src/main/kotlin/app/shixin/mail/ContactDetailUi.kt`：`ContactDetailPage`（联系人详情）与 `ContactPickerPage`（追加到已有联系人）两处返回按钮改为 `StandaloneRoundBack`。
  - `app/src/main/kotlin/app/shixin/mail/ContactEditUi.kt`：`ContactEditPage`（新建／编辑联系人）返回按钮改为 `StandaloneRoundBack`（保留保存中禁用返回）。
  - `check-mail.sh` 接入 `app/src/check/ContactDialogCheck.sh`（新增源码回归守卫：检查 3 处独立返回、`StandaloneRoundBack` 不依赖 `TopAppBarButton`／`RoundBack`／`TopIconAction`，真实 `RoundBack` 保留 COUI 分支与 fallback）。本轮未改动其他页面或其他返回入口；其他在 Dialog 或缺少 COUI 顶栏背景源的容器内复用 `RoundBack`／`TopAppBarButton` 的位置仍待排查。
- 离线回归与负对照（证据在 `output/fix139-prep/`、`output/fix139-review/`）：`bash check-mail.sh` exit 0（`check-mail.exit`、`check-mail.log`，含 `Contact dialog check OK: 3 contact dialog pages use StandaloneRoundBack; real RoundBack keeps COUI TopAppBarButton branch with standalone fallback` 及既有 Contacts／MailTabs／Inbox／Translation／AI 等回归）；正对照当前树 exit 0；负对照 138 源码备份 exit 1，单点变异（详情／追加／编辑任一处仍用 RoundBack、StandaloneRoundBack 依赖 TopAppBarButton、RoundBack 丢失 COUI 分支或 fallback）6 项均 exit 1 expected=1，空白容忍布局变体 exit 0 expected=0，旧调用点配新 `SettingsControls` 负对照 exit 1（`static-regression.log`、`tightened-check.log`、`negative-callsite.log`）；`git diff --check` exit 0（`output/fix139-review/git-diff-check.log`）。
- 正式 Release 构建：`.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`，exit 0，`BUILD SUCCESSFUL in 2m 3s`（47 actionable tasks: 16 executed, 31 up-to-date，含 `:app:lintVitalRelease`；`output/fix139-build/03-assembleRelease.log`、`03-assembleRelease.exit`）。
- 签名、完整性与 badging 校验（`output/fix139-build/`）：`apksigner verify --verbose --print-certs` exit 0，唯一签名者，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`；`zipalign -c -P 16 4`、`unzip -tq`、`lib/arm64-v8a/libshixin.so` 存在、`aapt2 dump badging` 均 exit 0；包名 `app.shixin.mail`，版本 `139 / 0.6.119-contact-dialog-fix`，非 debuggable；`06-assertions.log` 为 `ALL_ASSERTIONS_PASS`，且构建／签名／校验前后 160 个非构建源码文件 SHA-256 一致（`07-source-unchanged.exit`、`07-source-nobuild-cmp.exit`）。验签记录见 `output/release-139-verify.txt`。
- ART 合成冒烟（签名 APK 上执行全部 14 项，源码与 138 相同、复用 `test.jar`，见 `output/fix139-build/art/`）：固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，以及 `PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`、`VipContactsSmoke`，全部 exit 0（`art/07-exits.txt`、`art-*.exit`／`art-*.log`）。ART 冒烟不执行 Compose 组合／布局／绘制。
- v0.6.118 与 v0.6.119 DEX 调用图对照（`output/fix139-render/`）：
  - 138 原包（`output/vip-138-build/Shixin-0.6.118-release.apk`，SHA-256 `4968d71d1f8ec0b42a1d9799fd4e1534ea99d566960826143fabac55abbe02ff`）：3 个 DEX，`class_defs=21744`、`defined_methods=137464`、`code_items=133116`、解码 `invoke` 指令 502495 条；`ContactDetailPage`、`ContactPickerPage`、`ContactEditPage` 三根均直接 `invoke-static` → `SettingsControlsKt.RoundBack` → `TopAppBarButtonKt.TopAppBarButton-3csKH6Y`，`ContactOverlay` 经 lambda 亦可达；`--expect-buggy` exit 0，`--expect-clean` exit 1（`138-report.json`、`138-expect-buggy.log`、`138-expect-clean.log`）；SDK `dexdump -d` 交叉核对偏移 `0x0418`、`0x027f`、`0x02d8` 与 `RoundBack` 内 `0x0068`（`dexdump-crosscheck.txt`）。
  - 139 新包（`output/fix139-build/Shixin-0.6.119-release.apk`，SHA-256 `d7e644afdada6b7130d0af037d9c4e0947480c14658083c86c05c16cc98c55ae`）：3 个 DEX，`class_defs=21745`、`defined_methods=137468`、`code_items=133120`、解码 `invoke` 指令 502514 条；三根均直接 `invoke-static` → `SettingsControlsKt.StandaloneRoundBack`（各 1 次），`TopAppBarButton` 0 次，未调用 `RoundBack`；`ContactOverlay` 可达 `TopAppBarButton` 为 false；`--expect-clean` exit 0（`139-report.json`、`139-expect-clean.log`）；独立 `dexdump -d` 交叉核对 `0x0418`、`0x027f`、`0x02d8` 指向 `StandaloneRoundBack`（`139-crosscheck.txt`）；原 `RoundBack` 的顶栏 `TopAppBarButton` 分支仍保留（`dexdump-crosscheck.txt`）。
- 交付（`output/fix139-delivery/sync.log`）：两份 v0.6.118 旧包分别备份为 `output/fix139-delivery/backup-v138/Shixin-release-v138-output.apk`、`Shixin-release-v138-download.apk`，SHA-256 均为 `4968d71d1f8ec0b42a1d9799fd4e1534ea99d566960826143fabac55abbe02ff`（备份前后 `cmp` 一致）。经同目录临时文件复核（`cmp` 与 sha256 通过）和重命名同步到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`；正式源包、项目交付包、手机 Download 包逐对 `cmp` exit 0，三份均为 31924896 bytes、SHA-256 `d7e644afdada6b7130d0af037d9c4e0947480c14658083c86c05c16cc98c55ae`，并使用新包时间。`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` 通过；`output/release-badging.txt` 与源构建 badging `cmp` 一致；`output/release-139-verify.txt` 与源构建验签日志一致。文档改动 diff 留存于 `output/fix139-delivery/docs.diff`，`git diff --check` exit 0。
- 限制／未验证：未安装或卸载应用；未执行真实 Compose 渲染或真机验证，联系人 Dialog 修复仅经源码回归、DEX 调用图与正式构建／签名／ART 合成冒烟确认，不声称实际渲染或运行时不会因其他原因抛异常；未实测联系人页布局／折叠与索引、拼音 ICU 转写、编辑输入与输入法、确认框与返回栈、阅读器／文件夹／预览点击跳转、VIP 收件箱筛选、撰写联想与搜索多选、Android Keystore 下联系人加解密读写及升级兼容性；真实邮件头复杂格式下的别名解析兼容性未全面验证；未访问真实邮箱。合成测试不代表实际渲染或触摸操作结果。

## v0.6.120 联系人首页改版（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 139 → 140，versionName `0.6.119-contact-dialog-fix` → `0.6.120-contact-home`；正式稳定版。准备阶段改前副本与 diff 留存于 `output/home140-prep/`；交付阶段备份、同步与文档记录位于 `output/home140-delivery/`；工作区既有未提交源码改动全部保留。交付阶段仅更新 `README.md`、`HANDOFF.md`、APK 同步与交付证明文件，未改动应用源码、签名材料或构建配置，未安装、卸载、联网或推送。
- 本轮实现与合并范围：
  - 联系人首页（`ContactHomeRules.kt`、`ContactsUi.kt`、`RecentSendersUi.kt`）：首页按「VIP 联系人 → 已保存联系人 → 近期发件人」顺序分区展示；近期发件人默认显示 3 条，可进入二级页（Dialog）查看全部并隐藏单个近期发件人；联系人与近期发件人数量未达 8 人阈值时不按字母分组，达到阈值后按首字母分组；本地部分为 `noreply`／`no-reply`／`donotreply`（含分隔符与 `+` 标签）的发件人仅在行内显示「通知」标记，`notify`／`notifications` 等普通词与域名不标记，且不据此自动隐藏或删除联系人与邮件；首页与近期发件人二级页按各自数据来源范围维护索引，旧范围结果不会带入，拼音转写与索引在 `Dispatchers.Default` 后台线程计算并共享 `ContactPinyinCache`、支持协作式取消，组合期只读缓存占位，不在主线程执行 ICU 拼音转写。用户示意图中的示例姓名、邮箱、公司、电话、备注与邮件仅作视觉参考，未写入产品代码、真实数据或本文档正文；联系人数据仍仅来自本地联系人簿与本地收件箱缓存。
  - 上一轮未交付 polish 合并：详情页移除原有四个大按钮与多余提示，改为轻量图标操作（逐邮箱写信／复制），复制成功「已复制到剪贴板」或失败「复制失败，请手动选择邮箱」在 Dialog 本层以 Toast 提示；点击皇冠静默切换 VIP 并保存，仅保存失败时提示；编辑页采用紧凑字段、备注三行输入，默认邮箱可删除并由其余邮箱按顺序顺延，底部固定保存按钮。保留 v0.6.119 联系人 Dialog 返回崩溃修复（`StandaloneRoundBack`），未回退。
  - 主要相关文件：`app/src/main/kotlin/app/shixin/mail/ContactHomeRules.kt`（新建）、`ContactsUi.kt`、`RecentSendersUi.kt`（新建）、`ContactDetailUi.kt`、`ContactEditUi.kt`、`ContactEditRules.kt`、`MailContacts.kt`、`ContactIcons.kt`、`SettingsControls.kt`、`check-mail.sh`、`app/src/check/ContactHomeCheck.kt`（新建）、`app/src/check/ContactPolishCheck.sh`（新建）；`ContactHomeCheck.kt` 与 `ContactPolishCheck.sh` 已接入 `check-mail.sh`。
- 离线回归与编译（记录于 `output/home140-review/bgfix/`、`output/home140-review/`）：`bash check-mail.sh` exit 0（`check-mail.log`／`check-mail.exit`，含 Contact dialog check、Contact polish check、`ContactHome: section order VIP -> saved(by person, incl VIP) -> recent(by normalized address); 3-row home + full secondary list OK`、`ContactHome: hidden filter, same-name distinct addresses, notification local-part classification, small/large index threshold, errors and VIP toggle OK` 及 Contacts／MailTabs／Inbox／Translation／AI 等既有回归）；Gradle `:app:compileReleaseKotlin` exit 0（`compileReleaseKotlin.log`，`BUILD SUCCESSFUL in 44s`，仅既有编译警告）；`git diff --check` exit 0；负对照按预期拦截（`output/home140-review/logs/negative-summary.log`：`static_mutation_exit=1`、`recent_limit_mutation_exit=1`）。以上仅为离线／构建前验证，不等同于正式 Release 构建或真机验证；本轮未单独重跑 `check-sync-storage.sh`，不宣称其结果。
- 正式 Release 构建、Lint 与校验（`output/home140-build/`）：
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0，`BUILD SUCCESSFUL in 1m 35s`（47 actionable tasks: 17 executed, 30 up-to-date，含 `:app:lintVitalRelease`；`build.log`、`build.exit`、`build-timing.log`）；`sign.exit`、`verify.exit`、`sha256-check.exit`、`zipalign.exit`、`unzip-test.exit`、`arm64-lib.exit`、`badging.exit` 均为 0。`source-manifest.diff` 为空，`before.sha256` 与 `after.sha256` 比对一致（构建前后源码未变）。
  - `apksigner verify --verbose --print-certs`：exit 0，唯一签名者，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（`verify.txt`，同步为 `output/release-140-verify.txt`）。
  - `zipalign -c -P 16 4` exit 0；`unzip -tq` exit 0；`lib/arm64-v8a/libshixin.so` 存在；`aapt2 dump badging` exit 0，包名 `app.shixin.mail`，`versionCode=140`，`versionName=0.6.120-contact-home`，不出现 `application-debuggable`（`badging.txt`，同步为 `output/release-badging.txt`）。
  - APK：`output/home140-build/Shixin-0.6.120-release.apk`，31990432 bytes，SHA-256 `5e00d3fea3d075bd93795323cfbabe2795ef0fc3e8039c098026b0099b8fc5e8`（`SHA256SUMS` 与 `sha256sum` 复核一致）。
- DEX 调用图与 15 项 ART 合成冒烟（汇总 `output/home140-tests/140-validation-summary.txt`，明细见同目录）：
  - 输入与 Linux 检查：`test.jar` SHA-256 `32c461b210c462bee3040651b932fbb9e6e79ee3696a0d2f46be9a80b99b57f1`（27905 bytes；`javac --release 11` major=55，D8 `--min-api 31`，仅 `classes.dex`，25 个顶层 smoke 类，无 `Lapp/shixin/mail` 应用类遮蔽）；`check_apk_inputs.py` PASS（APK 含 `classes.dex`、`classes2.dex`、`classes3.dex` 与 ELF64 LE AArch64 的 `lib/arm64-v8a/libshixin.so`）。
  - `verify_render_callgraph.py --expect-clean` exit 0：3 个 DEX，`class_defs=21810`、`defined_methods=137787`、`code_items=133439`、`decoded_invokes=504398`；`detail`／`append`／`edit`／`ContactOverlay`／`RecentSendersDialog` 五条路径均为 `RoundBack=False`、`TopAppBarButton=False`（0 命中）、`StandaloneRoundBack=True`，其中 `RecentSendersDialog` 经 `RecentSendersDialog$$ExternalSyntheticLambda3` → `RecentSendersDialog$lambda$13` → `SettingsControlsKt.StandaloneRoundBack`，确认原页面与新弹层均无 `TopAppBarButton` 链。138 负对照（`output/vip-138-build/Shixin-0.6.118-release.apk`，SHA-256 `4968d71d1f8ec0b42a1d9799fd4e1534ea99d566960826143fabac55abbe02ff`）：`--expect-buggy` exit 0，`--expect-clean` exit 1，`--expect-clean --allow-missing-recent` exit 1。
  - ART 合成冒烟（Android identity=user，uid 10540）实际执行 15 项：`ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`、`PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`、`VipContactsSmoke`、`Home140Smoke`，全部 exit 0（`art-exits.txt`、`art-run-summary.txt`、`art-*.log`／`.exit`）。`Home140Smoke` 仅覆盖合成规则（首页近期 3 条、分区顺序、VIP／已保存地址计数、通知保守分类、编辑默认邮箱回退／空白守卫／稳定 id／非空保存）与新 UI 类加载，日志明确注明不执行 Compose 组合／布局／绘制。
  - ART 执行环境差异：首次以可写源 APK（Android 模式 0600）运行时 15 项均 exit 134，logcat 为 `SecurityException: Writable dex file ... is not allowed`，测试 main 未执行（归档 `first-failure-writable-apk/`，含 `CAUSE.txt`）；随后使用与源 APK 同 SHA-256、字节一致（`cmp` 相同）且权限 0444 的只读副本重新运行，15 项全部 exit 0。该失败是 ART 拒绝可写 dex 的测试文件权限限制，不是产品 bug；首次失败不计作通过也不计作功能失败。
- 交付同步（`output/home140-delivery/sync.log`、`records.log`）：两份 v0.6.119 旧包分别备份为 `output/home140-delivery/backup-v139/Shixin-release-v139-output.apk`、`Shixin-release-v139-download.apk`（均 31924896 bytes，SHA-256 `d7e644afdada6b7130d0af037d9c4e0947480c14658083c86c05c16cc98c55ae`，备份前后 `cmp` 一致）；旧 `release-SHA256SUMS`、`release-badging.txt` 以及改前 `README.md`、`HANDOFF.md` 留存于 `before/` 与 `backup-v139/`。经同目录临时副本 `cmp` 复核后原子重命名同步到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`；源包、项目交付包、手机 Download 包逐对 `cmp` exit 0，三份均 31990432 bytes、SHA-256 `5e00d3fea3d075bd93795323cfbabe2795ef0fc3e8039c098026b0099b8fc5e8`，mtime 统一为新包时间 `2026-12-23 14:42:03.932680976 +0000`（Download 模式 660 / owner 10306:1023）。`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-140-verify.txt` 与源构建记录 `cmp` 一致；文档改动 diff 留存 `output/home140-delivery/docs.diff`，`git diff --check` exit 0。未安装、卸载、联网、上传或推送。
- 限制／未验证：未执行真机实际 Compose 渲染、触摸、输入法、Android Keystore 联系人加解密读写及升级兼容性验证；用户示意图不是真机渲染，ART 类加载与合成规则检查也不代表实际渲染或真机交互；DEX 调用图仅确认当前联系人相关页面／Dialog／新弹层无 `TopAppBarButton` 链，不保证其他历史路径或运行期不会因其他原因抛异常；本轮未单独重跑 `check-sync-storage.sh`；未访问真实邮箱、真实联系人或系统通讯录；本版不声称所有历史问题均已解决。

## v0.6.121 联系人／邮件交互整改（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 140 → 141，versionName `0.6.120-contact-home` → `0.6.121-contact-refine`；正式稳定版。交付阶段仅更新 `README.md`、`HANDOFF.md`、APK 同步与 `output/release-*` 记录，未改动应用源码、测试、脚本、构建配置、签名材料或宿主记忆；未安装、卸载、联网、上传或推送。工作区既有未提交源码改动全部保留。准备与审核记录位于 `output/ref141-review/`，正式构建记录位于 `output/ref141-build/`，测试记录位于 `output/ref141-tests/`，交付备份与同步记录位于 `output/ref141-delivery/`。
- 本轮实现范围：
  - 联系人切 tab 空态闪与范围索引：新增 `ContactHomeState` 将拼音缓存、已保存／近期索引提升到页面根，后台 `Dispatchers.Default` 构建；按当前邮箱范围与数据版本隔离缓存，同一范围刷新期间保留已有行，旧范围结果被拒绝，未命中当前范围缓存时显示加载态而非空态；`buildContactListModel` 仅在 `recentReady` 后输出空态。保留保存失败提示与重试行为。
  - 写信来源与发件账号：`openCompose` 支持关闭来源回调，写信不切回主页；联系人页、详情与近期发件人 Dialog 选择发件账号后编辑器压在联系人页面上，返回回到联系人页面（详情／近期 Dialog 在进入编辑器时关闭）；新增 `SenderChoiceDialog`，列表主标题显示账号设置中的账号名称（未设置时回退邮箱地址），地址作为副标题，使用 `StandaloneRoundBack`。
  - 多选上拉底部空白：新增 `olderPullBlockingConsume` 与选择态越界滚动守卫；多选态禁用上拉加载并消费列表底部剩余的向上越界滚动，避免默认拉伸露出大块空白，不启动加载且不影响向下／横向／非触摸滚动；收件箱、远程文件夹、草稿共用 `blockingPull={remoteSel}`，主题二级页使用 `rememberSelectionOverscrollConnection`。
  - 编辑表单：压缩字段与留白（单行输入最小高度 36→32dp、基本信息字段最小高度 80→64dp、备注最小高度 88→72dp、行内垂直内边距 10→8dp、备注 8→6dp、行高 24→21sp），为姓名／公司／电话／邮箱／备注增加灰色占位提示，邮箱行操作保持 44dp 触达；保留备注多行、默认邮箱可删除并顺序顺延、底部固定保存与保存中禁用，保留静默保存、Dialog 本层复制 Toast 与详情／编辑既有交互。
  - 通知号识别与手动纠正：新增 `NotificationRules.kt`，本地多特征跨邮件聚合启发式判断（仅信任合法单地址发件人；核心 `noreply`／`do-not-reply` 强证据，候选词、事务模板、自动发送／免回复声明、Reply-To 差异按邮件去重计分，同一地址跨账户邮件达到阈值才标记）；仅使用本地缓存 From／主题／正文或 HTML／Reply-To，不上传邮件、不调用 AI、不读取额外邮件头。详情页新增「发件类型」，支持手动标记为通知号、设为普通地址或恢复自动识别，手动优先并加密保存到 `LocalVault`（owner `local-contacts`、kind `notice_overrides`、ref `overrides`，版本 1，最多 2000 条／200 KB，原子替换，损坏或超限失败保护）；`ContactStore` 串行保存。通知判断不保证通用准确，不据此自动隐藏或删除联系人与邮件。
  - 圆润信封：`ContactEnvelopeIcon`、底部导航写信图标、滑动已读／未读信封与联系人行写信入口统一为圆角 Q 曲线风格。
  - 三区互斥与行样式：首页「VIP 联系人／已保存联系人／近期发件人」互斥，已保存区不含 VIP，近期排除本地联系人簿全部已保存别名与已隐藏地址；搜索按联系人身份去重（同名不同地址均保留），分区计数按最终展示／筛选后范围计算；VIP 分区标题保留皇冠、行内不再显示皇冠；通知标记紧跟姓名，通知行不显示右侧箭头与写信按钮，点击整行进入详情，普通行保留写信入口与菜单；保留 `StandaloneRoundBack` 崩溃修复、静默保存 VIP、Dialog 本层复制 Toast、详情轻量操作与关联邮件、编辑页既有交互。
- 主要相关文件：`ContactHomeState.kt`（新建）、`ContactHomeRules.kt`、`ContactsUi.kt`、`RecentSendersUi.kt`、`ContactDetailUi.kt`、`ContactEditUi.kt`、`ContactEditRules.kt`、`ContactStore.kt`、`MailContacts.kt`、`NotificationRules.kt`（新建）、`ContactIcons.kt`、`SenderChoiceUi.kt`（新建）、`MainActivity.kt`、`MailControls.kt`、`OlderPull.kt`、`MailTabs.kt`、`FolderView.kt`、`InboxGestures.kt`、`Cache.kt`、`Qq.kt`、`GoogleMail.kt`、`MailMeta.kt`，以及 `check-mail.sh`、`ContactHomeCheck.kt`、`NotificationCheck.kt`、`ContactPolishCheck.sh`、`ContactDialogCheck.sh`、`MailTabsCheck.kt` 等检查与断言。
- 离线回归与编译：
  - `bash check-mail.sh`：exit 0（`output/ref141-review/final-check-mail.exit/log`）。含 `Contact dialog check`、`Contact polish check`、纯规则检查 `ContactHome`（VIP／已保存／近期互斥、全部别名与隐藏排除、3 条首页与二级全量、通知集合标签、加载／空态门控、范围保留与来源校验）、`Notification`（手动优先、核心 noreply、候选＋模板＋自动聚合、跨邮件／跨账户比例、伪装与无效头、Reply-To 弱证据、JSON 往返与损坏失败保护、与联系人簿／VIP／隐藏独立、存储纯规则）、紧凑编辑邮箱规则、`Mail tabs`（多选阻止越界消费等）及既有 Contacts／Selection／Move／Inbox／Translation／AI 等回归全部通过。
  - `bash app/src/check/ContactDialogCheck.sh`、`bash app/src/check/ContactPolishCheck.sh`：exit 0（`output/ref141-review/final-contact-dialog-check.*`、`final-contact-polish-check.*`）。
  - Gradle `:app:compileReleaseKotlin`：exit 0（`output/ref141-build/compile-release-kotlin.log`，`BUILD SUCCESSFUL in 31s`，6 tasks up-to-date，仅既有警告）。
  - 负对照：`output/ref141-review/final-negative-a-polish.exit`、`final-negative-b-polish.exit`、`final-negative-c-polish.exit`、`final-negative-c-rule.exit` 均 exit 1（移除通知行写信守卫、改为提前关闭近期 Dialog、移除 `recentReady` 空态门控均被静态／纯规则检查拦截）；`final-negative-c-compile.exit` exit 0（变异规则可编译，说明失败来自断言而非编译错误）。138 旧版 DEX 负对照：`--expect-buggy` exit 0、`--expect-clean` exit 1（`output/ref141-tests/138-negative-buggy.exit`、`138-negative-clean.exit`）。
  - `git diff --check`：exit 0（记录见 `output/ref141-delivery/git-diff-check.log`）。
- 正式 Release 构建、Lint 与校验（`output/ref141-build/`）：
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0，`BUILD SUCCESSFUL in 3m 35s`（47 actionable tasks: 17 executed, 30 up-to-date，含 `:app:lintVitalRelease`；`build-release.log`、`build-release.exit`）。`source-before.sha256` 与 `source-after.sha256` 逐字节一致（cmp exit 0，`source-diff.exit` 为 `source_diff_exit=0`）。
  - `apksigner sign` exit 0；`apksigner verify --verbose --print-certs` exit 0（`apksigner-verify.txt`，同步为 `output/release-141-verify.txt`）：唯一签名者，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。
  - `zipalign -c -P 16 4` exit 0；`unzip -tq` exit 0；`lib/arm64-v8a/libshixin.so` 存在；`aapt2 dump badging` exit 0，包名 `app.shixin.mail`，`versionCode=141`，`versionName=0.6.121-contact-refine`，不出现 `application-debuggable`（`badging.txt`，同步为 `output/release-badging.txt`）。
  - APK：`output/ref141-build/Shixin-0.6.121-release.apk`，32055968 bytes，SHA-256 `f252a2f1567158e54257b05ee9715c106306f4365646f67f9b9f00651f6d554b`（`SHA256SUMS` 与 `sha256sum` 复核一致）。
- DEX 调用图与 15 项 ART 合成冒烟（`output/ref141-tests/`）：
  - 输入与 Linux 检查：`linux-checks.exit` exit 0；`test.jar` SHA-256 `952b63a76a58fd5f5b487031a4462cc8452ef0126146c15374571ced633128fc`（javac `--release 11` major=55，D8 `--min-api 31`，仅 `classes.dex`，无应用类遮蔽）；`check_apk_inputs.py` PASS（APK 含 `classes.dex`、`classes2.dex`、`classes3.dex` 与 ELF64 LE AArch64 的 `lib/arm64-v8a/libshixin.so`；Home141 直接应用目标 86 项、`SenderChoiceDialog` 根 1 个）。
  - `verify_render_callgraph.py --expect-clean` exit 0（`06-dex-clean.exit`）：3 个 DEX，`class_defs=21860`、`defined_methods=138040`、`code_items=133691`、`decoded_invokes=505957`；六个弹层根 `detail`、`append`、`edit`、`overlay`（`ContactOverlay`）、`recent`（`RecentSendersDialog`）、`sender_choice`（`SenderChoiceDialog`）均 `RoundBack=False`、`TopAppBarButton=False`、`StandaloneRoundBack=True`（`all_roots_exist=True`、`any_root_forbidden=False`、`any_root_round_back=False`、`all_roots_standalone_round_back=True`）。
  - ART 合成冒烟（Android identity=user，uid 10540；同 SHA-256 只读 0444 副本 `Shixin-141-release-ro.apk`）：15 项全部 exit 0（`art-exits.txt`、`art-run-summary.txt`、`android-art-checks.log`、`art-*.log/.exit`）：固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，以及 `PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`、`VipContactsSmoke`、Home141 合成规则冒烟（ART 实际测试类名 `Home141Smoke`，JVM 规则预检同名；覆盖联系人三区互斥／全部别名与隐藏排除／通知解析与手动优先／多特征评分／搜索去重／紧凑编辑规则与新 UI 类加载，不做 Compose 组合、布局、绘制或真实存储）。`art-run-summary.txt` 记录 `classes=15 failures=0`。首次 `prepare_ro_apk.sh` 在 Linux proot 侧 stat 仍见 644 而 wrapper exit 2，Android 侧确认 0444 后运行成功（`prepare-ro-apk.first-failure.note`）。
- 交付同步（`output/ref141-delivery/`）：旧 v0.6.120 `output` 包备份为 `backup-v140/Shixin-release-v140-output.apk`（31990432 bytes，SHA-256 `5e00d3fea3d075bd93795323cfbabe2795ef0fc3e8039c098026b0099b8fc5e8`，备份前后 cmp 一致），旧 `release-SHA256SUMS`、`release-badging.txt`、`release-140-verify.txt` 与改前 `README.md`、`HANDOFF.md` 留存于 `backup-v140/` 与 `before/`；交付开始时 `/storage/emulated/0/Download/Shixin-release.apk` 不存在，已在 `sync.log`／`backup-v140/download-old-absent.txt` 记录，未覆盖任何旧文件。经同目录临时副本复核后原子重命名同步到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`，源包、项目交付包、手机 Download 包逐对 `cmp` exit 0，三份均 32055968 bytes、SHA-256 `f252a2f1567158e54257b05ee9715c106306f4365646f67f9b9f00651f6d554b`，mtime 统一为新包时间 `2026-12-23 18:21:54.115893064 +0000`；`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` exit 0；`output/release-badging.txt`、`output/release-141-verify.txt` 与源构建记录 cmp 一致；文档 diff 留存 `output/ref141-delivery/docs.diff`。未安装、卸载、联网、上传或推送。
- 限制／未验证：未执行真机实际 Compose 渲染、触摸、输入法、Android Keystore 联系人／通知设置加解密读写及升级兼容性验证；ART 类加载与合成规则检查不代表实际渲染或真机交互；通知号识别为本地启发式，不声称对所有通知类发件人通用准确，可能误判或漏判，需结合详情手动纠正；未访问真实邮箱、真实联系人或系统通讯录；DEX 调用图仅覆盖六个指定弹层根，不保证其他历史路径或运行期不会因其他原因抛异常；本轮未单独重跑 `check-sync-storage.sh`；本版不声称所有历史问题均已解决。

## v0.6.122 联系人／写信／通知／上拉整改（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 141 → 142，versionName `0.6.121-contact-refine` → `0.6.122-contact-compose`（命名含义：联系人首页与写信／收件人选择整改，同时合并通知域名规则与列表拉伸修复）；正式稳定版。交付阶段仅更新 `README.md`、`HANDOFF.md`、APK 同步与 `output/release-*` 记录，未改动应用源码、测试、脚本、构建配置、签名材料或宿主记忆；未安装、卸载、联网、上传或推送。工作区既有未提交源码改动全部保留。准备与回归记录位于 `output/ref142-prep/`，正式构建记录位于 `output/ref142-build/`，测试记录位于 `output/ref142-tests/`，交付备份与同步记录位于 `output/ref142-delivery/`。
- 上一已交付稳定版：`0.6.121-contact-refine`（versionCode 141，APK 与验证记录见 v0.6.121 章节及 `output/ref141-build/`）；本版不覆盖其历史记录。
- 本轮实现范围（均为构建前已完成的源码整改，本轮发布准备未修改源码／测试／脚本／配置／签名材料）：
  - 邮件列表上拉拉伸：`overscrollEffect = null` 在长按／拖拽（多选）期间关闭内建 overscroll 拉伸空白，修复上拉露出大块空白，保留正常滚动与加载逻辑；保留 v0.6.121 的选择态越界滚动消费守卫。
  - 通知域名规则与手动纠正：常见个人消费邮箱服务商域仍按内容／邮件头多特征启发式判断，其余自定义域直接标记为通知；联系人详情「发件类型」手动纠正优先并本地加密保存；首页标签与详情发件类型统一，不据此自动隐藏或删除联系人与邮件。
  - 联系人首页：顺序改为「最近联系人 → VIP 联系人 → 全部联系人」；最近联系人仅展示未保存近期发件人，排除本地联系人簿的全部已保存别名与已隐藏地址，无「查看全部」二级页，改为分区内折叠／展开直接列出全量，仍可隐藏单个近期发件人；全部联系人包含 VIP（可重复出现）；保留既有加载／空态门控与范围隔离。
  - 写信：底部写信信封图标直接进入编辑，不再弹出发件邮箱选择；顶栏仅显示当前发件账户在账号设置中的名称并可切换，切换时保留／迁移草稿与附件；保留圆润信封图标与返回栈行为。
  - 收件人与选择页：移除收件人自动联想；收／抄／密送仅聚焦时显示通讯录图标，点击进入按字母分组、可搜索多选的联系人选择页，优先使用默认邮箱、支持多别名并自动防重，取消不修改输入；旧 SenderChoice／RecentSenders 表面已删除。
  - 联系人编辑与添加邮箱：新建／编辑移除灰字占位提示，默认邮箱 label 为「默认邮箱」，保留紧凑字段、多行备注与固定保存；添加邮箱页保留输入框上方「输入邮箱地址」标题，移除「邮箱地址」label、下划线与聚焦底色，高度更紧凑；保留静默保存 VIP、Dialog 本层复制 Toast、`StandaloneRoundBack` 等旧修复。
- 主要相关文件：`MainActivity.kt`、`ComposeMail.kt`、`RecipientPickerUi.kt`、`RecipientUi.kt`、`ContactHomeRules.kt`、`ContactHomeState.kt`、`ContactsUi.kt`、`ContactDetailUi.kt`、`ContactEditUi.kt`、`ContactEditRules.kt`、`ContactStore.kt`、`MailContacts.kt`、`NotificationRules.kt`、`InboxGestures.kt`、`MailTabs.kt`、`FolderView.kt`、`OlderPull.kt`、`SettingsControls.kt` 等，以及 `check-mail.sh` 与新增／更新的离线检查断言。
- 离线回归与格式检查：准备阶段 `bash check-mail.sh` exit 0（`output/ref142-prep/check-mail.log`、`check-mail.exit`，含通知域名规则、联系人首页、收件人多选与既有邮箱／附件／翻译等回归，仅合成数据不访问真实邮箱）；`output/ref142-prep/git-diff-check.exit` exit 0（输出为空）；交付阶段 `git diff --check` exit 0（`output/ref142-delivery/git-diff-check.exit`）。
- 正式 Release 构建、Lint 与校验（`output/ref142-build/`）：
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：`build-release.exit` 0，`BUILD SUCCESSFUL in 4m 25s`（47 actionable tasks: 17 executed, 30 up-to-date，含 `:app:lintVitalRelease`；`build-release.log`）。`source-before.sha256` 与 `source-after.sha256` 经 `cmp` exit 0 逐字节一致（`source-diff.exit` 0，`source-diff.txt` 为空）。
  - `apksigner sign` exit 0（`apksigner-sign.exit`）；`apksigner verify --verbose --print-certs` exit 0（`apksigner-verify.exit`、`apksigner-verify.txt`，同步为 `output/release-142-verify.txt`）：唯一签名者，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。
  - `zipalign.exit` 0；`unzip-test.exit` 0；`aapt2 dump badging` exit 0（`badging.exit`、`badging.txt`，同步为 `output/release-badging.txt`）：包名 `app.shixin.mail`，`versionCode=142`，`versionName=0.6.122-contact-compose`，不出现 `application-debuggable`。
  - APK：`output/ref142-build/Shixin-0.6.122-release.apk`，32088736 bytes，SHA-256 `ce317cb280c713744db9b98b9179ee020272251c5c3f086d0202d422a73abc44`（`SHA256SUMS` 与 `sha256sum` 复核一致，mtime `2026-12-24 05:53:32.361741378 +0000`）。
- DEX 调用图与 15 项 ART 合成冒烟（`output/ref142-tests/`）：
  - Linux 检查 `linux-checks.exit` 0：`test.jar` SHA-256 `7281af6d3bc06ec237039fb0db0c464f4051f3419767a87837c8b78250e65ae7`（javac `--release 11` major=55，D8 `--min-api 31` 仅 `classes.dex`，无应用类遮蔽）；`check_apk_inputs.py` PASS（3 个 DEX、`classes.dex`／`classes2.dex`／`classes3.dex`、ELF64-LSB-AArch64 `lib/arm64-v8a/libshixin.so`；Home142 直接应用目标 82 项、`RecipientContactPicker` 根 1 个、`RecentSendersUiKt`／`SenderChoiceUiKt` 不存在）。
  - `verify_render_callgraph.py --expect-clean` exit 0（`06-dex-clean.exit`、`06-dex-clean.log`、`06-dex-report.json`）：3 个 DEX，`class_defs=21865`、`defined_methods=138152`、`code_items=133803`、`decoded_invokes=506247`；原页 `detail`／`append`／`edit`／`overlay`（`ContactOverlay`）与新增 `picker`（`RecipientContactPickerDialog`）均 `exists=True`、`reaches RoundBack=False`、`reaches TopAppBarButton/TopIconAction=False`（0 命中）、`calls StandaloneRoundBack=True`；`all_roots_exist=True`、`any_root_forbidden=False`、`any_root_round_back=False`、`all_roots_standalone_round_back=True`。旧 `RecentSendersDialog`／`SenderChoiceDialog` 均明确记录 `absent in 142 (deleted legacy surface)`，`legacy_recent_present=False`、`legacy_sender_choice_present=False`，日志对应 `recent`／`sender_choice` 根为 `MISSING ROOT`。138 旧版 DEX 负对照（`output/ref142-tests/138-negative-buggy.exit` 0、`138-negative-clean.exit` 1，日志 PASS）确认检查可拦截旧缺陷。
  - ART 合成冒烟（Android identity=user，uid 10540；`Shixin-142-release-ro.apk` 与源包同 SHA-256、权限 0444）：`art-run-summary.txt` 记录 `classes=15 failures=0`，`art-exits.txt` 15 项全部 exit 0（`art-*.log`／`.exit`）：固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，4 项补充 `PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`、`VipContactsSmoke`，以及 `Home142Smoke`（JVM 预检 `jvm-home142-smoke.exit` 0）。`Home142Smoke` 仅覆盖合成纯规则（首页最近→VIP→全部且全部含 VIP、近期折叠全量无「查看全部」、全部已保存别名与隐藏排除、自定义域通知／个人服务商正常、手动纠正优先、紧凑编辑默认邮箱顺延／空白守卫／稳定 id、收件人多选别名分组／去重／已选／确认）与新 UI 类加载，日志明确注明不执行存储／SQLite、Compose 组合、布局、绘制或触摸。
- 交付同步（`output/ref142-delivery/`）：交付前旧 v0.6.121 `output` 包与 Download 包 SHA-256 均为 `f252a2f1567158e54257b05ee9715c106306f4365646f67f9b9f00651f6d554b`（32055968 bytes），备份为 `backup-v141/Shixin-release-v141-output.apk`、`Shixin-release-v141-download.apk`（备份前后 `cmp` exit 0），旧 `release-SHA256SUMS`、`release-badging.txt`、`release-141-verify.txt` 留存于 `backup-v141/`，改前 `README.md`、`HANDOFF.md` 留存于 `before/`。通过同目录临时副本经 `cmp` 复核后原子重命名同步到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`（`sync.log`）；源包、项目交付包、Download 包逐对 `cmp` exit 0，三份均 32088736 bytes、SHA-256 `ce317cb280c713744db9b98b9179ee020272251c5c3f086d0202d422a73abc44`，mtime 统一为新包时间 `2026-12-24 05:53:32.361741378 +0000`；Download 属主权限保持 `10306:1023`、模式 `660`。`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` exit 0；`output/release-badging.txt`、`output/release-142-verify.txt` 与源构建记录 `cmp` 一致；文档 diff 留存 `output/ref142-delivery/docs.diff`（`records.log` 记录各校验命令与退出码）。未安装、卸载、联网、上传或推送。
- 限制／未验证：未执行真机实际 Compose 渲染、触摸、输入法、Android Keystore 联系人／通知设置加解密读写及升级兼容性验证；离线逻辑回归、ART 类加载与合成规则检查不代表实际渲染或真机交互；通知域名规则为本地启发式，不声称对所有通知类发件人通用准确，可能误判或漏判，以详情手动纠正为准；未访问真实邮箱、真实联系人或系统通讯录；DEX 调用图仅覆盖上述五个指定弹层根并确认旧表面缺失，不保证其他历史路径或运行期不会因其他原因抛异常；本轮未单独重跑 `check-sync-storage.sh`；本版不声称所有历史问题均已解决。

## v0.6.123 写信页行内标题与底栏加号（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 142 → 143，versionName `0.6.122-contact-compose` → `0.6.123-compose-ui`；正式稳定版。构建前已完成源码改动：新增 `MailControls.kt` 的 `ComposeFieldRow`，接入 `RecipientUi.kt`、`ComposeMail.kt`，放大通讯录图标（`ContactIcons.kt`、`RecipientUi.kt`），底栏写信按钮改回加号（`MainActivity.kt`）；发布准备阶段仅修改版本号、同步文档与 `output/release-*` 记录，未改动其他源码、测试、脚本或签名材料；未安装、卸载、联网、上传或推送。
- 上一已交付稳定版：`0.6.122-contact-compose`（versionCode 142，APK 与验证记录见 v0.6.122 章节及 `output/ref142-build/`）；本版不覆盖其历史记录。
- 本轮改动：
  - 写信页行内标题（`MailControls.kt` 新增 `ComposeFieldRow`，`RecipientUi.kt`、`ComposeMail.kt` 接入）：收件人／抄送／密送／主题改为与输入框同一行的灰色常规字重标题，输入内容紧随标题右侧；整行下划线用 `drawBehind` 绘制（隐藏 `UnderlinedTextField` 自带 indicator 避免双线），未聚焦为 `outlineVariant` 细线（0.33dp，最小 1px），聚焦时 250ms 过渡为 `accent` 蓝色并加粗到 1dp，左右各缩进 16dp；收件人标题由「收件人 · 多人用逗号分隔」简化为「收件人」；正文改为灰色「正文」占位（multiline，5..16 行），去掉粗黑大标题与底线。
  - 通讯录图标（`RecipientUi.kt`、`ContactIcons.kt`）：`ContactIconButton` 增加 `iconSize` 参数（默认 21dp 不变）；写信页收件人／抄送／密送聚焦时的通讯录图标调到 26dp，仍只聚焦时显示，点击仍打开联系人选择页；联系人行与详情的写信信封图标保持原样。
  - 底栏写信按钮（`MainActivity.kt`）：`writeIcon` 由「未添加邮箱=加号、已有邮箱=圆润信封」改为始终 `composeIcon()` 加号；API 34+ 的 COUI `NavigationBar` 与旧版自绘底栏共用该图标，均改回加号；无障碍描述、点击跳转以及联系人行与详情里的写信小信封保持不变。
- 主要相关文件：`MailControls.kt`、`RecipientUi.kt`、`ComposeMail.kt`、`ContactIcons.kt`、`MainActivity.kt`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 离线回归与格式检查：`bash check-mail.sh` exit 0（`output/ref143-prep/check-mail.log`、`check-mail.exit`，仅合成数据不访问真实邮箱）；`git diff --check` exit 0（`output/ref143-prep/git-diff-check.log`、`git-diff-check.exit` 及交付阶段复核）。
- 正式 Release 构建、Lint 与校验（`output/ref143-build/`）：
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：`build-release.exit` 0，`BUILD SUCCESSFUL in 3m 36s`（47 actionable tasks: 15 executed, 32 up-to-date，含 `:app:lintVitalRelease`；`build-release.log`）。`source-before.sha256`／`source-after.sha256` 经 `cmp` exit 0 逐字节一致（`source-diff.txt` 空）。
  - `apksigner sign` exit 0（`apksigner-sign.exit`）；`apksigner verify --verbose --print-certs` exit 0（`apksigner-verify.exit`、`apksigner-verify.txt`，同步为 `output/release-143-verify.txt`）：唯一签名者，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。
  - `zipalign -c -P 16 4` exit 0（`zipalign.log`）；`unzip -tq` exit 0（`unzip-test.log`）；`lib/arm64-v8a/libshixin.so` 存在；`aapt2 dump badging` exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：包名 `app.shixin.mail`，`versionCode='143'`，`versionName='0.6.123-compose-ui'`，无 `application-debuggable`。
  - APK：`output/ref143-build/Shixin-0.6.123-release.apk`，32088736 bytes，SHA-256 `7bbf2aaed0c5317dee7d2b6e431401f6bba4ea8981735c0e27d09d0ca0c4ab8c`（`SHA256SUMS` 与 `sha256sum` 复核一致）。
- ART 合成冒烟（`output/ref143-tests/`）：`build_art_tests.sh` exit 0 重建 `test.jar`（SHA-256 `7281af6d3bc06ec237039fb0db0c464f4051f3419767a87837c8b78250e65ae7`，javac `--release 11`，D8 `--min-api 31`）；`check_apk_inputs.py` exit 0（3 个 DEX、`classes.dex`／`classes2.dex`／`classes3.dex`、ELF64-LSB-AArch64）；Android identity=user（uid 10540）上 `Shixin-143-release-ro.apk`（同 SHA-256，权限 0444）执行 15 项全部 exit 0（`art-run-summary.txt` 记录 `classes=15 failures=0`、`art-exits.txt`、`art-*.log`／`.exit`、`android-art-checks.log`）：固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，以及 `PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`、`VipContactsSmoke`、Home142 合成规则冒烟（ART 实际测试类名 `Home142Smoke`）。本版未重跑 `verify_render_callgraph.py` DEX 调用图专项检查与旧 138 负向对照（本轮未改动联系人 Dialog 相关根路径）。
- 交付同步（`output/ref143-delivery/`）：交付前旧 v0.6.122 `output` 包与 Download 包 SHA-256 均为 `ce317cb280c713744db9b98b9179ee020272251c5c3f086d0202d422a73abc44`（32088736 bytes），备份为 `backup-v142/Shixin-release-v142-output.apk`、`Shixin-release-v142-download.apk`（备份前后 `cmp` exit 0），旧 `release-SHA256SUMS`、`release-badging.txt`、`release-142-verify.txt` 留存于 `backup-v142/`，改前 `README.md`、`HANDOFF.md` 留存于 `before/`。通过同目录临时副本经 `cmp` 复核后原子重命名同步到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`（`sync.log`）；源包、项目交付包、Download 包逐对 `cmp` exit 0，三份均 32088736 bytes、SHA-256 `7bbf2aaed0c5317dee7d2b6e431401f6bba4ea8981735c0e27d09d0ca0c4ab8c`；Download 权限保持 `10306:1023`、模式 `660`。`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` exit 0；`output/release-badging.txt`、`output/release-143-verify.txt` 与源构建记录 `cmp` 一致。未安装、卸载、联网、上传或推送。
- 限制／未验证：未执行真机实际 Compose 渲染、触摸、输入法与聚焦表现验证；离线逻辑回归、ART 类加载与合成规则检查不代表实际渲染或真机交互；未访问真实邮箱、真实联系人或系统通讯录；联系人页折叠顶栏透明叠字的既有问题本轮未处理；本版不声称所有历史问题均已解决。

## v0.6.124 写信页交互整改与联系人顶栏叠字修复（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 143 → 144，versionName `0.6.123-compose-ui` → `0.6.124-compose-refine`；正式稳定版。构建前已完成源码改动（写信页交互与收件人缩略名、联系人顶栏修复），发布准备阶段仅修改版本号、同步文档与 `output/release-*` 记录，未改动其他源码、测试、脚本或签名材料；未安装、卸载、联网、上传或推送。
- 上一已交付稳定版：`0.6.123-compose-ui`（versionCode 143，APK 与验证记录见 v0.6.123 章节及 `output/ref143-build/`）；本版不覆盖其历史记录。
- 本轮改动：
  - 写信页顶栏（`ComposeMail.kt`）：发件账户选择在顶栏居中——左 X／中发件账户／右发送按 1:2:1 权重三段布局；`SenderAccountMenu` 改用 `rememberCouiMenuAnchor` + `couiMenuAnchor`，菜单锚定在选择器上弹出（不再从屏幕左侧弹出）；「存稿」按钮改为圆形浅底 X 关闭按钮（`ComposeCloseButton`，40dp 圆形、`composeCloseIcon` 叉号、`couiButtonFeedback` 反馈）；发送按钮改为自绘扁平胶囊 `ComposeSendButton`（34dp 高、11dp 圆角、蓝底白字，禁用浅灰）。
  - 返回存稿弹窗（`ComposeMail.kt`）：`requestClose()` 统一处理 X 与系统返回；有内容时弹 `SaveDraftDialog`「要保存草稿吗？」，COUI `Dialog` 三行操作按钮：不保存（红字 `ContactErrorColor`）、保存、取消；不保存→`leaveWithoutSaving()`，保存→`saveAndLeave()`，取消→留在编辑器；空草稿直接退出不弹窗；翻译面板打开时返回仍先关闭翻译；`BackHandler` 在弹窗打开时先关闭弹窗。
  - 收件人缩略名称（`Outbox.kt`、`RecipientUi.kt`、`MailControls.kt`）：新增 `recipientChipLabel(token, alias, limit=16)`（已保存联系人名 → 显式显示名 → 邮箱 @ 前本地部分，过长截断加省略号，永不返回含域名的完整地址）；新增 `RecipientDisplayMap` 与 `RecipientDisplayTransformation`（`VisualTransformation`），输入框显示文本也只呈现缩略名称，光标偏移在原始值与显示文本间单调映射，模型值与发送数据仍保存完整邮箱地址；`ComposeFieldRow` 增加 `visualTransformation` 参数（默认 `None`）。
  - 联系人页顶栏叠字修复（`ContactsUi.kt`、`MainActivity.kt`）：根因是冷启动后首次进入联系人页时拼音索引尚未就绪，列表模型为空、`LazyColumn` 只有末尾 `end` 占位项；索引就绪后真实行插入 `end` 之前，`LazyColumn` 按 key 保持滚动锚点跟随 `end` 把列表顶到下方，该程序化重排不产生嵌套滚动事件，`contactHeader` 偏移仍为 0（大标题展开、背景透明），于是行文字叠在标题与搜索栏上；之后手动滑动触发 nested scroll 校正，故只首次出现。修复：`ContactsPage` 新增 `header: CouiCollapsingAppBarState` 参数并把 `.nestedScroll(header.nestedScrollConnection)` 直接挂在联系人 `LazyColumn` 上（与收件箱一致），`MainActivity` 的 `Scaffold` 不再在 `page==1` 挂该连接并传入 `contactHeader`；新增 `listWasReady`／`rowsReady` 在首次索引就绪时 `scrollToItem(0)` 回顶消除锚点跳动；新增 `reconcileHeaderWithList()` 在搜索清空回顶、字母索引跳转、键盘收起视口补偿、数据刷新后按列表位置同步顶栏折叠状态。
- 主要相关文件：`ComposeMail.kt`、`RecipientUi.kt`、`Outbox.kt`、`MailControls.kt`、`ContactsUi.kt`、`MainActivity.kt`、`app/src/check/OutboxCheck.kt`、`app/src/check/ContactPolishCheck.sh`、`app/build.gradle.kts`、`README.md`、`HANDOFF.md`。
- 离线回归与格式检查：`bash check-mail.sh` exit 0（`output/ref144-prep/check-mail.log`、`check-mail.exit`，含新增 `recipientChipLabel`／`RecipientDisplayMap` 断言与联系人顶栏源码守卫，仅合成数据不访问真实邮箱）；`git diff --check` exit 0（`output/ref144-prep/git-diff-check.log`、`git-diff-check.exit` 及交付阶段复核）。
- 正式 Release 构建、Lint 与校验（`output/ref144-build/`）：
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：`build-release.exit` 0，`BUILD SUCCESSFUL in 4m 11s`（47 actionable tasks: 15 executed, 32 up-to-date，含 `:app:lintVitalRelease`；`build-release.log`）。`source-before.sha256`／`source-after.sha256` 经 `cmp` exit 0 逐字节一致（`source-diff.txt` 空）。
  - `apksigner sign` exit 0（`apksigner-sign.exit`）；`apksigner verify --verbose --print-certs` exit 0（`apksigner-verify.exit`、`apksigner-verify.txt`，同步为 `output/release-144-verify.txt`）：唯一签名者，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`。
  - `zipalign -c -P 16 4` exit 0（`zipalign.log`）；`unzip -tq` exit 0（`unzip-test.log`）；`lib/arm64-v8a/libshixin.so` 存在；`aapt2 dump badging` exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：包名 `app.shixin.mail`，`versionCode='144'`，`versionName='0.6.124-compose-refine'`，无 `application-debuggable`。
  - APK：`output/ref144-build/Shixin-0.6.124-release.apk`，32121504 bytes，SHA-256 `' + SHA + '`（`SHA256SUMS` 与 `sha256sum` 复核一致）。
- ART 合成冒烟（`output/ref144-tests/`）：`build_art_tests.sh` exit 0 重建 `test.jar`（SHA-256 `7281af6d3bc06ec237039fb0db0c464f4051f3419767a87837c8b78250e65ae7`，javac `--release 11`，D8 `--min-api 31`）；`check_apk_inputs.py` exit 0（3 个 DEX、`classes.dex`／`classes2.dex`／`classes3.dex`、ELF64-LSB-AArch64）；Android identity=user（uid 10540）上 `Shixin-144-release-ro.apk`（同 SHA-256，权限 0444）执行 15 项全部 exit 0（`art-run-summary.txt` 记录 `classes=15 failures=0`、`art-exits.txt`、`art-*.log`／`.exit`、`android-art-checks.log`）：固定 10 项 `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`，以及 `PullOlderSmoke`、`InlineFooterSmoke`、`BottomSpacingSmoke`、`VipContactsSmoke`、Home142 合成规则冒烟（ART 实际测试类名 `Home142Smoke`）。本版未重跑 `verify_render_callgraph.py` DEX 调用图专项检查与旧 138 负向对照。
- 交付同步（`output/ref144-delivery/`）：交付前旧 v0.6.123 `output` 包与 Download 包 SHA-256 均为 `7bbf2aaed0c5317dee7d2b6e431401f6bba4ea8981735c0e27d09d0ca0c4ab8c`（32088736 bytes），备份为 `backup-v143/Shixin-release-v143-output.apk`、`Shixin-release-v143-download.apk`（备份前后 `cmp` exit 0），旧 `release-SHA256SUMS`、`release-badging.txt`、`release-143-verify.txt` 留存于 `backup-v143/`，改前 `README.md`、`HANDOFF.md` 留存于 `before/`。通过同目录临时副本经 `cmp` 复核后原子重命名同步到 `output/Shixin-release.apk` 与 `/storage/emulated/0/Download/Shixin-release.apk`（`sync.log`）；源包、项目交付包、Download 包逐对 `cmp` exit 0，三份均 32121504 bytes、SHA-256 `' + SHA + '`，mtime 统一为构建产物时间 `2026-12-24 10:02:17.439395228 +0000`；Download 权限保持 `10306:1023`、模式 `660`。`output/release-SHA256SUMS` 指向 `output/Shixin-release.apk` 且 `sha256sum -c` exit 0；`output/release-badging.txt`、`output/release-144-verify.txt` 与源构建记录 `cmp` 一致。未安装、卸载、联网、上传或推送。
- 限制／未验证：未执行真机实际 Compose 渲染、触摸、输入法与聚焦表现验证；收件人输入框缩略名称经 `VisualTransformation` 显示映射，真实输入法组合输入、光标与删除光标位置、多收件人编辑体验未在真机验证；联系人页首次启动顶栏叠字修复未在真机冷启动复现确认（源码、编译与离线守卫通过）；离线逻辑回归、ART 类加载与合成规则检查不代表实际渲染或真机交互；未访问真实邮箱、真实联系人或系统通讯录；本版不声称所有历史问题均已解决。

## v0.6.125 稳定性与缓存修正（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 144 → 145，versionName `0.6.124-compose-refine` → `0.6.125-stability-fix`。本环境（Minis Alpine aarch64）重新准备了 `.tools/` 工具链（JDK 25 Zulu musl、Gradle 9.6.0、Android SDK 37.1 / Build Tools 37.0.0、Rust 1.85、QEMU x86_64 AAPT2）；用户随后提供了原 `.signing/` 密钥，已按 BUILD.md 完成构建、签名与校验。未安装、未推送 GitHub。
- 新邮箱首次验证失败未回滚（`MainActivity.kt`）：`submitAccount` 在 IMAP 验证前先把账号身份、密码和设置写入 `inbox.db`/`mail-N.db` 并发布到 `MailRouting`；`receive` 失败后留下半成品账户，随后表单重试被 `AccountFormTarget.resolve` 判为「邮箱已添加」，用户必须先去「我的邮箱」删除才能重试。现在新建账号失败（含取消）时 `db.wipe()` 并 `MailRouting.remove`，表单可直接重试；已有账号更新路径不受影响。
- 已读/星标写回覆盖正文缓存（`Cache.kt`、`InboxRows.kt`、`MainActivity.kt`、`BatchServer.kt`）：乐观更新与批量操作在等待 `MailSyncCoordinator` 后保存了点击时捕获的 `Letter`，若期间单封正文下载完成，`cache.save/saveFor` 会用 `body=null` 的旧行覆盖刚下载的 `b`/`html`。新增单行读取 `Cache.find(uid)`（保留 `replyTo`）与 `Letter.withFlagsFrom`，单封与批量都只把 `unread`/`star` 补丁到最新缓存行上；同时把单封回滚、批量回滚和 `receive(one=…)` 的全表 `list()` 改为单行 `find`。
- 文件夹分页状态被普通刷新重置（`FolderView.kt`、`AccountFlow.kt`）：`rememberFolderFeed` 以整个 `accounts` 列表为 key，任何邮件数量、同步时间或已读状态变化都会重建 `FolderFeed`，丢失已加载分页，并在 `folder` 详情页因 `feed.current==null` 自动退回。新增纯逻辑 `folderFeedScopeKey`（slot:address:generation）作为 key，并用 `rememberUpdatedState` 传入最新账户。
- 测试候选服务器配置污染全局路由（`AccountStore.kt`、`Qq.kt`）：`testAccountSettings` 临时 `MailRouting.put` 候选配置并在 finally 恢复，可能让后台任务用未验证服务器收信或覆盖并发的正式设置。现在 `withMailStore/withInbox` 增加显式配置重载，测试直接传 `cfg`，不再写 `MailRouting`。
- 渲染缓存磁盘无上限（`LocalVault.kt`、`Reader.kt`）：`LocalVault.RENDER` 只写不删。新增 `trimKind(owner, kind, maxEntries, maxBytes)` 事务裁剪，写入后保留每账户最多 32 条、32MB；内存 `RenderMemoryCache` 保持原有 LRU。
- IMAP 实时监听心跳过时（`MailWatch.kt`）：JavaMail 在 `idle(true)` 内吞掉 60 秒 socket 超时，安静邮箱上 `idle(true)` 长时间不返回，`touchWatch` 不走，5/10 分钟后健康检查误判监听失效并触发重复连接。IDLE 循环期间增加独立 30 秒心跳协程，退出/取消时在 finally 取消。
- 交互修正（`MainActivity.kt`）：通知点击 `open_slot` 在写信页打开时不再直接 `choose()` 丢弃未保存草稿，而是等编辑器正常退出后处理；`choose` 同时清理 `threadKey/threadSelection`；`openMail` 等待 `busy` 结束的轮询增加 `open == x.identity` 守卫，离开阅读页后自动结束。`AndroidManifest.xml` 为 `MainActivity` 增加 `configChanges`，旋转/深色模式/字号等配置变化不再重建 Activity 导致写信内容和返回栈丢失（进程重建仍需重新进入）。
- 测试：`InboxRowsCheck` 新增 1 项（共 48 项）验证 `withFlagsFrom` 保留正文/HTML/replyTo/messageId；`AccountFlowCheck` 新增 `folderFeedScopeKey` 稳定性与变化断言；新增 `app/src/check/FixRegressionCheck.sh` 并接入 `check-mail.sh`，对上述 Android-only 调用点做源码回归守卫。
- 验证（`output/ref145-build/`）：`bash check-mail.sh` exit 0（含 36 个 Kotlin 测试主类、3 个 shell 守卫，仅合成数据）；`:app:compileReleaseKotlin`、`:app:processReleaseMainManifest` exit 0；`rustc --test core/src/lib.rs -o output/check && output/check` 2 项通过，重新生成 `app/src/main/jniLibs/arm64-v8a/libshixin.so`；`.tools/gradle-9.6.0/bin/gradle --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` exit 0（含 `lintVitalRelease`，`BUILD SUCCESSFUL in 3m 16s`，补齐 native 库后二次构建 `1m 25s`）；`apksigner sign` exit 0，`apksigner verify --verbose --print-certs` exit 0：唯一签名者，v3 true，v1/v2/v3.1/v3.2/v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`；`zipalign -c -P 16 4` exit 0；`unzip -tq` exit 0；`lib/arm64-v8a/libshixin.so` 存在；`aapt2 dump badging` 确认 `app.shixin.mail`、versionCode 145、versionName `0.6.125-stability-fix`、无 `application-debuggable`；`git diff --check` exit 0。
- 交付：APK `output/ref145-build/Shixin-0.6.125-release.apk`、`output/Shixin-release.apk` 与 `minis://attachments/Shixin-0.6.125-release.apk`（本沙箱无 `/storage/emulated/0`，未同步到 Download）三份逐字节一致，32,121,504 bytes，SHA-256 `66dcb9230e46f7b77fe7d6a3eddc7eece735f79323b2db115d24e5add1da7efe`；`output/release-SHA256SUMS` 校验通过；`output/release-badging.txt`、`output/release-145-verify.txt` 已同步。未安装、未推送。
- 限制／未验证：本沙箱没有 Android 运行时，未执行 ART 冒烟；未在真机验证旋转、实时监听心跳、后台通知与真实邮箱收发；离线回归与编译不代表真机 UI 行为；本版不声称所有历史问题均已解决。

## v0.6.126 上拉后底部空白修复（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 145 → 146，versionName `0.6.125-stability-fix` → `0.6.126-pull-blank-fix`。构建前完成源码修改与离线回归；未安装、未推送 GitHub。
- 问题与根因（用户截图：收件箱滚到底、底部导航栏隐藏后，卡片下方仍有约 110dp 空白）：
  - 底部导航栏自动隐藏时只做位移滑出，v0.6.117 起会等 `canReleaseMailBar` 成立后把 `bottomSpace` 从 `WithBar` 降为 `SystemOnly` 以释放 Scaffold 的整条底栏占位。
  - `OlderPullEffects` 用 `spring(dampingRatio=0.9, stiffness=380)` 把上拉拉伸 `displayReveal` 回弹到 0，但 Compose 的 `animate`/`Animatable.animateTo` 在弹簧到达可见阈值（Float 默认 0.01）时就结束，结束帧回调的是模拟值，不会精确落在 `0f`。`canReleaseMailBar` 却用 `reveal == 0f` 精确比较，用户上拉一次后该条件几乎永不成立 → 底栏隐藏后 Scaffold 继续按完整栏高（约 96dp 实测）为列表预留空间，加上 16dp 间距形成截图中的大段空白；下拉重显底栏时 `remember(hideBar)` 又会重置回 `WithBar`，再次隐藏仍然不会释放。
- 改动文件：
  - `app/src/main/kotlin/app/shixin/mail/OlderPull.kt`：`OlderPullEffects` 的 `animate` 返回后（同 phase/epoch 时）调用 `controller.updateDisplayReveal(0f)`，把回弹结果强制归零。
  - `app/src/main/kotlin/app/shixin/mail/MailTabs.kt`：新增 `OLDER_PULL_SETTLED_REVEAL = 0.05f`，`canReleaseMailBar` 由 `reveal == 0f` 改为 `reveal <= OLDER_PULL_SETTLED_REVEAL`（亚像素残差视为已回弹，明显拉伸仍等待）。
  - `app/src/main/kotlin/app/shixin/mail/MainActivity.kt`：底栏滑出完成判定由 `barSlide.value == end` 改为 `abs(barSlide.value - end) < 0.5f`。
  - `app/src/check/MailTabsCheck.kt`：新增 0.01f 残差可释放、0.25f 拉伸仍需等待的断言。
- 离线回归：`bash check-mail.sh` exit 0（含 `Mail tabs OK` 新断言）；`:app:compileReleaseKotlin` exit 0。
- 正式构建（`output/ref146-build/`）：`rustc --test core/src/lib.rs` 2 项通过并重新生成 `app/src/main/jniLibs/arm64-v8a/libshixin.so`；`.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease` exit 0（含 `lintVitalRelease`）；`apksigner sign` exit 0；`apksigner verify --verbose --print-certs` exit 0：v3 true，v1/v2/v3.1/v3.2/v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`；QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` exit 0；`lib/arm64-v8a/libshixin.so` 存在；`aapt2 dump badging` 为 `app.shixin.mail`、versionCode 146、versionName `0.6.126-pull-blank-fix`、非 debuggable。
- 交付：`output/ref146-build/Shixin-0.6.126-release.apk`、`output/Shixin-release.apk`、`/var/minis/shared/Shixin/Shixin-release.apk`、`/var/minis/attachments/Shixin-0.6.126-release.apk` 四份逐字节一致，32,121,504 bytes，SHA-256 `fe9393abcb6bfe139125909cca8feb6812d09caf14a0af238ba9c40af0540841`；`output/release-SHA256SUMS`、`output/release-badging.txt`、`output/release-146-verify.txt` 已同步。未安装、未推送。
- 限制／未验证：本沙箱没有 Android 运行时，未执行 ART 冒烟；未在真机实测上拉加载后底栏隐藏/重显与空白是否完全消失，仅依据 Compose 动画结束行为与源码回归推断；离线测试不代表实际渲染或触摸结果。

## v0.6.127 按住上拉底部空白修复（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 146 → 147，versionName `0.6.126-pull-blank-fix` → `0.6.127-pull-hold-fix`；正式稳定版。源码修复已由上一 Subagent 完成并经主 Agent 审核通过；本发布阶段仅递增版本号、微调 `OlderPull.kt` 遗留注释、同步 `README.md`／`HANDOFF.md` 并执行离线回归、Release 构建、签名、校验与交付同步；未安装、未打 tag、未推送 GitHub、未上传 APK。Git 分支 `main`，基线提交 `064d816`（v0.6.126），本版提交信息 `拾信 v0.6.127：修复按住上拉到底时底部空白（底栏滑出完成即释放占位）`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.127.bundle`。
- 上一已交付稳定版：`0.6.126-pull-blank-fix`（versionCode 146，32,121,504 bytes，SHA-256 `fe9393abcb6bfe139125909cca8feb6812d09caf14a0af238ba9c40af0540841`），旧包已备份为 `/var/minis/shared/Shixin/Shixin-0.6.126-release.apk`；本版不覆盖其历史记录。
- 用户触发方式与根因：
  - 用户触发方式：在收件箱列表底部**按住上拉不松手**一直拖到底部（或持续按住触发上拉加载后仍不抬手），底部导航栏已自动滑出隐藏，但列表底部仍空出一大块（约整条底栏高度 + 16dp 间距）。
  - 根因：底栏隐藏时仅做 `Modifier.offset` 位移滑出（`BottomBarTravel = 120.dp`），Scaffold 的 `bottomBar` 槽位仍由 `bottomSpace.includeBar` 决定。v0.6.126 的 `canReleaseMailBar` 要求 `slideFinished && !scrolling && !pointerDown && phase != OlderPullPhase.Dragging && reveal <= OLDER_PULL_SETTLED_REVEAL` 全部同时成立，即必须“松手（`!pointerDown`）+ 滚动停止（`!scrolling`）+ 非 Dragging（`phase != Dragging`）+ 上拉回弹残差归零”后才把 `bottomSpace` 降为 `SystemOnly` 释放占位。当用户手指一直按住屏幕拖到底部时，`pointerDown` 持续为 true（处于上拉拉伸时 `phase` 也是 `Dragging`、`displayReveal` 非零），释放条件永远不成立，被隐藏的底栏占位一直保留。v0.6.126 只修复了松手后弹簧回弹停在可见阈值（非精确 0）导致松手后也不释放的问题，未覆盖“按住不松手”场景；而被隐藏的底栏占位本身就是那块空白，无需等待手势或回弹结束。
- 改动文件与逻辑：
  - `app/src/main/kotlin/app/shixin/mail/MailTabs.kt`：`canReleaseMailBar` 改为两参纯函数 `canReleaseMailBar(hideBar: Boolean, slideFinished: Boolean): Boolean = hideBar && slideFinished`，删除 `OLDER_PULL_SETTLED_REVEAL` 常量；滑出动画进行中（`slideFinished == false`）仍保留占位避免闪跳；`hideBar` 重新变为 false 时 `remember(hideBar)` 会把 `bottomSpace` 重置回 `WithBar`。
  - `app/src/main/kotlin/app/shixin/mail/MainActivity.kt`：释放占位的 `LaunchedEffect` 键由 `(olderPull, list, barSlide, density)` 改为 `(barSlide, hideBar, density)`，`snapshotFlow` 内改为 `canReleaseMailBar(hideBar, kotlin.math.abs(barSlide.value - end) < 0.5f)` 并 `.first { it }`，满足条件后 `if (hideBar) bottomSpace = MailBottomSpace.SystemOnly`，等待滑出完成立即释放。
  - `app/src/check/MailTabsCheck.kt`：`canReleaseMailBar` 断言更新为两参新签名——`canReleaseMailBar(true,true)` 为 true，`canReleaseMailBar(true,false)`（滑出进行中）、`canReleaseMailBar(false,true)`（底栏显示或已请求重显）、`canReleaseMailBar(false,false)` 均为 false。
  - `app/src/main/kotlin/app/shixin/mail/OlderPull.kt`：仅更新 v0.6.126 遗留注释（弹簧结束后 snap 到精确 `0f` 是为了让底部拉伸无残差结束，不再表述为“以便释放隐藏底栏槽位”），不改任何代码逻辑。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步。
- 验证命令与退出码（证据位于 `output/ref147-build/`）：
  - `bash check-mail.sh`：exit 0（`check-mail.log`、`check-mail.exit`），输出含 `Mail tabs OK: ... mail bar release, safe area and 8dp gap` 及全部离线 Kotlin/shell 检查通过。
  - 原生库检查：`app/src/main/jniLibs/arm64-v8a/libshixin.so` 已存在（2360 bytes，上一轮已用 rustc+ld.lld 生成），直接打包进 APK，`unzip -Z1` 验证存在。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 1m 59s`（47 actionable tasks: 17 executed, 30 up-to-date），含 `:app:lintVitalRelease`，未跳过 Lint。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:...`／`--key-pass file:...` 读取）签名至 `output/ref147-build/Shixin-0.6.127-release.apk`，exit 0（`apksigner-sign.exit`）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`，同步为 `output/release-147-verify.txt`）：`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`、`zipalign.log`）；`unzip -tq`：exit 0（`No errors detected in compressed data`）；`unzip -Z1` 包含 `lib/arm64-v8a/libshixin.so`（exit 0）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='147' versionName='0.6.127-pull-hold-fix'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`。
  - APK 大小与 SHA-256：32,121,504 bytes，SHA-256 `2c7459a6b4b6717a912e458e46fc7dbab8660ec3993198e8d1369946875ef7c9`。
- 交付路径：以下四份经 `sha256sum` 与 `cmp` 逐对复核完全一致（32,121,504 bytes，SHA-256 `2c7459a6b4b6717a912e458e46fc7dbab8660ec3993198e8d1369946875ef7c9`）：
  - `output/ref147-build/Shixin-0.6.127-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-147-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`
  - `/var/minis/attachments/Shixin-0.6.127-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未推送 GitHub。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.127.bundle`。
- 限制／未验证：本沙箱没有 Android 运行时，未执行 ART 冒烟测试；未在真机验证按住上拉不松手到底、滑出中途反向重显底栏、多选切换、惯性滚动与上拉加载并发时的实际渲染、触摸与占位释放表现；离线逻辑回归与 Release 构建/Lint/签名校验通过不代表真机交互结果；未访问真实邮箱；本版不声称所有历史问题均已解决。

## v0.6.128 底栏滑出同步收缩（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 147 → 148，versionName `0.6.127-pull-hold-fix` → `0.6.128-slide-follow-fix`；正式稳定版。源码修复已由上一 Subagent 完成并经主 Agent 审核通过；本发布阶段仅递增版本号、同步 `README.md`／`HANDOFF.md`，并执行离线回归、Release 构建、签名、校验与交付同步；未安装、未打 tag、未推送 GitHub、未上传 APK。Git 分支 `main`，上一提交 `1ef8348`（v0.6.127），本版提交信息 `拾信 v0.6.128：底栏滑出时列表底部占位同步连续收缩`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.128.bundle`。
- 上一已交付稳定版：`0.6.127-pull-hold-fix`（versionCode 147，32,121,504 bytes，SHA-256 `2c7459a6b4b6717a912e458e46fc7dbab8660ec3993198e8d1369946875ef7c9`），旧包已备份为 `/var/minis/shared/Shixin/Shixin-0.6.127-release.apk`；本版不覆盖其历史记录。
- 问题（v0.6.127 遗留的跳变）：
  - v0.6.127 在底栏滑出动画结束、`canReleaseMailBar(hideBar, slideFinished)` 成立的那一帧，把列表底部 contentPadding 从底栏实测高度（`WithBar`）**单帧直接切到**系统安全区（`SystemOnly`），同时 `endGap` 由 16dp 变为 8dp。
  - 用户按住上拉到底不松手时，这一帧里列表底部可用空间整体上移（整条底栏高度 − 系统安全区 + 8dp），内容被重新布局上提，紧接着又被上拉拉伸／滚动约束拉回，表现为“被拉起后立刻回弹”。底栏重新滑入时同样是一次性的阶跃恢复。
- 改动文件与逻辑：
  - `app/src/main/kotlin/app/shixin/mail/MailTabs.kt`：新增纯函数 `mailBarShrinkPx(padBottomPx, systemBottomPx, progress) = (padBottomPx - systemBottomPx).coerceAtLeast(0f) * progress.coerceIn(0f, 1f)`（底部占位收缩量随滑出进度线性插值，两端钳位；底栏高小于系统安全区时不放大）与 `mailBarGapDp(hideBar, space) = if (hideBar) MailBottomSpace.SystemOnly.gapDp else space.gapDp`（隐藏期间固定使用释放后的 8dp 间距）。
  - `app/src/main/kotlin/app/shixin/mail/MainActivity.kt`：新增 `private class AnimatedMailInset : PaddingValues`，包装 `header.contentPadding(pad, density)`，只在 `calculateBottomPadding()`（LazyList 的 measure 策略在 measure 阶段调用）读取 `barSlide.value`，组合阶段不读取，因此 240ms 滑出动画只触发重测量、不触发整页重组；`progress = (barSlide.value / BottomBarTravel.toPx()).coerceIn(0f, 1f)`，`bottomPx = (basePx - mailBarShrinkPx(basePx, systemBottomPx, progress)).coerceAtLeast(0f)`；`enabled = !remoteSel && !selecting`（远程筛选与多选批量操作栏保留原有空间）。`systemBottomPx` 在 Scaffold 之外、`consumeWindowInsets(pad)` 之前取 `WindowInsets.systemBars.union(WindowInsets.displayCutout).getBottom(density).toFloat()`，与 COUI Scaffold 在 bottomBar 槽为空时使用的 inset 并集一致。收件箱 `LazyColumn` 的 `contentPadding` 由 `if (remoteSel) pad else inset` 改为 `if (remoteSel) pad else animatedInset`；`endGap` 由 `bottomSpace.gapDp.dp` 改为 `mailBarGapDp(hideBar, bottomSpace).dp`。`canReleaseMailBar(hideBar, slideFinished)` 与 `remember(hideBar)` 把 `bottomSpace` 重置回 `WithBar` 的逻辑保持不变。
  - `app/src/check/MailTabsCheck.kt`：新增 `mailBarShrinkPx` 断言（p=0 收缩 0、p=1 收缩到底栏高 − 安全区、p=0.5 收缩一半、`padBottom < systemBottom` 不放大、progress 越界钳位）与 `mailBarGapDp` 断言（隐藏时恒为 8dp、显示时 `WithBar` 为 16dp、隐藏态 `WithBar`/`SystemOnly` 相等）；对 safe ∈ {0,24,48} × measured ∈ {76,112,120} 以 1% 步进验证底部 padding 单调不增且不低于系统安全区，p=1 精确等于系统安全区。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步。
- 数值连续性说明（为什么释放槽位零跳变）：设 `S` 为系统安全区底部 inset（px），`H` 为 `WithBar` 时列表底部的 base bottom（底栏实测高 + 16dp，px）。滑出进度 `p` 从 0→1 时底部 padding = `H − (H − S) × p`；隐藏期间 `endGap` 恒为 8dp（`mailBarGapDp(true, *)`），所以 p=1 时底部 padding 正好是 `S + 8dp`。`bottomSpace` 从 `WithBar` 释放为 `SystemOnly` 后 base bottom 变为 `S`，`mailBarShrinkPx(S, S, p) = 0`，底部 padding 仍为 `S + 8dp`——释放前后恒等，没有任何单帧变化。底栏重新滑入时 `hideBar` 变 false、`remember(hideBar)` 把 `bottomSpace` 重置回 `WithBar`，`barSlide` 从 end→0 使 p 从 1→0，底部 padding 连续恢复为 `H`。
- 验证命令与退出码（证据位于 `output/ref148-build/`）：
  - `bash check-mail.sh`：exit 0（`check-mail.log`、`check-mail.exit`），输出含 `Mail tabs OK: ... mail bar release, continuous bottom shrink, safe area and 8dp gap` 及全部离线 Kotlin/shell 检查通过。
  - 原生库：`app/src/main/jniLibs/arm64-v8a/libshixin.so` 已存在（2360 bytes），直接打包进 APK，`unzip -Z1` 验证存在。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 1m 45s`（47 actionable tasks: 16 executed, 31 up-to-date），含 `:app:lintVitalRelease`，未跳过 Lint。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:...`／`--key-pass file:...` 读取）签名至 `output/ref148-build/Shixin-0.6.128-release.apk`，exit 0（`apksigner-sign.exit`）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`，同步为 `output/release-148-verify.txt`）：`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`、`zipalign.log`）；`unzip -tq`：exit 0（`No errors detected in compressed data`）；`unzip -Z1` 包含 `lib/arm64-v8a/libshixin.so`（exit 0）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='148' versionName='0.6.128-slide-follow-fix'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`。
  - APK 大小与 SHA-256：32,121,504 bytes，SHA-256 `341a100f0b15114e6b425ccbacc39655f780d938d9e9b5b7bb5cb8892a9a401f`。
- 交付路径：以下四份经 `sha256sum` 与 `cmp` 逐对复核完全一致（32,121,504 bytes，SHA-256 `341a100f0b15114e6b425ccbacc39655f780d938d9e9b5b7bb5cb8892a9a401f`）：
  - `output/ref148-build/Shixin-0.6.128-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-148-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`
  - `/var/minis/attachments/Shixin-0.6.128-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未推送 GitHub。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.128.bundle`。
- 限制／未验证：本沙箱没有 Android 运行时，未执行 ART 冒烟测试；未在真机验证底栏滑出／滑入全过程、按住上拉不松手到底、惯性滚动、多选切换与上拉加载并发时的实际渲染、触摸与占位表现；`hideBar` 切换瞬间 `endGap` 在 16dp↔8dp 之间的 8dp 离散变化为已知行为（不随滑出进度插值）；离线逻辑回归与 Release 构建／Lint／签名校验通过不代表真机交互结果；未访问真实邮箱；本版不声称所有历史问题均已解决。

## v0.6.129 上拉到底直接停住（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 148 → 149，versionName `0.6.128-slide-follow-fix` → `0.6.129-pull-static-fix`；正式稳定版。源码修复已由上一 Subagent 完成并经主 Agent 审核通过；本发布阶段仅递增版本号、同步 `README.md`／`HANDOFF.md`，并执行离线回归、Release 构建、签名、校验与交付同步；未安装、未打 tag、未推送 GitHub、未上传 APK。Git 分支 `main`，上一提交 `5be427e`（v0.6.128），本版提交信息 `拾信 v0.6.129：上拉到底立即停住（底栏隐藏即切换占位、去掉跟手拉伸）`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.129.bundle`。
- 上一已交付稳定版：`0.6.128-slide-follow-fix`（versionCode 148，32,121,504 bytes，SHA-256 `341a100f0b15114e6b425ccbacc39655f780d938d9e9b5b7bb5cb8892a9a401f`），旧包已备份为 `/var/minis/shared/Shixin/Shixin-0.6.128-release.apk`；本版不覆盖其历史记录。
- 问题（v0.6.128 遗留的突兀感）：
  - v0.6.128 让列表底部占位随 240ms 滑出进度逐帧收缩，虽然释放槽位前后数值恒等、没有单帧跳变，但用户在列表底部**按住上拉不松手**一路拖到底时，仍能看到底部占位在滑出期间一点点被抽走、内容跟着重新布局，观感依旧“突兀”。
  - 用户明确要求“直接拉不起来”：上拉不松手一路拖到底时，列表到顶就停住，不再被拉起、下滑或回弹，也不留空白；上拉加载更早时也不需要列表跟手拉伸。
- 改动文件与逻辑：
  - `app/src/main/kotlin/app/shixin/mail/MainActivity.kt`：删除 `AnimatedMailInset`（随滑出进度逐帧收缩的 `PaddingValues`），新增私有 `private class HidingMailInset(base: PaddingValues, bottom: Dp)`，其 `calculateBottomPadding()` 直接返回固定 `bottom`；Scaffold 外、`consumeWindowInsets(pad)` 之前新增 `systemBottomDp = with(density){ systemBottomPx.toDp() }`（`systemBottomPx` 仍取自 `WindowInsets.systemBars.union(WindowInsets.displayCutout).getBottom(density)`，与 COUI Scaffold 空 bottomBar 槽的 inset 并集一致）；列表 `contentPadding` 由 `if(remoteSel)pad else animatedInset` 改为 `if(remoteSel)pad else listInset`，其中 `listInset = remember(inset, hideBar, systemBottomDp, remoteSel, selecting){ if(!remoteSel && !selecting && hideBar) HidingMailInset(inset, systemBottomDp) else inset }`——`hideBar` 一翻转（240ms 滑出动画开始的那一帧）列表底部占位就一步切到系统安全区；`endGap = mailBarGapDp(hideBar, bottomSpace).dp` 保持，隐藏期间恒为 8dp；`canReleaseMailBar(hideBar, slideFinished)` 与 `remember(hideBar)` 把 `bottomSpace` 重置回 `WithBar` 的逻辑不变。同时删除收件箱 `LazyColumn` 上的 `.graphicsLayer{ translationY = -footerStretchPx }`（上拉跟手拉伸位移）。
  - `app/src/main/kotlin/app/shixin/mail/OlderPull.kt`：删除 `OlderPullController.displayReveal`／`updateDisplayReveal` 及其在 `consume`／`dragDown` 中的赋值、删除 `OlderPullEffects` 中把拉伸回弹到 0 的 `LaunchedEffect`（连带删除 `animate` 与 `Density` 导入）、删除 `Density.footerStretchPx`；`OlderPullFooter` 画卡片 bounds 由 `Size(size.width, size.height - gap.roundToPx() + footerStretchPx(controller, gap))` 改为 `Size(size.width, size.height - gap.roundToPx())`，`Row` 去掉 `Modifier.graphicsLayer{ translationY = footerStretchPx(controller, gap)/2f }`，保留 `semantics(mergeDescendants = true)`、无障碍进度语义与箭头旋转。上拉阈值 64dp（`OLDER_PULL_THRESHOLD_DP`）、`olderPullReveal`／阻尼与松手加载状态机、页脚箭头与「松开加载更多」等文案提示均未改动。
  - `app/src/main/kotlin/app/shixin/mail/MailTabs.kt`：删除 `mailBarShrinkPx` 与 `olderFooterStretch`；保留 `canReleaseMailBar(hideBar, slideFinished)` 与 `mailBarGapDp(hideBar, space)`（隐藏期间固定 8dp）。
  - `app/src/check/MailTabsCheck.kt`：删除 `mailBarShrinkPx` 逐帧收缩断言与 `olderFooterStretch` 拉伸断言，保留 `mailBarGapDp`、`canReleaseMailBar`、COUI 17 底部槽位契约与上拉状态机断言，`Mail tabs OK` 摘要行改为 `fixed height (no pull stretch)` 与 `instant static bottom space`。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步。
- 连续性说明（为什么到顶即停、释放槽位仍是空操作）：
  - `hideBar` 在 240ms 滑出动画**开始**时就翻转，此刻 `listInset` 的底部 padding 立即取 `systemBottomDp`，`mailBarGapDp(true, *)` 使 `endGap` 同时为 8dp，因此列表最后一张卡片到屏幕底的实际距离是 `系统安全区 + 8dp`，与之后 `bottomSpace` 由 `WithBar` 释放为 `SystemOnly` 的静止位置（`SystemOnly.gapDp == 8`、base bottom == 系统安全区）完全一致——释放槽位时数值恒等，没有任何单帧变化。
  - 因为这一步发生在滑出动画开始时、用户还要再滑一段才能贴近列表末尾，列表到达底部前布局已是最终状态：按住上拉到底时没有可被抽走的占位，也没有跟手拉伸位移，列表到顶即停住，不会被拉起、下滑或回弹，也不留空白。
  - 底栏重新显示（`hideBar` 变 false）时 `remember(hideBar)` 把 `bottomSpace` 重置回 `WithBar`，`listInset` 回到 `inset`、`endGap` 回到 16dp，恢复原有间距；多选／远程筛选（`selecting`／`remoteSel`）仍使用原始 `pad`，为操作栏保留空间。
- 验证命令与退出码（证据位于 `output/ref149-build/`）：
  - `bash check-mail.sh`：exit 0（`check-mail.log`、`check-mail.exit`），输出含 `Mail tabs OK: ... inline footer visibility, states, corners and fixed height (no pull stretch); mail bar release, instant static bottom space, safe area and 8dp gap` 及全部离线 Kotlin/shell 检查通过。
  - 原生库：`app/src/main/jniLibs/arm64-v8a/libshixin.so` 已存在（2360 bytes，SHA-256 `492e4c22f044d55897978cc6d4ece1747f9f91809c745c3f4db5d29516d38968`，上一轮已用 rustc+ld.lld 生成），直接打包进 APK，`unzip -Z1` 验证存在。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 3m 52s`（47 actionable tasks: 16 executed, 31 up-to-date），含 `:app:lintVitalRelease`，未跳过 Lint。`source-before.sha256`／`source-after.sha256` 经 `cmp` exit 0 逐字节一致（`source-diff.txt` 记录 `sources identical`）。
  - `git diff --check`：exit 0（`git-diff-check.exit`）。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:...`／`--key-pass file:...` 读取）签名至 `output/ref149-build/Shixin-0.6.129-release.apk`，exit 0（`apksigner-sign.exit`）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`，同步为 `output/release-149-verify.txt`）：`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`、`zipalign.log`）；`unzip -tq`：exit 0（`unzip-test.log`：`No errors detected in compressed data`）；`unzip -Z1` 包含 `lib/arm64-v8a/libshixin.so`（`libshixin.exit` 0）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='149' versionName='0.6.129-pull-static-fix'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`（grep 无匹配）。
  - APK 大小与 SHA-256：32,121,504 bytes，SHA-256 `b4da7d10fcb6d8b3914d016684c2b4c1cecb2f2de297b2ce6dc00e5646c4579a`。
- 交付路径：以下四份经 `sha256sum` 与 `cmp` 逐对复核完全一致（32,121,504 bytes，SHA-256 `b4da7d10fcb6d8b3914d016684c2b4c1cecb2f2de297b2ce6dc00e5646c4579a`）：
  - `output/ref149-build/Shixin-0.6.129-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-149-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`
  - `/var/minis/attachments/Shixin-0.6.129-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未推送 GitHub。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.129.bundle`。
- 限制／未验证：本沙箱没有 Android 运行时，未执行 ART 冒烟测试；未在真机实测底栏隐藏瞬间占位一步切换与上拉到底的实际渲染、触摸和惯性滚动表现；底栏隐藏瞬间列表底部留白空间是一次性切换（不再渐变），若用户恰在底栏滑出 240ms 内已贴近列表末尾，会看到一次到位而不是连续过渡（这是本版“直接拉不起来”的预期取舍）；离线逻辑回归与 Release 构建／Lint／签名校验通过不代表真机交互结果；未访问真实邮箱；本版不声称所有历史问题均已解决。

## v0.6.130 发件类型卡片改版（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 149 → 150，versionName `0.6.129-pull-static-fix` → `0.6.130-notice-card-ui`；正式稳定版。UI 与回归断言由阶段 1 Subagent 完成并经主 Agent 审核 diff 与断言通过，本发布阶段递增版本号、同步 `README.md`／`HANDOFF.md`，并执行离线回归、Release 构建、签名、校验、交付同步与本地提交；未安装、未打 tag、未推送 GitHub、未上传 APK。Git 分支 `main`，上一提交 `3de30ab`（v0.6.129），本版提交信息 `拾信 v0.6.130：发件类型卡片改版（胶囊标签、分割线、带箭头操作行）`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.130.bundle`。
- 上一已交付稳定版：`0.6.129-pull-static-fix`（versionCode 149，32,121,504 bytes，SHA-256 `b4da7d10fcb6d8b3914d016684c2b4c1cecb2f2de297b2ce6dc00e5646c4579a`），旧包已备份为 `/var/minis/shared/Shixin/Shixin-0.6.129-release.apk`；本版不覆盖其历史记录。
- 用户需求（附参考图）：
  - 图 A（自动识别到的通知号）：卡片头部左「通知号」大号加粗（约 20sp），右「自动识别」绿色胶囊标签（浅绿底、深绿粗体字、全圆角）；下方一条左右各缩进 16dp 的分割线；再下一行操作「设为普通地址」蓝色文字在左、右侧灰色右箭头。
  - 图 B（手动设置为普通发件人）：头部左「普通发件人」大号加粗，右「手动设置」蓝色胶囊标签（accent 淡底 + accent 蓝粗体字）；分割线；操作行「设为通知号」蓝色在左 + 右侧灰色箭头；再一条分割线；操作行「恢复自动识别」灰色在左 + 右侧灰色环形恢复箭头图标。
  - 用户补充（实现过程中明确）：**不要显示「当前识别类型」这个副标题**，手动设置态也不要；头部只保留大号加粗标题 + 右侧胶囊标签，标题垂直居中。该副标题未实现，并在回归脚本中改为禁止出现，防止以后被加回。
- 改动文件与逻辑：
  - `app/src/main/kotlin/app/shixin/mail/ContactDetailUi.kt`：新增 `import com.itos.coui.theme.CouiTheme`；新增私有 `contactRestoreIcon`（路径 `M4 12A8 8 0 1 1 6.3 17.7 M4 6V12H10`，`strokeLineWidth = 1.8f`、Round cap/join、`SolidColor(Color.Black)`，与 `FolderView.kt` 的 `folderRestoreIcon` 同几何，由 tint 着色）；新增私有 `@Composable ContactNoticeBadge(text, background, foreground)`（`Box(Modifier.clip(RoundedCornerShape(50)).background(background).padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center)` + `T(text, 13, true, foreground, lines = 1)`，即全圆角胶囊 + 13sp SemiBold 单行）；新增私有 `@Composable ContactNoticeAction(label, color, icon, enabled, onClick)`（`Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically)`，左侧 `T(label, 15, c = color.copy(alpha = alpha), m = Modifier.weight(1f), lines = 1)`，右侧 `Icon(Modifier.size(17.dp), imageVector = icon, contentDescription = null, tint = colors.onSurfaceVariant.copy(alpha = alpha))`，`alpha = if (enabled) 1f else .38f` 使禁用时文字与图标同时降到 38% 透明度且不可点）。`ContactDetailPage` 顶部新增 `val dark = CouiTheme.isDark`；`if (canSetNotice) { MailForm("发件类型") { … } }` 内整体替换为：头部 `Row(padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically)`，左 `T(if (primaryNotice) "通知号" else "普通发件人", 20, true, colors.onSurface, m = Modifier.weight(1f), lines = 1)`，右 `ContactNoticeBadge`——`primaryManual` 时 `text = "手动设置"`、`background = colors.accentOnSurface.copy(alpha = .12f)`、`foreground = colors.accentOnSurface`，否则 `text = "自动识别"`、`background = if (dark) Color(0xFF1D3A2A) else Color(0xFFE8F5EC)`、`foreground = if (dark) Color(0xFFBFE6CB) else Color(0xFF1E6B3A)`（与 `GoogleTranslationUi` 的 COMPLETE 状态同色）；头部下方 `Divider(startIndent = 16.dp, endIndent = 16.dp)`；`primaryNotice` 时 `ContactNoticeAction(label = "设为普通地址", color = colors.accentOnSurface, icon = contactChevronRight, enabled = canModify, onClick = { if (canModify) applyNotice(false) })`，否则 `label = "设为通知号"` 配 `applyNotice(true)`；`primaryManual` 时再一条 `Divider(startIndent = 16.dp, endIndent = 16.dp)` 与 `ContactNoticeAction(label = "恢复自动识别", color = colors.onSurfaceVariant, icon = contactRestoreIcon, enabled = canModify, onClick = { if (canModify) applyNotice(null) })`。删除旧的右侧 12sp 灰字「自动识别／手动设置」、旧右对齐 `ContactLinkText` 操作块及其外层 `Row(horizontalArrangement = Arrangement.End)`；旧文案「标记为通知号」彻底删除。未改动 `ContactActionEntry`、`ContactLinkText`（仍用于错误横幅）、`ContactIconButton` 等既有组件，也没有保留死代码或无用 import。
  - `app/src/check/ContactPolishCheck.sh`：必需 label 列表里 `标记为通知号` 改为 `设为通知号`（现为 `通知号`／`普通发件人`／`手动设置`／`自动识别`／`设为普通地址`／`设为通知号`／`恢复自动识别`）；新增 forbid `标记为通知号` 与 `当前识别类型`（同时作用于 `ContactDetailPage` 抽取文本与整个 `ContactDetailUi.kt`）；新增 1b 段断言（约 200 行）：用 `block_after_marker` 取出 `if (canSetNotice) { … }` 发件类型段、用新增的 `call_args` 做平衡括号参数提取，逐项校验 20sp 加粗标题、恰好 2 个 `ContactNoticeBadge` 且文本集合为 `{自动识别, 手动设置}`、自动胶囊深/浅绿配色、手动胶囊 accent 配色、`ContactNoticeBadge` 的 `RoundedCornerShape(50)`／内距／13sp SemiBold 单行、`CouiTheme.isDark` 与 import、恰好 2 条 16dp 缩进 `Divider`、恰好 3 个 `ContactNoticeAction` 及各自的颜色/图标/`enabled = canModify`/`applyNotice` 守卫、`ContactNoticeAction` 的 48dp 行高／`Role.Button`／`.38f` 禁用 alpha／17dp 图标与灰色 tint、forbid 旧 `ContactLinkText(`／`Arrangement.End`／旧灰字状态／`"当前识别类型"`、`contactRestoreIcon` 的路径与 stroke 参数；保留原有三条 `if (canModify) applyNotice(false/true/null)` 守卫与 `store.setNotice` 唯一性等断言；收尾 `Contact polish check OK` 摘要加入 notice card 说明。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步（README 当前基线行、功能说明版本行与联系人「发件类型」新文案；HANDOFF 顶部「当前状态」两条与本章节）。
- 保持不变的逻辑：`primaryNotice`、`primaryManual`、`canSetNotice`、`canModify` 的取值与含义不变；`local fun applyNotice(value: Boolean?)` 仍是全文件唯一一处 `store.setNotice(primaryEmail, value)` 调用，写入前清本地/仓库 error、不弹 toast；`if (canSetNotice) { MailForm("发件类型") { … } }` 外层门控、三处 `if (canModify) applyNotice(...)` 守卫写法与禁用条件完全沿用；其余卡片、对话框与页面未涉及。
- 回归脚本的故意回退验证（在 `/tmp` 副本上做，不污染仓库）：注入 13 项回退——改回「标记为通知号」、胶囊形状改 `RoundedCornerShape(6.dp)`、加回「当前识别类型」、恢复行图标换 `contactChevronRight`、去掉 `if (canModify)` 守卫、删掉手动态分割线、缩短「自动识别」、标题 20sp→15sp、胶囊字重改非粗体、禁用 alpha 改 `1f`、去掉深色主题选色、恢复箭头 cap 改 Butt、旧 `ContactLinkText` 回归——全部按预期 FAIL；未变异副本基线 exit 0。
- 验证命令与退出码（证据位于 `output/ref150-build/`）：
  - `bash check-mail.sh`：exit 0（`check-mail.log`），输出含 `Contact dialog check OK`、`Contact polish check OK: … notice card = 20sp title + full-radius 自动识别/手动设置 pill + inset dividers + 设为普通地址/设为通知号/恢复自动识别 rows with chevron/restore icon, .38f disabled alpha, no legacy 标记为通知号/当前识别类型 labels; …`、`Fix regression check OK` 及全部离线 Kotlin／shell 检查通过；本地提交后再跑一次仍 exit 0。
  - 原生库：`rustc --crate-type lib -C panic=abort -O --emit=obj core/src/lib.rs -o output/core.o` + `ld.lld -shared -z defs -z max-page-size=16384 -soname libshixin.so output/core.o -o app/src/main/jniLibs/arm64-v8a/libshixin.so` 生成（2360 bytes，SHA-256 `492e4c22f044d55897978cc6d4ece1747f9f91809c745c3f4db5d29516d38968`，与上一版同值），`unzip -Z1` 验证已打进 APK。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`），`BUILD SUCCESSFUL in 3m 4s`（47 actionable tasks: 47 executed），日志含 `:app:lintVitalRelease`，未跳过 Lint，无 `error:` 行、无 `ContactDetailUi` 相关警告。本次是阶段 1 之后**首次**真正编译 `ContactDetailUi.kt`（离线回归不编译 Compose UI 文件），一次通过，未做任何编译修复。
  - dex 抽查（`unzip -p <apk> 'classes*.dex' | grep -a -c`）：`设为通知号` 1、`设为普通地址` 1、`恢复自动识别` 1、`自动识别` 2、`手动设置` 1、`ContactNoticeBadge` 3、`ContactNoticeAction` 3；`当前识别类型` 0、`标记为通知号` 0——确认新卡片文案与组件已打进 APK、旧文案已彻底消失。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:.signing/apksigner-passwords.txt`／`--key-pass file:.signing/apksigner-passwords.txt` 读取，未输出密码内容）签名至 `output/ref150-build/Shixin-0.6.130-release.apk`，exit 0（`apksigner-sign.exit`）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`，同步为 `output/release-150-verify.txt`）：`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`）；`unzip -tq`：exit 0（`unzip-test.log`：`No errors detected in compressed data`）；`unzip -Z1` 包含 `lib/arm64-v8a/libshixin.so`。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='150' versionName='0.6.130-notice-card-ui'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`（grep 无匹配）。
  - APK 大小与 SHA-256：32,121,504 bytes，SHA-256 `5c6751438feb8d0b6a3d53b117ac8f494f0f583bc464d5e529743da5b650b903`。
- 交付路径：以下四份经 `sha256sum` 与 `cmp` 逐对复核完全一致（32,121,504 bytes，SHA-256 `5c6751438feb8d0b6a3d53b117ac8f494f0f583bc464d5e529743da5b650b903`）：
  - `output/ref150-build/Shixin-0.6.130-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-150-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`（旧包已备份为 `/var/minis/shared/Shixin/Shixin-0.6.129-release.apk`）
  - `/var/minis/attachments/Shixin-0.6.130-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未推送 GitHub。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.130.bundle`。
- 限制／未验证：本沙箱没有 Android 运行时，未执行 ART 冒烟测试（`BUILD.md` 第 7 节的固定 10 项 Smoke 未运行）；未在真机或模拟器查看新卡片的实际渲染与触摸表现（胶囊圆角与字重、16dp 缩进分割线、48dp 行高、深色模式下深绿胶囊配色、手动设置态两行操作与第二条分割线、禁用态 38% 透明度）；离线逻辑回归与 Release 构建／Lint／签名校验通过不代表真机视觉与交互结果；未访问真实邮箱；本版不声称所有历史问题均已解决。

## v0.6.131 写信页收件人 chips 内联输入栏（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 150 → 151，versionName `0.6.130-notice-card-ui` → `0.6.131-recipient-inline-chips`；正式稳定版。UI 与回归断言由阶段 1 Subagent 完成并经主 Agent 审核 diff 与断言通过，本发布阶段递增版本号、同步 `README.md`／`HANDOFF.md`，并执行离线回归、Release 构建、签名、校验、交付同步与本地提交；未安装、未打 tag、未推送 GitHub、未上传 APK。Git 分支 `main`，上一提交 `27b7e8d`（v0.6.130），本版提交信息 `拾信 v0.6.131：写信页收件人 chips 内联到输入栏（多选换行，去掉下方标签行）`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.131.bundle`。
- 上一已交付稳定版：`0.6.130-notice-card-ui`（versionCode 150，32,121,504 bytes，SHA-256 `5c6751438feb8d0b6a3d53b117ac8f494f0f583bc464d5e529743da5b650b903`），旧包已备份为 `/var/minis/shared/Shixin/Shixin-0.6.130-release.apk`；本版不覆盖其历史记录。
- 用户需求（附参考图）：
  - 目标图：写信页「收件人」输入栏里，灰色「收件人」标签后面直接跟一排圆角胶囊 chips，光标在 chips 之后的同一行继续输入；选择多个联系人时 chips 在输入栏内自动换行。
  - 现状：已选联系人被渲染在输入栏下方另起的一行（横向可滚动），输入栏内只显示缩略文本。
  - 用户原话：「直接把选择的联系人缩小放到输入栏，像图一一样…选择多个联系人就像图一一样」。
- 改动文件与逻辑：
  - `app/src/main/kotlin/app/shixin/mail/RecipientUi.kt`（阶段 1 改动，本阶段未再改源码）：
    - `RecipientEditor` 去掉外层 `Column`，不再在字段下方渲染第二行 chips；改为单行 `RecipientFieldRow`，并把模型值仍保留为原始地址字符串（草稿校验、发送、`Outbox.kt` 纯函数全部沿用）。
    - chips 与可编辑尾部切分：`val tokens = remember(value) { recipientTokens(value) }`，`lastToken = tokens.lastOrNull()`，`separated = lastToken != null && value.trimEnd().length > lastToken.end`（分隔符已闭合）；`lastIsChip = separated || (lastToken.address.isNotEmpty() && (committedTail || !focused))`；`chipCount` 决定渲染几个 chip，`tailText` 为未提交的尾部文本，`tailPrefix` 为已提交前缀（`separated` 时补 `" "`，否则补 `", "`），输入时用 `tailPrefix + typed` 重建原始字符串。
    - `committedTail`：`onFocusChanged` 置 `true`（焦点变化把完整地址收成 chip），picker `onConfirm` 置 `true`（通讯录多选确认后立即变成 chips），`change` 文本变更置 `false`（不完整文本留在输入区继续编辑）。
    - 新增私有 `RecipientFieldRow`：`Box` + `drawBehind` 画下划线（16dp 左右缩进、常态 `colors.outlineVariant` 0.33dp、聚焦 `colors.accent` 1dp，`animateFloatAsState` + `tween(durationMillis = 250)` 过渡），外层 `Row(defaultMinSize(minHeight = 52.dp), padding(horizontal = 16.dp, vertical = 10.dp))`；内部自定义 `Layout` 按固定子序测量「灰色标签 → 每个已提交 chip → `BasicTextField`」，`cursor + item.width > rowWidth` 时换行，剩余宽度不足 `minInput = 96.dp` 时输入框单独占一行，用 `placeRelative` 逐行放置并在每行内垂直居中；尾部 44dp 通讯录图标槽位仍固定在行尾（`enabled && focused` 才显示，26dp 图标，点击 `pickerOpen = true`）。
    - `BasicTextField`：`KeyboardType.Email`、`autoCorrectEnabled = false`、过滤换行、`cursorBrush = SolidColor(colors.accent)`、4096 长度限制、`semantics { contentDescription = label }`。
    - 新增私有 `RecipientChip`：`colors.outlineVariant` 底色、`RoundedCornerShape(11.dp)`、`padding(horizontal = 10.dp, vertical = 5.dp)`，内含 14dp `VipCrown`（VIP）、14sp SemiBold 单行文字（`recipientChipLabel` 缩略名称、`widthIn(max = 200.dp)`）、`×`；`contentDescription = "移除 $text"`，点击 `removeRecipient(value, index)` 按 token 顺序移除。
    - 删除私有 `RecipientDisplayTransformation`（旧的 `VisualTransformation` 缩略显示）与旧的字段下方横向滚动 chip 行；`Outbox.kt`（`recipientTokens`／`recipientChipLabel`／`removeRecipient`／`pickRecipients`／`RecipientDisplayMap`）等纯函数未改。
  - `app/src/check/ContactPolishCheck.sh`：新增 3c-1 段断言——`RecipientFieldRow`／`RecipientChip` 存在、编辑器渲染内联字段行与 chips、`removeRecipient(value, index)` 保序移除、`BasicTextField`／`KeyboardType.Email`／accent 光标／4096 限制／`Layout` 换行／`placeRelative`／250ms 下划线动画／16dp 缩进／0.33dp 常态线／`contentDescription = label`、chips 切分规则（`separated`、`committedTail` 三处置位、`tailPrefix + typed`、`chipCount`）、`content =` 流内必须同时出现标签、`key(index) { chip(index) }` 与 `BasicTextField`、换行条件与输入框独占一行条件；forbid 旧的 `horizontalScroll`／`rememberScrollState()`／`val removable`／`Arrangement.spacedBy(6.dp)` 与编辑器内独立 `Row(`；摘要追加 `recipient chips inline in the recipient input row`。
  - `app/src/check/OutboxCheck.kt`：新增 `chipsAndTail(raw, committed)` 数据契约辅助与 18 条断言，覆盖分隔符闭合、未闭合尾部、焦点提交、空值、带引号显示名、全角分隔符、picker 追加后立即成 chip、`removeRecipient` 后保留未提交尾部等。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步（README 当前基线行、功能说明版本行、收件人／写信两条功能说明追加 v0.6.131 行为；HANDOFF 顶部「当前状态」两条与本章节）。
- 保持不变的逻辑：模型值仍是原始地址字符串（chips 只是渲染层拆分）；`Outbox.kt` 纯函数与草稿／发送数据格式未变；通讯录选择器的多选、防重、默认邮箱与别名规则未变；主题／正文输入栏与 `ComposeFieldRow` 未改动。
- 验证命令与退出码（证据位于 `output/ref151-build/`）：
  - `bash check-mail.sh`：exit 0（`check-mail.log`、`check-mail.exit`），输出含 `Contact dialog check OK`、`Contact polish check OK: … recipient chips inline in the recipient input row …`、`Fix regression check OK`、`Outbox checks OK (local only)` 及全部离线 Kotlin／shell 检查通过；本地提交后再跑一次仍 exit 0（同一份日志已覆盖为提交后的运行结果）。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 2m 17s`（47 actionable tasks: 17 executed, 30 up-to-date），日志含 `:app:lintVitalRelease`，未跳过 Lint，无 `error:` 行。本次是阶段 1 之后**首次**真正编译新的 `RecipientUi.kt`（离线回归不编译 Compose UI 文件），一次通过，**未做任何编译修复**；唯一告警是 `RecipientUi.kt:226:21` 的 `BasicTextField(value: String, …)` 过载已废弃提示（改用 `TextFieldState` 过载），不影响产物，本版不改设计。
  - dex 抽查（`unzip -p <apk> 'classes*.dex' | grep -a -c`）：`RecipientFieldRow` 6、`RecipientChip` 3、`committedTail` 1、`recipientTokens` 1、`tailPrefix` 2、`BasicTextField` 45；`RecipientDisplayTransformation` 0——确认新的内联 chips 组件已打进 APK、旧的 `VisualTransformation` 已彻底消失。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:.signing/apksigner-passwords.txt`／`--key-pass file:.signing/apksigner-passwords.txt` 读取，日志 `apksigner-sign.log` 只有 JVM 原生访问告警，未输出密码内容）签名至 `output/ref151-build/Shixin-0.6.131-release.apk`，exit 0（`apksigner-sign.exit`）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`，合并进 `verify.txt`，同步为 `output/release-151-verify.txt`）：`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 false，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`，证书 DN `CN=Shixin Release, O=Shixin, C=CN`，RSA 3072。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`、`zipalign.log` 为空）；`unzip -tq`：exit 0（`unzip-test.log`：`No errors detected in compressed data`）；`unzip -Z1` 包含 `lib/arm64-v8a/libshixin.so`（`libshixin-entry.txt`）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='151' versionName='0.6.131-recipient-inline-chips'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`（`grep -n application-debuggable` 无匹配，退出码 1）。
  - APK 大小与 SHA-256：32,137,888 bytes，SHA-256 `0a98f48d83c32aa0bd6f53e5f2123e5708455b5bd0bbde660a138875db86d252`；`output/release-SHA256SUMS` 记录 `output/Shixin-release.apk`，`sha256sum -c` 通过。
- 交付路径：以下四份经 `sha256sum` 与 `cmp` 逐对复核完全一致（32,137,888 bytes，SHA-256 `0a98f48d83c32aa0bd6f53e5f2123e5708455b5bd0bbde660a138875db86d252`）：
  - `output/ref151-build/Shixin-0.6.131-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-151-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`（旧包已备份为 `/var/minis/shared/Shixin/Shixin-0.6.130-release.apk`）
  - `/var/minis/attachments/Shixin-0.6.131-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未推送 GitHub。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.131.bundle`。
- 限制／未验证：本沙箱没有 Android 运行时，未执行 ART 冒烟测试（`BUILD.md` 第 7 节的固定 10 项 Smoke 未运行）；未在真机或模拟器验证新输入栏的实际渲染与交互——多 chips 换行时机与行高、光标在 chips 之后的位置与可点击性、点空白聚焦／失焦、IME 组合输入（拼音预编辑）时 `tailPrefix + typed` 的拼接、收件人／抄送／密送三处表现一致性、下划线与主题／正文行的对齐、深色模式 chip 底色与 VIP 皇冠对比度——都需要真机确认；离线逻辑回归与 Release 构建／Lint／签名校验通过不代表真机视觉与交互结果；未访问真实邮箱；本版不声称所有历史问题均已解决。

## v0.6.132 选择收件人页改版、通讯录图标与草稿弹窗按钮统一（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 151 → 152，versionName `0.6.131-recipient-inline-chips` → `0.6.132-picker-redesign`；正式稳定版。UI 与回归断言由阶段 1 Subagent 完成并经主 Agent 审核 diff 与断言通过，本发布阶段递增版本号、同步 `README.md`／`HANDOFF.md`，并执行离线回归、Release 构建、签名、校验、交付同步与本地提交；未安装、未打 tag、未推送 GitHub、未上传 APK／Release。Git 分支 `main`，上一提交 `11342e8`（v0.6.131），本版提交信息 `拾信 v0.6.132：选择收件人页改版（右侧多选、A–Z 滑动索引气泡、新搜索栏）+ 通讯录图标与草稿弹窗按钮统一`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.132.bundle`。
- 上一已交付稳定版：`0.6.131-recipient-inline-chips`（versionCode 151，32,137,888 bytes，SHA-256 `0a98f48d83c32aa0bd6f53e5f2123e5708455b5bd0bbde660a138875db86d252`），旧包已核对原 SHA-256 后备份为 `/var/minis/shared/Shixin/Shixin-0.6.131-release.apk`；本版不覆盖其历史记录。
- 用户需求（附参考图与原话）：
  - 通讯录图标问题原话：「有点扁、没右对齐贴边」。
  - 选择收件人页与保存草稿弹窗需求原话（参考第二张图效果）：「改成第二张图的效果，多选框在右侧，不要显示默认/通知气泡，不论多少联系人，右侧字母筛选都是从A-Z，并且字母可以按着上下滑动，点击或滑动字母时，被选中的字母左边显示放大的字母气泡，搜索栏也太难看也改一下，之前的'不保存'按钮都统一为白底」。
  - 目标效果拆解：① 选择收件人页行顺序改为头像 → 姓名/邮箱 → 最右多选框，去掉「默认」「通知」文字标签；② 不论联系人多少、是否有对应分组，右侧字母列始终固定为 A–Z + #（27 项），支持按住上下滑动连续定位；③ 点击／滑动字母时，字母列左侧显示当前选中字母的放大圆形气泡；④ 搜索栏改成紧凑、美观的圆角搜索框；⑤ 写信页通讯录图标改为竖向小本子比例并右对齐贴边（对齐下划线右端）；⑥ 「要保存草稿吗？」弹窗里的「不保存」与「保存」「取消」统一弹窗白底（去掉单独的灰底按钮），「不保存」保留红字。
- 改动文件与逻辑：
  - `app/src/main/kotlin/app/shixin/mail/ContactIcons.kt`（阶段 1 改动，本阶段未改逻辑）：`ContactAddressBookIcon` 重画为竖向小本子——24 viewport，圆角封面主体 `M8 2.6H16Q18.6 2.6 18.6 5.2V18.8Q18.6 21.4 16 21.4H8Q5.4 21.4 5.4 18.8V5.2Q5.4 2.6 8 2.6Z`（13.2×18.8），左侧三条装订环 `M3.6 7.4H5.4M3.6 12H5.4M3.6 16.6H5.4`，内部人形头像与肩部（圆心 (12, 10.6)、肩部弧线收在 18.3）；整体包围盒 x∈[3.6, 18.6]、y∈[2.6, 21.4]，宽 15.0 × 高 18.8，宽高比 0.798（旧版 17.4×16.0、比例 1.09 显扁）；描边保持 `strokeLineWidth = 1.6f`、`StrokeCap.Round`／`StrokeJoin.Round`、`SolidColor(Color.Black)`，字段名不变（由 `ContactIconButton` tint 着色）。
  - `app/src/main/kotlin/app/shixin/mail/RecipientUi.kt`（阶段 1 改动，本阶段未改逻辑）：新增 `import androidx.compose.foundation.layout.offset`；`RecipientEditor` 尾部通讯录图标槽位由 `Box(Modifier.size(44.dp), contentAlignment = Alignment.Center)` 改为 `Box(Modifier.size(44.dp).offset(x = 9.dp), contentAlignment = Alignment.Center)`。44dp 槽位仍保留占位避免聚焦抖动，但触摸热区向行尾 16dp 内边距内滑入 9dp：`ContactIconButton` 的 26dp 图标居中（两侧各 9dp 余量），因此图标右缘距卡片右缘 = `16 + (44 - 26) / 2 - 9 = 16dp`，与 16dp 缩进的下划线右端精确对齐（旧位置距卡片右缘 25dp）。内联 chips 与 `Layout` 换行逻辑未改。
  - `app/src/main/kotlin/app/shixin/mail/ComposeMail.kt`（阶段 1 改动，本阶段未改逻辑）：`SaveDraftDialog` 去掉 `val danger = CouiButtonDefaults.secondaryColors(dark).copy(content = ContactErrorColor)` 与 `actionRows = listOf(...)`，改用 COUI `Dialog` 的三按钮槽位：`neutralAction = CouiDialogAction(text = "不保存", onClick = onDiscard)`、`confirmAction = CouiDialogAction(text = "保存", onClick = onSave)`、`dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss)`；删除不用的 `import com.itos.coui.button.CouiButtonDefaults`。核对 COUI 17.0.1 `Dialog-7epz5fE`／`DialogActions` 字节码：三按钮槽位组装 `actionRows` 为 `listOfNotNull(neutralAction, confirmAction, dismissAction)` 再各自包成单元素子列表（即 `listOf(listOf(不保存), listOf(保存), listOf(取消))`，与旧版手写 `actionRows` 的子列表结构一致），`neutralAction` 同时作为 `destructiveAction` 参数传入 `DialogActions`；默认 `CouiDialogAction` 的 `style` 均为 `CouiButtonStyle.Secondary`，三者未指定 `colors` 时共用同一个 `dialogSecondaryColors` 容器色，仅 `action == destructiveAction`（「不保存」）把 `content` 覆盖为 `colors.destructive` 红字——三个按钮共享同一套弹窗按钮白底／材质，「不保存」保留红字。弹窗标题「要保存草稿吗？」、`dark`、`material = CouiDialogDefaults.material(dark)` 与三个回调保持不变。
  - `app/src/main/kotlin/app/shixin/mail/Outbox.kt`（阶段 1 改动，本阶段未改逻辑）：新增 `internal val recipientPickerIndexLetters: List<String> = ('A'..'Z').map { it.toString() } + "#"`（固定 27 项 A–Z + #）与 `internal fun recipientPickerLetterAnchor(letter: String, model: RecipientPickerModel): Int? = model.anchors.firstOrNull { it.first == letter }?.second`（有对应分组返回列表锚点下标，无对应分组返回 `null`）。既有 `buildRecipientPickerModel`／分组／搜索／`recipientTokens`／`pickRecipients` 逻辑未改。
  - `app/src/main/kotlin/app/shixin/mail/RecipientPickerUi.kt`（阶段 1 改动，本阶段未改逻辑）：
    - 行 `RecipientPickerRow`：顺序改为 `ContactAvatar(36.dp)` → `Column(Modifier.weight(1f))`（姓名行＋邮箱行）→ `Checkbox(checked = checked, enabled = selectable)` 在最右；删除 `if (entry.primary) T("默认", ...)` 与 `if (entry.notification) T("通知", ...)` 两个文字标签（及 `entry.primary`／`entry.notification` 展示引用），保留 `VipCrown`（VIP 皇冠）与 `if (entry.added) T("已添加", ...)`；整行 `clickable(enabled = selectable, role = Role.Button, onClick = onToggle)` 与多选确认计数不变。
    - 新私有 `RecipientPickerSearchBar(query, onQueryChange)`：外层 `Box(fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))`，内层 `Row` 为 `heightIn(min = 42.dp)` + `clip(RoundedCornerShape(12.dp))` + 浅灰底 `colors.onSurfaceVariant.copy(alpha = .10f)` + `padding(horizontal = 12.dp)`，间距 8dp、垂直居中；左侧 18dp `Icon`（新私有 `recipientSearchIcon`：24 viewport 放大镜路径 `M10.5 4A6.5 6.5 0 1 0 10.5 17A6.5 6.5 0 1 0 10.5 4Z M15.5 15.5L20 20`，1.8f Round 描边、`SolidColor(Color.Black)`，`tint = colors.onSurfaceVariant`）；中间 `BasicTextField`（15sp、`colors.onSurface`、`cursorBrush = SolidColor(colors.accent)`、`singleLine = true`、输入限 100 字、`weight(1f)` + `semantics { contentDescription = "搜索联系人" }`，`decorationBox` 内为空时显示占位「搜索姓名 / 邮箱 / 公司 / 备注 / 拼音」14sp 灰字）；有内容时右侧显示 24dp 圆形清除按钮（`CircleShape` + 灰底 alpha .22 + `contentDescription = "清空搜索"` + `×`，点击 `onQueryChange("")`）。替换原 `MailForm { Field("搜索姓名 / 邮箱 / 公司 / 备注 / 拼音", ...) }`；`query` 状态仍提升在 `RecipientContactPickerDialog` 中，过滤逻辑不变。
    - 新私有 `RecipientPickerLetterIndex(model, listState, scope, modifier)`（替换旧的 `if (visibleModel.anchors.size >= 2) Column { visibleModel.anchors.forEach ... }`）：在列表所在 `Box` 内以 `Modifier.align(Alignment.CenterEnd).padding(end = 2.dp)` 挂载；外层 `BoxWithConstraints(modifier.fillMaxHeight().width(24.dp))`，单项高度 `itemHeight = (maxHeight / 27).coerceAtMost(20.dp)`，整列高度 `itemHeight * 27` 并在可用高度内垂直居中（`columnTop = (maxHeight - columnHeight) / 2`），列本身透明底（去掉旧的半透明白卡片背景）；全量迭代 `recipientPickerIndexLetters`（27 项，`weight(1f)` 等分，`semantics { contentDescription = "跳转到 $letter" }`，11sp，未选中 `colors.onSurfaceVariant` 非粗体，当前按下／滑到的字母 `colors.accentOnSurface` 加粗）。
    - 手势与跳转：`Column` 挂 `onSizeChanged` 记录实际列高 `columnHeightPx`，并挂 `pointerInput(Unit)` + `try { awaitEachGesture { ... } } finally { activeLetter = null }`：`awaitFirstDown(requireUnconsumed = false)` 立即响应按下（`pick(letterAt(down.position.y))` 并 `down.consume()`），随后循环 `awaitPointerEvent()` 跟踪同一 pointer id 的 `change.position.y` 持续换算字母并 `change.consume()`，抬手（`!change.pressed` 或指针消失）跳出循环并置 `activeLetter = null`，协程取消时 `finally` 也保证清空气泡状态。`letterAt(y)` 把列高按 27 等分并 `coerceIn(0, count - 1)`；`pick(letter)` 仅在字母变化时更新 `activeLetter`，查 `recipientPickerLetterAnchor(letter, latestModel.value)`（`rememberUpdatedState(model)` 避免闭包捕获旧模型），非 `null` 时取消上一 `scrollJob`（`scrollJob.value?.cancel()`）并 `scope.launch { listState.scrollToItem(anchor) }`，无分组字母不滚动但仍更新气泡。
    - 放大字母气泡：`activeLetter != null` 时，在 `BoxWithConstraints` 左上角基准 `Modifier.align(Alignment.TopStart).offset(x = (-70).dp, y = bubbleTop)` 绘制 64dp 圆形气泡（`shadow(6.dp, CircleShape)` + `clip(CircleShape)` + `background(colors.card)`），居中 `T(current, 30, true, colors.onSurface, lines = 1)`；`bubbleTop = (columnTop + itemHeight * (position + .5f) - 32.dp).coerceIn(0.dp, (maxHeight - 64.dp).coerceAtLeast(0.dp))`，使气泡垂直中心对齐当前字母项并限制在列表可视高度内。搜索过滤或空态时不挂载索引列（`visibleModel.isEmpty` 等分支仍走原占位文案，非空分支均显示完整 27 项字母列）。
  - `app/src/check/OutboxCheck.kt`：新增 13 行字母列纯函数断言（注释 2 行＋10 个 `check`＋空行）：`recipientPickerIndexLetters` 大小 27、首 `"A"`、末 `"#"`、包含 `"Z"`；`allPicker` 上锚点映射 `"A"→0`、`"L"→2`、`"W"→4`、`"#"→7`；缺失分组字母 `"C"` 返回 `null`；空模型 `buildRecipientPickerModel(emptyList())` 对 `"A"` 返回 `null`。
  - `app/src/check/ContactPolishCheck.sh`：路径字典新增 `"outbox"` 指向 `Outbox.kt`；新增 `path_extent`（解析 M/L/H/V/Q/C/S/Z 绝对坐标路径的保守包围盒，含控制点，不支持的路径指令显式 `fail`）与 3c-2／3c-2b／3c-2c／3c-2d／3c-3 段断言（约 +289 行）：
    - 通讯录图标：24×24 builder、单色 `SolidColor(Color.Black)`、Round cap/join、`1.6f` 描边、非 fill、禁止旧宽封面与旧装订环路径，`path_extent` 计算包围盒必须高大于宽且宽高比在 0.70–0.90（当前实测 15.0×18.8、比例 0.798）；
    - 图标右对齐几何：44dp 槽位必须 `.offset(x = 9.dp)`、图标 26dp、行水平内距 16dp、下划线 inset 16dp、import `layout.offset`，并用数值公式 `icon_right_gap = row_end_padding + (slot_width - glyph_size) / 2 - slot_shift` 断言落在 `[underline_inset, underline_inset + 3]`（当前恰为 16.0dp），同时保留内联 chips 断言（3c-1）；
    - 选择器行：禁止 `T("默认")`／`T("通知")`／`entry.primary`／`entry.notification` 展示，要求 `ContactAvatar` → `Column(weight(1f))` → 行尾 `Checkbox(checked = checked, enabled = selectable)` 严格顺序，保留 VIP 皇冠、「已添加」与整行切换；
    - 搜索栏：禁止旧 `Field("搜索姓名` 与 `MailForm {`，要求 `RecipientPickerSearchBar(query)`、`recipientSearchIcon`、`BasicTextField`、42dp `heightIn`、12dp 圆角、`"搜索联系人"`、`"清空搜索"` 与完整占位文案；
    - 字母列与气泡：要求 `recipientPickerIndexLetters.forEach`、`recipientPickerLetterAnchor`、`"跳转到 $letter"`、`listState.scrollToItem(anchor)`、`BoxWithConstraints`、`coerceAtMost(20.dp)`、`pointerInput(Unit)`、`awaitEachGesture`、`awaitFirstDown(requireUnconsumed = false)`、`awaitPointerEvent`、`activeLetter`、64dp `shadow(6.dp, CircleShape)`＋`clip(CircleShape)`、`T(current, 30, true, ...)`、`offset(x = (-70).dp, y = bubbleTop)`；禁止 `visibleModel.anchors.forEach`、`anchors.size >= 2`、旧 `alpha = .94f` 白卡片底与旧的逐项 `clickable { scrollToItem(index) }`；要求 `Outbox.kt` 中 27 项字母表与锚点查询函数签名／实现正则；
    - `SaveDraftDialog`：要求 `neutralAction`／`confirmAction`／`dismissAction` 三个 `CouiDialogAction` 精确写法，禁止 `CouiButtonDefaults.secondaryColors`、`colors = danger` 与 `actionRows =`；收尾摘要加入新检查项说明。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步（`README.md` 第 5 行当前基线、第 9 行功能版本说明、收件人选择页／通讯录图标条目与写信草稿弹窗条目追加 v0.6.132 说明；`HANDOFF.md` 顶部「当前状态」第 1、3 条与本章节）。`AGENTS.md`、`MEMORY.md`、`BUILD.md` 未改。
- 保持不变的逻辑：选择器的数据模型（`buildRecipientPickerModel` 分组、搜索过滤规则、pinyin 准备与取消、多选防重与默认邮箱／别名规则、`toggleRecipientPickerSelection`、`onConfirm(chosen)`）完全不变；行内 chips 的原始地址字符串模型与换行／移除逻辑不变；草稿的保存／丢弃／取消三个回调行为不变（仅按钮槽位与配色方式变化）。
- 验证命令与退出码（证据位于 `output/ref152-build/`）：
  - `bash check-mail.sh`（`. /opt/shixin-env.sh` 后运行）：构建前 exit 0（`check-mail-pre.log`／`check-mail-pre.exit`），输出含 `Contact dialog check OK`、`Contact polish check OK: … tall 15.0x18.8 address-book glyph hugging the 16dp underline end … picker rows put the checkbox on the right with no 默认/通知 tags and a compact search field; full A-Z+# letter index with drag scrubbing and floating letter bubble; save draft dialog buttons share one white surface with red discard label …`、`Fix regression check OK`、`Outbox checks OK (local only)` 及全部离线 Kotlin／shell 检查通过；本地提交后再跑一次仍 exit 0（日志 `check-mail.log`、退出码 `check-mail.exit`）。
  - 原生库：`app/src/main/jniLibs/arm64-v8a/libshixin.so` 已存在（2360 bytes，上版用 rustc＋ld.lld 生成），直接打包进 APK，`unzip -Z1` 验证存在。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 2m 11s`（47 actionable tasks: 17 executed, 30 up-to-date），日志第 61 行含 `> Task :app:lintVitalRelease`（另有 `lintVitalAnalyzeRelease`／`lintVitalReportRelease`），未跳过 Lint，未使用 `SHIXIN_OFFLINE_DEVICE=1`，无 `error:` 行。本次是阶段 1 之后**首次**真正编译新的 `RecipientPickerUi.kt`／`ComposeMail.kt`／`ContactIcons.kt`／`RecipientUi.kt`（离线回归不编译 Compose UI 文件），一次通过，**未做任何编译修复**。仅有两条 `BasicTextField(value: String, ...)` 重载废弃警告：`RecipientPickerUi.kt:447:13`（本次新搜索栏）与 `RecipientUi.kt:231:21`（上一版已有，行号因新增 import 顺延 5 行），均建议迁移到 `TextFieldState` 重载，不影响产物，本版不改设计。
  - `ContactPolishCheck.sh` 故意回退验证（在 `/tmp/cpc-mutation` 符号链接镜像副本上做，不触碰仓库源文件，结束后清理）：先确认未变异副本基线 exit 0；随后逐项注入 15 项回退——① 图标封面改扁（`path_extent` 报 `must be taller than wide, got 18.80 x 16.20`）、② 通讯录图标描边 1.6f→1.0f、③ 44dp 槽位移除 `.offset(x = 9.dp)`、④ 内联 chips 从 `content` 流移出（去掉 `key(index) { chip(index) }` 包装）、⑤ `neutralAction` 恢复 `colors = danger` 灰色按钮底、⑥ `confirmAction` 改 `null` 破坏三按钮槽位、⑦ `Checkbox` 加回首行移到最左、⑧ 行内加回 `T("默认")` 标签、⑨ 搜索栏退回 `MailForm { Field("搜索姓名 / 邮箱 / 公司 / 备注 / 拼音", ...) }`、⑩ 字母列改回 `visibleModel.anchors.forEach` 只渲染已有分组、⑪ 加回 `if (visibleModel.anchors.size >= 2)` 分组数门槛、⑫ 去掉 `awaitPointerEvent` 滑动跟踪、⑬ 气泡字号 30sp 缩为 20sp、⑭ `recipientPickerIndexLetters` 去掉末尾 `"#"`、⑮ `recipientPickerLetterAnchor` 恒返回 `null`——**15/15 全部按预期 FAIL（exit 1）并给出对应断言错误信息**；恢复后副本再次 exit 0。完整记录在 `output/ref152-build/contact-polish-mutations.log`。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:.signing/apksigner-passwords.txt`／`--key-pass file:.signing/apksigner-passwords.txt` 读取，签名前 `ls` 确认文件存在，未读取／打印密码文件内容）签名至 `output/ref152-build/Shixin-0.6.132-release.apk`，exit 0（`apksigner-sign.log` 仅有 conscrypt JVM 原生访问 WARNING，无任何密码内容，`apksigner-sign.exit` = 0）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`、汇总 `verify.txt`，同步为 `output/release-152-verify.txt`）：`Verifies`、`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 均 false，`SourceStamp` false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`，RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`（与规范完全一致），SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（即大写冒号形式 `6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`）。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`、`zipalign.log` 为空）；`unzip -tq`：exit 0（`unzip-test.log`：`No errors detected in compressed data of output/ref152-build/Shixin-0.6.132-release.apk.`）；`unzip -Z1 | grep -Fx 'lib/arm64-v8a/libshixin.so'`：exit 0，输出 `lib/arm64-v8a/libshixin.so`（`libshixin-entry.txt`）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='152' versionName='0.6.132-picker-redesign' platformBuildVersionName='17' platformBuildVersionCode='37' compileSdkVersion='37' compileSdkVersionCodename='17'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`（`grep -n application-debuggable` 无匹配，退出码 1）。
  - dex 抽查（`unzip -p <apk> 'classes*.dex' | grep -a -c`，`dex-spot-check.txt`）：`RecipientPickerLetterIndex` = 7、`清空搜索` = 1、`搜索联系人` = 1、`不保存` = 1、`recipientPickerIndexLetters` = 1、`recipientPickerLetterAnchor` = 1、`RecipientPickerSearchBar` = 3、`recipientSearchIcon` = 1、`搜索姓名` = 1、`ContactAddressBookIcon` = 2（均 > 0）——确认新字母索引、搜索栏、气泡、通讯录图标与草稿弹窗文案已打进 APK。补充观察：字符串 `默认` 在 dex 中仍有 5 处，但均来自账号／服务器／默认模型等其它页面既有文案（`RecipientPickerRow` 内的 `T("默认")` 已由源码断言确认删除且 `RecipientPickerRow` 仅保留 `已添加`／邮箱字段）。
  - APK 大小与 SHA-256：32,154,272 bytes（32,154,272 bytes），SHA-256 `7d71eda5d25b8ccff2e3506a33fcc544ae7a4936b91a2a2fd5aaca64537a0008`；`output/release-SHA256SUMS` 记录 `output/Shixin-release.apk`，`sha256sum -c` 输出 `output/Shixin-release.apk: OK`（exit 0）。
- 交付路径：同步前先核对 `/var/minis/shared/Shixin/Shixin-release.apk` 的 SHA-256 确为 `0a98f48d83c32aa0bd6f53e5f2123e5708455b5bd0bbde660a138875db86d252`（v0.6.131）并备份为 `/var/minis/shared/Shixin/Shixin-0.6.131-release.apk`；随后以下四份经 `cmp`（exit 0）与四端 `sha256sum` 逐对复核完全一致（32,154,272 bytes，SHA-256 `7d71eda5d25b8ccff2e3506a33fcc544ae7a4936b91a2a2fd5aaca64537a0008`）：
  - `output/ref152-build/Shixin-0.6.132-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-152-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`（v0.6.131 旧包备份为 `/var/minis/shared/Shixin/Shixin-0.6.131-release.apk`）
  - `/var/minis/attachments/Shixin-0.6.132-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未打 tag、未推送 GitHub、未上传 GitHub Release。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.132.bundle`（`git bundle verify` 确认完整，`HEAD` 与工作区一致）。
- 限制／未验证：
  - 本沙箱没有 Android 运行时（无 ART／`app_process` 运行环境），未执行 ART 冒烟测试（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；离线桌面 JVM 回归不编译 Compose UI、也不验证 Android 运行时行为。
  - 未在真机或模拟器验证任何视觉与交互表现，以下均待真机确认：
    - 字母列 27 项在键盘弹出、`imePadding` 压缩列表可用高度时，每项槽位高度被压到约 11dp（`heightIn`／字体 11sp 接近槽高，可能略挤或字面几乎贴满槽位），按住滑动的触点采样精度与快速滑动跳组手感；
    - 字母气泡位于字母列左侧 `offset(x = (-70).dp)`（64dp 圆形、阴影 6dp），绘制在 24dp 宽字母列 `BoxWithConstraints` 自身 bounds 之外、由外层未显式 `clip` 的父 `Box` 承载——未在真机确认父链（`Dialog`／`Scaffold`／卡片圆角裁剪层）是否会裁掉阴影或气泡边缘，也未确认搜索无结果／空态下字母列整体隐藏是否符合预期（当前 `visibleModel.isEmpty` 分支不显示字母列）；
    - 字母列宽 24dp（比常规 44/48dp 触控目标窄）、按下即消费事件后与列表滚动／滑动的手势竞争、无分组字母滑动经过时的连续气泡反馈、抬手／系统取消事件后气泡隐藏与残留 `scrollJob` 完成时的最终落点；
    - 紧凑搜索栏（12dp 圆角、42dp 最小高、放大镜 18dp、24dp 圆形清除按钮）的实际点击热区、IME 弹出遮挡与拼音组合输入（`onValueChange` 限 100 字截断方式对预编辑串的影响）、深色模式下浅灰底（`onSurfaceVariant` alpha .10）与清除按钮对比度；
    - `SaveDraftDialog` 改用 `neutralAction` 后三按钮在窄屏／大字体与深色模糊材质（`CouiDialogDefaults.material(dark)`）下的实际排布与材质渲染（按 COUI 17.0.1 字节码核对：三按钮组装为 `listOf(listOf(不保存), listOf(保存), listOf(取消))` 三个独立子列表，外层排布由 `DialogActions` 的宽度测量决定；三者均为 `Secondary` style 并落到同一个 `dialogSecondaryColors` 容器色，仅「不保存」因匹配 `destructiveAction` 而把 `content` 覆盖为 `colors.destructive` 红字），仍待真机肉眼确认三个按钮底色与红字对比度完全一致；
    - 写信页通讯录图标右移 9dp 后与卡片右缘／下划线右端的视觉对齐、44dp 触摸热区右移 9dp 后右侧超出卡片内边距部分的点击响应与是否压到相邻元素、竖向小本子图标（15.0×18.8 包围盒）在 26dp 渲染尺寸下的清晰度；
    - 上一版遗留的输入栏 chips 换行、光标位置、IME 预编辑与 chips 拼接等真机项同样未在本版重测。
  - 未访问真实邮箱；离线逻辑回归、Release 构建（含 `lintVitalRelease`）与签名／对齐／完整性校验通过不代表真机视觉与交互结果；本版不声称所有历史问题均已解决。

## v0.6.133 联系人页闪烁与折叠持久化、选择收件人闪退与按钮调整（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 152 → 153，versionName `0.6.132-picker-redesign` → `0.6.133-contact-picker-fixes`；正式稳定版。UI 与回归断言由阶段 1 Subagent 完成并经主 Agent 审核 diff 与断言通过（`bash app/src/check/ContactPolishCheck.sh` exit 0），本发布阶段只递增版本号、同步 `README.md`／`HANDOFF.md`，并执行离线回归、Release 构建、签名、校验、交付同步与本地提交；未安装、未打 tag、未推送 GitHub、未上传 APK／Release。Git 分支 `main`，上一提交 `4defad3`（v0.6.132），本版提交信息 `拾信 v0.6.133：修联系人页启动闪烁与最近折叠持久化、选择收件人闪退修复与按钮调整、崩溃日志落盘`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.133.bundle`。
- 上一已交付稳定版：`0.6.132-picker-redesign`（versionCode 152，32,154,272 bytes，SHA-256 `7d71eda5d25b8ccff2e3506a33fcc544ae7a4936b91a2a2fd5aaca64537a0008`），旧包已核对原 SHA-256 后备份为 `/var/minis/shared/Shixin/Shixin-0.6.132-release.apk`；本版不覆盖其历史记录。
- 用户需求（原话）：
  - 「每次启动 app 切到联系人界面都会闪一下」
  - 「最近联系人收起来下次重进 app 又是展开状态」
  - 「发件界面点击通讯录图标闪退」
  - 「通讯录里移除『取消』按钮，不是左上角有返回按钮还要取消干嘛」
  - 「『添加』按钮移到右上角」
  - 方案确认：「切回联系人 tab 保持现在回顶」；「加崩溃日志落盘」。
- 根因（排查结论，基于源码与字节码，未在真机取栈）：
  - 联系人页首帧闪烁：`contactHomeState.syncSaved`／`syncRecent` 原本只在 `ContactsPage` 内部的 `LaunchedEffect` 里触发，第一次切到联系人标签页时索引尚未同步完成，首帧 `buildContactListModel` 得到空 `entries`；此时 LazyColumn 唯一项是表尾 `item(key = "end")` 占位，Compose 把列表锚点记在 `end` 上，真实行随后插入到它前面，列表先被锚在表尾再回弹，视觉上就是「闪一下」；回顶用的 `scrollToItem` 又比首帧晚一帧生效。
  - 最近联系人折叠状态丢失：`recentFold` 是 `remember { mutableStateOf(ContactRecentFoldState()) }`，只在页面存活期间保留——切到别的标签页时页面被销毁回到默认展开，重启 app 更是重新展开，等于没有持久化。
  - 选择收件人页闪退：`buildRecipientPickerModel` 只跳过空地址，没有按规范化地址去重，而 `items(key = { group.entries[index].key })` 直接拿规范化地址当 LazyColumn key；同一地址一旦出现两次（同一联系人把同一邮箱写了两次或只差大小写、两个联系人都保存了同一邮箱），Compose 就抛 `Key ... was already used` 直接崩溃。
  - 收件人字段崩溃隐患：`RecipientFieldRow` 自定义 `Layout` 用 `val inputIndex = measurables.lastIndex` 再 `ArrayList<Placeable>(inputIndex)`，内容为空时 `inputIndex == -1`，`ArrayList(-1)` 抛 `IllegalArgumentException: Illegal Capacity`。
  - 选择收件人页底部「取消 / 添加（N）」整行与左上角返回箭头语义重复；确认按钮按用户要求移到顶部标题行右侧。
- 改动文件与实现要点（前 9 个为阶段 1 改动，本发布阶段未改任何逻辑，也未做编译修复）：
  - `app/src/main/kotlin/app/shixin/mail/MainActivity.kt`：
    - 根层联系人索引预热：在 `val recentList = recentMatch?.contacts.orEmpty()` 之后新增 `val contactScope = remember(accounts, scopeSlot) { contactScopeKey(accounts, scopeSlot) }`、`LaunchedEffect(contactHomeState, contactStore.ready, contactBook.people) { contactHomeState.syncSaved(contactStore.ready, contactBook.people) }`、`LaunchedEffect(contactHomeState, contactStore.ready, recentReady, contactScope, recentList, contactBook.people) { contactHomeState.syncRecent(contactStore.ready, recentReady, contactScope, recentList, contactBook.people) }`。`ContactsPage` 内的同名 `LaunchedEffect` 保留（幂等、共享同一 `contactHomeState`），因此首次切到联系人标签页时索引已就绪，首帧就有真实行。
    - `onCreate` 在 `val prefs=getSharedPreferences("sample",MODE_PRIVATE)` 之后安装默认未捕获异常处理器（外层 `runCatching` 包裹）：先取 `Thread.getDefaultUncaughtExceptionHandler()` 存为 `previousCrashHandler`，新 handler 里再 `runCatching { … }` 把 `time=<yyyy-MM-dd HH:mm:ss.SSS>\nthread=<name>\n<Log.getStackTraceString(failure)>` 覆盖写入 `java.io.File(filesDir,"crash-last.txt")`（写入失败静默忽略，不影响崩溃流程），随后 `previousCrashHandler != null` 时转调原 handler，否则 `android.util.Log.e("ShixinCrash", …)` + `android.os.Process.killProcess(android.os.Process.myPid())` + `Runtime.getRuntime().exit(10)`。
  - `app/src/main/kotlin/app/shixin/mail/ContactsUi.kt`：新增 `import android.content.Context`；`val foldPrefs = remember(context) { context.applicationContext.getSharedPreferences("sample", Context.MODE_PRIVATE) }`；`recentFold` 初值由 `ContactRecentFoldState()` 改为 `ContactRecentFoldState(collapsed = foldPrefs.getBoolean(CONTACT_RECENT_FOLD_KEY, CONTACT_RECENT_FOLD_DEFAULT))`；`TOGGLE_RECENT` 切换后 `foldPrefs.edit().putBoolean(CONTACT_RECENT_FOLD_KEY, recentFold.collapsed).apply()`；LazyColumn 末尾 `item(key = "end", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }` 包进 `if (model.entries.isNotEmpty()) { … }`，空列表不再渲染表尾占位（切回标签页的回顶逻辑未改，按用户要求保留）。
  - `app/src/main/kotlin/app/shixin/mail/ContactHomeRules.kt`：新增 `internal const val CONTACT_RECENT_FOLD_KEY = "contactRecentCollapsed"`、`internal const val CONTACT_RECENT_FOLD_DEFAULT = false`（沿用应用已有的 `sample` SharedPreferences 文件）。
  - `app/src/main/kotlin/app/shixin/mail/Outbox.kt`：`buildRecipientPickerModel` 新增 `val seenKeys = HashSet<String>()`，地址循环里 `if (key.isEmpty() || !seenKeys.add(key)) continue`——重复邮箱（同一联系人内重复／跨联系人共享）只保留第一行，只剩重复地址的联系人不产出任何行，`totalContacts`／`totalEntries` 随之准确。
  - `app/src/main/kotlin/app/shixin/mail/RecipientPickerUi.kt`：新增 `val canAdd = enabled && chosen.isNotEmpty()`；标题行右侧新增「添加（N）」文本按钮 `Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).semantics { contentDescription = "添加（${chosen.size}）" }.clickable(enabled = canAdd, role = Role.Button) { if (canAdd) onConfirm(chosen) }.padding(horizontal = 12.dp)) { T("添加（${chosen.size}）", 15, true, if (canAdd) colors.accentOnSurface else colors.accentOnSurface.copy(alpha = .38f), lines = 1) }`；删除底部「取消 / 添加（N）」整行（原 `Row(… Arrangement.End)` 里的 `Action("取消")`＋8dp `Spacer`＋`Action("添加（N）", …)`）；`items` 的 key 由 `group.entries[index].key` 改为 `"${group.letter}:$index:${group.entries[index].key}"`，与模型去重形成双重保险。
  - `app/src/main/kotlin/app/shixin/mail/RecipientUi.kt`：`RecipientFieldRow` 自定义 `Layout` 加护栏——`val headCount = inputIndex.coerceAtLeast(0)`，`if (inputIndex < 0) { layout(constraints.minWidth, 0) {} } else { …原换行／定位逻辑原样保留… }`（本文件大部分 diff 是缩进）。
  - `app/src/check/ContactHomeCheck.kt`（+33 行）：新增折叠偏好常量与默认值断言、`ContactRecentFoldState(collapsed = true)` 恢复后动作标签为「展开」且不产出任何 recent 行；新增空模型断言（`entries.isEmpty()`、`anchors.isEmpty()`、`!showIndex`）与空账户就绪模型不含 `key == "end"` 的占位项。
  - `app/src/check/OutboxCheck.kt`（+28 行）：新增 `duplicatePeople`／`duplicateModel` 重复邮箱去重测试——`totalEntries == 3`、`totalContacts == 2`（只剩重复地址的联系人落选）、key 唯一且等于 `frank@example.com`／`own@example.com`／`shared@example.com`、共享地址保留第一条联系人且 `primary` 正确、无空 key、`chosenPickerAddresses` 顺序保持、搜索 `"shared"` 时只匹配到 Dana 的两行。
  - `app/src/check/ContactPolishCheck.sh`（+124 行）：新增断言覆盖折叠偏好键／默认值、`ContactsUi` 的 Context import／`foldPrefs` 读写／`ContactRecentFoldState(collapsed = …)` 恢复（并 forbid 旧的 `ContactRecentFoldState()`）、`end` 占位必须包在 `if (model.entries.isNotEmpty())` 内且全文件只允许出现一次；`MainActivity` 根层 `contactScope`／`syncSaved`／`syncRecent` 预热、`Thread.setDefaultUncaughtExceptionHandler`、`File(filesDir,"crash-last.txt").writeText`、`Log.getStackTraceString`、`previousCrashHandler.uncaughtException`、`killProcess(myPid())`、`Runtime.getRuntime().exit(10)`；`RecipientFieldRow` 的 `headCount = inputIndex.coerceAtLeast(0)` 与 `if (inputIndex < 0) { layout(constraints.minWidth, 0) {} }`；`RecipientPickerUi` 顶部「添加（N）」按钮（`canAdd`、15sp 粗体标签、`contentDescription` 同名、`clickable(enabled = canAdd, role = Role.Button)`、48dp `heightIn`＋12dp 圆角、`.38f` 禁用透明度）并 forbid 底部 `Action("取消")`／`Arrangement.End`／8dp `Spacer`／`Action("添加`；`Outbox` 的 `seenKeys` 去重与 picker key 追加 `group.letter:$index:` 前缀（并 forbid 只用地址做 key）；收尾摘要新增 `picker confirm sits top-right in the title row (no bottom 取消/添加 row) and duplicate addresses are deduped so LazyColumn keys cannot collide, plus the empty-flow capacity guard` 与 `contact prewarm + conditional end spacer + persisted recent fold + crash-last.txt dump`。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步（`README.md` 第 5 行当前基线、第 9 行功能版本说明、联系人条目、收件人选择／写信条目、设置页本机数据条目追加 v0.6.133 说明；`HANDOFF.md` 顶部「当前状态」的当前源码版本与当前交付 APK 两条与本章节）。`AGENTS.md`、`MEMORY.md`、`BUILD.md` 未改。
- 保持不变的逻辑：联系人页的索引构建、分区规则、搜索、切回标签页回顶行为；联系人详情的轻量操作与复制 Toast；选择收件人页的分组、搜索、多选防重、字母列 27 项与滑动气泡、搜索栏样式、`onConfirm(chosen)` 语义（只是触发位置从底部移到右上角）；写信页收件人字段的内联 chips 换行、光标与手动输入解析；草稿弹窗三按钮行为。
- 验证命令与退出码（证据位于 `output/ref153-build/`）：
  - `bash check-mail.sh`（`. /opt/shixin-env.sh` 后运行）：构建前 exit 0（`check-mail-pre.log`／`check-mail-pre.exit`），输出含 `Contact dialog check OK`、`Contact polish check OK: … picker confirm sits top-right in the title row (no bottom 取消/添加 row) and duplicate addresses are deduped so LazyColumn keys cannot collide, plus the empty-flow capacity guard; … contact prewarm + conditional end spacer + persisted recent fold + crash-last.txt dump`、`Fix regression check OK`、`Outbox checks OK (local only)` 及全部离线 Kotlin／shell 检查通过；本地提交后再跑一次仍 exit 0（日志 `check-mail.log`、退出码 `check-mail.exit`）。
  - 原生库：`app/src/main/jniLibs/arm64-v8a/libshixin.so` 已存在（2360 bytes），直接打包进 APK，`unzip -Z1` 验证存在。
  - `.tools/gradle-9.6.0/bin/gradle --offline --no-daemon --max-workers=2 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 2m 29s`（47 actionable tasks: 17 executed, 30 up-to-date），日志第 61 行含 `> Task :app:lintVitalRelease`（另有 `lintVitalAnalyzeRelease`／`lintVitalReportRelease`），未跳过 Lint，未使用 `SHIXIN_OFFLINE_DEVICE=1`，无 `error:`／`FAILED` 行。本次一次编译通过，**未做任何编译修复**。仅有 3 条编译警告：`MainActivity.kt:82:24`「The corresponding parameter in the supertype 'ComponentActivity' is named 'savedInstanceState'」（源码里 `override fun onCreate(state: Bundle?)` 的旧参数名，v0.6.132 未重编该文件所以上版日志没出现，本版改动了该文件才重新报出，不影响产物，本版不改）、`RecipientPickerUi.kt:455:13` 与 `RecipientUi.kt:231:21` 两条 `BasicTextField(value: String, …)` 重载废弃警告（建议迁移 `TextFieldState`，本版不改设计）。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:.signing/apksigner-passwords.txt`／`--key-pass file:.signing/apksigner-passwords.txt` 读取，签名前 `ls` 确认 keystore 与密码文件存在，未读取／打印任何密钥或密码内容）签名至 `output/ref153-build/Shixin-0.6.133-release.apk`，exit 0（`apksigner-sign.log` 共 447 bytes，仅有 conscrypt JVM 原生访问 WARNING，无任何密码内容；`apksigner-sign.exit` = 0）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`、汇总 `verify.txt`，同步为 `output/release-153-verify.txt`）：`Verifies`、`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 均 false，`SourceStamp` false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`，RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`（与规范完全一致），SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（即大写冒号形式 `6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`）。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`、`zipalign.log` 为空）；`unzip -tq`：exit 0（`unzip-test.log`：`No errors detected in compressed data of output/ref153-build/Shixin-0.6.133-release.apk.`）；`unzip -Z1 | grep -Fx 'lib/arm64-v8a/libshixin.so'`：exit 0，输出 `lib/arm64-v8a/libshixin.so`（`libshixin-entry.txt`）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='153' versionName='0.6.133-contact-picker-fixes' platformBuildVersionName='17' platformBuildVersionCode='37' compileSdkVersion='37' compileSdkVersionCodename='17'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`（`grep -c application-debuggable` = 0，grep 退出码 1）。
  - dex 抽查（`unzip -p <apk> 'classes*.dex' | grep -a -c`，`dex-spot-check.txt`）：`crash-last.txt` = 1、`ShixinCrash` = 1、`contactRecentCollapsed` = 1、`contactScopeKey` = 2、`syncSaved` = 3、`syncRecent` = 3、`RecipientPickerLetterIndex` = 7、`RecipientPickerSearchBar` = 3、`添加（` = 1、`取消` = 4、`contentType` = 5（均 > 0，确认新代码进包）。`seenKeys` 在 dex 中为 0——D8 的 release dex 不保留局部变量名；改用 `dexdump -d classes2.dex`（Build Tools 37.0.0，QEMU）核对 `Lapp/shixin/mail/OutboxKt;.buildRecipientPickerModel` 方法体：含且仅含一处 `new-instance v3, Ljava/util/HashSet;`、`invoke-direct Ljava/util/HashSet;.<init>` 与一处 `invoke-virtual {v3, v11}, Ljava/util/HashSet;.add:(Ljava/lang/Object;)Z`（记录见 `output/ref153-build/dexdump-picker-dedup.txt`），证明去重代码确实打进 APK。
  - APK 大小与 SHA-256：32,154,272 bytes，SHA-256 `ca3a7f9ee1b9a50c6b67fa2114c1470d8e46c78b0982237c3234c6ac883d3629`；`output/release-SHA256SUMS` 记录 `output/Shixin-release.apk`，`sha256sum -c` 输出 `output/Shixin-release.apk: OK`（exit 0）。
- 交付路径：同步前先核对 `/var/minis/shared/Shixin/Shixin-release.apk` 的 SHA-256 确为 `7d71eda5d25b8ccff2e3506a33fcc544ae7a4936b91a2a2fd5aaca64537a0008`（v0.6.132）并备份为 `/var/minis/shared/Shixin/Shixin-0.6.132-release.apk`；随后以下四份经 `cmp`（exit 0）与四端 `sha256sum` 逐对复核完全一致（32,154,272 bytes，SHA-256 `ca3a7f9ee1b9a50c6b67fa2114c1470d8e46c78b0982237c3234c6ac883d3629`）：
  - `output/ref153-build/Shixin-0.6.133-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-153-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`（v0.6.132 旧包备份为 `/var/minis/shared/Shixin/Shixin-0.6.132-release.apk`）
  - `/var/minis/attachments/Shixin-0.6.133-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未打 tag、未推送 GitHub、未上传 GitHub Release。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.133.bundle`（`git bundle verify` 确认完整，`HEAD` 与工作区一致）。
- 限制／未验证：
  - 本沙箱没有 Android 运行时（无 ART／`app_process` 运行环境），未执行 ART 冒烟测试（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；离线桌面 JVM 回归不编译 Compose UI、也不验证 Android 运行时行为。
  - 未在真机或模拟器验证任何表现，以下均待真机确认：
    - 联系人页首帧闪烁是否消除：根因是「索引未预热 + 空列表被表尾 `end` 占位锚定 + `scrollToItem` 晚一帧」的源码推断，没有真机录屏或帧耗时数据；根层预热后首帧应已有行，但若 `contactBook.people`／`contactStore.ready` 在冷启动时仍未就绪，仍可能先出现空态／加载态；
    - 最近联系人折叠偏好是否跨标签页切换与进程重启保持：`SharedPreferences` 读取发生在 `remember` 初始化，页面重建时会重新读盘；未验证进程被系统杀掉后重进、以及清除应用数据后的默认展开表现；
    - 选择收件人页闪退是否真的被消除：本版没有真机崩溃栈，重复 key 只是最可能的根因；装后若仍闪退，可读应用私有目录 `files/crash-last.txt`（含时间、线程名与堆栈）定位。同时 `RecipientFieldRow` 的 `inputIndex < 0` 护栏只在「内容流里没有输入框」时生效，是否还有其他触发路径未验证；
    - 右上角「添加（N）」按钮的观感与热区：48dp 最小高、12dp 圆角、15sp 粗体、禁用时 `alpha .38f`、位于标题行右侧，与标题文字间距、深色模式对比度、窄屏／大字体下是否挤压标题（标题有 `weight(1f)` 与 `lines = 1`）、删除底部整行后列表底部留白与键盘弹出时的布局均未真机确认；
    - 未捕获异常处理器的重复安装链：`MainActivity.onCreate` 每次创建都会把当前默认 handler 包一层并调用原 handler；Activity 重建多次会形成链（每次都写同一个 `crash-last.txt` 再逐级转调），未验证多次重建后的行为与是否会影响系统默认崩溃对话框／应用退出表现；
    - 联系人页空列表不再渲染 `end` 占位后，空态下底部 12dp 留白消失是否符合预期；切回联系人标签页仍按用户要求回顶，未真机确认回顶观感；
    - 上一版遗留的字母列 27 项在键盘弹出时的槽高、气泡是否被父层裁剪、紧凑搜索栏热区与 IME 行为、草稿弹窗三按钮白底观感、通讯录图标右移 9dp 后的对齐等真机项，本版未重测。
  - 未访问真实邮箱；离线逻辑回归、Release 构建（含 `lintVitalRelease`）与签名／对齐／完整性校验通过不代表真机视觉与交互结果；本版不声称所有历史问题均已解决。

## v0.6.134 选择收件人闪退真机栈修复 + 构建提速（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 153 → 154，versionName `0.6.133-contact-picker-fixes` → `0.6.134-picker-padding-crash-fix`；正式稳定版。闪退修复与回归断言由阶段 1 Subagent 完成并经主 Agent 审核 diff 与断言通过（`bash app/src/check/ContactPolishCheck.sh` exit 0），本发布阶段只递增版本号、同步 `README.md`／`HANDOFF.md`，并执行离线回归、Release 构建、签名、校验、交付同步与本地提交；未安装、未打 tag、未推送 GitHub、未上传 APK／Release。Git 分支 `main`，上一提交 `a856795`（v0.6.133），本版提交信息 `拾信 v0.6.134：修选择收件人字母列负 padding 闪退 + 构建提速（daemon/4 workers/缓存）`（提交哈希以 `git log -1` 为准，避免提交内自引用哈希失效）；本地仓库 bundle：`/var/minis/shared/Shixin/shixin-v0.6.134.bundle`。
- 上一已交付稳定版：`0.6.133-contact-picker-fixes`（versionCode 153，32,154,272 bytes，SHA-256 `ca3a7f9ee1b9a50c6b67fa2114c1470d8e46c78b0982237c3234c6ac883d3629`），旧包已核对原 SHA-256 后备份为 `/var/minis/shared/Shixin/Shixin-0.6.133-release.apk`；本版不覆盖其历史记录。
- 用户需求（原话）：
  - 用户发来真机崩溃记录 `crash-last.txt`（v0.6.133 新增的落盘机制第一次抓到真实栈）：
    - `java.lang.IllegalArgumentException: Padding must be non-negative`
    - `at app.shixin.mail.RecipientPickerUiKt.RecipientPickerLetterIndex$lambda$9(RecipientPickerUi.kt:318)`
  - 同时要求加快构建（每次正式 Release 构建约 2 分半，偏慢）。
- 根因（真机栈 + 源码）：
  - `RecipientPickerLetterIndex` 在 `BoxWithConstraints` 里算右侧字母列尺寸：`itemHeight = (maxHeight / count).coerceAtMost(20.dp)`、`columnHeight = itemHeight * count`、`columnTop = (maxHeight - columnHeight) / 2`，随后 `Column(Modifier.align(Alignment.TopCenter).padding(top = columnTop) …)`。
  - `Dp` 的底层值是 `Float`：`maxHeight / 27` 再 `* 27` 的浮点舍入可能略大于 `maxHeight`（`maxHeight` 不是 27 的整数倍时尤其明显），`maxHeight - columnHeight` 于是为负，`columnTop` 为负 → Compose 的 `Modifier.padding` 抛 `IllegalArgumentException: Padding must be non-negative`，位置正是真机栈里的 `RecipientPickerUi.kt:318`。
  - v0.6.133 修的重复 key（`Key ... was already used`）是另一条崩溃路径，本次去重与唯一 key 保留不变，但并非这次真机栈的根因。
- 改动文件与实现要点（前 4 个为阶段 1 改动，本发布阶段未改任何逻辑，也未做编译修复）：
  - `app/src/main/kotlin/app/shixin/mail/RecipientPickerUi.kt`：`columnHeight` 由 `itemHeight * count` 改为 `(itemHeight * count).coerceAtMost(maxHeight)`（列高不超过可用高度）；`columnTop` 由 `(maxHeight - columnHeight) / 2` 改为 `((maxHeight - columnHeight) / 2).coerceAtLeast(0.dp)`（居中偏移钳到非负），并在上方加两行注释说明 `Dp` 是 Float 的舍入问题与异常文案。字母列的分组、高亮、气泡与手势逻辑均未改。
  - `app/src/check/ContactPolishCheck.sh`：新增 2 条正则断言（`columnHeight` 的 `coerceAtMost(maxHeight)`、`columnTop` 的 `coerceAtLeast(0.dp)`），收尾摘要追加 `non-negative letter column padding; `。
  - `gradle.properties`：末尾新增 `org.gradle.caching=true`、`org.gradle.configuration-cache=true`、`org.gradle.configuration-cache.problems=warn`。
  - `BUILD.md`：第 4 节构建命令由 `--offline --no-daemon --max-workers=2` 改为 `--offline --max-workers=4`（复用 Gradle daemon），并新增提速配置说明段（daemon 默认启用、build cache 与 configuration cache、`problems=warn` 只告警回退不失败、`--max-workers=4` 适配 8 核、`--profile` 报告写入 `build/reports/profile/`）。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步（`README.md` 第 5 行当前基线、第 9 行功能版本说明、选择收件人条目追加 v0.6.134 说明；`HANDOFF.md` 顶部「当前状态」的当前源码版本与当前交付 APK 两条与本章节）。`AGENTS.md`、`MEMORY.md` 未改。
- 保持不变的逻辑：选择收件人页的分组、搜索、多选防重、右侧字母列 27 项与滑动气泡、顶部「添加（N）」按钮，`Outbox` 的重复地址去重与 key 前缀；联系人页、收件箱、阅读器等其余模块本版未改。
- 验证命令与退出码（证据位于 `output/ref154-build/`）：
  - `bash check-mail.sh`（`. /opt/shixin-env.sh` 后运行；按用户新约定只在构建前跑这一次，提交后不再重跑）：exit 0（`check-mail.log`、`check-mail.exit`），输出含 `Contact polish check OK: … full A-Z+# letter index with drag scrubbing and floating letter bubble; non-negative letter column padding; …`、`Fix regression check OK`、`Outbox checks OK (local only)` 及全部离线 Kotlin／shell 检查通过。
  - 原生库：`app/src/main/jniLibs/arm64-v8a/libshixin.so` 已存在（2360 bytes），直接打包进 APK，`unzip -Z1` 验证存在。
  - `.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease --profile`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 1m 40s`（v0.6.133 的 `--no-daemon --max-workers=2` 为 `2m 29s`，本次快 49 秒），`47 actionable tasks: 17 executed, 30 up-to-date`；日志第 59 行含 `> Task :app:lintVitalRelease`（另有 `lintVitalAnalyzeRelease`／`lintVitalReportRelease`），未跳过 Lint，未使用 `SHIXIN_OFFLINE_DEVICE=1`，无 `error:`／`FAILED` 行；本次一次编译通过，**未做任何编译修复**。
  - 提速配置实际表现：`Configuration cache entry stored.`——本次是启用 configuration cache 后的第一次构建，日志首行为 `Calculating task graph as no cached configuration is available for tasks: :app:assembleRelease`，即**本次未命中配置缓存，只是存入**，下次同参数构建才会复用；daemon 复用：本次没有 `Starting a Gradle Daemon` 行，实际复用 01:18:02 由一次 `gradle help` 启动的 daemon（pid 21583），省去 JVM 冷启动；`org.gradle.configuration-cache.problems=warn` 本次未触发回退，日志无 configuration cache 问题告警。
  - `--profile` 报告：`build/reports/profile/profile-2026-12-25-01-20-52.html`；Total Build Time `1m40.57s`、Configuring Projects `8.318s`、Task Execution `2m8.47s`（多 worker 并行累计）。最慢任务：`:app:lintVitalAnalyzeRelease` 59.344s、`:app:compileReleaseKotlin` 18.680s、`:app:mergeDexRelease` 11.712s、`:app:dexBuilderRelease` 6.282s、`:app:processReleaseResources` 6.036s。
  - 编译警告：仅 1 条 `w: RecipientPickerUi.kt:458:13` `BasicTextField(value: String, …)` 重载废弃（v0.6.133 已记录，本版不改）；因 `compileReleaseKotlin` 为增量编译、只重编本次改动的 `RecipientPickerUi.kt`，v0.6.133 日志里的 `MainActivity.kt:82:24` 与 `RecipientUi.kt:231:21` 两条警告本次未重报（文件未重编，不代表已修）。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--v4-signing-enabled false`，密码经 `--ks-pass file:.signing/apksigner-passwords.txt`／`--key-pass file:.signing/apksigner-passwords.txt` 读取，签名前 `ls` 确认 keystore 与密码文件存在，未读取／打印任何密钥或密码内容）签名至 `output/ref154-build/Shixin-0.6.134-release.apk`，exit 0（`apksigner-sign.log` 共 447 bytes，仅有 conscrypt JVM 原生访问 WARNING，无任何密码内容；`apksigner-sign.exit` = 0）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`，汇总为 `output/release-154-verify.txt`）：`Verifies`、`Number of signers: 1`，v3 true，v1／v2／v3.1／v3.2／v4 均 false，`SourceStamp` false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`，RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`（与规范完全一致），SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（即大写冒号形式 `6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`）。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`、`zipalign.log` 为空）；`unzip -tq`：exit 0（`unzip-test.log`：`No errors detected in compressed data of output/ref154-build/Shixin-0.6.134-release.apk.`）；`unzip -Z1 | grep -Fx 'lib/arm64-v8a/libshixin.so'`：exit 0，输出 `lib/arm64-v8a/libshixin.so`（`libshixin-entry.txt`）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='154' versionName='0.6.134-picker-padding-crash-fix' platformBuildVersionName='17' platformBuildVersionCode='37' compileSdkVersion='37' compileSdkVersionCodename='17'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，无 `application-debuggable`（`grep -c application-debuggable` = 0，grep 退出码 1）。
  - dex 抽查（`unzip -p <apk> 'classes*.dex' | grep -a -c`，`dex-spot-check.txt`）：`RecipientPickerLetterIndex` = 7、`coerceAtMost` = 3、`RecipientPickerSearchBar` = 3、`crash-last.txt` = 1、`contactRecentCollapsed` = 1、`添加（` = 1（均 > 0，确认新代码进包）。`coerceAtLeast` 在 dex 字符串常量里查不到（它是被调用的库方法引用而非字面量），改用 `dexdump -d classes2.dex`（Build Tools 37.0.0，QEMU）核对 `Lapp/shixin/mail/RecipientPickerUiKt;.RecipientPickerLetterIndex$lambda$9` 方法体（记录见 `output/ref154-build/dexdump-picker-clamp.txt`）：offset `0066` 有 `RangesKt.coerceAtMost`（`(maxHeight / count).coerceAtMost(20.dp)`）、offset `0082` 有第二处 `RangesKt.coerceAtMost`（本次新增的 `(itemHeight * count).coerceAtMost(maxHeight)`）、随后 `sub-float`／`div-float`（÷2）与 offset `00aa` 的 `RangesKt.coerceAtLeast`（本次新增的 `((maxHeight - columnHeight) / 2).coerceAtLeast(0.dp)`），再进入 `PaddingKt.padding-qDBjuR0$default`，证明两处 clamp 确实打进 APK。
  - APK 大小与 SHA-256：32,154,272 bytes，SHA-256 `47b7e2a74050e03b3981a8556bad3ea5da760bc3c17b1a97217ff3d87301f3d3`；`output/release-SHA256SUMS` 记录 `output/Shixin-release.apk`，`sha256sum -c` 输出 `output/Shixin-release.apk: OK`（exit 0）。
- 交付路径：同步前先核对 `/var/minis/shared/Shixin/Shixin-release.apk` 的 SHA-256 确为 `ca3a7f9ee1b9a50c6b67fa2114c1470d8e46c78b0982237c3234c6ac883d3629`（v0.6.133）并备份为 `/var/minis/shared/Shixin/Shixin-0.6.133-release.apk`；随后以下四份经 `cmp`（exit 0）与四端 `sha256sum` 逐对复核完全一致（32,154,272 bytes，SHA-256 `47b7e2a74050e03b3981a8556bad3ea5da760bc3c17b1a97217ff3d87301f3d3`）：
  - `output/ref154-build/Shixin-0.6.134-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-154-verify.txt` 已同步）
  - `/var/minis/shared/Shixin/Shixin-release.apk`（v0.6.133 旧包备份为 `/var/minis/shared/Shixin/Shixin-0.6.133-release.apk`）
  - `/var/minis/attachments/Shixin-0.6.134-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未打 tag、未推送 GitHub、未上传 GitHub Release。本地 bundle：`/var/minis/shared/Shixin/shixin-v0.6.134.bundle`（`git bundle verify` 确认完整，`HEAD` 与工作区一致）。
- 限制／未验证：
  - 本沙箱没有 Android 运行时（无 ART／`app_process` 运行环境），未执行 ART 冒烟测试（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；离线桌面 JVM 回归不编译 Compose UI，也不验证 Android 运行时行为。
  - 未在真机或模拟器验证，以下均待真机确认：
    - 闪退是否真的消除：根因来自用户提供的真机栈 `Padding must be non-negative` at `RecipientPickerUi.kt:318` 与源码 `columnTop` 的浮点舍入推断，clamp 已打进 APK（dexdump 已核对），但仍需装后确认选择收件人页不再闪退；若仍闪退，可再读应用私有目录 `files/crash-last.txt`；
    - `crash-last.txt` 只在再次崩溃时被覆盖：若本版确实不再闪退，该文件会停留在最后一次旧崩溃记录（这是预期行为，不代表新崩溃）；
    - 字母列在 `maxHeight` 很小时（如键盘弹出压缩可用高度、极端窄高比）的观感：`columnHeight` 被 `maxHeight` 封顶后字母间距会略小于 20dp，是否影响滑动定位手感与气泡位置未真机确认；
    - 未全面审计其它 `BoxWithConstraints`／自定义布局里是否也存在浮点舍入导致的负 `padding` 或负 `offset`，本版只修真机栈指向的这一处；
    - 上一版遗留的真机项（联系人页首帧闪烁是否消除、最近联系人折叠跨进程保持、顶部「添加（N）」按钮观感与热区、草稿弹窗三按钮白底观感等）本版未重测。
  - 构建耗时受缓存状态影响：本次 configuration cache 只是首次存入（未命中），daemon 复用的是先前 `gradle help` 启动的进程；后续同参数构建若命中配置缓存与 build cache 可能更快，而 daemon 被回收（空闲超时或进程重启）后的首次构建会变慢。因此 `1m 40s` 只能作为「首次启用缓存配置 + 复用已有 daemon」的实测值，不代表稳定耗时。
  - 未访问真实邮箱；离线逻辑回归、Release 构建（含 `lintVitalRelease`）与签名／对齐／完整性校验通过不代表真机视觉与交互结果；本版不声称所有历史问题均已解决。

## v0.6.135 选择收件人页字母列固定到安全区（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 154 → 155，versionName `0.6.134-picker-padding-crash-fix` → `0.6.135-letter-index-fixed`；正式稳定版。修复、回归断言、版本号、构建、签名、校验与文档同步均由本发布阶段一次完成，无编译修复（`compileReleaseKotlin` 一次通过）。
- 提交：`拾信 v0.6.135：选择收件人页字母列固定到安全区（不再随输入法上下移动）`（上一提交 `48b053d`（v0.6.134），本版提交哈希以 `git log -1` 为准）；本地 bundle `/var/minis/shared/Shixin/shixin-v0.6.135.bundle`。未推送 GitHub、未打 tag、未发 Release、未上传 APK。
- 上一已交付稳定版：`0.6.134-picker-padding-crash-fix`（versionCode 154，32,154,272 bytes，SHA-256 `47b7e2a74050e03b3981a8556bad3ea5da760bc3c17b1a97217ff3d87301f3d3`），旧包已核对原 SHA-256 后备份为 `/var/minis/shared/Shixin/Shixin-0.6.134-release.apk`；本版不覆盖其历史记录。
- 用户需求（原话）：「进入通讯录时，字母筛选栏会从上移到下，不是固定的吗？」并附两张截图：进入选择收件人页时输入法还开着，字母列贴在列表顶部、每项被压到约 19dp；键盘收起后列表区变高，字母列又垂直居中下移约 100dp。
- 根因：
  - `RecipientPickerUi.kt` 的 `RecipientContactPickerDialog` 根 `Box(Modifier.fillMaxSize().background(...).safeDrawingPadding().imePadding())` 里包着 `Column`，列表分支 `else -> { Box(Modifier.weight(1f).fillMaxWidth()) { LazyColumn(...); RecipientPickerLetterIndex(..., modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp)) } }`。
  - `RecipientPickerLetterIndex` 用 `BoxWithConstraints(modifier.fillMaxHeight().width(24.dp))`，`itemHeight = (maxHeight / count).coerceAtMost(20.dp)`、`columnHeight = (itemHeight * count).coerceAtMost(maxHeight)`、`columnTop = ((maxHeight - columnHeight) / 2).coerceAtLeast(0.dp)`，即字母列在**列表区**内垂直居中。
  - 从写信页点通讯录图标时输入法还开着：`imePadding()` 把列表区压矮（约 510dp）→ itemHeight≈18.9dp、columnTop=0、字母列贴顶；输入法收起后列表区变高（约 743dp）→ itemHeight=20dp、columnTop≈100dp → 字母列下移。这就是用户看到的「从上移到下」。
- 改动文件与实现要点：
  - `app/src/main/kotlin/app/shixin/mail/RecipientPickerUi.kt`（本次唯一的逻辑改动）：
    - 根布局改为 `Box(Modifier.fillMaxSize().background(colors.background)) { Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) { Column(Modifier.fillMaxSize()) { …标题行、搜索栏、when{…}… } }; if (showLetterIndex) { RecipientPickerLetterIndex(…) } }`：外层 `Box` 只放背景（不套 `imePadding`），内层内容 `Box` 保留 `safeDrawingPadding().imePadding()`；`Column` 及其内部（标题行、搜索栏、`when` 各分支、`LazyColumn`）整体多缩进一层（纯空白改动，逻辑未变）。
    - 列表分支 `else -> { Box(Modifier.weight(1f).fillMaxWidth()) { LazyColumn(...) } }` 内删除原来的 `RecipientPickerLetterIndex(...)` 调用，只留 `LazyColumn`。
    - 字母列作为外层 `Box` 的最后一个子节点（绘制在上层、可点击）：`modifier = Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(end = 2.dp)`，因此 `BoxWithConstraints` 拿到的 `maxHeight` 是安全区高度（不含 IME），屏幕不变则位置固定。
    - 新增门控 `val showLetterIndex = !loading && loadError.isBlank() && people.isNotEmpty() && pinyinReady && !visibleModel.isEmpty`，与 `when` 进入 `else`（列表显示）分支的条件等价（`when` 各分支依次是 `loading`、`loadError.isNotBlank()`、`people.isEmpty()`、`!pinyinReady`、`visibleModel.isEmpty`、`else`），列表不显示时字母列也不显示；上方加两行注释说明 overlay 只吃安全区。
    - `RecipientPickerLetterIndex` 内部逻辑一字未改：仍 `BoxWithConstraints(modifier.fillMaxHeight().width(24.dp))`，`itemHeight`／`columnHeight`／`columnTop` 计算与 v0.6.134 的 `coerceAtMost(maxHeight)`／`coerceAtLeast(0.dp)` clamp 保留，手势、气泡、语义（`跳转到 $letter`）、`recipientPickerLetterAnchor`、`scrollToItem` 均未动；`RecipientPickerRow`、搜索栏、顶部按钮与 `Outbox.kt` 均未改。
  - `app/src/check/ContactPolishCheck.sh`：保留全部现有 picker 断言（`RecipientPickerLetterIndex( model = visibleModel`、`BoxWithConstraints(`、`coerceAtMost(20.dp)`、`columnHeight`／`columnTop` clamp、`pointerInput(Unit)`、手势与气泡等），均未因结构变化失配；新增：
    - require `Box(Modifier.fillMaxSize().background(colors.background)) { Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {` 外层／内层结构；
    - require `val showLetterIndex = !loading && loadError.isBlank() && people.isNotEmpty() && pinyinReady && !visibleModel.isEmpty`；
    - require `if (showLetterIndex) { RecipientPickerLetterIndex(`；
    - require 字母列调用带 `Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(end = 2.dp)`；
    - forbid 旧的 `Modifier.align(Alignment.CenterEnd).padding(end = 2.dp)`（无 `safeDrawingPadding()`）写法，并用 `block_after_marker` 取出 `else ->` 列表分支块后 forbid 其中出现 `RecipientPickerLetterIndex`。
    - 收尾摘要追加 `letter index pinned to the safe area outside imePadding; `。
    - 回退验证（`/tmp` 副本，验证后已删除）：A 用 v0.6.134 原文件（字母列放回内层列表 Box）→ FAIL（缺外层结构断言）；B 去掉字母列 modifier 的 `safeDrawingPadding()` → FAIL（缺「pinned to the safe area」）；C 去掉 `showLetterIndex` 门控（改 `if (true)`）→ FAIL（缺门控断言）；D 保留门控但把调用移回列表分支 → FAIL（`else` 分支 forbid 命中）。四项均按预期失败，工作区 `bash app/src/check/ContactPolishCheck.sh` exit 0。
  - `app/build.gradle.kts`、`README.md`、`HANDOFF.md`：版本递增与文档同步（`README.md` 第 5 行当前基线、第 9 行功能版本说明、选择收件人条目追加 v0.6.135 说明；`HANDOFF.md` 顶部「当前状态」的当前源码版本与当前交付 APK 两条与本章节）。`AGENTS.md`、`MEMORY.md`、`BUILD.md` 未改。
- 验证命令与退出码（证据位于 `output/ref155-build/`）：
  - `bash app/src/check/ContactPolishCheck.sh`：exit 0（摘要含 `… non-negative letter column padding; letter index pinned to the safe area outside imePadding; …`）。
  - `bash check-mail.sh`（`. /opt/shixin-env.sh` 后运行；按用户提速约定只在构建前跑这一次，提交后不再重跑）：exit 0（`check-mail.log`、`check-mail.exit`）。
  - `.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease`：exit 0（`assembleRelease.log`、`assembleRelease.exit`），`BUILD SUCCESSFUL in 2m 54s`，`47 actionable tasks: 17 executed, 30 up-to-date`；日志含 `> Task :app:lintVitalRelease`（另有 `lintVitalAnalyzeRelease`／`lintVitalReportRelease`），未使用 `--no-daemon`，未设 `SHIXIN_OFFLINE_DEVICE=1`。
  - daemon 与配置缓存：日志首行 `Starting a Gradle Daemon, 1 incompatible and 1 stopped Daemons could not be reused`（本次重新起了一个 daemon）；`Calculating task graph as configuration cache cannot be reused because file 'app/build.gradle.kts' has changed.` → **配置缓存未命中**（`build.gradle.kts` 改了版本号），结束时 `Configuration cache entry stored.`，下次同参数构建才会复用。
  - 编译警告：仅 1 条 `w: RecipientPickerUi.kt:463:13` `BasicTextField(value: String, …)` 重载废弃（v0.6.133 起已记录，本版不改）；本次 `compileReleaseKotlin` 重编了整个 `RecipientPickerUi.kt`（缩进变化），无编译错误，未做编译修复。
  - `git diff --check`：exit 0。
- 签名、完整性与对齐校验：
  - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--ks .signing/shixin-release.jks`、`--ks-key-alias shixin-release`、`--ks-pass file:.signing/apksigner-passwords.txt`、`--key-pass file:.signing/apksigner-passwords.txt`、`--v4-signing-enabled false`，未读取／打印任何密钥或密码内容）签名至 `output/ref155-build/Shixin-0.6.135-release.apk`，exit 0（`apksigner-sign.exit`；`apksigner-sign.log` 447 bytes，仅 JVM 的 restricted-method 警告，无任何密码内容）。
  - `apksigner verify --verbose --print-certs`：exit 0（`apksigner-verify.txt`，汇总进 `output/release-155-verify.txt`）：`Verifies`、`Number of signers: 1`，`Verified using v3 scheme (APK Signature Scheme v3): true`，v1／v2／v3.1／v3.2／v4 均 false，`SourceStamp` false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`，RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（与规范 `6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49` 一致）。
  - QEMU `zipalign -c -P 16 4`：exit 0（`zipalign.exit`，`zipalign.log` 为空）；`unzip -tq`：exit 0（`unzip-test.log`：`No errors detected in compressed data of output/ref155-build/Shixin-0.6.135-release.apk.`）；`unzip -Z1 | grep -Fx 'lib/arm64-v8a/libshixin.so'`：exit 0，输出 `lib/arm64-v8a/libshixin.so`（`libshixin-entry.txt`；`unzip -p` 该库 2360 bytes）。
  - `./aapt2 dump badging`：exit 0（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='155' versionName='0.6.135-letter-index-fixed' platformBuildVersionName='17' platformBuildVersionCode='37' compileSdkVersion='37' compileSdkVersionCodename='17'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，`grep -c application-debuggable` = 0。
  - dex 抽查（`unzip -p <apk> 'classes*.dex' | grep -a -c 'RecipientPickerLetterIndex'`，`dex-spot-check.txt`）：7（> 0，确认新代码进包）。
  - APK 大小与 SHA-256：32,154,272 bytes，SHA-256 `f433d9ba71d97e31f96c17c881338f5aa01c3d029acc80397cb27c8d6f82f78b`；`output/release-SHA256SUMS` 记录 `output/Shixin-release.apk`，`sha256sum -c` 输出 `output/Shixin-release.apk: OK`（exit 0）。
- 交付路径：同步前先核对 `/var/minis/shared/Shixin/Shixin-release.apk` 的 SHA-256 确为 `47b7e2a74050e03b3981a8556bad3ea5da760bc3c17b1a97217ff3d87301f3d3`（v0.6.134）并备份为 `/var/minis/shared/Shixin/Shixin-0.6.134-release.apk`；随后以下四份经 `cmp`（exit 0）与四端 `sha256sum` 逐对复核完全一致（32,154,272 bytes，SHA-256 `f433d9ba71d97e31f96c17c881338f5aa01c3d029acc80397cb27c8d6f82f78b`）：
  - `output/ref155-build/Shixin-0.6.135-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS` 已更新且 `sha256sum -c` 通过；`output/release-badging.txt`、`output/release-155-verify.txt` 已同步，两者与 `output/release-SHA256SUMS` 另复制到 `/var/minis/shared/Shixin/` 与 `/var/minis/attachments/`）
  - `/var/minis/shared/Shixin/Shixin-release.apk`（v0.6.134 旧包备份为 `/var/minis/shared/Shixin/Shixin-0.6.134-release.apk`）
  - `/var/minis/attachments/Shixin-0.6.135-release.apk`
  - 本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未打 tag、未推送 GitHub、未上传 GitHub Release。
- 限制／未验证：
  - 本沙箱没有 Android 运行时（无 ART／`app_process` 运行环境），未执行 ART 冒烟测试（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；离线桌面 JVM 回归不编译 Compose UI，也不验证 Android 运行时布局行为。
  - 未在真机或模拟器验证，以下均待真机确认：
    - 字母列是否真的不再移动：根因来自源码推断（`imePadding()` 压矮列表区 + `BoxWithConstraints` 按列表区 `maxHeight` 居中），没有真机录屏或帧数据；装后请进入选择收件人页（键盘开着→收起键盘）观察字母列是否保持不动；
    - 字母列现在覆盖在整屏安全区右侧、与列表内容重叠：它宽 24dp、`align(CenterEnd)`，会压在列表右侧行尾的 Checkbox 上方（旧的列表区内版本同样贴最右），是否遮挡多选框或抢点击未真机确认；
    - 小屏／横屏下 27 项 × 20dp = 540dp 的字母列可能超出安全区高度，此时按 `coerceAtMost(maxHeight)` 压缩每项高度（与 v0.6.134 行为一致），最小可读高度与气泡位置未真机确认；
    - 键盘弹出时字母列仍固定在安全区居中（不再跟随列表变矮），而列表区可能很矮，字母列会延伸到列表可见范围之外——这是本版有意的行为，是否符合用户预期未确认；
    - 上一版遗留的真机项（闪退是否消除、`crash-last.txt` 停留旧记录、顶部「添加（N）」按钮观感与热区、联系人页首帧闪烁、最近联系人折叠跨进程保持等）本版未重测。
  - 未访问真实邮箱；离线逻辑回归、Release 构建（含 `lintVitalRelease`）与签名／对齐／完整性校验通过不代表真机视觉与交互结果；本版不声称所有历史问题均已解决。

## v0.6.136 邮件长图导出（正式稳定版）

- 版本：`app/build.gradle.kts` 的 versionCode 155 → 156，versionName `0.6.135-letter-index-fixed` → `0.6.136-mail-export`；正式稳定版。代码实现与离线断言由前置开发阶段完成并经主 Agent 审核；本发布阶段负责版本号递增、README／HANDOFF 文档同步、原生库生成、构建前唯一一次完整 `check-mail.sh` 回归、正式 `assembleRelease`（含 `lintVitalRelease`）、签名与全套校验、四份同步交付、提交与 bundle。发布阶段未改动任何 Kotlin 源码／测试／资源，未做任何编译修复（`compileReleaseKotlin` 一次通过）。
- 提交：`拾信 v0.6.136：邮件详情页长图导出（下载按钮 + COUI 面板 + 离屏 WebView 分段渲染 + 相册保存与分享）`（上一提交 `8e77657e173c3de8d686c7fed0ee0398d08fe5b6`（v0.6.135），本版提交哈希以 `git log -1` 为准）；本地 bundle `/var/minis/shared/Shixin/shixin-v0.6.136.bundle`（在本版提交完成后按上一版 `shixin-v0.6.135.bundle` 的引用集合生成：`git bundle create /var/minis/shared/Shixin/shixin-v0.6.136.bundle main origin/main HEAD`，`git bundle list-heads` 包含 `refs/heads/main`（本版提交）、`refs/remotes/origin/main`（`8e77657`）与 `HEAD`（本版提交），与 `shixin-v0.6.135.bundle` 的三个引用名称集合一致，`git bundle verify` 通过）。未推送 GitHub、未打 tag、未发 GitHub Release、未上传 APK。
- 上一已交付稳定版：`0.6.135-letter-index-fixed`（versionCode 155，32,154,272 bytes，SHA-256 `f433d9ba71d97e31f96c17c881338f5aa01c3d029acc80397cb27c8d6f82f78b`）。同步前先核对 `/var/minis/shared/Shixin/Shixin-release.apk` 的 SHA-256 确为该值，再备份为 `/var/minis/shared/Shixin/Shixin-0.6.135-release.apk`；本版不覆盖其历史记录。
- 需求要点：
  - 入口：邮件详情页（阅读器）右上角顶栏新增下载图标按钮（`readerDownloadIcon`，描述「导出长图」，位于「回复」铅笔按钮左侧），`current.body != null` 时可用；点击打开 COUI `BottomSheet` 标题「导出邮件」。
  - 面板选项与默认值：「导出内容」单选为「仅原文／原文 + 翻译／仅翻译」（默认「仅原文」；仅在已有完整可用译文时开放后两项，检查中或不可用时禁用并在译文恢复可用前自动回落「仅原文」；无译文时显示「此邮件尚无可用译文，请先在阅读页翻译」）；「图片质量」单选「标准」（2x）／「高清」（3x，默认高清）；固定展示「输出格式：PNG」；「显示拾信标志」开关（默认关闭）；底部主按钮「生成长图」（译文检查未完成时禁用）。
  - 版式与长图规格：白底 PNG，1px 等比 `#DCE3EB` 圆角描边（`borderWidthPx = max(1, round(outputWidth / 1080))`，无阴影／渐变），圆角半径约 `20/1080` 宽度、内边距约 `10/1080` 宽度等比缩放；开启拾信标志时每张图底部预留 `logoBand` 并在右侧绘制染为 `#98A2B0` 的拾信标志，不覆盖正文像素。超长自动拆多张（单张图片高度不超过 10,000px 且总像素不超过 8,000,000，最多 12 张，超出提示「邮件过长，超出导出上限」）；单张文件名 `shixin-mail-<yyyyMMdd_HHmmss>.png`，多张追加 `-1`、`-2` 序号。
  - 结果交互：生成中显示步骤文案（准备中／准备内容／正在排版／正在生成图片）、进度条与百分比、可「取消」；失败显示原因卡片并提供「重试」与「返回修改」。成功后进入预览（多张显示「第 N / M 张」，后台采样解码 `inSampleSize` 限制尺寸防 OOM，`DisposableEffect.onDispose` 同步 `recycle`），底部提供「保存到相册」「分享」「重新生成」「关闭」；保存成功 Toast 与面板提示「已保存到相册」，失败提示原因；支持「重新生成」（沿用当前 `config` 重新走完整流程）。
  - 翻译复用原则：只读复用已有译文（阅读页内存中的完整 AI 译文快照、或 `LocalVault` 中已有的 Google／AI 完整译文缓存），**绝不发起新的翻译网络请求**；复用前严格校验计划签名、节点数与原文一致性，不匹配时安全回退。
- 改动文件清单（本发布阶段只新增／修改版本与文档；以下代码与资源改动均为本版交付整体内容）：
  - 新增 Kotlin 源码（`app/src/main/kotlin/app/shixin/mail/`，共 11 个文件，2,311 行）：
    - `ExportConfig.kt`（36 行）：`ExportContent`（ORIGINAL／BILINGUAL／TRANSLATED）、`ExportQuality`（STANDARD 2f／HD 3f）、`ExportConfig` 数据类（默认 ORIGINAL、HD、`showLogo=false`）与 `ExportMetrics`（`CSS_WIDTH=400`、`MAX_IMAGE_HEIGHT_PX=10_000`、`MAX_BITMAP_PIXELS=8_000_000`、`MAX_IMAGES=12`、`BORDER_COLOR=0xFFDCE3EB` 及输出宽／内边距／圆角／Logo 高／像素上限／描边宽换算函数）。
    - `ExportPlan.kt`（67 行）：`ExportSlice`、`ExportPlan` 与纯函数 `planExport(contentHeightPx, config)`（按 `maxImageHeight - chromeHeight` 计算连续分片，空内容给 1 片最小高度，超过 12 片返回 `null`）、`exportFileNames(stamp, imageCount)`（非法字符替换为 `-`）。
    - `ExportHtmlBuilder.kt`（90 行）：`ExportHeader(subject, sender, time)` 与 `buildExportHtml(...)`；固定 viewport `width=400`、白底与 `#202124` 正文的 `readerMobileStyle(16, dark = false)` 基础样式加高优先级 `!important` 头部／分隔条样式，CSP `default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:`；BILINGUAL 输出页头一次 + 原文 + 「译文」分隔条 + 译文，TRANSLATED 输出译文标题与译文，缺少译文时降级 ORIGINAL。
    - `ExportTranslation.kt`（185 行）：`ExportTranslationMemory` 内存快照、`ExportTranslationData`（Google／Ai）、`ExportTranslationContent`、`ExportTranslationAvailability`；纯函数 `exportEscapeHtml`、`exportPlainParagraphs`、`exportMemoryAiData`、`exportGoogleData`（仅 `complete && chunks.isNotEmpty()` 可用）、`decodeAiExportValues`（校验 JSON 字符串数组数量等于 `plan.originals.size`）、`buildExportTranslation`（Google 译文标题／纯文本／HTML、AI 正文译文与纯文本双语）、`aiBilingualHtml`（校验 `incrementalNodeIndices`／`domNodeCount`／`wholeText` 逐节点一致后在原节点后插 `<br>` + 译文 TextNode，结构不匹配原样返回）。
    - `ExportTranslationVault.kt`（47 行）：`loadExportTranslation(...)` 只读加载译文（独立文件避免 `check-mail.sh` 引入 `LocalVault`／`Translate.kt` 依赖）。顺序：先查内存 AI 完整译文快照；`engine=="google"` 时按目标语言 `googleTextPlan` + `LocalVault.TRANSLATION` 缓存键 `googleCacheRef` 读取并 `decodeGoogleResult` 后经 `exportGoogleData` 校验完整性；`engine=="ai"` 时 `loadCurrentSelection`／`loadStylePrompt`／`TextPlan.make`／`translationRef` 读取本地缓存并 `decodeAiExportValues` 校验。全程无任何翻译请求函数调用，异常统一返回不可用原因。
    - `ExportManager.kt`（343 行）：`ExportState`（Idle／Working(step, progress)／Done(files, config)／Failed(message)／Cancelled）、`ExportRequest` 与 `ExportManager(activity)`。`SupervisorJob + Dispatchers.Main.immediate` 协程编排，独立单线程 IO `cleanupScope` 串行清理旧缓存文件避免误删新文件；`prepareBaseContent` 优先读 `RenderMemoryCache.shared` 与 `LocalVault.RENDER` 磁盘渲染缓存（复用 `decodeRender`），未命中才调用既有 `pictures(html, remoteImages)` 并回写缓存（不写空渲染）；再 `buildExportTranslation` → `buildExportHtml` → `ExportWebViewRenderer.load` → `planExport` → `BitmapComposer.compose`；`runSeq` 代次守卫防迟到结果覆盖新任务，捕获 `CancellationException`（`NonCancellable` 清理半成品）、`OutOfMemoryError`（「图片生成失败，可能内存不足」）、`ExportRenderException`、`IOException` 与一般异常；`finally` 释放渲染器；`release()` 取消任务并异步清空 `cacheDir/exports`。
    - `ExportWebViewRenderer.kt`（412 行）：`ExportRenderException` 与离屏 WebView 渲染器（详见「实现方式」）。
    - `BitmapComposer.kt`（173 行）：`BitmapComposer.compose(...)` 分段合成 PNG（详见「实现方式」）。
    - `ExportStorage.kt`（80 行）：`ExportStorage(context)` 管理 `cacheDir/exports` 目录与清理；`saveToGallery` 通过 MediaStore `Images.Media.getContentUri(VOLUME_EXTERNAL_PRIMARY)` 写入 `Pictures/拾信`（先 `IS_PENDING=1` 插入，拷贝流完成后更新 `IS_PENDING=0`，任一步失败删除 pending 记录并抛 `IOException`；minSdk 31 无需存储权限）；`shareUris` 校验 canonical path 必须直接位于 `exportsDir` 内（防目录穿越）后用 `FileProvider.getUriForFile(context, packageName + ".exports", file)` 生成 content URI。
    - `ExportShareManager.kt`（39 行）：构造分享 Intent——单张 `ACTION_SEND` + `EXTRA_STREAM`，多张 `ACTION_SEND_MULTIPLE` + `EXTRA_STREAM` ArrayList，MIME `image/png`；同步填充 `ClipData` 兼容只读 `ClipData` 的接收方，设置 `FLAG_GRANT_READ_URI_PERMISSION` 并用 `Intent.createChooser` 调起系统分享面板（非 Activity Context 时补 `FLAG_ACTIVITY_NEW_TASK`）。
    - `ExportUi.kt`（839 行）：`MailExportSheet` COUI `BottomSheet` 及配置态、进行中态、失败态、完成预览态 Composable；`exportRemoteImagesAllowed` 按应用 `sample` SharedPreferences 的 `remoteImages` 策略（默认 2，2 始终允许、1 仅 WLAN、其他不允许）决定渲染缓存未命中时是否允许下载远程图片；预览图 `sampleExportBitmap` 先 `inJustDecodeBounds` 测尺寸再选 2 的幂 `inSampleSize`（限制宽 ≤1080、高 ≤4096，`sample < 64`）；关闭面板时 `postDelayed` 320ms（COUI 退场动画结束后）再 `manager.reset()` 避免滑动途中 Done/Idle 分支闪换，`DisposableEffect(manager)` 释放 `ExportManager`。
  - 新增资源与测试：
    - `app/src/main/res/drawable/shixin_logo.xml`（25 行）：由 `design/shixin-icon-source.png`（用户原始线稿）经 potrace 描摹生成的 VectorDrawable（`64dp × 64dp`，`viewport 1254 × 1254`，group `scaleX=0.1`、`scaleY=-0.1`、`translateY=1254`，`#FF000000` 填充路径；绘制时由代码染为 `#98A2B0`）。
    - `app/src/main/res/xml/export_paths.xml`（4 行）：`<cache-path name="exports" path="exports/" />`，供 FileProvider 授权 `cacheDir/exports/`。
    - `app/src/check/ExportCheck.kt`（394 行）：纯 JVM 离线测试 `main()`，共 **219 条断言**（`expect` 计数），分 7 组：1) `ExportConfig` 默认值与 `ExportMetrics` 换算；2) `planExport` 分片规则（恰好等于单片上限 1 张、超 1px 拆 2 张且 `contentYPx` 连续、空／负高度 1 片、`showLogo` 预留 `logoBand`、超 `MAX_IMAGES` 返回 null、多片连续与高度约束、HD 像素上限生效）；3) `exportFileNames` 单张／多张与非法字符替换；4) `buildExportHtml`（纯文本转义、复杂 HTML／表格／链接／data URI 原样保留、空主题兜底「（无主题）」、BILINGUAL 页头只出现一次与分隔顺序、显式 `bilingualBodyHtml`、TRANSLATED 标题与无分隔条、译文标题空回退原标题、译文缺失降级 ORIGINAL）；5) `googleBilingualHtml`（签名／节点数／源文本不匹配原样返回、null／空 chunks／纯文本 plan 回退、不影响 `googleTranslatedHtml`、含 URL 字面量切片的段落原文不被截断而译文集中到块尾）；6) `aiBilingualHtml`（无变化节点不动、结构不匹配返回原文、模型输出 HTML 转义防注入、非 HTML 映射 plain plan 原样返回）；7) `buildExportTranslation` 与内存／缓存可用性判断（Google HTML+标题译文、译文同原标题时 subject 为 null、Google 纯文本与 HTML plan 但 baseContent 为空回退纯文本段落、AI HTML 正文且标题不变、AI 纯文本、values 数量不符安全降级、AI 内存快照与 Google 完整缓存可用性判断）。末尾输出 `ExportCheck OK: 219 assertions passed`。
  - 修改的既有文件：
    - `app/src/main/AndroidManifest.xml`（+7/-0 行）：新增 `androidx.core.content.FileProvider` provider，`android:authorities="${applicationId}.exports"`、`android:exported="false"`、`android:grantUriPermissions="true"`，`meta-data` 指向 `@xml/export_paths`。
    - `app/src/main/kotlin/app/shixin/mail/Reader.kt`（+2/-2 行）：仅将 `encodeRender` 与 `decodeRender` 的可见性由 `private` 改为 `internal`，供导出准备正文时读写 `LocalVault.RENDER` 渲染缓存复用，函数体与阅读页行为零改动。
    - `app/src/main/kotlin/app/shixin/mail/GoogleHtmlTranslation.kt`（+57/-0 行）：文件末尾追加 `googleBilingualHtml(html, plan, result)`，不修改既有 `googleTranslatedHtml` 等函数。
    - `app/src/main/kotlin/app/shixin/mail/MainActivity.kt`（+13/-1 行）：阅读器分支按 `current.identity` `remember` `exportVisible` 与 `exportMemory`；顶栏 `actions` 改为两枚 `TopIconAction`（下载「导出长图」在左、铅笔「回复」在右，回复条件 `!busy && current.body != null` 不变）；Pager 每页加 `SideEffect` 在当前页且 `mail.identity==current.identity` 时更新 `ExportTranslationMemory(engine = readerTranslationEngine ?: "google", aiPlan = aiState.plan, aiValues = aiState.values, aiComplete = aiState.complete)`（Google 走 vault 缓存，不传 Google 内存结果）；`MailChoices` 前挂 `MailExportSheet(exportVisible, current, acc, vault, translationLanguage, readerTranslationEngine ?: "google", exportMemory)`；文件底部 `readerPencilIcon` 旁新增 `private val readerDownloadIcon`（路径 `M12 4V15 M7.5 10.5L12 15L16.5 10.5 M5 19.5H19`，复用 `readerStroke` 样式）。
    - `check-mail.sh`（+2/-0 行）：`sources` 数组后追加 `sources+=("$d/ExportConfig.kt" "$d/ExportPlan.kt" "$d/ExportHtmlBuilder.kt" "$d/ExportTranslation.kt" app/src/check/ExportCheck.kt)` 1 行，脚本末尾追加 `java -cp "$tmp/test.jar:$cp" app.shixin.mail.ExportCheckKt` 1 行；原有测试项全部保留。
    - `app/build.gradle.kts`（versionCode/versionName 递增）、`README.md`、`HANDOFF.md`（本版文档同步）；`AGENTS.md`、`MEMORY.md`、`BUILD.md` 未改。
- 实现方式：
  - **导出 HTML 构建**：`prepareBaseContent` 先按当前 `remoteImages` 策略取 `RenderMemoryCache.shared` → `LocalVault.RENDER` 磁盘缓存 → `pictures(html, remoteImages)` 单趟排版结果，优先用有可见内容的 HTML 渲染结果，否则回退纯文本（`exportPlainParagraphs` 按空行拆 `<p>`、段内 `\n` 转 `<br>` 并做 HTML 转义）。`buildExportHtml` 包成独立 HTML 文档：固定 `viewport width=400`，`<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:">`，强制白底浅色配色（不受阅读页深色反色影响），注入 `ExportHeader`（主题 18px 粗体、发件人 `Name <address>` 13px 灰、时间 12px 浅灰，底部 1px `#DCE3EB` 分隔线）。译文侧：Google 用 `googleBilingualHtml` 将同一原文块（向上找最近的块级祖先元素）内所有译文集中到块尾 `<br>` 追加（避免 URL／邮箱字面量切片把原文拦腰截断），并严格校验 `result.signature == googlePlanSignature(plan)`、DOM 文本节点数 `nodeCount` 与每段源文本一致；AI 用 `aiBilingualHtml` 逐节点校验 `wholeText == originals[i]` 后插 `<br>` + `TextNode`，保持模型译文纯文本不解析 HTML。缺少译文时 BILINGUAL／TRANSLATED 均安全降级为仅原文（UI 层已禁用并拦截）。
  - **离屏 WebView 分段渲染与内存控制**（`ExportWebViewRenderer.kt` + `BitmapComposer.kt`）：
    - 离屏挂载与线程约束：所有 WebView 创建、`measure`/`layout`、绘制与销毁都切到 `Dispatchers.Main.immediate` 执行。`FrameLayout` 容器挂到 `activity.window.decorView`（`ViewGroup`）下，设 `translationX = -20000f`、`isClickable=false`、`isFocusable=false`、`importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS`，平移出屏幕外、不遮挡阅读器也不拦截触摸。
    - WebView 安全与加载设置：透明背景、`LAYER_TYPE_SOFTWARE` 软件层；`javaScriptEnabled=true` 仅用于自身受控页面注入的无网络只读 `READY_JS`／`HEIGHT_JS` 高度与图片就绪探测（页面本身 CSP `default-src 'none'`，不加载外部脚本），`allowFileAccess=false`、`allowContentAccess=false`、`domStorageEnabled=false`、`databaseEnabled=false`、`blockNetworkLoads=true`、`blockNetworkImage=true`、`LOAD_NO_CACHE`、`setSupportZoom(false)`；`shouldOverrideUrlLoading` 仅放行 `about:blank` 与 `https://mail.invalid/`；`onReceivedError`（主帧）与 `onRenderProcessGone` 置失败并销毁视图（`onRenderProcessGone` 返回 `true` 防止系统杀掉宿主进程）。
    - 排版与高度稳定：以 `contentWidthPx`（标准 `400*2=800px`、高清 `400*3=1200px` 减去两侧等比内边距：800px 宽内容宽 784px、1200px 宽内容宽 1176px）与 CSS 宽 400px 的比例把 CSS 高度换算为物理像素高度（`ceil(cssPx * contentWidthPx / 400)`），`loadDataWithBaseURL("https://mail.invalid/", ...)` 后先等 `onPageFinished`（最长 20s 超时抛「邮件排版超时」），再轮询 `READY_JS` 等 `document.images` 全部 `complete` 且 `document.fonts.status == 'loaded'`（每 100ms 一次、单次 `evaluateJavascript` 超时 2s、最多等 15s，检测失败连续 5 次或超时降级继续，不判失败）；随后手动 `applySize` 扩高 WebView（`EXACTLY` measure + layout）并等 `postOnAnimation` 帧（`awaitFrames`），复用阅读器的 `ReaderHeightStability(3)` 连续 3 次稳定或 2s 超时后取最终高度。
    - 分段合成与内存控制：单张输出宽 `outputWidthPx`（标准 800、高清 1200），内容列宽 `contentWidthPx`；每片最多 `min(10_000, 8_000_000 / outputWidth) - (2*padding + logoBand)` 像素内容高度，因此单张 ARGB_8888 Bitmap 最多 8,000,000 像素（约 32MB），处理完一张立即 `bitmap.recycle()`，**绝不一次性分配整张超长图 Bitmap**。`planExport` 产出连续 `ExportSlice`（最多 12 张，超出直接失败提示而不产生半成品）。`drawInto` 每次在主线程将画布 `clipRect(left, top, ...)`、`translate(left, top - contentYPx)` 后调用 `wv.draw(canvas)`（必要时先扩高 WebView 到该片底部并等 2 帧），外层 `canvas.clipPath(contentPath)` 裁出圆角内容区。
    - 边框、圆角、白底与 Logo：每张 Bitmap 先 `eraseColor(Color.WHITE)`；正文画入圆角卡片区域后，沿图片外沿内缩半个描边宽 `drawRoundRect` 画 `#DCE3EB` 抗锯齿圆角描边（`strokeWidth = max(1, round(outputWidth/1080))`，即约 1px）；开启 Logo 时底部预留 `logoBand`（Logo 高约 `18/1080` 宽 + 1 份内边距），Logo 按固有宽高比缩放、用 `PorterDuffColorFilter(0xFF98A2B0, SRC_IN)` 染成中性灰画在右下角预留带内并 `clipRect` 在左右内边距内，结束后清掉 `colorFilter`。每张先写隐藏临时文件 `.$name.<nanoTime>.tmp`、关闭流后再 rename（失败回退 copy+delete）原子替换正式 PNG，随后更新进度 `(slice.index + 1) / total`。
  - **翻译复用（零翻译网络请求）**：`loadExportTranslation` 在 `Dispatchers.IO` 只读读取——优先 `exportMemoryAiData` 校验内存中 AI 完整译文（`aiComplete=true` 且 `values.size == TextPlan.make(source, html).originals.size`）；Google 引擎查 `LocalVault`（owner=账号 owner、kind=`TRANSLATION`、ref=`googleCacheRef`）并只接受 `result.complete && result.chunks.isNotEmpty()`；AI 引擎按当前供应商／模型／思考强度与风格提示词构造 `translationRef` 查 `LocalVault` 并校验 JSON 数组长度等于 `plan.originals.size`。全程不调用 Google／AI 翻译请求接口。
  - **保存与分享**：缓存 PNG 只放 `cacheDir/exports/`；保存相册走 MediaStore `IS_PENDING` 事务写入 `Pictures/拾信`；分享经 `${applicationId}.exports` FileProvider 签发只读 URI 并附带 `ClipData` 与 `FLAG_GRANT_READ_URI_PERMISSION` 调系统 chooser。`ExportManager.release()` 与重新生成／取消后的清理协程负责清理私有导出缓存（相册已保存文件不受影响）。
- 验证命令与退出码（构建与校验证据位于 `output/ref156-build/`，所有 shell 命令均在 `. /opt/shixin-env.sh` 后执行，`SHIXIN_OFFLINE_DEVICE` 未设置）：
  - 原生库生成（前置，exit 0）：
    - `rustc --crate-type lib -C panic=abort -O --emit=obj core/src/lib.rs -o output/core.o`：exit 0。
    - `ld.lld -shared -z defs -z max-page-size=16384 -soname libshixin.so output/core.o -o app/src/main/jniLibs/arm64-v8a/libshixin.so`：exit 0，生成 `libshixin.so` 2,360 bytes（`app/src/main/jniLibs/` 已被 `.gitignore` 忽略，未提交）。
  - 构建前完整回归（按约定本发布阶段唯一一次 `check-mail.sh`，提交后未再重跑）：
    - `bash check-mail.sh > output/ref156-build/check-mail.log 2>&1`：**exit 0**，shell 计时 **100s**，末尾输出 `ExportCheck OK: 219 assertions passed`（证据 `check-mail.log`、`check-mail.exit`）。脚本内部依次运行的三个静态检查全部 exit 0。
  - 三个静态检查单独复核（在 `check-mail.sh` 之前单独执行一次用于记录单项退出码，exit 均为 0）：
    - `bash app/src/check/ContactDialogCheck.sh`：**exit 0**（1s，`ContactDialogCheck.sh.log`：`Contact dialog check OK: 3 contact dialog pages use StandaloneRoundBack; real RoundBack keeps COUI TopAppBarButton branch with standalone fallback`）。
    - `bash app/src/check/ContactPolishCheck.sh`：**exit 0**（0s，`ContactPolishCheck.sh.log`：`Contact polish check OK: ... letter index pinned to the safe area outside imePadding; ...`）。
    - `bash app/src/check/FixRegressionCheck.sh`：**exit 0**（1s，`FixRegressionCheck.sh.log`：`Fix regression check OK: account rollback, flag-only cache writes, isolated config test, stable folder feed, bounded render cache, IDLE heartbeat and compose guards present`）。
    - 注：单独运行三个静态检查发生在 `check-mail.sh` 之前，`check-mail.sh` 内部又完整执行并通过了这三项；因此 `check-mail.sh` 仍严格只跑了一次。
  - `git diff --check`：文档与代码改完后 **exit 0**（提交前再次执行亦 exit 0）。
  - 正式 Release 构建：
    - 命令：`.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease > output/ref156-build/assembleRelease.log 2>&1`。
    - 结果：**exit 0**（`assembleRelease.exit`、`assembleRelease.time`），shell 计时 **152s**，Gradle 输出 `BUILD SUCCESSFUL in 2m 31s`，`47 actionable tasks: 42 executed, 5 up-to-date`。
    - `lintVitalRelease`：**已执行**——日志明确含 `> Task :app:lintVitalRelease`，且含 `> Task :app:lintVitalAnalyzeRelease` 与 `> Task :app:lintVitalReportRelease`（`generateReleaseLintVitalReportModel` 亦执行）。
    - 配置与限制遵守：未设 `SHIXIN_OFFLINE_DEVICE=1`，未加 `--no-daemon`。日志首行 `Calculating task graph as no cached configuration is available for tasks: :app:assembleRelease`（此前 `/tmp/gradle-compile.log` 只运行过 `:app:compileReleaseKotlin`，任务组合不同，故本次 `assembleRelease` 配置缓存未命中），结束输出 `Configuration cache entry stored.`。
    - 编译结果与警告：`compileReleaseKotlin` 一次通过、**无编译错误、无编译修复**。`assembleRelease.log` 中无 `w:` 编译器告警（Kotlin 增量编译无警告输出），仅有 AGP 常规提示 `android.aapt2FromMavenOverride=... is experimental` 与既有 `Unable to strip the following libraries, packaging them as they are: libandroidx.graphics.path.so, libshixin.so`（`.so` 未 strip 直接打包，与历史版本一致）。补充参考：主 Agent 此前单独跑 `:app:compileReleaseKotlin` 的日志（`/tmp/gradle-compile.log`）中本次新增文件仅有 3 条非阻断 lint 级警告（`ExportHtmlBuilder.kt:82` unnecessary safe call、`ExportUi.kt:801` redundant cast、`ExportWebViewRenderer.kt:85` `databaseEnabled` deprecated），未作改动。
  - 签名与校验：
    - 按 `BUILD.md` 第 5 节用 `.tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign`（`--ks .signing/shixin-release.jks`、`--ks-key-alias shixin-release`、`--ks-pass file:.signing/apksigner-passwords.txt`、`--key-pass file:.signing/apksigner-passwords.txt`、`--v4-signing-enabled false`）把 `app/build/outputs/apk/release/app-release-unsigned.apk` 签至 `output/ref156-build/Shixin-0.6.136-release.apk`，**exit 0**（`apksigner-sign.exit`；`apksigner-sign.log` 447 bytes，仅 JVM restricted-method 警告，未读取／打印任何密码内容）。
    - `apksigner verify --verbose --print-certs`：**exit 0**（`apksigner-verify.txt`、`apksigner-verify.exit`）：`Verifies`、`Number of signers: 1`，`Verified using v3 scheme (APK Signature Scheme v3): true`，v1／v2／v3.1／v3.2／v4 与 `SourceStamp` 全部 false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`、RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（即 `6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`），均与规范完全一致。
    - QEMU `zipalign -c -P 16 4`：**exit 0**（`zipalign.exit`，`zipalign.log` 为空）。
    - `unzip -tq`：**exit 0**（`unzip-test.log`：`No errors detected in compressed data of output/ref156-build/Shixin-0.6.136-release.apk.`）。
    - `unzip -Z1 | grep -Fx 'lib/arm64-v8a/libshixin.so'`：**exit 0**，输出 `lib/arm64-v8a/libshixin.so`（`libshixin-entry.txt`；`unzip -p` 该库 2,360 bytes）。
    - `./aapt2 dump badging`：**exit 0**（`badging.txt`，同步为 `output/release-badging.txt`）：`package: name='app.shixin.mail' versionCode='156' versionName='0.6.136-mail-export' platformBuildVersionName='17' platformBuildVersionCode='37' compileSdkVersion='37' compileSdkVersionCodename='17'`，`minSdkVersion:'31'`，`targetSdkVersion:'37'`，`grep -c application-debuggable` = **0**（非 debuggable）。
    - dex 抽查（`unzip -p <apk> 'classes*.dex' | grep -a -c ...`，`dex-spot-check.txt`）：`ExportManager` = **35**、`ExportWebViewRenderer` = **29**、`ExportUi` = **23**，均 > 0，确认新代码进包。
    - APK 大小与 SHA-256：**32,387,856 bytes**，SHA-256 `bb3490cabe9c8ff30b2e913c3f4a1ebc950df27409a466241141a53c670d8729`。完整校验记录已汇总在 `output/ref156-build/verify.txt`（另注：自动断言脚本首次汇总时因把证书行标签误写为 `Signer #1` 而实际 apksigner 输出为 `V3.0 Signer:`，导致脚本末尾从文本抓取的 `cert_sha` 为空误报 FAIL；直接核对原始 `apksigner-verify.txt` 确认证书摘要完全正确，`verify.txt` 已按原始输出修正重写，APK 未重签）。
    - `output/release-SHA256SUMS` 记录 `bb3490cabe9c8ff30b2e913c3f4a1ebc950df27409a466241141a53c670d8729  output/Shixin-release.apk`，`sha256sum -c output/release-SHA256SUMS` 输出 `output/Shixin-release.apk: OK`（exit 0）。
- 交付路径：同步前先核对 `/var/minis/shared/Shixin/Shixin-release.apk` 的 SHA-256 确为 `f433d9ba71d97e31f96c17c881338f5aa01c3d029acc80397cb27c8d6f82f78b`（v0.6.135）并备份为 `/var/minis/shared/Shixin/Shixin-0.6.135-release.apk`（备份 SHA-256 复核一致）；随后以下四份经两两 `cmp` 共 6 组（全部 exit 0）与四端 `sha256sum` 复核完全一致（`sync-cmp-sha256.txt`）：
  - `output/ref156-build/Shixin-0.6.136-release.apk`（构建签名源包）
  - `output/Shixin-release.apk`（`output/release-SHA256SUMS`、`output/release-badging.txt`、`output/release-156-verify.txt` 均已更新，且这三份校验文件各复制一份到 `/var/minis/shared/Shixin/` 与 `/var/minis/attachments/`，三处 `cmp` 一致）
  - `/var/minis/shared/Shixin/Shixin-release.apk`（旧版 v0.6.135 备份为 `/var/minis/shared/Shixin/Shixin-0.6.135-release.apk`）
  - `/var/minis/attachments/Shixin-0.6.136-release.apk`
  - 四份 SHA-256 均为 `bb3490cabe9c8ff30b2e913c3f4a1ebc950df27409a466241141a53c670d8729`（32,387,856 bytes）。本沙箱无 `/storage/emulated/0`，未同步手机 Download；未安装 APK、未打 tag、未推送 GitHub、未上传 GitHub Release。
- 限制／未验证：
  - 本沙箱没有 Android 运行时（无 ART／`app_process` 运行环境），**未执行 ART 冒烟测试**（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；离线桌面 JVM 回归不编译 Compose UI，也不运行 Android WebView／Bitmap／MediaStore／FileProvider／Intent 代码。
  - **未在真机或模拟器验证**，以下均需装机后实测确认：
    - 离屏 WebView 离屏挂载（`translationX = -20000f` + `LAYER_TYPE_SOFTWARE`）在目标机型 WebView 版本下是否完整绘制、无黑块／空白／丢帧，`wv.draw(canvas)` 在跨分段偏移绘制时内容是否准确对齐，以及长页面 `measure/layout` 是否触发系统尺寸或 WebView 内部纹理上限；
    - 图片与字体就绪检测（最长 15s 等待后降级继续）、远程图片在手动／WLAN／始终策略下的加载结果、图片加载失败或超时时的降级观感（例如裂图图标或占位是否影响长图）、复杂 HTML／桌面固定宽模板／大表格／长链接在固定 400px CSS 宽下的排版与是否横向溢出裁切；
    - MediaStore 保存到 `Pictures/拾信` 的实际落盘与相册可见性、多张部分失败时的提示与残留清理；FileProvider 分享 URI 授权与系统分享面板（`ACTION_SEND`／`ACTION_SEND_MULTIPLE`、各接收方对多图与 `ClipData` 的兼容性）；
    - 预览交互（多张滚动、采样 Bitmap 的清晰度与 `onDispose` recycle 时机、预览解码失败时「可尝试保存或分享」的降级路径）、「重新生成」「重试」「返回修改」与「取消」/手势返回关闭面板时的状态切换和 320ms 延迟 reset 交互；
    - 超大邮件／超长 HTML（超过 12 张拆分上限时的提示、接近 8,000,000 像素单张 Bitmap 时的内存峰值与 GC／OOM 边界）、低端机或后台内存紧张时 `OutOfMemoryError` 捕获后的恢复、WebView 渲染进程被回收（`onRenderProcessGone`）时的提示与重试；
    - 已翻译／未翻译邮件在 Google 与 AI 两种引擎下读取缓存译文的命中率与语言／模型／风格指纹匹配（尤其是 AI 配置或风格提示词在翻译后又改过导致 `translationRef` 对不上而提示「此邮件尚无可用译文」的情况），以及双语导出时块尾追加译文在长段落、多列表格、列表项内的实际阅读观感；
    - 右上角下载按钮在窄屏／长语言翻译语言标签（顶栏居中 `原文 → 当前语言 ▾` 展开时）下是否与标题或回复按钮挤压重叠。
  - 已覆盖范围说明：纯文本／复杂 HTML／表格与链接／data URI 图片标签的 HTML 构建、Google／AI 双语拼接与结构不匹配回退、译文可用性判断、分片数量与连续性、像素与高度上限、文件名生成等纯逻辑，已由 `ExportCheck.kt` 的 219 条断言及 `check-mail.sh` 内静态检查覆盖并通过；真机渲染、存储、分享与 UI 交互不在本次沙箱已验证范围内。
  - 未访问真实邮箱；离线逻辑回归、Release 构建（含 `lintVitalRelease`）与签名／对齐／完整性校验通过不代表真机视觉与交互结果；本版不声称所有历史问题均已解决。

## v0.6.137 原始邮件 EML、自定义长图范围与逐段双语（正式 Release）

- 基线 `b1b33f0`（v0.6.136），`app/build.gradle.kts` 只将 versionCode 156 → 157、versionName `0.6.136-mail-export` → `0.6.137-export-range-eml`。本期共 33 项源码／回归文件，另更新版本与 README、HANDOFF。发布期间测试与编译均首次通过，无编译修复、无断言或依赖变更。构建后首次 `git diff --cached --check` 报新增文件末尾空行（rc=2），仅删除 `ExportRange.kt` 末尾 1 个、`ExportRangeUi.kt` 末尾 2 个多余换行，逐字节核对未改变任何代码，见 `output/ref157-build/whitespace-fix.patch`。
- 上版只能导出长图，不能选取任意区段，阅读与导出也没有统一的双语段落配对。本版 `MainActivity`、`ExportUi`、`ExportOptionsUi`、`ExportSheetState` 在同一个 COUI 面板提供长图与原始邮件；`EmlData`、`EmlSource`、`EmlExport`、`GoogleMail` 支持 Gmail／IMAP 原信下载、校验、保存到 `Download/拾信` 与分享。原始邮件单封不超过 16 MiB，超过时请改用网页邮箱。
- `ExportRange*`、`ExportDocument`、`ExportPlan`、`ExportManager`、`ExportWebViewRenderer`、`BitmapComposer` 等支持完整邮件、仅邮件正文、自定义选区和分段出图；复杂定位或横向溢出时拒绝自定义截取，建议改用完整或仅正文。`BilingualDocument`、`ReaderBilingual`、`Reader`、`GoogleHtmlTranslation`、`ExportTranslation*` 等统一 Google／AI 译文的逐段配对；导出只复用已有译文，不重新请求翻译。
- 回归与构建（以下退出码均为 0，证据见 `output/ref157-build/`）：`bash check-mail.sh` 完整执行一次（56s），其中 ExportCheck 2928、ExportRangeCheck 200、BilingualCheck 337、EmlCheck 251、ExportSheetCheck 80、ExportRangeGestureCheck 118，共 3914 条专项断言；另跑 `bash app/src/check/ContactPolishCheck.sh`、`git diff --check` 和 2 项 Rust 单测。手动 `rustc --emit=obj` 与 `ld.lld` 生成 ARM64 库。`.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease` 使用默认 daemon，含 `lintVitalAnalyzeRelease`、`lintVitalReportRelease`、`lintVitalRelease`；`BUILD SUCCESSFUL in 3m 29s`（shell 210s，47 项中执行 19 项）。仅非阻断性警告，未跳过 Lint。
- 延用原 Release 证书，`apksigner verify --verbose --print-certs` v3=true、单签名，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`。QEMU `zipalign -c -P 16 4`、`unzip -tq`、`lib/arm64-v8a/libshixin.so` 与重建库逐字节比对、`aapt2 dump badging`（`app.shixin.mail`、157、版本名一致、非 debuggable）均通过；3 个 DEX 中抽检的 10 个导出／EML／双语类定义齐全。
- APK 32,944,912 bytes，SHA-256 `b73aa248de77dae1ae7a9822ad6d40354f723734afb3dc54e2724bb022095d96`。顶部四份交付件的 6 组 `cmp` 和四端 SHA-256 一致，`output/release-SHA256SUMS` 验证通过；另见 `output/release-badging.txt`、`output/release-157-verify.txt`。覆盖前核对并备份的 v0.6.136 原包 SHA-256 为 `bb3490cabe9c8ff30b2e913c3f4a1ebc950df27409a466241141a53c670d8729`。
- 沙箱无可用 ART／`app_process`，未运行 Android 冒烟、真机或模拟器交互；WebView 排版与拖动截取、双语显示、存储与系统分享、真实服务端原信下载仍需真机验证。未访问真实邮件，未安装、推送、打 tag 或上传。

## v0.6.138 阅读页气泡回复与半屏写信、翻译状态条收起、常规竖屏紧凑导出（正式 Release）

- 基线 `e36cc28`（v0.6.137），`app/build.gradle.kts` 只将 versionCode 157 → 158、versionName `0.6.137-export-range-eml` → `0.6.138-reader-compact`。本期工作树共 18 个源码／回归文件（12 个已修改 + 6 个新增未跟踪），另更新版本、README、HANDOFF；未改其它代码、工具链与 `check-mail.sh`。构建前把 18 个文件备份到 `output/ref158-build/prebuild/`，README／HANDOFF 原文备份到 `/var/minis/shared/Shixin/backups/ref158/`。
- 本版改动：阅读页右上角下载按钮改为 `colors.onSurface`，与顶栏其它图标同色；原底栏首格「转发」与原顶栏笔形「回复」合并为底栏气泡菜单（`ReaderBottomBar` + `readerBubbleMenuIcon`，`ReaderReplyUi.kt`），选择「回复 / 转发」后在阅读页内用半屏面板（`ReaderSheetDetent.HALF/FULL`，可上拉切换）嵌入 `MailEditor`（`embedded=true`），返回先请求关闭面板而不退出阅读器，`MainActivity` 用 `readerReplySession`／`readerReplyMenuOpen`／`readerCloseRequester` 守卫 pending-open、返回与刷新；嵌入时抄送／密送为空先折叠为「添加抄送 / 密送」。翻译完成后状态条（`GoogleStatusBar`／`AiTranslationUi`）只在真实新完成（`freshSuccess`）时显示 2 秒再收起，整段命中缓存不弹；真正的常驻分段控件在翻译状态下方（`biSwitchAvailable` 内的 `MailSegments`），由 v0.6.137 的「仅译文 / 双语对照」两段改为「原文｜译文｜双语」三段，按「邮件 + 语言 + 引擎」的本地键（`readerOriginalModeKeys`）本地切换、不重新请求翻译，底栏第四项也随之在「翻译 / 原文 / 译文」间本地切换；原文模式恢复富文本／纯文本在两种引擎下一致。
- 导出：`ExportSheetState.kt` 在旧版已有的 `ExportMethod`、`EmlPhase`、`ExportSourceStamp`、`ExportRequestGate` 之外，新增 `EmlSaveController`、`EmlSaveUiState`、`ExportCompactBudget`（EML 保存阶段状态机与紧凑面板高度预算 `exportCompactBudget`）；`ExportCompactUi.kt` 新增常规竖屏紧凑版式（`ExportCompactHeader`、`ExportCompactMethodCards`、`ExportCompactContentSelector`、`ExportCompactScopeOptions`、`ExportCompactQualitySelector`、`ExportCompactLogoSwitchRow`、`ExportCompactSummaryBanner`、`ExportCompactPrimaryButton`，高度常量 50／38／46／30dp），`ExportOptionsUi.kt` 原大卡片实现被替换（常规竖屏一屏显示是设计目标，未在真机实测）；`ExportUi.kt` 的 `ExportDoneContent` 预览改为全宽，`ExportEmlInfoCard` 先用本地 `EmlInfo`（`EmlInfo.kt`：主题／发件人／时间／格式／大小「保存时获取」／建议文件名，不触发网络）展示原始邮件信息，`ExportEmlActionFooter` 点「保存」才下载 EML，下载完成后由用户手动点「分享」（`manualSharing`／`manualShareNotice`）。
- 回归与构建（以下退出码均为 0，证据见 `output/ref158-build/`）：`git diff --check`（rc=0）；`bash check-mail.sh` 完整执行一次（58s，rc=0），其中 ExportCheck 2931、ExportRangeCheck 200、BilingualCheck 337、EmlCheck 311、ExportSheetCheck 91、ExportRangeGestureCheck 118，共 3988 条专项断言；`bash app/src/check/ReaderTranslationCheck.sh`、`ReaderReplyCheck.sh`、`ExportCompactCheck.sh`（121 条静态断言）、`ContactPolishCheck.sh`、`FixRegressionCheck.sh` 全部 rc=0；Rust 单测 2 项通过（rc=0）。按 `build.sh` 第 4–8 行只用 `rustc --emit=obj` + `ld.lld` 生成 `app/src/main/jniLibs/arm64-v8a/libshixin.so`（SHA-256 `492e4c22f044d55897978cc6d4ece1747f9f91809c745c3f4db5d29516d38968`，未运行 `build.sh`／`release.sh`）。`.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease` 使用默认 daemon，含 `lintVitalAnalyzeRelease`、`lintVitalReportRelease`、`lintVitalRelease`；`BUILD SUCCESSFUL in 3m 10s`（47 项中执行 33 项、14 项缓存命中），本次无编译修复、无代码回退，构建有非阻断性 Kotlin 警告。
- 延用原 Release 证书，`apksigner verify --verbose --print-certs` v3=true、单签名，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`。QEMU `zipalign -c -P 16 4`、`unzip -tq`、`lib/arm64-v8a/libshixin.so`（与重建库逐字节一致）、`aapt2 dump badging`（`app.shixin.mail`、158、版本名 `0.6.138-reader-compact`、非 debuggable）均通过；3 个 DEX 中抽检的 9 个阅读／导出／EML 类定义齐全（`EmlInfo`、`ReaderReplyUiKt`、`ReaderReplyMode`、`ReaderReplyRequest`、`ReaderSheetDetent`、`ExportCompactUiKt`、`ExportUiKt`、`ExportSheetStateKt`、`GoogleStatusBarKt`，均在 classes2.dex）。
- APK 33,075,984 bytes，SHA-256 `5ad81c20a8cf349cb84ba5eff5b9f0e07b0d1d3489c1c2943156989a5cbb5b73`。顶部四份交付件 `cmp` 与四端 SHA-256 一致，`output/release-SHA256SUMS` 验证通过；另见 `output/release-badging.txt`、`output/release-158-verify.txt`。覆盖前核对并备份的 v0.6.137 原包 SHA-256 为 `b73aa248de77dae1ae7a9822ad6d40354f723734afb3dc54e2724bb022095d96`（备份 `/var/minis/shared/Shixin/Shixin-0.6.137-release.apk`）。
- 限制／未验证：本沙箱没有 Android 运行时（无 ART／`app_process`），**未执行 ART 冒烟测试**（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；**未在真机或模拟器验证**，以下需装机确认：半屏面板（`ReaderSheetDetent` 拖动吸附、IME 与 `imePadding` 叠加、上拉全屏与返回关闭）在目标机型上的实际高度与手势；嵌入编辑器后顶栏发件账户菜单、抄送密送折叠与草稿保存弹窗；气泡菜单锚点位置与顶栏／底栏遮挡；翻译状态条 2 秒收起的实际观感与缓存命中时不弹；常驻「原文｜译文｜双语」三段切换（含底栏第四项）后富文本／纯文本恢复、WebView 高度与滚动位置；紧凑导出面板在常规竖屏是否真的一屏显示（小屏／大字体会否仍需滚动）、全宽预览清晰度与滚动、原始邮件信息卡与保存后手动分享的系统面板（`ACTION_SEND`）。离线桌面 JVM 回归不编译 Compose UI，也不运行 Android WebView／Bitmap／MediaStore／FileProvider／Intent 代码；未访问真实邮箱，未安装、推送、打 tag 或上传。

## v0.6.139 阅读页底栏锚点与半屏写信收口、双语隐藏节点过滤、导出自适应高度、邮件大小同步（正式 Release）

- 基线 `1f7ad6f`（v0.6.138），`app/build.gradle.kts` 只将 versionCode 158 → 159、versionName `0.6.138-reader-compact` → `0.6.139-reader-fixes`。本轮沿用主 Agent 已审核的 19 个未提交修改文件（14 个源码 + 5 个回归文件），未重写源码、未 reset/stash；本轮只额外改版本号、README 顶部说明与本发布记录。构建前 19 个文件备份在 `output/ref159-build/prebuild/`，README／HANDOFF／`app/build.gradle.kts` 备份在 `/var/minis/shared/Shixin/backups/ref159/`。
- 改动要点：
  1. 底栏锚点：`ReaderReplyUi.kt` 的回复／转发气泡菜单容器由自适应宽改为固定 `ReaderBarWidth = 200.dp`，弹出菜单与蓝色选中圆对齐，不再随文字宽度偏移。
  2. 半屏写信：去掉 `detectVerticalDragGestures` 手动拖拽与展开按钮，`ReaderSheetDetent.HALF/FULL` 改由键盘状态驱动（仅键盘弹出时 `targetFraction = 1f` 自动全屏，收起回半屏，动画 240ms → 220ms）；底栏固定为「取消／回复或转发／发送」；`readerRespondDraft(mail, forward = false)` 直接构造 `body = ""` 的回复草稿（保留 `to`／`subject`／`parent`），回复正文不再引用原文；`ComposeMail.kt` 增加紧凑嵌入模式与底栏 `ComposeTextButton`，`MailControls.kt`／`RecipientUi.kt` 收紧嵌入时的内边距与行高，输入区压紧为三行。
  3. 双语隐藏节点：`TextPlan.kt` 新增 `mailStyleExplicitlyHidden`／`mailNodeExplicitlyHidden`（只认显式隐藏声明：`display:none`、`visibility:hidden|collapse`、`content-visibility:hidden`、`opacity:0`、`mso-hide:all`、零宽高、`clip:rect(0...)`；零 `font-size` 只对文本叶子生效，不按类名猜）；`BilingualDocument.kt` 在配对层过滤 `nodeIndices` 落在隐藏节点的旧缓存条目（全隐藏时返回 null），AI 计划节点循环同样跳过隐藏节点；阅读页与长图导出共用同一规则。
  4. 导出自适应高度：`ExportSheetState.kt` 去掉固定比例下限（`target = minOf(maxAllowed, maxOf(320f, estimatedTotalDp))`），新增 `exportEmlCompactHeightDp`（按 header／方式卡／本地信息卡／页脚与 `EmlPhase` 分项估算）；`ExportUi.kt` 的 EML 面板改用该高度，内容 `weight(1f, fill = true → false)`，按钮紧跟信息而非贴屏幕底部，不再强制 73% 屏高。
  5. 邮件大小同步：`Letter` 新增 `rawSize`／`rawSizeApprox`（`Cache.kt` 持久化 `rs`／`rsa`，`FolderCache.kt` 同步读写）；`Qq.kt`、`FolderSource.kt` 用 IMAP `RFC822.SIZE`（`FetchProfile.Item.SIZE`／`msg.size`，`rawSizeApprox = false`）；`GoogleMail.kt` 用 Gmail `sizeEstimate`（`fields` 追加 `sizeEstimate`，`rawSizeApprox = true`）；`EmlInfo.kt` 增加 `sizeBytes`／`sizeApprox` 与 `emlSizeLabel`（约估值前缀「约」，无大小回退 `EML_SIZE_UNKNOWN_LABEL`「保存时获取」）；`ExportUi.kt` 把 `mail.rawSize`／`rawSizeApprox` 传入面板并加入 `remember` 键。
  6. 回归文件：`BilingualCheck.kt`、`ExportSheetCheck.kt`、`ExportCompactCheck.sh`、`ReaderReplyCheck.sh`、`ContactPolishCheck.sh` 为本轮行为补断言（BilingualCheck 337 → 346、ExportSheetCheck 91 → 95）。
- 回归与构建（以下退出码均为 0，证据见 `output/ref159-build/`）：
  - `git diff --check`：rc=0（提交前复核 rc=0）。
  - `bash check-mail.sh`：完整执行一次，rc=0，耗时 94.85s（`check-mail.log`），无编译错误、无 `w:` 告警；专项断言 ExportCheck 2931、ExportRangeCheck 200、BilingualCheck 346、EmlCheck 311、ExportSheetCheck 95、ExportRangeGestureCheck 118，共 4001 条。
  - 五个静态脚本单独执行（`extra-checks.log`）：`ReaderTranslationCheck.sh` rc=0、`ReaderReplyCheck.sh` rc=0、`ExportCompactCheck.sh` rc=0（121 条静态断言）、`ContactPolishCheck.sh` rc=0、`FixRegressionCheck.sh` rc=0。
  - Rust 单测：`rustc --test core/src/lib.rs` 通过 2 项（2 passed，`native-test.log`）；按 `build.sh` 第 4–8 行用 `rustc --emit=obj` + `ld.lld -shared -z defs -z max-page-size=16384` 重建 `app/src/main/jniLibs/arm64-v8a/libshixin.so`（2,360 bytes，`native-lib.log`），与 APK 内该库逐字节一致。未运行旧 `build.sh`／`release.sh`。
  - 正式 Release 构建：`.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease`，exit 0，191s，`BUILD SUCCESSFUL in 3m 9s`，`47 actionable tasks: 17 executed, 30 up-to-date`，`Configuration cache entry stored.`；未 clean、未跳过 lint、未设 `SHIXIN_OFFLINE_DEVICE=1`、未加 `--no-daemon`。日志明确含 `:app:generateReleaseLintVitalReportModel`、`:app:lintVitalAnalyzeRelease`、`:app:lintVitalReportRelease`、`:app:lintVitalRelease`。编译一次通过、无错误、无编译修复；24 条警告全部是基线既有类别（`VisualTransformation`／`BasicTextField` 弃用、冗余 cast、`ComponentActivity` 参数名等，与 v0.6.138 构建的 35 条同源，本次增量只编译变更文件）。
  - 签名与校验：按 `BUILD.md` 第 5 节用原 keystore `.signing/shixin-release.jks`、alias `shixin-release`、仅 `--ks-pass file:... --key-pass file:...` 签至 `output/ref159-build/Shixin-0.6.139-release.apk`（exit 0，1s）。`apksigner verify --verbose --print-certs` exit 0：`Verifies`、`Number of signers: 1`、`Verified using v3 scheme (APK Signature Scheme v3): true`，v1／v2／v3.1／v3.2／v4 与 SourceStamp 均 false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`、RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` exit 0；`lib/arm64-v8a/libshixin.so` 存在且与重建库逐字节一致；`./aapt2 dump badging` exit 0：`package: name='app.shixin.mail' versionCode='159' versionName='0.6.139-reader-fixes'`、`minSdkVersion:'31'`、`targetSdkVersion:'37'`、`application-debuggable` 0 行。DEX 抽检（`dex-spot-check.txt`）：`mailNodeExplicitlyHidden`=1、`emlSizeLabel`=1、`rawSizeApprox`=2、`ReaderSheetDetent`=3、`ExportCompactBudget`=2、`BilingualDocument`=21。
  - APK 33,092,368 bytes，SHA-256 `106de984c53f6b7853056914939e8211a020ece3771d78f26836e29bb0302761`。四份交付件 `output/ref159-build/Shixin-0.6.139-release.apk`、`output/Shixin-release.apk`、`/var/minis/shared/Shixin/Shixin-release.apk`、`/var/minis/attachments/Shixin-0.6.139-release.apk` 的 3 组 `cmp` 与四端 `sha256sum` 全部一致（`sync-cmp.txt`、`sync-sha256.txt`）；`output/release-SHA256SUMS` 记录上述两份路径并 `sha256sum -c` OK。覆盖前核对共享旧包为 v0.6.138（SHA-256 `5ad81c20a8cf349cb84ba5eff5b9f0e07b0d1d3489c1c2943156989a5cbb5b73`）并备份为 `/var/minis/shared/Shixin/Shixin-0.6.138-release.apk`（备份 `cmp` 一致）。`output/release-badging.txt`、`output/release-159-verify.txt` 已更新，三份校验文件另复制到 `/var/minis/shared/Shixin/` 并 `cmp` 一致。
- 限制／未验证：本沙箱没有 `/storage/emulated/0`（未同步手机 Download），也没有 ART／`app_process`，**未执行 ART 冒烟测试**（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；**未在真机或模拟器验证**，以下需装机确认：底栏 200dp 锚点在窄屏／大字体下菜单与蓝色选中圆是否仍对齐、弹出方向是否越界；半屏面板仅由键盘驱动全屏后的手势与返回关闭、IME 与 `imePadding` 叠加、空回复正文的占位与草稿保存；双语隐藏节点过滤依赖发件人显式隐藏声明，外部样式表或类名推断的隐藏不在覆盖范围，可能仍有隐藏 preheader 被翻译或可见内容被误过滤；导出面板在极小屏／横屏／大字体下的实际高度与是否溢出；IMAP `RFC822.SIZE` 与 Gmail `sizeEstimate` 的真实数值（Gmail 为估算值，界面标「约」）、旧缓存迁移后的大小显示与「保存时获取」回退。未访问真实邮箱；未安装 APK、未打 tag、未推送、未上传 GitHub Release。

## v0.6.140 阅读页底栏去装饰圆与四按钮恢复、菜单按胶囊几何定位、导出贴底页脚下移（正式 Release）

- 基线 `4f0417f`（v0.6.139），`app/build.gradle.kts` 只将 versionCode 159 → 160、versionName `0.6.139-reader-fixes` → `0.6.140-reader-bar-export-fixes`。本轮改 4 个源码文件（`ReaderReplyUi.kt`、`ExportUi.kt`、`ExportCompactUi.kt`、`ExportSheetState.kt`）、3 个回归文件（`ReaderReplyCheck.sh`、`ExportCompactCheck.sh`、`ExportSheetCheck.kt`）与版本号／README／HANDOFF；未重写源码、未 reset/stash/rebase/amend。改前备份：`output/ref160-build/prebuild/`（首轮 10 个文件）、`output/ref160-build/prebuild2/`（高度扣减修正前 8 个文件），README／HANDOFF／`app/build.gradle.kts` 与源码另存 `/var/minis/shared/Shixin/backups/ref160/`。
- 本版分两次提交：`e39733b`（四项修复、回归与文档）与随后一次「导出面板高度扣减页脚下移量，消除按钮上方空白」的提交（两者都在 `4f0417f` 之上，见 `git log -2`；未 amend、未 reset）。首轮构建（`e39733b`，SHA-256 `e08203e7ae1e165c38471f5a8c46f4b06c1ada8b51cee2a75bc8a17a90708c1e`）因下述高度问题作废并被覆盖，不再交付。
- 改动要点：
  1. 删除底栏装饰圆：`ReaderReplyUi.kt` 的 `ReaderBottomBar` 删掉 `menuOpen && barEnabled` 时叠加的 36dp 圆形（`align(CenterStart).padding(start = 10.dp).size(36.dp).clip(CircleShape).background(accent.copy(alpha = .12f)).clearAndSetSemantics {}`）；展开时只保留气泡图标变蓝（`iconTint = accent`），其余图标与点击逻辑不变。删除后所有 import 仍在用（`CircleShape` 用于 pre-34 槽位、`clearAndSetSemantics` 用于半屏遮罩）。
  2. 恢复 4 个按钮直接显示：去掉 `ReaderBarWidth = 200.dp` 与 `Box(Modifier.width(ReaderBarWidth))`，底栏回到 wrap-content 盒。COUI 17.0.1 `FloatingToolbar` 的溢出判定是 `toolbarDirectCount(count, constraints.maxWidth - 2*(margin + edgeInset), itemSize, itemSpacing)`（`FloatingToolbarActionsKt` 字节码已核对）：固定 200dp 时可用宽度刚好装不下 4 项，于是把第 3、4 项（删除、翻译）折叠成「更多 ⋮」；放开宽度约束后 4 项（回复／转发、收藏、删除、翻译）始终内联，`MainActivity.kt` 的 labels/icons 与业务逻辑未改。
  3. 菜单按可见胶囊几何定位：新增 `ReaderBarCapsuleWidth = 200.dp` 与 `ReaderBarCapsuleTopInset = (CouiFloatingToolbarDefaults.containerHeight - CouiFloatingToolbarDefaults.height) / 2`（76dp 容器 − 44dp 胶囊 = 上下各 16dp 隐形留白；两个访问器都是 public：`getContainerHeight-D9Ej5fM` / `getHeight-D9Ej5fM`）。`FloatingToolbar`（及 pre-34 的 `Row`）通过 `onGloballyPositioned { boundsInWindow() }` 记录实测节点，`ReaderReplyMenuPopup` 的 `PopupPositionProvider` 用 `capsuleCenterX = bounds.center.x`（未测量前回退 `anchorBounds.center.x`）、`capsuleTop = bounds.top + capsuleTopInsetPx`，`x = capsuleCenterX - capsuleWidthPx / 2`（左缘 = 可见胶囊左缘，节点比胶囊宽也不偏）、`y = capsuleTop - ReaderMenuGap(10dp) - popupContentSize.height`；x 仍按窗口宽度 `coerceIn` 做边界保护。菜单内容、21dp 圆角、111dp 最小宽、52dp 行高、22dp 内边距与 180ms 动画未改。既不是 v0.6.138 的 wrap-content 锚点（菜单偏左），也不是 v0.6.139 的固定 200dp 盒（触发溢出）。
  4. 导出面板贴底页脚下移：`ExportSheetState.kt` 新增 `EXPORT_FOOTER_MAX_PULL_NAV_DP = 32f` 与纯函数 `exportFooterPullDp(navigationBarBottomDp)`（非有限／≤0／>32dp 返回 0，否则返回导航栏高度）；`ExportCompactUi.kt` 新增 `Modifier.exportFooterPull(pull: Dp)`：`layout { val placeable = measurable.measure(constraints); layout(placeable.width, (placeable.height - pullPx).coerceAtLeast(0)) { placeable.place(0, pullPx) } }`（不用 `graphicsLayer`／`Modifier.offset`，上报高度减少、内容与命中区一起下移）；`ExportUi.kt` 的 `MailExportSheet` 在 `BottomSheet` 内容 lambda 之外读 `WindowInsets.navigationBars.getBottom(density)`（此时 insets 未被 COUI 消费）并 `exportFooterPullDp(...).dp`，把 `footerPull` 传给三个贴底页脚：`ExportEmlActionFooter`（IDLE／WORKING／DONE／FAILED／CANCELLED 共用）、`ExportDoneContent` 的预览页脚、`ExportImageOptionsBody` 的 Idle／Cancelled 页脚；`.exportFooterPull(footerPull)` 写在 `.fillMaxWidth().background(...)` 之前，整块页脚（背景＋8dp padding）一起下移。长图选项与原始邮件的滚动体由 `weight(1f, fill = false)` 改为 `fill = true`，吸收页脚少报的高度，因此不裁切内容、`exportCompactBudget`／`exportEmlCompactHeightDp` 与 scroll 兜底都不退化。手势导航 24dp：24（COUI 导航栏预留）+ 8（页脚 padding）− 24 = 8dp；三键导航（40dp+）不下移，保持 48+8=56dp。`draft != null` 的全屏自定义范围页不在 BottomSheet 内，未改。
  5. 面板高度扣减页脚下移量（消除按钮上方空白）：页脚少报 24dp 后若面板仍用原高度，被 `weight(1f, fill = true)` 的滚动体吸收的 24dp 会变成「内容与按钮之间」的空白。新增 `EXPORT_SHEET_MIN_HEIGHT_DP = 260f` 与纯函数 `exportSheetHeightDp(baseHeightDp, footerPullDp)`（`(base - pull).coerceAtLeast(minOf(260f, base))`，非有限／≤0 返回 0）；`MailExportSheet` 把 `density`／`navBottomDp`／`footerPull` 的读取移到 `targetHeight` 之前，三个「内容自适应 + 固定贴底页脚」分支都扣减 `footerPull.value`：原始邮件 `exportSheetHeightDp(exportEmlCompactHeightDp(...), footerPull.value)`、长图选项 Idle／Cancelled `exportSheetHeightDp(budget.sheetHeightDp, footerPull.value)`、小屏 `screenHeight < 680` 的 92% 分支 `exportSheetHeightDp((screenHeight * 0.92f).coerceAtMost(1200f), footerPull.value)`；`isLandscape` 与 `previewMode`／生成中／失败分支保持固定比例（前者无贴底页脚，后者滚动体 `weight(1f, fill = true)` 已填满面板，无新增空隙）。核对结果：915dp／1x 下原始邮件自然高度 516dp → 492dp、长图选项 624dp → 600dp，内容区与滚动体恰好等于未扣减前的自然高度（`panel + pull == 未扣减高度`），按钮仍距屏底 8dp；三键导航 `footerPull = 0` 高度不变。
- 回归与构建（最新一次，退出码均为 0，证据见 `output/ref160-build/`，日志已覆盖为最新一次）：
  - `git diff --check`：rc=0（提交前复核 rc=0）。
  - `bash check-mail.sh`：完整执行一次，rc=0，耗时 59s（`check-mail.log`），无编译错误；专项断言 ExportCheck 2931、ExportRangeCheck 200、BilingualCheck 346、EmlCheck 311、ExportSheetCheck 123（95 → 108 → 123，含 `exportFooterPullDp` 与 `exportSheetHeightDp` 的 28 条断言）、ExportRangeGestureCheck 118，共 4029 条。
  - 五个静态脚本单独执行（`extra-checks.log`）：`ReaderTranslationCheck.sh` rc=0（1.70s）、`ReaderReplyCheck.sh` rc=0（0.36s）、`ExportCompactCheck.sh` rc=0（167 条静态断言，0.48s；原 121 → 128 → 153 → 167，新增「先读 inset 再算 targetHeight」「三个内容自适应分支扣减 footerPull」「固定比例分支不扣减」「面板高度地板 260dp」等断言）、`ContactPolishCheck.sh` rc=0（0.67s）、`FixRegressionCheck.sh` rc=0（0.49s）。
  - Rust 单测：`rustc --test core/src/lib.rs` 2 passed（`native-test.log`）；按 `build.sh` 第 4–8 行用 `rustc --emit=obj` + `ld.lld -shared -z defs -z max-page-size=16384` 重建 `app/src/main/jniLibs/arm64-v8a/libshixin.so`（2,360 bytes，SHA-256 `492e4c22f044d55897978cc6d4ece1747f9f91809c745c3f4db5d29516d38968`，`native-lib.log`）。未运行旧 `build.sh`／`release.sh`。
  - 正式 Release 构建：`.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease`，exit 0，48s，`BUILD SUCCESSFUL in 47s`，`47 actionable tasks: 9 executed, 38 up-to-date`，`Configuration cache entry reused.`；未 clean、未跳过 lint、未设 `SHIXIN_OFFLINE_DEVICE=1`、未加 `--no-daemon`。日志含 `:app:lintVitalAnalyzeRelease`、`:app:lintVitalReportRelease`（UP-TO-DATE，无新增问题）、`:app:lintVitalRelease`。编译一次通过、无编译修复；2 条警告都是基线既有类别（冗余 `!!`、恒真条件）。
  - 签名与校验：按 `BUILD.md` 第 5 节用原 keystore `.signing/shixin-release.jks`、alias `shixin-release`、`--ks-pass file:... --key-pass file:...`、`--v4-signing-enabled false` 签至 `output/ref160-build/Shixin-0.6.140-release.apk`（exit 0，1s）。`apksigner verify --verbose --print-certs` exit 0：`Verifies`、`Number of signers: 1`、`Verified using v3 scheme: true`，v1／v2／v3.1／v3.2／v4 与 SourceStamp 均 false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`、RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`。QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` exit 0；`lib/arm64-v8a/libshixin.so` 在包内且与重建库逐字节一致；`./aapt2 dump badging` exit 0：`package: name='app.shixin.mail' versionCode='160' versionName='0.6.140-reader-bar-export-fixes'`、`minSdkVersion:'31'`、`targetSdkVersion:'37'`、`application-debuggable` 0 行。DEX 抽检（`dex-spot-check.txt`，均在 classes2.dex）：`exportFooterPullDp`=1、`exportSheetHeightDp`=1、`EXPORT_SHEET_MIN_HEIGHT_DP`=1、`exportFooterPull`=6、`EXPORT_FOOTER_MAX_PULL_NAV_DP`=1、`ReaderReplyMenuPopup`=10、`ReaderBarCapsuleWidth`=2、`getContainerHeight`=3，`ReaderReplyUiKt`／`ExportCompactUiKt`／`ExportSheetStateKt` 类定义齐全。
  - APK 33,092,368 bytes，SHA-256 `dbac090fba4bb615b35f8a9da1b9cc6abeea18f44c3f4988b87d5cedfadb6ded`。四份交付件 `output/ref160-build/Shixin-0.6.140-release.apk`、`output/Shixin-release.apk`、`/var/minis/shared/Shixin/Shixin-release.apk`、`/var/minis/attachments/Shixin-0.6.140-release.apk` 的 3 组 `cmp` 与四端 `sha256sum` 全部一致（`sync-cmp.txt`、`sync-sha256.txt`）；`output/release-SHA256SUMS` 记录上述两份路径并 `sha256sum -c` OK。覆盖前核对共享旧包为 v0.6.139（SHA-256 `106de984c53f6b7853056914939e8211a020ece3771d78f26836e29bb0302761`，badging versionCode 159），备份仍在 `/var/minis/shared/Shixin/Shixin-0.6.139-release.apk`。`output/release-badging.txt`、`output/release-160-verify.txt` 已更新，三份校验文件另复制到 `/var/minis/shared/Shixin/` 并 `cmp` 一致。
- 限制／未验证：本沙箱没有 `/storage/emulated/0`（未同步手机 Download），也没有 ART／`app_process`，**未执行 ART 冒烟测试**（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；**未在真机或模拟器验证**，以下需装机确认：底栏 4 个按钮（回复/转发、收藏、删除、翻译）是否全部直接显示、不再出现「更多 ⋮」；展开时蓝色圆形是否已消失而气泡仍变蓝；菜单左缘是否与可见胶囊左缘对齐、菜单底缘与胶囊可见上沿是否只剩 10dp 间隙（窄屏／大字体／横屏时是否越界）；导出面板长图选项与原始邮件页脚在 24dp 手势导航下是否距屏底约 8dp、三键导航是否未压进按键区、扣减后内容与按钮之间是否确实没有 24dp 空白、页脚下移后点击命中区是否正常、小屏／大字体下滚动兜底与自适应高度是否未退化。长图生成中／失败态的按钮仍在滚动体内（不是贴底页脚，本轮未下移）。未访问真实邮箱；未安装 APK、未打 tag、未推送、未上传 GitHub Release。

## v0.6.141 阅读分段栏与正文首块收紧、导出面板贴合内容、原始邮件单按钮下载与大小预览（正式 Release）

- 基线 `b9968da`（v0.6.140），`app/build.gradle.kts` 只将 versionCode 160 → 161、versionName `0.6.140-reader-bar-export-fixes` → `0.6.141-reader-export-polish`。本轮改 11 个源码文件（`MainActivity.kt`、`Reader.kt`、`ReaderStyle.kt`、`ExportUi.kt`、`ExportSheetState.kt`、`EmlInfo.kt`、`EmlData.kt`、`EmlSource.kt`、`GoogleMail.kt`、`Cache.kt`、`FolderCache.kt`）、5 个回归文件（`EmlCheck.kt`、`ExportSheetCheck.kt`、`ExportCheck.kt`、`ReaderTransitionCheck.kt`、`ExportCompactCheck.sh`）、`check-mail.sh`（把 `EmlInfo.kt` 加入纯 JVM 编译清单）与版本号／README／HANDOFF；未重写源码、未 reset/stash/rebase/amend。改前备份：`output/ref161-build/prebuild/`（README／HANDOFF／`app/build.gradle.kts`）与 `/var/minis/shared/Shixin/backups/ref161/`（同上三份 + `src/` 下 16 个源码与回归文件）。
- 改动要点：
  1. 阅读页分段栏上下行距（方案二）：真机截图 129887（1264×2780，密度 2.9744）实测——「详情」胶囊可见高 81px≈27.2dp，落在 48dp 触控盒内，盒底比可见底边低 31px≈10.4dp；滚动列 `spacedBy(10.dp)` 再给 10dp，于是栏顶距胶囊可见底边 61px≈20.8dp；栏底到正文首图 113px≈38dp = 10dp（spacedBy）+ 28dp（原邮件模板：外层 `td style="padding:12px 0"` 的 12px + 内层 `td style="...padding-top:16px"` 的 16px）。新增 `Modifier.readerSegmentGap(top, bottom)`（与 `ExportCompactUi.exportFooterPull` 同款布局技巧：上报高度减 top+bottom、内容 `place(0, -topPx)`），只套在 `MainActivity.kt` 的状态栏＋分段栏 Column 上：`top = if (pageStatusActive && liveGoogleStatus != null) 0.dp else 10.dp`（状态栏在屏时保留它上方完整的 10dp，不把状态栏上方间距抵掉）、`bottom = 8.dp`。结果：栏上方 = 10.4dp（触控盒不可见留白）+ 0dp（spacedBy 10 − 10）= 约 10dp；栏下方 = 2dp（spacedBy 10 − 8）+ 首块残留留白。其它列表项仍是 `spacedBy(10.dp)`，块内状态栏与分段栏之间原有的 `Spacer(Modifier.height(10.dp))` 未改。
  2. 正文首块顶部留白：只改阅读页。`ReaderStyle.kt` 新增纯函数 `trimReaderLeadingTopSpace(content, maxTrimPx = READER_LEADING_TOP_TRIM_PX = 22)` 与 `READER_LEADING_BG_FLOOR_PX = 6f`，由 `Reader.kt` 的 `mailHtml(...)` 在 `<body>` 前调用（`ExportHtmlBuilder` 仍只调 `readerMobileStyle(16, false)`，导出／原始邮件／EML 下载完全不受影响）。函数只沿「首个可见元素的第一个子元素」这条前导链走：跳过空白、注释、`<!…>`／`<?…>` 与 `<style>`／`<script>`／`<head>`／`<title>` 整块，遇到真实文本、闭合标签或 void 元素即停；只改内联 `style` 里的 `padding-top`／`margin-top`（含 `padding`／`margin` 简写，按 1–4 值展开为四个 longhand，保留 `!important` 与其余声明），只认 `px`（`em`／`%`／无单位一律不动），总削减量硬上限 22px，带 `background*` 的元素保留 6px 地板防止文字贴边。本封邮件：外层 `padding:12px 0` → `padding-top:0;padding-right:0;padding-bottom:12px;padding-left:0`（用掉 12px），内层 `padding-top:16px` → `6px`（用掉 10px），合计 22px，模板残留 6dp；栏下方 = 2dp + 6dp = 8dp。不做任何负偏移裁切，无法证明有前导留白时原样返回。
  3. 导出面板贴合内容（0.6.140 残差）：`ExportSheetState.kt` 校准静态预算——`imageOptionsDp` 339→310dp、`exportEmlCompactHeightDp` 的 `infoDp` 214→182dp（WORKING 250→218dp）、单按钮页脚 `footerDp` 106→56dp（IDLE／WORKING，4+44+8）与 148→77dp（DONE／FAILED／CANCELLED，多一行 15dp 提示 + 6dp 间距），`scaleExtra` 与 `maxAllowed` 逻辑不变；并新增纯函数 `exportMeasuredSheetHeightDp(measuredTopDp, measuredBodyDp, measuredFooterDp, navBarInsetDp, screenHeightDp, footerPullDp)`（任一测量缺失／非有限返回 0 → 回退静态预算；否则 `base = min(maxAllowed, max(320, top + body + footer + nav))` 再 `exportSheetHeightDp(base, pull)`）。`ExportUi.kt` 的 `MailExportSheet` 用 `onSizeChanged` 回填三处实测：头部＋方式卡块（新增一层测量 Column）、滚动体（`onSizeChanged` 放在 `verticalScroll` 之后，取到的是内容自然高度而非视口高度）、页脚（放在 `exportFooterPull` 之外，上报值 + `footerPull` 即真实高度）；导航栏预留改用真实 `WindowInsets.navigationBars.getBottom()`（三键导航 40dp 不再被按 24dp 估）。`weight(1f, fill = true)` 与横屏／preview／生成中／失败分支保持原样，测量不影响滚动兜底，且因为测的是内容高度、与面板高度无关，不会循环或抖动。
  4. 原始邮件面板单主按钮 + 「保存」改「下载」：`ExportEmlActionFooter` 每个状态只留一个主操作——IDLE `ExportCompactPrimaryButton("下载")`、WORKING `ExportSecondaryButton("取消下载")`、DONE `ExportCompactPrimaryButton("分享")`（`enabled = savedItem != null && !manualSharing`、`onShare(item)` 手动分享链路不变）、FAILED／CANCELLED `ExportCompactPrimaryButton("重试下载")`；删除「返回长图」「不保存并关闭」「完成」「关闭」与 `onClose`／`onBackToImage` 参数（核对：COUI `BottomSheet` 的 `onDismissRequest = dismissSheet` 仍在，点外部即关闭；`ExportMethodCards` 的 `ExportMethod.EML -> selectEmlMethod()` 与 `IMAGE -> backToImageKeepingConfig()` 仍在，点「长图导出」卡即返回长图）。文案统一：`保存`→`下载`、`取消保存`→`取消下载`、`重试保存`→`重试下载`、`已取消保存，可点击重试保存`→`已取消下载，可点击重试下载`、`已保存到 Download/拾信`→`已下载到 Download/拾信`、`保存时获取`→`下载时获取`、`完整 EML 原件 · 先查看信息，确认后再保存`→`…确认后再下载`、`点击「保存」后才会下载并写入 Download/拾信`→`点击「下载」后才会…`、`正在下载并保存完整原始邮件（上限 16 MiB）…`→`正在下载完整原始邮件（上限 16 MiB）…`、`保存原始邮件失败…`→`下载原始邮件失败…`、`没有保存或分享文件的权限…`→`没有下载或分享文件的权限…`；目录名 `Download/拾信` 不改。
  5. 邮件大小不下载也能预览：`ExportSheetState.kt` 新增 `EmlSizeUiState(loading, bytes, approx, failed)` 与 `EmlSizeController`（复用 `ExportRequestGate` 做单飞与 token 校验：`begin(alreadyKnown)` 在已知／在查／已出结果时返回 null，`onLoaded`／`onFailed` 只认当前 token，`reset()` 取消并遗忘；`bytes <= 0` 视为失败，绝不编造大小）。`EmlSource.kt` 新增 `EmlSizeReading`、`queryOriginalEmlSize(context, stores, account, mail)` 与 `queryImapSize(...)`：复用 `buildInitialEmlIdentity`／`checkEmlSource` 做来源校验，IMAP 只 `folder.fetch(..., FetchProfile.Item.SIZE + UIDFolder.FetchProfileItem.UID)` 后读 `imapMsg.sizeLong`（不 `getMimeStream`、不 `setPeek`、不写任何流），Gmail 走新增的 `GoogleMail.sizeEstimate(gid)`（`format=minimal&fields=id,sizeEstimate`，无 `format=raw`／`full`），返回 `approx = true`。`ExportUi.kt` 在 `visible && method == EML && mail.rawSize == null` 时由 `LaunchedEffect` 发起一次（`Dispatchers.IO`，面板关闭／切换方式／切换邮件即随协程取消），成功后 `Cache.saveRawSize(mail, bytes, approx)` 写回 `Letter`（保留其余字段、已有大小不覆盖、`MailDataBus.bump()`）与 `FolderCache.updateFolderCacheRawSize(vault, account, uid, bytes, approx)` 补丁对应文件夹缓存行，下一次打开／同步不再查询；失败或无网络／无账户时 `onFailed` → 界面回退「下载时获取」。`EmlInfo.kt` 的 `emlSizeLabel(info, sizeLoading)`／`emlInfoRows(info, sizeLoading)` 让「大小」一行依次显示已知大小（Gmail 标「约」）→「获取中…」→「下载时获取」；`MailExportSheet` 的 `emlInfo` remember 键加入探测回来的 `knownSize`／`knownApprox`，`ExportEmlInfoCard` 增加 `sizeLoading` 参数。
- 回归与构建（退出码均为 0，证据见 `output/ref161-build/`）：
  - `git diff --check`：rc=0。
  - 五个静态脚本单独执行（`extra-checks.log`）：`ReaderTranslationCheck.sh` rc=0、`ReaderReplyCheck.sh` rc=0、`ExportCompactCheck.sh` rc=0（226 条静态断言，原 167 → 226，新增单主按钮／无「返回长图」「不保存并关闭」、文案全部改「下载」、点外部与长图卡路径、大小探测只读元数据、测量高度与校准常量等断言）、`ContactPolishCheck.sh` rc=0、`FixRegressionCheck.sh` rc=0。
  - `bash check-mail.sh`：完整执行一次，rc=0，耗时 1m21s（`check-mail.log`），无编译错误；专项断言 ExportCheck 2931、ExportRangeCheck 200、BilingualCheck 346、EmlCheck 349（311 → 349，新增 `testSizeProbeAndInfoLabels`：获取中／下载时获取／约、单飞与 token、失败不循环、`bytes<=0` 视为失败、reset 取消，以及 `EmlSource.kt`／`GoogleMail.kt` 源码里探测路径不含 `format=raw`／`getMimeStream`／`OutputStream` 的静态断言）、ExportSheetCheck 138（123 → 138，新增 `exportMeasuredSheetHeightDp` 与 310/182/56/77dp 校准断言）、ExportRangeGestureCheck 118。
  - Rust 单测：`rustc --test core/src/lib.rs -o /tmp/sxcoretest` 2 passed（`attachments::allowance`、`pages`，`native-test.log`）；按 `build.sh` 第 4–8 行用 `rustc --crate-type lib -C panic=abort -O --emit=obj` + `ld.lld -shared -z defs -z max-page-size=16384 -soname libshixin.so` 重建 `app/src/main/jniLibs/arm64-v8a/libshixin.so`（2,360 bytes，SHA-256 `492e4c22f044d55897978cc6d4ece1747f9f91809c745c3f4db5d29516d38968`，`native-lib.log`）。未运行旧 `build.sh`／`release.sh`。
  - 正式 Release 构建：`.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 -PshixinDeviceApk=true :app:assembleRelease`，exit 0，`BUILD SUCCESSFUL in 1m 40s`，`47 actionable tasks: 5 executed, 42 up-to-date`，`Configuration cache entry reused.`；未 clean、未跳过 lint、未设 `SHIXIN_OFFLINE_DEVICE=1`、未加 `--no-daemon`。日志（`gradle-release.log`）含 `:app:lintVitalAnalyzeRelease`、`:app:lintVitalReportRelease`、`:app:lintVitalRelease`。`compileReleaseKotlin` 无错误，3 条警告都是基线既有类别（`ExportUi.kt:528` 冗余 `!!`、`ExportUi.kt:1352` 恒真条件、`MainActivity.kt:102` 参数名）。
  - 签名与校验：按 `BUILD.md` 第 5 节用原 keystore `.signing/shixin-release.jks`、alias `shixin-release`、`--ks-pass file:... --key-pass file:...`、`--v4-signing-enabled false` 签至 `output/ref161-build/Shixin-0.6.141-release.apk`（exit 0）。`apksigner verify --verbose --print-certs` exit 0：`Verifies`、`Number of signers: 1`、`Verified using v3 scheme: true`，v1／v2／v3.1／v3.2／v4 与 SourceStamp 均 false；证书 DN `CN=Shixin Release, O=Shixin, C=CN`、RSA 3072，证书 SHA-256 `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`、SHA-1 `6c7d49fb305df31c01dcd01655ae97aef9e8e549`（`apksigner-verify.txt`）。QEMU `zipalign -c -P 16 4` exit 0；`unzip -tq` exit 0（`No errors detected`）；`lib/arm64-v8a/libshixin.so` 在包内且与重建库逐字节一致（`cmp` rc=0，SHA-256 相同）；`./aapt2 dump badging` exit 0：`package: name='app.shixin.mail' versionCode='161' versionName='0.6.141-reader-export-polish'`、`minSdkVersion:'31'`、`targetSdkVersion:'37'`、`application-debuggable` 0 行（`badging.txt`）。DEX 抽检（`dex-spot-check.txt`）：`queryOriginalEmlSize`、`EmlSizeController`、`readerSegmentGap`、`trimReaderLeadingTopSpace`、`exportMeasuredSheetHeightDp`、`saveRawSize`、`updateFolderCacheRawSize`、`sizeEstimate` 均在 `classes*.dex`，字符串「已下载到 Download/拾信」「获取中…」「下载时获取」「重试下载」「取消下载」「确认后再下载」均在。
  - APK 33,125,136 bytes，SHA-256 `38955d88563efa1b211b58581bf70b1abb02a5f07d6a78b329a8803650cdd02c`。四份交付件 `output/ref161-build/Shixin-0.6.141-release.apk`、`output/Shixin-release.apk`、`/var/minis/shared/Shixin/Shixin-release.apk`、`/var/minis/attachments/Shixin-0.6.141-release.apk` 的 3 组 `cmp` 与四端 `sha256sum` 全部一致（`sync-cmp.txt`、`sync-sha256.txt`）；`output/release-SHA256SUMS` 记录 `output/Shixin-release.apk` 与 `output/ref161-build/Shixin-0.6.141-release.apk` 两份路径。覆盖前核对共享旧包为 v0.6.140（badging versionCode 160、versionName `0.6.140-reader-bar-export-fixes`、SHA-256 `dbac090fba4bb615b35f8a9da1b9cc6abeea18f44c3f4988b87d5cedfadb6ded`），已备份为 `/var/minis/shared/Shixin/Shixin-0.6.140-release.apk`（`old-apk-backup.txt`）。`output/release-badging.txt`、`output/release-161-verify.txt` 已更新，三份校验文件另复制到 `/var/minis/shared/Shixin/`。`output/ref161-build/` 另存 `check-mail.log`、`native-test.log`、`native-lib.log`、`gradle-release.log`、`sign.log`、`apksigner-verify.txt`、`zipalign.log`、`unzip-t.log`、`libshixin-entry.txt`、`libshixin-cmp.txt`、`badging.txt`、`dex-spot-check.txt`、`SHA256SUMS`、`sync-cmp.txt`、`sync-sha256.txt`、`old-apk-backup.txt`、`prebuild/`；旧目录未删。
- 限制／未验证：本沙箱没有 `/storage/emulated/0`（未同步手机 Download），也没有 ART／`app_process`，**未执行 ART 冒烟测试**（`BUILD.md` 第 7 节固定 10 项 Smoke 均未运行）；**未在真机或模拟器验证**，以下需装机确认：分段栏上方是否约 10dp、下方是否约 8dp（含状态栏显示／隐藏两种状态、翻译完成后状态条收起时的过渡是否自然）；正文首块顶部留白裁掉后不同邮件（首元素为 img／table／div／p、带彩色头部条、纯文本）是否都无裁切、图片与链接是否正常、深色模式与双语插入是否未受影响；导出面板长图选项与原始邮件在 Idle／Cancelled 下是否真的没有「内容与页脚之间」的空白、首帧是否有可见跳动、小屏／大字号／横屏／生成中／失败分支是否未退化；原始邮件面板是否只剩一个主按钮、点外部是否关闭、点「长图导出」卡是否返回长图、DONE 后分享是否可用；大小探测的「获取中…→大小（Gmail 标约）／下载时获取」是否如预期、是否真的没有下载 EML、写回后重开面板是否不再查询。未访问真实邮箱；未安装 APK、未打 tag、未推送、未上传 GitHub Release。
