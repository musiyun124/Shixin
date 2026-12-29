# org.jetbrains.kotlin:kotlin-stdlib:2.4.20 许可与第三方归属说明

- 组件：`org.jetbrains.kotlin:kotlin-stdlib:2.4.20`。
- JetBrains 自有代码适用 **Apache License 2.0**（`license/COPYRIGHT.txt` 声明 `Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors`，并指向 Apache License 2.0；完整 Apache 2.0 原文见 `third_party/licenses/Apache-2.0.txt`）。
- 上游标签：`v2.4.20`，精确来源前缀 `https://github.com/JetBrains/kotlin/tree/v2.4.20/`。

## 随包保存的上游原文（均按 v2.4.20 原字节复制，未修改）

| 本地文档 | 上游路径 | 许可 / 归属说明 |
| --- | --- | --- |
| `kotlin/COPYRIGHT.txt` | `license/COPYRIGHT.txt` | JetBrains 与 Kotlin 贡献者版权声明（Apache-2.0） |
| `kotlin/README.md` | `license/README.md` | 上游第三方代码路径、许可与来源总说明 |
| `kotlin/gwt_license.txt` | `license/third_party/gwt_license.txt` | Apache License 2.0；`libraries/stdlib/src/kotlin/collections` 等派生自 GWT，`(C) 2007-08 Google Inc.` |
| `kotlin/guava_license.txt` | `license/third_party/guava_license.txt` | Apache License 2.0；`libraries/stdlib/jvm/src/kotlin/util/UnsignedJVM.kt` 等派生自 Guava `UnsignedLongs`，`(C) 2011 The Guava Authors` |
| `kotlin/threetenbp_license.txt` | `license/third_party/threetenbp_license.txt` | 3-clause BSD；`libraries/stdlib/src/kotlin/time` 派生自 ThreeTenBP，`Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos` |
| `kotlin/boost_LICENSE.txt` | `license/third_party/boost_LICENSE.txt` | Boost Software License 1.0；`libraries/stdlib/jvm/src/kotlin/util/MathJVM.kt` 等派生自 boost special math functions，`Copyright Eric Ford & Hubert Holin 2001` |

上述 stdlib 相关第三方归属同时记录在上游 `license/README.md` 的 `libraries/stdlib` 条目中；该 README 覆盖整个 Kotlin 仓库，本组件仅随包收录与 `kotlin-stdlib` 相关的上述四份第三方许可全文。
