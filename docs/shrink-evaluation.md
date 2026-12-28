# R8 收缩评估（仅评估，不启用正式 Release 收缩）

## 开关与默认行为

- 仅在构建命令显式传入 `-PshixinShrinkEvaluation=true` 时，`app/build.gradle.kts` 才会把 `buildTypes.release` 的 `isMinifyEnabled` 和 `isShrinkResources` 设为 `true`，并使用 `proguard-android-optimize.txt` 与 `app/proguard-rules.pro`。
- 不传该 property 时两者为 `false`；Debug 行为、版本号（`versionCode` / `versionName`）、依赖、打包资源与默认 Release 行为均不变。
- 默认 Release 版本仍为 `0.6.149`；本次评估不代表已发布 v150。
- 未移除任何直接依赖：当前直接依赖均有引用，保持原依赖声明。
- 不修改 `packaging.resources.merges`，不排除任何依赖或 `META-INF` 许可 / JavaMail 服务资源；Android 默认规则与依赖自带的 consumer rules 继续生效。
- 规则未添加全局 `-dontwarn` / `-dontoptimize`，也不整体保留应用代码或 GMS。

## 规则说明

- JNI：`core/src` 导出 `Java_app_shixin_mail_MainActivity_pageSize`、`Java_app_shixin_mail_AttachmentPolicy_remaining`、`Java_app_shixin_mail_AttachmentPolicy_incomingLimit`。规则显式保留 `MainActivity` 与 `AttachmentPolicy` 的类名及 `native` 方法名与描述符，避免 R8 重命名导致 `UnsatisfiedLinkError`。
- JavaMail / Activation：`javax.mail.**`、`javax.activation.**`、`com.sun.mail.**` 保留所有成员，且不剔除相关资源。保留 `META-INF/javamail.default.providers`、`javamail.default.address.map` 等资源以及 `META-INF/services` 下 JavaMail Provider 服务配置；资源文件本身不受 R8 重命名，但资源收缩或错误排除可能破坏发现链，因此本阶段保持资源原样。
- 许可资源：保留 `META-INF` 下的 license 等许可文件；不修改 `packaging.resources.merges`，不排除这些资源。候选 APK 中须确认 JavaMail 服务配置、`mailcap.default` 与许可资源仍存在。
- 元数据：保留 `Signature`、注解、`InnerClasses`、`EnclosingMethod`，降低泛型、注解和内部类反射/序列化路径风险。
- 说明：`proguard-rules.pro` 中保留的 JavaMail 类不依赖全局 `dontwarn`；若评估构建出现缺失类警告，应逐项查明来源，不要用全局 `dontwarn` 掩盖。本规则文件在每次构建时都会注册到 Release 构建类型，但仅在执行 minify（R8）时由 R8 读取并生效；默认未开启 minify 的构建不会运行这些规则。

## 主要风险与验证边界

- WebView：当前源码没有 `addJavascriptInterface` / `JavascriptInterface`，不存在已有 JS 桥反射路径；现有 `evaluateJavascript` 调用与 `WebViewClient` 回调仍需在 R8 后做真机验证。未来若新增 JS bridge，应再保留带注解的 bridge 方法及类名。本阶段未做 R8 后的 WebView 真机回归。
- 指标口径：两个构建耗时包含的任务不同，不能据此作性能对比；scale 基线为未收缩的纯 JVM 结果，不是 R8 前后的性能对比。
- GMS：`play-services-auth` 等依赖通过 consumer rules 声明保留项，但仍需检查 R8 后登录、授权与 Gmail API 路径是否正常。
- 资源收缩：`isShrinkResources` 可能影响通过名称动态引用的资源；JavaMail 服务资源与许可文件须在候选 APK 中确认仍存在。
- 验证边界：本阶段只允许生成 unsigned 候选 APK 用于与未收缩构建做体积和结构比对；纯 JVM 测试不能证明 R8 收缩后的运行时行为，也不能替代真机验证。必须先完成真机安装与关键流程验证（启动、账户登录、收信/发信、附件 JNI、WebView 阅读与导出、Gmail 授权、翻译、通知等），确认无回归后，才可讨论在后续阶段正式启用生产 Release 收缩。目前尚未宣称通过验证。

## 实际 CI 发现与验收方法

- 实际 CI run 52373112828 成功生成两个 APK，140 个 JUnit 通过，但整体因旧 mapping 解析失败而未通过。现已修正，待新 CI 验收。
- R8 mapping 会省略保留原名的 native 方法，不能要求 mapping 中出现对应方法行。验收仍以 class mapping 原名、seeds 三方法精确声明、候选 DEX 实际 native 方法的类名/方法名/描述符/ACC_NATIVE 与 code_off 0 三重验证为准；这不等于证明 JNI 执行通过。
- 实际云端出现 `play-services-auth:21.5.0` 的 `Invalid stack map table constructor mismatch` 警告，尚未消除，不能作为生产混淆兼容通过；不添加 `dontwarn` 压制。
