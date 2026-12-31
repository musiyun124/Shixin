# Android NIO 核心库脱糖：独立许可与源码说明

拾信按 [jsoup 1.24.1 的 Android 接入说明](https://jsoup.org/download) 启用 NIO 核心库脱糖。以下两项属于 Android 构建的 `coreLibraryDesugaring` 配置，不是 jsoup 的运行时依赖，也不作为 `releaseRuntimeClasspath` 制品列入索引。材料附在 jsoup 条目下仅为方便查阅；jsoup 本身仍采用 MIT License。这里的 GPLv2 声明针对下述库的适用部分，不是对整个应用的许可声明。

## 1. OpenJDK 子集与适配代码

`com.android.tools:desugar_jdk_libs_nio:2.1.5`

- Google Maven [POM](https://dl.google.com/dl/android/maven2/com/android/tools/desugar_jdk_libs_nio/2.1.5/desugar_jdk_libs_nio-2.1.5.pom) 声明 GNU General Public License, version 2, with the Classpath Exception，并依赖下节的同版本配置。[JAR](https://dl.google.com/dl/android/maven2/com/android/tools/desugar_jdk_libs_nio/2.1.5/desugar_jdk_libs_nio-2.1.5.jar) 仅含类文件，没有内嵌许可文本。JAR SHA-256：`d8044befae095781b9a80bf1faa92edc30382d75d437476784c1bf991598a976`。
- [上游源码](https://github.com/google/desugar_jdk_libs/tree/73170c345e6a762fc6a1f0301bb15218850023ef) · [下载该提交的源码 ZIP](https://github.com/google/desugar_jdk_libs/archive/73170c345e6a762fc6a1f0301bb15218850023ef.zip)。这是准备发布 2.1.5 的提交；`VERSION_JDK11_NIO.txt`、`DEPENDENCIES_JDK11_NIO.txt` 与 `BUILD` 中的 `maven_release_jdk11_nio` 对应上述版本、配置依赖与制品名。
- 同目录 `GPL-2.0-with-Classpath-Exception.txt`、`ADDITIONAL_LICENSE_INFO.txt`、`ASSEMBLY_EXCEPTION.txt` 分别逐字节取自该提交根目录的 `LICENSE`、`ADDITIONAL_LICENSE_INFO`、`ASSEMBLY_EXCEPTION`。Classpath Exception 的适用范围以各源文件声明为准；Assembly Exception 另有指定模块条件，不是通用链接许可。
- `JDK-NOTICES.txt` 摘录了相关源文件的版权及附加声明，包括 JSR-310、Taligent / IBM、JSR-166 和 Android `libcore`。各文件保留原有许可；`libcore` 所列文件采用 Apache License 2.0，全文见 `third_party/licenses/Apache-2.0.txt`。

## 2. D8 配置与转换辅助类

`com.android.tools:desugar_jdk_libs_configuration_nio:2.1.5`

- Google Maven [POM](https://dl.google.com/dl/android/maven2/com/android/tools/desugar_jdk_libs_configuration_nio/2.1.5/desugar_jdk_libs_configuration_nio-2.1.5.pom) 声明 **BSD-3-Clause**。[JAR](https://dl.google.com/dl/android/maven2/com/android/tools/desugar_jdk_libs_configuration_nio/2.1.5/desugar_jdk_libs_configuration_nio-2.1.5.jar) 除规则与 lint 数据外还包含转换辅助类。JAR SHA-256：`7db51661cd07d1fd5cf12769a75ba201910624bb3801c09363dd3cb28e31c51b`。
- `R8-BSD-3-Clause.txt` 逐字节取自该 JAR 根目录 `LICENSE`（Copyright (c) 2016, the R8 project authors.），与 [R8 发布准备提交的 LICENSE](https://r8.googlesource.com/r8/+/c331a820ddae7dea41f41a04375b784486d0f705/LICENSE) 一致。该提交的[规则和辅助类源码](https://r8.googlesource.com/r8/+/c331a820ddae7dea41f41a04375b784486d0f705/src/library_desugar/)中，`jdk11/desugar_jdk_libs_nio.json` 与 JAR 的 `META-INF/desugar/d8/desugar.json` 使用相同的 2.1.5 标识，格式不同。内部标识以 `com.tools.android` 开头，Maven 坐标以 POM 的 `com.android.tools` 为准。

## 再分发与核实范围

Classpath Exception 允许在符合条件时与独立模块链接，不免除适用库本身的再分发义务。若分发的二进制包含受 GPLv2 约束的库代码，应保留许可、版权与免责声明，按第 2 条标明适用的修改和日期，并按第 3 条提供完整对应的机器可读源码（含相应修改及控制编译、安装的脚本等）或采用该条允许的其他方式。通过指定地点提供二进制下载时，可在同一地点提供同等的对应源码下载。再分发 BSD 部分须保留版权、条件和免责声明，并遵守不得擅自用于背书等条款。

这里核对了公开 POM、JAR 和上游版本资料，未从源码重建制品，也未核实哪些代码进入最终 APK 的 DEX。上游链接供获取和核对源码，不是书面源码要约，也不表示已完成特定发布包的对应源码交付。
