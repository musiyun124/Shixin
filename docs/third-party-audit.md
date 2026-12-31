# 拾信第三方组件与许可核查记录（0.6.175 / versionCode 195）

本节按[依赖声明](../app/build.gradle.kts)、上游 POM 和 Gradle 模块元数据推算 Android 运行时依赖。以下是**静态预期**，不是本版 Gradle 解析结果、APK 验收记录或法律意见。

- [离线索引](../app/src/main/assets/third_party/index.json)列出 45 个组件、119 个预期运行时坐标；121 处文档引用按路径去重后为 51 份文档，加索引共 52 个文件。坐标含变体重定向，不等于独立二进制文件数。
- 相对 [0.6.174 的 Actions 运行 52887326305](https://github.com/musiyun124/Shixin/actions/runs/52887326305)，按 `group:artifact` 比较，预计 68 项升级、49 项不变，新增 `androidx.compose.material3:material3-ripple:1.5.0` 和 `androidx.compose.material3:material3-ripple-android:1.5.0`。
- 4 个 BOM 只提供版本约束，不计入 119 项：`compose-bom:2026.12.00`、`jackson-bom:2.23.1`、`kotlinx-coroutines-bom:1.11.0`、`kotlinx-serialization-bom:1.13.0`。

## 许可依据与发布前要求

- [AndroidX 归属与变体](../app/src/main/assets/third_party/licenses/androidx/ATTRIBUTION.md)覆盖 33 个组件、97 个坐标。[Kotlin Stdlib 2.5.0](../app/src/main/assets/third_party/licenses/kotlin/ATTRIBUTION.md) 单列第三方来源；[kotlinx.coroutines 1.11.0](../app/src/main/assets/third_party/licenses/kotlinx/coroutines-NOTICE.txt) 和 [kotlinx.serialization 1.13.0](../app/src/main/assets/third_party/licenses/kotlinx/serialization-NOTICE.txt) 分别收录 NOTICE。
- [Jackson Core 2.23.1](../app/src/main/assets/third_party/licenses/jackson-core/FastDoubleParser-BSL-ATTRIBUTION.md) 区分 JAR 内嵌声明与 FastDoubleParser、Schubfach 等代码来源。[Jakarta Mail 与 Activation 1.6.8](../app/src/main/assets/third_party/licenses/javamail/activation-ATTRIBUTION.md) 分别按 Mail 双许可和 Activation 的 EDL 1.0（BSD-3-Clause）列示。
- [jsoup 1.24.1](../app/src/main/assets/third_party/licenses/jsoup-MIT.txt) 仍为 MIT。[NIO 脱糖独立声明](../app/src/main/assets/third_party/licenses/desugar/ATTRIBUTION.md)附在 jsoup 条目下仅为方便查阅。`desugar_jdk_libs_nio`（GPLv2 + Classpath Exception）与 `desugar_jdk_libs_configuration_nio`（BSD-3-Clause）均为 2.1.5，属于 `coreLibraryDesugaring`，不列入 `releaseRuntimeClasspath`。发布前须核对最终 APK 的 DEX，按实际分发内容履行许可、声明及对应源码提供义务；上游链接不等于已交付对应源码。
- [COUI-Kit 17.0.3](../app/src/main/assets/third_party/licenses/coui/SOURCE-OFFER.txt) 的 ColorOS 资源授权仍**待核实**，不适用 MPL-2.0，公开发布前需取得授权或替换、移除相关资源。Google Play services 仍适用[专有 Android SDK License](../app/src/main/assets/third_party/licenses/google-play-services/Android-SDK-License.txt)，非开源。

## 如何复核本版

1. 在仓库根目录运行 `python3 tools/verify-third-party.py --assets-root app/src/main/assets` 检查索引与文档。[工具回归](../tools/test_verify_third_party.py)的 15 个测试方法中，正向覆盖用例使用合成依赖树，不是 Gradle 解析证据。
2. [Release 工作流](../.github/workflows/apk.yml)必须用当次生成的 `releaseRuntimeClasspath` 报告运行 `python3 tools/verify-third-party.py --dependencies evaluation/release-dependencies.txt`。[校验器](../tools/verify-third-party.py)忽略仅约束行 `(c)` 和 BOM，按 `->` 取实际选中版本或替换坐标；解析失败、版本冲突、索引漏列或多列坐标均不通过。
3. 同一工作流还须逐文件检查 APK 内许可资产与仓库文件的 SHA-256。依赖报告及 `third-party-check.log` 见同一提交的 `shixin-release-evidence-<提交 SHA>`，包内文件数见 `Verify third-party license index and packaged assets` 步骤日志。

---

> **以下完整保留 0.6.159 的历史原文。** 文中版本、哈希、测试结果和 APK 证据仅对应当时的核查。旧 `.tools` 目录已移除，原文中的路径、缓存和命令不是当前核验入口。

# 拾信第三方组件与许可核查记录（0.6.159 / release159）

本记录对应提交 `9ea5dcb56752390a2a0c2c78a6dc892b76543357`（版本 `0.6.159`，versionCode 179）的 Release 依赖核查，目标是给「设置 → 关于 → 第三方组件与许可」提供离线可读的许可文本与可追溯依据。**本记录是静态资料整理，不是法律意见，也不构成“已完全合规”或“不侵权”的保证。**

## 结论摘要

- 已核对 `.tools/release159/evidence/release-dependencies.txt` 的 `releaseRuntimeClasspath`，解析出 **120 个已解析坐标**；其中 **3 个 BOM**（`jackson-bom`、`kotlinx-coroutines-bom`、`kotlinx-serialization-bom`）不是 runtime 二进制，已从 `third_party/index.json` 的组件 artifact 列表排除并在下文单列。其余 **117 个 runtime 坐标**全部收录，按“同项目同许可”归并为 **45 个组件**；每个组件的 `artifacts` 字段逐条列出 `group:artifact:version`。
- 117 个 runtime 坐标中，**84 个**对应实际 AAR/JAR 二进制，**33 个**是 Kotlin Multiplatform / Android 平台元数据或变体重定向坐标（Gradle 报告中已解析，但本地缓存只有 `.pom`/`.module`，没有独立 AAR/JAR）；它们仍保留在索引中以免漏报 Gradle 解析结果，并在下文列出。
- 除 COUI 内置 ColorOS 资源外，各组件许可证均从实际解析版本的 POM、AAR/JAR 内嵌 LICENSE/NOTICE 或官方上游原文核对；所有文档保存在 `app/src/main/assets/third_party/licenses/` 或复用现有 `app/src/main/assets/licenses/coui-load-older/`，索引为 `app/src/main/assets/third_party/index.json`（schemaVersion 1，37,144 字节；37 个不同文档，107 处引用；单文档最大 370,090 字节）。索引中的 `assetPath` 约定为**相对于 `app/src/main/assets/` 的路径**（例如 `third_party/licenses/Apache-2.0.txt`、`licenses/coui-load-older/MPL-2.0.txt`），不含 `..` 或绝对路径。
- **待核实风险（必须保留）：** `io.github.itoseo:coui:17.0.2` 的 AAR 及 release159 APK 实际包含来自 ColorOS 17 系统设置/录音等应用的图像与矢量（`coui_switch_loading.png`、`coui_menu_selection_checkmark.xml`、`coui_pop_up_next.xml`）。上游 NOTICE 明确说明这些资源**不适用 MPL-2.0、原厂权利保留且未检出独立许可**。索引中 COUI-Kit 的 `status` 为 **`待核实`**，`license` 明确区分 MPL-2.0 自有源码与未明权利的 ColorOS 资源。**公开发布前必须处理（取得授权、替换或移除等），本轮未擅自删除或替换任何 UI 素材，也不声称保证防侵权。**
- **Google Play services 不是开源组件：** 7 个 `com.google.android.gms:*` artifact 的 POM 均声明 **Android Software Development Kit License**（专有条款，`https://developer.android.com/studio/terms.html`），不是 Apache 2.0。索引中该组件 `status` 为 **`已核实（非开源）`**，并附完整 Android SDK License 文本与各 AAR 内嵌的第三方开源声明。

## 核查范围、方法与来源

1. **依赖清单：** `.tools/release159/evidence/release-dependencies.txt` 是 release159 构建产生的 `:app:dependencies --configuration releaseRuntimeClasspath` 报告。解析时忽略标记 `(c)` 的仅约束行，按 `->` 取实际解析版本，并按 `group:artifact` 去重。
2. **本地 Gradle 缓存：** `/root/.gradle/caches/modules-2/files-2.1/` 中对应版本的 POM、`.module`、AAR、JAR。对缓存缺失的 release159 坐标，从官方仓库只读下载到临时目录做静态分析（未执行任何上游脚本）：
   - Maven Central `https://repo1.maven.org/maven2/`：`io.github.itoseo:coui:17.0.2`（POM/module/AAR）、`com.fasterxml.jackson.core:jackson-core:2.20.1`（POM/JAR）、`com.fasterxml.jackson:jackson-bom:2.20.1`（POM）、`org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0`（POM/JAR）。
   - Google Maven `https://dl.google.com/dl/android/maven2/`：`com.google.android.gms:play-services-auth:22.0.0`（POM/AAR）。
   - 注意：本地缓存中存在旧版 `io.github.itoseo:coui:17.0.1` 和 `com.google.android.gms:play-services-auth:21.5.0`，**未**用于 release159 的许可结论；所有结论按 release159 实际解析版本。
3. **上游与官方原文：**
   - COUI-Kit GitHub 标签 `v17.0.2`（annotated tag 对象 `b993c4d1694d93e006e99515bd10dfc59b7fb49f`，指向 commit `d7864b325758564ede0976e95846e378638c2f58`）的 `LICENSE`、`NOTICE`、`TRADEMARKS.md`、`coui/RESOURCE_SOURCES.md`、`coui/ICON_SOURCES.md`、`coui/src/main/resources/META-INF/coui-skia-LICENSE`、`coui/src/main/resources/META-INF/coui-androidx-LICENSE`；固定版本源码树 `https://github.com/ItosEO/COUI-Kit/tree/v17.0.2`、源码包 `https://github.com/ItosEO/COUI-Kit/archive/refs/tags/v17.0.2.tar.gz` 及固定提交源码包 `https://github.com/ItosEO/COUI-Kit/archive/d7864b325758564ede0976e95846e378638c2f58.tar.gz`（不使用会漂移的默认分支）。
   - Apache License 2.0 官方原文 `https://www.apache.org/licenses/LICENSE-2.0.txt`（SHA-256 `cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30`），与 COUI `coui-androidx-LICENSE`、Jackson JAR 内 `META-INF/LICENSE` 哈希一致。
   - Android SDK License 官方页面 `https://developer.android.com/studio/terms.html`（2026-12-30 读取；页面末尾日期为 April 28, 2026），提取正文为 `third_party/licenses/google-play-services/Android-SDK-License.txt`（17,181 字节，SHA-256 `dbc9a2bf6bd6a56deb379bfe339c5cee7efab7432cd2f46ce93b97b9a2a4874c`）。
   - FastDoubleParser 上游 `LICENSE`（commit `522be16e145f43308c43b23094e31d5efcaa580e`）及 `fast_double_parser` 的 `LICENSE.BSL`（commit `07d9189a8fb815fe800cb15ca022e7a07093236e`，即 Jackson JAR 内 `FastDoubleParser-NOTICE` 钉住的 BSL 提交）。
   - Jakarta Activation for Android 1.6.7：`https://github.com/jakartaee/mail-api/tree/1.6.7/android/activation` 下 `pom.xml` 与 `src/main/java/javax/activation/DataHandler.java` 源码头均声明 Eclipse Distribution License v1.0（`SPDX-License-Identifier: BSD-3-Clause`）；EDL 官方纯文本 `https://www.eclipse.org/org/documents/edl-v10/EDL-1.0.txt`。
   - Kotlin 上游标签 `v2.4.20` 的 `license/COPYRIGHT.txt`、`license/README.md` 与 `license/third_party/{gwt,guava,threetenbp}_license.txt`、`boost_LICENSE.txt`。
   - AndroidX：核对 release159 解析的 45 个 AndroidX AAR，均内嵌相同的 `META-INF/androidx/.../LICENSE.txt`（10,175 字节，SHA-256 `809fa1ed21450f59827d1e9aec720bbc4b687434fa22283c6cb5dd82a47ab9c0`），逐字节提取为共享许可文档；版权归属按 AOSP/AndroidX 贡献者说明，不臆造年份。
   - Guava `guava-parent:26.0-android` POM（`listenablefuture:1.0` 的父 POM，声明 Apache 2.0）；JSpecify `1.0.0` POM；Kotlin stdlib `2.4.20` POM；kotlinx-coroutines-play-services `1.9.0` POM；Jackson Core `2.20.1` POM。

## 许可证与文档核对表

| 组件/许可 | 核对依据（真实文件/POM） | 随包文档与 SHA-256（前 16 位） |
| --- | --- | --- |
| AndroidX（33 个组件，45 个 AAR） | 各 POM 声明 Apache License 2.0；45 个实际解析 AAR 均内嵌内容相同的 `META-INF/androidx/.../LICENSE.txt`（10,175 字节，AOSP 版 Apache 2.0 正文，不含官方模板附录），已逐字节提取；版权归 AOSP 及 AndroidX 贡献者，具体年份以对应源码文件头/提交为准，不臆造。 | `androidx/LICENSE.txt`（`809fa1ed21450f59`）；`androidx/ATTRIBUTION.md`（`5cb5d906cb170b77`） |
| Kotlin Stdlib 2.4.20 | POM 声明 Apache 2.0；上游标签 `v2.4.20` 的 `license/COPYRIGHT.txt` 声明 JetBrains 版权（Apache-2.0），`license/README.md` 明确 stdlib 含 GWT/Guava Apache 2.0、ThreeTenBP BSD-3-Clause（`libraries/stdlib/src/kotlin/time`）、Boost BSL 1.0（`MathJVM.kt`）；对应 third_party 许可全文按标签原字节保存。 | `Apache-2.0.txt`（`cfc7749b96f63bd3`）；`kotlin/COPYRIGHT.txt`（`8f1a1700adb54906`）；`kotlin/README.md`（`d6967b20368eabd6`）；`kotlin/gwt_license.txt`、`kotlin/guava_license.txt`（`cfc7749b96f63bd3`）；`kotlin/threetenbp_license.txt`（`d1bc53b493a3ab38`）；`kotlin/boost_LICENSE.txt`（`8d8291caf1cee26d`）；`kotlin/ATTRIBUTION.md`（`3b57d7a25002927d`） |
| kotlinx.coroutines 1.9.0、kotlinx.serialization 1.7.3、JetBrains annotations 23.0.0、JSpecify 1.0.0、Guava ListenableFuture 1.0 | 各 POM 的 `<licenses>` 均声明 Apache License 2.0；Guava `listenablefuture` 本身 POM 无 `<licenses>`，由父 POM `guava-parent:26.0-android` 声明 Apache 2.0。 | `third_party/licenses/Apache-2.0.txt`（`cfc7749b96f63bd3`） |
| Jackson Core 2.20.1 | POM 声明 Apache 2.0；JAR 内 `META-INF/LICENSE` 与官方 Apache 2.0 哈希一致；`META-INF/NOTICE` 说明 Jackson 版权与 FastDoubleParser；`META-INF/thirdparty-LICENSE` 附 fast_float MIT 与 bigint BSD；`FastDoubleParser-NOTICE` 列出 fast_double_parser BSL 并钉住 commit `07d9189a8fb815fe800cb15ca022e7a07093236e`，其 `LICENSE.BSL` 含 Daniel Lemire 版权与 Boost BSL 1.0 全文，已原字节保存。 | `Apache-2.0.txt`；`jackson-core/NOTICE.txt`（`0a0042db627fe915`）；`thirdparty-LICENSE.txt`（`6e0e5b6e6389568c`）；`FastDoubleParser-NOTICE.txt`（`aa057961a9ac52f1`）；`FastDoubleParser-LICENSE.txt`（`5f7260e2124be5a5`）；`FastDoubleParser-BSL-1.0.txt`（`c343ed99bee51b85`）；`FastDoubleParser-BSL-ATTRIBUTION.md`（`a8f84e2f9d5e2080`） |
| Jakarta Mail for Android 1.6.7（`android-mail`） | JAR 的 `META-INF/NOTICE.md` 声明 `EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0`，`META-INF/LICENSE.md` 含 EPL-2.0、GPL-2.0 与 Classpath Exception 全文；`doc-files/speclicense.html` 为 Eclipse Foundation Specification License 1.0。 | `javamail/LICENSE.md`（`6e1f002892b81cbe`）；`javamail/NOTICE.md`（`bba43e29c8098aaa`）；`javamail/speclicense.html`（`1ac771659164bdbe`） |
| Jakarta Activation for Android 1.6.7（`android-activation`） | 独立组件：POM 文件头与 `DataHandler.java` 等源码文件头明确声明 Eclipse Distribution License v1.0（`SPDX-License-Identifier: BSD-3-Clause`），版权为 Oracle and/or its affiliates；两个 JAR 共享的 `META-INF/NOTICE.md` 标题为 Jakarta Mail，不能覆盖 activation 自身 POM/源码头声明。 | `javamail/EDL-1.0.txt`（`eef5f93e13632786`）；`javamail/activation-ATTRIBUTION.md`（`1573aa3bb1e90c4b`） |
| jsoup 1.18.3 | POM 声明 MIT；JAR 内 `META-INF/LICENSE` 为 MIT 全文并含 `Copyright (c) 2009-2024 Jonathan Hedley`。 | `third_party/licenses/jsoup-MIT.txt`（`7b175df01644812d`） |
| Google Play services（7 个 artifact） | 各 POM 声明 **Android Software Development Kit License**（`https://developer.android.com/studio/terms.html`），非开源；各 AAR 内嵌 `third_party_licenses.txt`。其中 `auth-api-phone:18.0.2`、`base:18.5.0`、`tasks:18.2.0` 三份内容完全相同（SHA-256 `653d2e7a...`），合并为一个文档；其余四个 artifact 各自一份。 | `google-play-services/Android-SDK-License.txt`（`dbc9a2bf6bd6a56d`）；`third-party-notices-auth-22.0.0.txt`（`bda0d7dc9d58e3f0`，370,090 B）；`third-party-notices-auth-api-phone-18.0.2.txt`（`653d2e7a2bb02c79`，313,001 B，三 artifact 共用）；`third-party-notices-auth-base-18.0.10.txt`（`483d00a5adc8beaa`，360,251 B）；`third-party-notices-basement-18.9.0.txt`（`ce8b3284215b312d`，331,345 B）；`third-party-notices-fido-20.0.1.txt`（`ba44927bd69381fc`，340,234 B） |
| COUI-Kit 17.0.2 | POM 声明 MPL-2.0；AAR 的 `classes.jar` 内嵌 `META-INF/coui-androidx-LICENSE` 与 `META-INF/coui-skia-LICENSE`；上游 `LICENSE`、`NOTICE` 与现有 `licenses/coui-load-older/` 中文件哈希完全一致；另附上游资源来源、图标来源、商标与第三方许可。 | 复用 `licenses/coui-load-older/NOTICE.txt`（`3100a9a19c5712dc`）、`MPL-2.0.txt`（`3f3d9e0024b1921b`）、`CouiLoadOlderIndicator.kt.txt`（`c853d443dc00ffd8`）；新增 `coui/RESOURCE_SOURCES.md`（`aae55740b148b06b`）、`coui/ICON_SOURCES.md`（`0101940c7e8e2238`）、`coui/TRADEMARKS.md`（`f3815a85303987ed`）、`coui/coui-skia-LICENSE.txt`（`e3517726645a269e`）、`coui/coui-androidx-LICENSE.txt`（`cfc7749b96f63bd3`）、`coui/SOURCE-OFFER.txt`（`3e33684f68c32ceb`，固定标签/提交源码获取与离线查看说明） |

> 说明：`com.google.android.gms` 的 AAR 内 `third_party_licenses.txt` 是其打包的开源第三方声明；Android SDK License 本身是专有条款。使用 Google Play services / Gmail API 时还可能需要遵守 Google 的其他服务条款（例如 `https://developers.google.com/terms`），本轮未将外部服务条款全文纳入 APK，仅记录链接与专有性质，不构成合规结论。

## COUI-Kit 17.0.2 与 ColorOS 系统资源风险（待核实）

### 事实与证据

- **实际 AAR：** Maven Central `coui-17.0.2.aar`（2,571,410 字节，SHA-256 `1ffa38d16fccea66037add0e91f8315a4d32206285c1ba36ce77c070ac2d5bf9`）包含 `R.txt`、`classes.jar`、`res/anim/*`（6 个 XML）、`res/drawable/coui_menu_selection_checkmark.xml`、`res/drawable/coui_pop_up_next.xml`、`res/drawable/coui_search.xml`、`res/drawable-xxhdpi-v4/coui_switch_loading.png`、`res/values/values.xml`、`res/values-zh/values-zh.xml`。AAR 本身不带 `LICENSE`/`NOTICE` 文件，只有 `classes.jar` 内的 `META-INF/coui-androidx-LICENSE` 与 `META-INF/coui-skia-LICENSE`。
- **上游声明：** `v17.0.2` 的 `NOTICE` 与 `coui/RESOURCE_SOURCES.md` 明确写明（`coui/ICON_SOURCES.md` 只列图标来源，未作许可判断）：
  - `coui_switch_loading.png` 是 ColorOS 17 Settings 原始 `switch_loading` 图像（`com.android.settings 17.0.0`，APK 内 `res/drawable-xxhdpi-v4/switch_loading.png`，原始 SHA-256 `0841a935c7d4c6ad9d0eaec3ccc80b5c9c9a1a71da526ae5275fc294589d67a8`），**不适用 MPL-2.0，原厂及上游权利继续适用，未检出附带独立许可**。
  - `coui_menu_selection_checkmark` 来自录音应用（`com.coloros.soundrecorder 17.8.8`）的 `coui_menu_ic_checkbox_selected_new`；`coui_pop_up_next` 来自设置（`com.android.settings`）的 `coui_pop_up_next_normal`；`NOTICE` 与 `RESOURCE_SOURCES.md` 明确这些系统材料“未检出附带的独立许可”，保留原厂权利；`ICON_SOURCES.md` 仅记录来源应用与图标名，不包含许可结论。
  - `coui_search.xml` 来自 AndroidX Material Icons Outlined.Search（Copyright 2025 The Android Open Source Project，Apache-2.0，见 `coui-androidx-LICENSE`）。
  - 上游 `NOTICE` 还列出 `coui-icons` 等模块中来自 ColorOS 各系统应用/小布助手的图标子集；这些属于 COUI-Kit 上游仓库的说明，其中部分资源并不在 `io.github.itoseo:coui` 这个 AAR 内。复制上游 NOTICE 只是保留上游声明，**不是拾信对 COUI 或 ColorOS 素材主张版权**。
- **release159 APK 实际包含证据：** `.tools/release159/dist/Shixin-0.6.159-arm64-v8a.apk`（SHA-256 `3cb7757f0a5acba682070cd520a11c9f08028fb685e89a23ad584e2c02dccbed`）：
  - `aapt2 dump resources` 显示 APK 资源表保留 `drawable/coui_menu_selection_checkmark`、`drawable/coui_pop_up_next`、`drawable/coui_switch_loading`、6 个 `anim/coui_dialog_*`、`string/coui_textfield_clear`、`string/coui_toolbar_more`、`style/CouiDialogAnimation.Bottom/Center`。
  - `.tools/release159/evidence/mapping/resources.txt` 第 31–33 行明确记录 `drawable:coui_menu_selection_checkmark`、`drawable:coui_pop_up_next`、`drawable:coui_switch_loading` 均为 `reachable from from dex`；第 1–6 行记录 6 个 COUI 动画可达；第 121–123 行记录 COUI 字符串可达；第 135–136 行记录 COUI Dialog 样式可达。`coui_search` 在第 259 行标记为 `is not reachable`（资源收缩移除），因此 **release159 APK 未保留该 AOSP 图标资源**。
  - APK 内 `res/NZ.png`（1,015 字节，SHA-256 `0841a935c7d4c6ad9d0eaec3ccc80b5c9c9a1a71da526ae5275fc294589d67a8`）与 AAR 的 `coui_switch_loading.png` 以及 ColorOS Settings 原图 SHA-256 完全一致；`res/9_.xml` 的 `pathData="M9,12.435L13.388,17L23,7"` 与 AAR `coui_menu_selection_checkmark.xml` 一致；`res/dX.xml` 的 `name="Popup"` 与路径几何与 AAR `coui_pop_up_next.xml` 一致。
  - `.tools/release159/evidence/mapping/mapping.txt` 含 `com.itos.coui` 相关行 28,341 行（含内联帧）；`usage.txt` 有 1,164 行含 `com.itos.coui`；`classes.dex` 中可检出 58 条含 `coui` 的字符串（包括 `Lcom/itos/coui/...` 类描述符），说明 COUI 代码确实编入 release159，而非仅存在于依赖声明中。
- **Shixin 修改的 MPL 衍生文件：** `app/src/main/kotlin/app/shixin/mail/CouiLoadOlderIndicator.kt` 改编自 COUI-Kit v17.0.1 `LoadingDialog.kt` 的 `LoadingIndicator`，文件头保留来源、MPL-2.0 声明与 2026-12-22 修改说明；现有资产 `licenses/coui-load-older/CouiLoadOlderIndicator.kt.txt` 与当前源码 SHA-256 同为 `c853d443dc00ffd89c23187718c2fe6658bea99bec0fdf4e0eef08a4d71de7af`。`MPL-2.0.txt` 与上游 `v17.0.2` 的 `LICENSE` 哈希一致（`3f3d9e0024b1921b067d6f7f88deb4a60cbe7a78e76c64e3f1d7fc3b779b9d04`），`NOTICE.txt` 与上游 `NOTICE` 哈希一致（`3100a9a19c5712dc5445c8b7e2753da4566c261912945ac03b51da33bc61d126`）；源码获取路径可指向 Shixin 仓库 `app/src/main/kotlin/app/shixin/mail/CouiLoadOlderIndicator.kt`，声明文件与源码副本分离存放。`third_party/licenses/coui/SOURCE-OFFER.txt` 给出固定版本源码树 `https://github.com/ItosEO/COUI-Kit/tree/v17.0.2`、固定标签/提交源码包 URL（tag 对象 `b993c4d1694d93e006e99515bd10dfc59b7fb49f` 指向 commit `d7864b325758564ede0976e95846e378638c2f58`）与离线查看说明，明确避免默认分支未来漂移。

### 风险结论与发布前要求

- MPL-2.0 只覆盖 COUI-Kit 自有源码及明确标注为 MPL-2.0 的内容，**不能套用到 ColorOS 系统图像/矢量**；`coui_switch_loading.png`、`coui_menu_selection_checkmark.xml`、`coui_pop_up_next.xml` 在 release159 APK 中实际可达，授权依据未明。
- 索引中 COUI-Kit `status` 固定为 `待核实`；`license` 明确写出“仅 COUI 自有源码 MPL-2.0；内置 ColorOS 系统图像/矢量授权未明，不适用 MPL-2.0”。`tools/verify-third-party.py` 也把该状态作为不变量检查，防止被误改为“已核实”。
- **公开发布前必须处理：** 取得相应权利人的明确授权/许可，或替换/移除相关图像与矢量（并同步调整界面），再由用户确认处理方式。本轮遵守授权边界，**未擅自删除或替换任何 UI 素材**；不声称“已完全合规”或“保证防侵权”。如后续修改 COUI 版本或素材，需要重新做 APK 资源/DEX 可达性核查。

## BOM、约束与元数据坐标的区分

- **排除的 BOM（3 个，不是 runtime 二进制）：**
  - `com.fasterxml.jackson:jackson-bom:2.20.1`
  - `org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.9.0`
  - `org.jetbrains.kotlinx:kotlinx-serialization-bom:1.7.3`
- **仅约束行 `(c)`：** Gradle 报告中带 `(c)` 的行只是 dependency constraint，不是依赖，解析时全部忽略。
- **元数据/变体重定向坐标（33 个，已计入 117 个 runtime 坐标但不单独打包二进制）：**
  `androidx.annotation:annotation:1.10.0`、`androidx.collection:collection:1.6.0`、`androidx.compose.animation:animation:1.13.0`、`androidx.compose.animation:animation-core:1.13.0`、`androidx.compose.foundation:foundation:1.13.0`、`androidx.compose.foundation:foundation-layout:1.13.0`、`androidx.compose.material:material-ripple:1.8.1`、`androidx.compose.material3:material3:1.4.0`、`androidx.compose.runtime:runtime:1.13.0`、`androidx.compose.runtime:runtime-annotation:1.13.0`、`androidx.compose.runtime:runtime-retain:1.13.0`、`androidx.compose.runtime:runtime-saveable:1.13.0`、`androidx.compose.ui:ui:1.13.0`、`androidx.compose.ui:ui-geometry:1.13.0`、`androidx.compose.ui:ui-graphics:1.13.0`、`androidx.compose.ui:ui-text:1.13.0`、`androidx.compose.ui:ui-unit:1.13.0`、`androidx.compose.ui:ui-util:1.13.0`、`androidx.graphics:graphics-shapes:1.0.1`、`androidx.lifecycle:lifecycle-common:2.10.0`、`androidx.lifecycle:lifecycle-runtime:2.10.0`、`androidx.lifecycle:lifecycle-runtime-compose:2.10.0`、`androidx.lifecycle:lifecycle-runtime-ktx:2.10.0`、`androidx.lifecycle:lifecycle-viewmodel-savedstate:2.10.0`、`androidx.navigation3:navigation3-runtime:1.2.1`、`androidx.navigation3:navigation3-ui:1.2.1`、`androidx.navigationevent:navigationevent:1.1.1`、`androidx.navigationevent:navigationevent-compose:1.1.1`、`androidx.savedstate:savedstate:1.5.0`、`androidx.savedstate:savedstate-compose:1.5.0`、`androidx.window:window-core:1.5.0`、`org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0`、`org.jetbrains.kotlinx:kotlinx-serialization-core:1.7.3`。

## 静态验证

- 校验脚本：`tools/verify-third-party.py`（仅标准库，不构建、不运行 JVM）。检查 schemaVersion/字段集合、artifact 坐标格式与唯一性、禁止 BOM 混入 runtime、文档路径必须为 `third_party/` 或 `licenses/coui-load-older/` 下的规范化相对路径且无 `..`/绝对路径、文档存在且为 UTF-8、索引 ≤ 512 KiB、单文档 ≤ 1 MiB、COUI 待核实与 Google Play 非开源标记不退化；传入 `--dependencies` 时解析 Gradle 报告核对精确覆盖。
- 已执行并通过：

  ```text
  python3 tools/verify-third-party.py --dependencies .tools/release159/evidence/release-dependencies.txt
  third-party license check passed: components=45 artifacts=117 documents=107 indexBytes=37144 maxDocumentBytes=370090 resolvedDependencies=117

  python3 -m unittest -v tools/test_verify_third_party.py
  Ran 15 tests in 0.497s
  OK
  ```

- 限制：未重新构建 APK、未运行 JVM/真机测试；APK 资源/DEX 证据来自 release159 既有构建产物与证据文件；许可结论基于上述公开/内嵌文本的静态核对，COUI 的 ColorOS 资源授权仍为待核实风险。

## 附录：组件与全部已解析 runtime artifact 坐标

以下坐标与 `app/src/main/assets/third_party/index.json` 完全一致；共 45 个组件、117 个 runtime 坐标（不含 3 个 BOM 与仅约束项）。

### AndroidX Activity — 1.13.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/activity#1.13.0
- Artifacts：
  - `androidx.activity:activity-compose:1.13.0`
  - `androidx.activity:activity-ktx:1.13.0`
  - `androidx.activity:activity:1.13.0`

### AndroidX Annotation — 1.10.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/annotation#1.10.0
- Artifacts：
  - `androidx.annotation:annotation-jvm:1.10.0`
  - `androidx.annotation:annotation:1.10.0`

### AndroidX Annotation Experimental — 1.4.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/annotation#1.4.1
- Artifacts：
  - `androidx.annotation:annotation-experimental:1.4.1`

### AndroidX Arch Core — 2.2.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/arch-core#2.2.0
- Artifacts：
  - `androidx.arch.core:core-common:2.2.0`
  - `androidx.arch.core:core-runtime:2.2.0`

### AndroidX Autofill — 1.0.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx
- Artifacts：
  - `androidx.autofill:autofill:1.0.0`

### AndroidX Collection — 1.6.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/collection#1.6.0
- Artifacts：
  - `androidx.collection:collection-jvm:1.6.0`
  - `androidx.collection:collection-ktx:1.6.0`
  - `androidx.collection:collection:1.6.0`

### AndroidX Compose Animation — 1.13.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/compose-animation#1.13.0
- Artifacts：
  - `androidx.compose.animation:animation-android:1.13.0`
  - `androidx.compose.animation:animation-core-android:1.13.0`
  - `androidx.compose.animation:animation-core:1.13.0`
  - `androidx.compose.animation:animation:1.13.0`

### AndroidX Compose Foundation — 1.13.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/compose-foundation#1.13.0
- Artifacts：
  - `androidx.compose.foundation:foundation-android:1.13.0`
  - `androidx.compose.foundation:foundation-layout-android:1.13.0`
  - `androidx.compose.foundation:foundation-layout:1.13.0`
  - `androidx.compose.foundation:foundation:1.13.0`

### AndroidX Compose Material Ripple — 1.8.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/compose-material#1.8.1
- Artifacts：
  - `androidx.compose.material:material-ripple-android:1.8.1`
  - `androidx.compose.material:material-ripple:1.8.1`

### AndroidX Compose Material3 — 1.4.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/compose-material3#1.4.0
- Artifacts：
  - `androidx.compose.material3:material3-android:1.4.0`
  - `androidx.compose.material3:material3:1.4.0`

### AndroidX Compose Runtime — 1.13.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/compose-runtime#1.13.0
- Artifacts：
  - `androidx.compose.runtime:runtime-android:1.13.0`
  - `androidx.compose.runtime:runtime-annotation-android:1.13.0`
  - `androidx.compose.runtime:runtime-annotation:1.13.0`
  - `androidx.compose.runtime:runtime-retain-android:1.13.0`
  - `androidx.compose.runtime:runtime-retain:1.13.0`
  - `androidx.compose.runtime:runtime-saveable-android:1.13.0`
  - `androidx.compose.runtime:runtime-saveable:1.13.0`
  - `androidx.compose.runtime:runtime:1.13.0`

### AndroidX Compose UI — 1.13.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/compose-ui#1.13.0
- Artifacts：
  - `androidx.compose.ui:ui-android:1.13.0`
  - `androidx.compose.ui:ui-geometry-android:1.13.0`
  - `androidx.compose.ui:ui-geometry:1.13.0`
  - `androidx.compose.ui:ui-graphics-android:1.13.0`
  - `androidx.compose.ui:ui-graphics:1.13.0`
  - `androidx.compose.ui:ui-text-android:1.13.0`
  - `androidx.compose.ui:ui-text:1.13.0`
  - `androidx.compose.ui:ui-unit-android:1.13.0`
  - `androidx.compose.ui:ui-unit:1.13.0`
  - `androidx.compose.ui:ui-util-android:1.13.0`
  - `androidx.compose.ui:ui-util:1.13.0`
  - `androidx.compose.ui:ui:1.13.0`

### AndroidX Concurrent Futures — 1.1.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/topic/libraries/architecture/index.html
- Artifacts：
  - `androidx.concurrent:concurrent-futures:1.1.0`

### AndroidX Core — 1.19.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/core#1.19.1
- Artifacts：
  - `androidx.core:core-ktx:1.19.1`
  - `androidx.core:core:1.19.1`

### AndroidX Core ViewTree — 1.0.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/core#1.0.0
- Artifacts：
  - `androidx.core:core-viewtree:1.0.0`

### AndroidX CustomView — 1.0.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/customview#1.0.0
- Artifacts：
  - `androidx.customview:customview-poolingcontainer:1.0.0`
  - `androidx.customview:customview:1.0.0`

### AndroidX DynamicAnimation — 1.1.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/dynamicanimation#1.1.0
- Artifacts：
  - `androidx.dynamicanimation:dynamicanimation:1.1.0`

### AndroidX Emoji2 — 1.7.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/emoji2#1.7.0
- Artifacts：
  - `androidx.emoji2:emoji2:1.7.0`

### AndroidX Fragment — 1.5.7（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/fragment#1.5.7
- Artifacts：
  - `androidx.fragment:fragment:1.5.7`

### AndroidX Graphics Path — 1.1.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/graphics#1.1.0
- Artifacts：
  - `androidx.graphics:graphics-path:1.1.0`

### AndroidX Graphics Shapes — 1.0.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/graphics#1.0.1
- Artifacts：
  - `androidx.graphics:graphics-shapes-android:1.0.1`
  - `androidx.graphics:graphics-shapes:1.0.1`

### AndroidX Interpolator — 1.0.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx
- Artifacts：
  - `androidx.interpolator:interpolator:1.0.0`

### AndroidX Lifecycle — 2.10.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/lifecycle#2.10.0
- Artifacts：
  - `androidx.lifecycle:lifecycle-common-java8:2.10.0`
  - `androidx.lifecycle:lifecycle-common-jvm:2.10.0`
  - `androidx.lifecycle:lifecycle-common:2.10.0`
  - `androidx.lifecycle:lifecycle-livedata-core:2.10.0`
  - `androidx.lifecycle:lifecycle-process:2.10.0`
  - `androidx.lifecycle:lifecycle-runtime-android:2.10.0`
  - `androidx.lifecycle:lifecycle-runtime-compose-android:2.10.0`
  - `androidx.lifecycle:lifecycle-runtime-compose:2.10.0`
  - `androidx.lifecycle:lifecycle-runtime-ktx-android:2.10.0`
  - `androidx.lifecycle:lifecycle-runtime-ktx:2.10.0`
  - `androidx.lifecycle:lifecycle-runtime:2.10.0`
  - `androidx.lifecycle:lifecycle-viewmodel-android:2.10.0`
  - `androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0`
  - `androidx.lifecycle:lifecycle-viewmodel-savedstate-android:2.10.0`
  - `androidx.lifecycle:lifecycle-viewmodel-savedstate:2.10.0`
  - `androidx.lifecycle:lifecycle-viewmodel:2.10.0`

### AndroidX Loader — 1.1.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx
- Artifacts：
  - `androidx.loader:loader:1.1.0`

### AndroidX Navigation3 — 1.2.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/navigation3#1.2.1
- Artifacts：
  - `androidx.navigation3:navigation3-runtime-android:1.2.1`
  - `androidx.navigation3:navigation3-runtime:1.2.1`
  - `androidx.navigation3:navigation3-ui-android:1.2.1`
  - `androidx.navigation3:navigation3-ui:1.2.1`

### AndroidX NavigationEvent — 1.1.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/navigationevent#1.1.1
- Artifacts：
  - `androidx.navigationevent:navigationevent-android:1.1.1`
  - `androidx.navigationevent:navigationevent-compose-android:1.1.1`
  - `androidx.navigationevent:navigationevent-compose:1.1.1`
  - `androidx.navigationevent:navigationevent:1.1.1`

### AndroidX ProfileInstaller — 1.4.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/profileinstaller#1.4.0
- Artifacts：
  - `androidx.profileinstaller:profileinstaller:1.4.0`

### AndroidX SavedState — 1.5.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/savedstate#1.5.0
- Artifacts：
  - `androidx.savedstate:savedstate-android:1.5.0`
  - `androidx.savedstate:savedstate-compose-android:1.5.0`
  - `androidx.savedstate:savedstate-compose:1.5.0`
  - `androidx.savedstate:savedstate-ktx:1.5.0`
  - `androidx.savedstate:savedstate:1.5.0`

### AndroidX Startup Runtime — 1.1.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/startup#1.1.1
- Artifacts：
  - `androidx.startup:startup-runtime:1.1.1`

### AndroidX Tracing — 1.2.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/tracing#1.2.0
- Artifacts：
  - `androidx.tracing:tracing:1.2.0`

### AndroidX VersionedParcelable — 1.1.1（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx
- Artifacts：
  - `androidx.versionedparcelable:versionedparcelable:1.1.1`

### AndroidX ViewPager — 1.0.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx
- Artifacts：
  - `androidx.viewpager:viewpager:1.0.0`

### AndroidX Window — 1.5.0（已核实）

- 许可：Apache License 2.0
- 项目：https://developer.android.com/jetpack/androidx/releases/window#1.5.0
- Artifacts：
  - `androidx.window:window-core-android:1.5.0`
  - `androidx.window:window-core:1.5.0`
  - `androidx.window:window:1.5.0`

### Jackson Core — 2.20.1（已核实）

- 许可：Apache License 2.0（内含 FastDoubleParser MIT、fast_double_parser Boost Software License 1.0 及第三方声明）
- 项目：https://github.com/FasterXML/jackson-core
- Artifacts：
  - `com.fasterxml.jackson.core:jackson-core:2.20.1`

### Google Play services — 多版本（见 artifacts）（已核实（非开源））

- 许可：Android Software Development Kit License（专有，非开源；内含第三方开源声明）
- 项目：https://developers.google.com/android/guides/overview
- Artifacts：
  - `com.google.android.gms:play-services-auth-api-phone:18.0.2`
  - `com.google.android.gms:play-services-auth-base:18.0.10`
  - `com.google.android.gms:play-services-auth:22.0.0`
  - `com.google.android.gms:play-services-base:18.5.0`
  - `com.google.android.gms:play-services-basement:18.9.0`
  - `com.google.android.gms:play-services-fido:20.0.1`
  - `com.google.android.gms:play-services-tasks:18.2.0`

### Guava ListenableFuture — 1.0（已核实）

- 许可：Apache License 2.0
- 项目：https://github.com/google/guava
- Artifacts：
  - `com.google.guava:listenablefuture:1.0`

### Jakarta Mail for Android — 1.6.7（已核实）

- 许可：Eclipse Public License 2.0 OR GNU GPL 2.0 with Classpath Exception
- 项目：https://projects.eclipse.org/projects/ee4j.mail
- Artifacts：
  - `com.sun.mail:android-mail:1.6.7`

### Jakarta Activation for Android — 1.6.7（已核实）

- 许可：Eclipse Distribution License v1.0 (BSD-3-Clause)
- 项目：https://github.com/jakartaee/mail-api/tree/1.6.7/android/activation
- Artifacts：
  - `com.sun.mail:android-activation:1.6.7`

### COUI-Kit — 17.0.2（待核实）

- 许可：Mozilla Public License 2.0（仅 COUI 自有源码）；内置 ColorOS 系统图像/矢量授权未明，不适用 MPL-2.0
- 项目：https://github.com/ItosEO/COUI-Kit/tree/v17.0.2
- Artifacts：
  - `io.github.itoseo:coui:17.0.2`

### JetBrains Java Annotations — 23.0.0（已核实）

- 许可：Apache License 2.0
- 项目：https://github.com/JetBrains/java-annotations
- Artifacts：
  - `org.jetbrains:annotations:23.0.0`

### Kotlin Stdlib — 2.4.20（已核实）

- 许可：Apache License 2.0（含 GWT/Guava Apache 2.0、ThreeTenBP BSD-3-Clause、Boost Software License 1.0 第三方部分）
- 项目：https://github.com/JetBrains/kotlin/tree/v2.4.20
- Artifacts：
  - `org.jetbrains.kotlin:kotlin-stdlib:2.4.20`

### kotlinx.coroutines — 1.9.0（已核实）

- 许可：Apache License 2.0
- 项目：https://github.com/Kotlin/kotlinx.coroutines
- Artifacts：
  - `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0`
  - `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0`
  - `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0`
  - `org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0`

### kotlinx.serialization — 1.7.3（已核实）

- 许可：Apache License 2.0
- 项目：https://github.com/Kotlin/kotlinx.serialization
- Artifacts：
  - `org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.7.3`
  - `org.jetbrains.kotlinx:kotlinx-serialization-core:1.7.3`

### jsoup — 1.18.3（已核实）

- 许可：MIT License
- 项目：https://jsoup.org/
- Artifacts：
  - `org.jsoup:jsoup:1.18.3`

### JSpecify — 1.0.0（已核实）

- 许可：Apache License 2.0
- 项目：https://jspecify.org/
- Artifacts：
  - `org.jspecify:jspecify:1.0.0`
