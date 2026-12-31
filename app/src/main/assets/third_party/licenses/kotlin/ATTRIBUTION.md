# Kotlin Stdlib 2.5.0 许可与第三方归属

`org.jetbrains.kotlin:kotlin-stdlib:2.5.0` 的 POM 声明 **Apache License 2.0**。上游 `license/COPYRIGHT.txt` 载明 `Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.`，各源文件的年份以其文件头为准。`license/LICENSE.txt` 与随包的 `third_party/licenses/Apache-2.0.txt` 字节相同。

- 上游标签：`https://github.com/JetBrains/kotlin/tree/v2.5.0/license`，提交 `9e595e8c8769c928d75875e38cf9daa27f10105e`。
- Maven Central：`https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.5.0/`。`kotlin-stdlib-2.5.0.pom`、`kotlin-stdlib-2.5.0.jar`、`kotlin-stdlib-2.5.0-sources.jar` 的 SHA-256 前 16 位依次为 `973b92508b62cc15`、`6163cdd7e635d01b`、`8e6c2a82c7f25718`。

## JVM 标准库中的第三方代码

以下来源同时参照标签下的 `license/README.md` 与该版本源码包。`commonMain/kotlin/` 对应的示例位于仓库 `libraries/stdlib/src/kotlin/`；`jvmMain/kotlin/` 对应的示例位于 `libraries/stdlib/jvm/src/kotlin/`。

- **GWT，Apache 2.0**：`collections/AbstractList.kt`、`collections/AbstractMap.kt`。上游归属 `(C) 2007-08 Google Inc.`，两个源码文件均标有 `Copyright 2007 Google Inc.`。
- **Guava，Apache 2.0**：`util/UnsignedJVM.kt` 的除法和取余参考 `UnsignedLongs`（`Copyright 2011 The Guava Authors`）；`collections/MapsJVM.kt` 还标明容量计算参考 Guava 的 `Maps.capacity`（`Copyright (C) 2007 The Guava Authors`，`https://github.com/google/guava/blob/v28.2/guava/src/com/google/common/collect/Maps.java#L325`）。
- **ThreeTenBP，BSD-3-Clause**：`time/Instant.kt`，`Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos`。
- **Boost，Boost Software License 1.0**：`util/MathJVM.kt` 中的反双曲函数，`Copyright Eric Ford & Hubert Holin 2001.`

## 随包原文

同目录下列文件均按标签 `v2.5.0` 原字节收录，路径相对于上游 `license/` 目录。

| 上游路径 | 字节 | SHA-256 前 16 位 |
| --- | ---: | --- |
| `COPYRIGHT.txt` | 647 | `8f1a1700adb54906` |
| `README.md` | 22037 | `8151a1cb9279430c` |
| `third_party/gwt_license.txt` | 11358 | `cfc7749b96f63bd3` |
| `third_party/guava_license.txt` | 11358 | `cfc7749b96f63bd3` |
| `third_party/threetenbp_license.txt` | 1520 | `d1bc53b493a3ab38` |
| `third_party/boost_LICENSE.txt` | 1337 | `8d8291caf1cee26d` |

`README.md` 涵盖整个 Kotlin 仓库，并非这份 JVM 库的依赖清单。此版本源码包的源码目录为 `commonMain/` 和 `jvmMain/`，不含 README 中仅列于 JS、Wasm、Native/Wasm 或测试目录的实现。上游 `license/NOTICE.txt` 明确针对 Kotlin Compiler 发行包，不是标准库的 NOTICE。
