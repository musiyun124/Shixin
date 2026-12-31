# AndroidX 许可与版权归属说明

本说明覆盖 `third_party/index.json` 中的 33 个 AndroidX 组件、97 个坐标。按 `artifacts` 所列固定版本从 Google Maven（`https://dl.google.com/dl/android/maven2/`）逐项静态核对。实际依赖范围需由 GitHub Actions 的 `releaseRuntimeClasspath` 解析报告确认。

## Android 运行时变体

- 按 91 份 `.module` 的运行时变体及其余 6 份 POM 选取 57 个 AAR 和 7 个 JAR。
- 33 个 Kotlin Multiplatform 根坐标通过 `available-at` 指向上述制品中的 30 个 `-android` AAR 和 3 个 `-jvm` JAR。根坐标下的 28 个占位 AAR 和 5 个元数据 JAR 不重复计入。例如，Compose Material3 下的 `material3-ripple:1.5.0` 指向 `material3-ripple-android:1.5.0`。

## 共享许可与版权

- 97 份 POM 均声明 Apache License 2.0。选定制品中，45 个 AAR 和 5 个 JAR 的 `META-INF/androidx/<组件路径>/LICENSE.txt` 与同目录 `LICENSE.txt` 逐字节一致；其余 12 个 AAR 和 2 个 JAR 未检出内嵌许可，以各自 POM 为据。
- 共享原文为不含模板附录的 AOSP 版 Apache License 2.0（10,175 字节，SHA-256 `809fa1ed21450f59827d1e9aec720bbc4b687434fa22283c6cb5dd82a47ab9c0`）。根坐标制品及嵌套 JAR 中检出的许可也与此相同，未发现独立 `NOTICE` 文件。
- 版权归 The Android Open Source Project（AOSP）及相应 AndroidX 贡献者所有。作者和年份以对应版本的上游源码及提交记录为准（`https://android.googlesource.com/platform/frameworks/support/`），版本说明见索引中的 `projectUrl`。
