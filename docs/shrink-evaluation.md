# Release R8 收缩配置（v0.6.150）

> **当前迁移说明（工作树后续演进）**：以下内容为 v0.6.150 阶段的历史记录，保留原样不改动旧数据。当前工作树已移除 Rust/JNI 库（`core/src`、`libshixin.so` 及旧 JNI 规则/证据均不再适用），旧报告中的 JNI 体积、hash、静态校验与 mapping 说明不代表当前工作树；当前验收口径以 `.github/workflows/apk.yml` 与 `tools/check-shrink-evaluation.py` 为准（Release 静态证据仅验证 `apk_summary` 的 `nativeLibraries` 与 `verify_mapping` 的 `mappedMainActivityClass`/`dexEntries`，并记录 `releaseRuntimeClasspath` 依赖树且不得出现 `FAILED`）。

## 当前配置（0.6.150 / versionCode 170）

- `app/build.gradle.kts` 将版本设为 `versionName = "0.6.150"`、`versionCode = 170`，用于覆盖已安装的 0.6.149（169）。
- Release 默认启用 `isMinifyEnabled = true` 与 `isShrinkResources = true`，使用 `proguard-android-optimize.txt` 与 `app/proguard-rules.pro`。未传 property 时即启用收缩。
- 原有 `shixinShrinkEvaluation` property 保留为显式覆盖：`-PshixinShrinkEvaluation=false` 用于未收缩评估基线，`-PshixinShrinkEvaluation=true` 显式启用候选收缩；严格布尔解析，非法值（如拼写错误或 `1`）构建失败，不会被静默当作 false。
- Debug 行为不变（不启用收缩）；`shixinDeviceApk` 逻辑、依赖、`packaging.resources.merges` 与界面均未改动。
- 正式版通过 GitHub Actions 云端使用原有正式证书签名、验签并交付；此前本地补签仅是上一轮独立测试的例外，不是正式发布流程。
- 当前状态：正式发布待云端验收，尚未发布。

## 规则说明（本次未增删规则）

- JNI：`app/proguard-rules.pro` 保留 `app.shixin.mail.MainActivity` 与 `app.shixin.mail.AttachmentPolicy` 的类名及 `native` 方法名与描述符，对应 `core/src` 导出的 `Java_app_shixin_mail_MainActivity_pageSize`、`Java_app_shixin_mail_AttachmentPolicy_remaining`、`Java_app_shixin_mail_AttachmentPolicy_incomingLimit`，避免 R8 重命名导致 `UnsatisfiedLinkError`。
- JavaMail / Activation：`javax.mail.**`、`javax.activation.**`、`com.sun.mail.**` 保留所有成员，且不剔除相关资源。保留 `META-INF/javamail.default.providers`、`javamail.default.address.map` 等资源以及 `META-INF/services` 下 JavaMail Provider 服务配置；资源文件本身不受 R8 重命名，但资源收缩或错误排除可能破坏发现链，因此保持资源原样。
- 许可资源：保留 `META-INF` 下的 license 等许可文件；不修改 `packaging.resources.merges`，不排除这些资源。候选 APK 中须确认 JavaMail 服务配置、`mailcap.default` 与许可资源仍存在。
- 元数据：保留 `Signature`、注解、`InnerClasses`、`EnclosingMethod`，降低泛型、注解和内部类反射/序列化路径风险。
- 未添加全局 `-dontwarn` / `-dontoptimize`，也不整体保留应用代码或 GMS。若构建出现缺失类警告，应逐项查明来源，不要用全局 `dontwarn` 掩盖。
- 该规则文件在每次构建时都会注册到 Release 构建类型，但仅在执行 minify（R8）时由 R8 读取并生效。

## 验证与已知风险边界

- 用户反馈：本地使用正式证书签名的 R8 候选包“用着都没问题”。这是整体可用性的一般性反馈，不构成逐项验证记录；尚未获得逐项 Gmail 授权、JNI 等专项测试记录，不能据此声称全部路径均已验证。
- GMS：实际构建仍存在 `play-services-auth:21.5.0` 的 R8 字节码警告（`Invalid stack map table constructor mismatch`），该警告尚未解决，不能视为混淆兼容已通过；按既定原则不添加 `dontwarn` 压制。
- WebView：当前源码没有 `addJavascriptInterface` / `JavascriptInterface`，不存在已有 JS 桥反射路径；现有 `evaluateJavascript` 调用与 `WebViewClient` 回调在 R8 后的行为仍需真机回归确认。未来若新增 JS bridge，应再保留带注解的 bridge 方法及类名。
- 资源收缩：`isShrinkResources` 可能影响通过名称动态引用的资源；JavaMail 服务资源与许可文件须在云端正式 APK 中确认仍存在。
- 验收边界：纯 JVM 测试不能证明 R8 收缩后的运行时行为，也不能替代真机验证；本轮自动化与制品验收以 GitHub Actions 云端构建、正式证书签名与验签结果为准。当前正式发布待云端验收。

## 历史评估数据（v0.6.149 历史记录，非本次 v0.6.150 新包数据）

以下数据来自 0.6.149 阶段的评估构建（当时 Release 默认不收缩，仅显式传 `-PshixinShrinkEvaluation=true` 生成 unsigned 候选），仅作历史参考，不代表 v0.6.150 正式包的体积、签名或验证结果。

- 历史开关行为：仅在显式传入 `-PshixinShrinkEvaluation=true` 时启用 Release 收缩，不传时为 `false`；该默认行为已在 v0.6.150 改为默认启用并保留 property 作为显式覆盖。
- 历史 CI 记录：旧 run 52373112828 成功生成两个 APK、140 个 JUnit 通过，但因旧 mapping 解析失败未通过；该失败仅为历史记录，已修正。
- 历史云端验证：Actions run [52377366436](https://github.com/musiyun124/Shixin/actions/runs/52377366436)（受测 code commit 716bfcf6967b8fc207ba1538a17e9245ff656d5c）全绿。15 组 140 项 JUnit XML 逐组零 error/fail/skip；7 项 Python 静态验收器回归通过。Rust 2 项通过，零失败、零忽略（已核对原始云端日志）。
- 历史体积与结构：同代码 unsigned 基线 33751748 bytes（SHA-256 `738ee624dfd6a00d290e36e5f923fc204060c437d02a36c15ce5a40ff1e50899`）→ 候选 6202731 bytes（SHA-256 `b34f7bb17e87ea13a089faeec8346ef4612a269873d0f57d6b661423ff219b45`），减少 81.62249%。3 项 JNI 声明静态校验通过；同代码基线/候选间 so、7 项 JavaMail 服务及 3 个许可文件 hash 一致。
- 历史性能口径：100/1000/5000 × 7 = 21 case，1 warmup、3 samples；5000 规模中位数：首屏 0.469 ms、遍历 100 页 51.093 ms、搜索 2.359 ms。仅单次 JVM 合成工作负载（排序/IO 不含，fake 正文），不是手机耗时，不是 R8 提速证据；小规模首屏反更慢，可能受 JIT 影响，不作横向改善比较。
- 历史 mapping 说明：R8 mapping 会省略保留原名的 native 方法，不能要求 mapping 中出现对应方法行。验收仍以 class mapping 原名、seeds 三方法精确声明、候选 DEX 实际 native 方法的类名/方法名/描述符/ACC_NATIVE 与 code_off 0 三重验证为准；这不等于证明 JNI 执行通过。
- 历史风险记录：当时云端已出现 `play-services-auth:21.5.0` 的 `Invalid stack map table constructor mismatch` 警告；该警告在 v0.6.150 仍未消除，不添加 `dontwarn` 压制。
