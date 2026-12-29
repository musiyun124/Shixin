# AndroidX AAR 内嵌许可与版权归属说明

- 适用范围：`index.json` 中全部 AndroidX 组件（33 个组件）所解析的 45 个 AAR 文件。
- 许可原文：同目录 `LICENSE.txt`（10,175 字节，SHA-256 `809fa1ed21450f59827d1e9aec720bbc4b687434fa22283c6cb5dd82a47ab9c0`）逐字节取自 release159 实际解析的 AndroidX AAR 内嵌文件 `META-INF/androidx/<组件路径>/LICENSE.txt`。经核对，上述 45 个 AAR 的内嵌许可文件内容完全相同；它是不含 Apache 官方模板附录的 AOSP 版 Apache License 2.0 正文。官方通用 `Apache-2.0.txt` 的附录仅为填写模板，不能替代这里的实际内嵌原文。

## 上游版权归属与精确来源

- 版权归 **The Android Open Source Project（AOSP）及相应 AndroidX 贡献者**所有；具体版权年份、作者与文件头以各版本 AAR 对应的 AOSP/AndroidX 源码文件及提交记录为准，本说明不臆造年份。
- 精确来源：release159 解析的每个 AndroidX AAR 内 `META-INF/androidx/.../LICENSE.txt`（组件坐标与版本逐条列于 `index.json` 的 `artifacts`），对应上游 AndroidX 源码仓库 `https://android.googlesource.com/platform/frameworks/support/`，各组件版本发布说明见索引中的 `projectUrl`（`https://developer.android.com/jetpack/androidx/...`）。
- 本文件与 `LICENSE.txt` 为所有 AndroidX 组件共用；不修改 AAR 内嵌许可原文。
