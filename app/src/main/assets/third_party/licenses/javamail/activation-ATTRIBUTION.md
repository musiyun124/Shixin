# Jakarta Activation for Android 1.6.8 许可与来源

`com.sun.mail:android-activation:1.6.8` 是供 Android 版 Jakarta Mail 使用的 Activation 分支。它的 POM 文件头和源码包中全部 24 个 `.java` 文件及 `javax/activation/package.html` 均声明 **Eclipse Distribution License v1.0**（`SPDX-License-Identifier: BSD-3-Clause`）。

同目录 `EDL-1.0.txt` 是 Eclipse Foundation 的许可原文（1,569 字节，SHA-256 `eef5f93e13632786895283e3dfd415e552b780b0588e62d100c91dd83d5843b3`）：
`https://www.eclipse.org/org/documents/edl-v10/EDL-1.0.txt`

## 版权声明

- `DataHandler.java` 等：`Copyright (c) 1997, 2018 Oracle and/or its affiliates. All rights reserved.`
- `ActivationDataFlavor.java` 等：`Copyright (c) 1997, 2019 Oracle and/or its affiliates. All rights reserved.`
- `android/activation/pom.xml`：`Copyright (c) 1997, 2021 Oracle and/or its affiliates. All rights reserved.`

## 与 Jakarta Mail 的区别

`android-activation` 与 `android-mail` 的 1.6.8 JAR 都带有相同的 `META-INF/LICENSE.md` 和 `META-INF/NOTICE.md`（见同目录 `LICENSE.md`、`NOTICE.md`）。后者标题为 “Notices for Jakarta Mail”。父项目 `com.sun.mail:all:1.6.8` 和两个 JAR 的 `Bundle-License` 均列出 EPL、GPL + Classpath Exception 和 EDL，不能单凭共享元数据把 Mail 的双许可套用到 Activation。

`com.sun.mail:android-mail:1.6.8` 的 POM 文件头和源码包中全部 234 个 `.java` 文件声明 `EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0`，次级许可适用条件见原文。Mail JAR 中的 `doc-files/speclicense.html` 是独立的规范许可，不是 Activation 的代码许可。

## 精确来源

上游标签 `1.6.8`，提交 `f31ae63dd08cebebf3b5066b26f471f9c916b0b2`：

- `https://github.com/jakartaee/mail-api/tree/1.6.8/android/activation`
- `https://github.com/jakartaee/mail-api/blob/1.6.8/android/activation/pom.xml`
- `https://github.com/jakartaee/mail-api/blob/1.6.8/android/activation/src/main/java/javax/activation/DataHandler.java`

Maven Central（下列 SHA-256 为对应文件的前 16 位）：

- `https://repo.maven.apache.org/maven2/com/sun/mail/android-activation/1.6.8/`：`android-activation-1.6.8.pom`（`5170c48a23c44b53`）、`android-activation-1.6.8.jar`（`d52c1844688c890b`）、`android-activation-1.6.8-sources.jar`（`0fb02660786f1545`）。
- `https://repo.maven.apache.org/maven2/com/sun/mail/android-mail/1.6.8/`：`android-mail-1.6.8.pom`（`943d4f968f5cf248`）、`android-mail-1.6.8.jar`（`aac196787ecb4381`）、`android-mail-1.6.8-sources.jar`（`7763e3823802a455`）。
