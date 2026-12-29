# com.sun.mail:android-activation:1.6.7 许可与来源说明

- 组件：`com.sun.mail:android-activation:1.6.7`（Jakarta Activation fork for Android）。
- 许可：**Eclipse Distribution License v1.0（SPDX: `BSD-3-Clause`）**。完整许可原文见同目录 `EDL-1.0.txt`，取自 Eclipse Foundation 官方纯文本 `https://www.eclipse.org/org/documents/edl-v10/EDL-1.0.txt`，未修改。
- 版权归属：POM 文件头载明 `Copyright (c) 1997, 2021 Oracle and/or its affiliates. All rights reserved.`；源码文件头如 `DataHandler.java` 载明 `Copyright (c) 1997, 2018 Oracle and/or its affiliates. All rights reserved.`。具体各文件版权与作者以对应上游源码文件头及仓库提交记录为准。

## 精确版本来源

- 上游版本标签 `1.6.7` 的 Android Activation 目录：
  `https://github.com/jakartaee/mail-api/tree/1.6.7/android/activation`
- POM 原文（文件头明确 EDL v1.0 / `SPDX-License-Identifier: BSD-3-Clause`）：
  `https://github.com/jakartaee/mail-api/blob/1.6.7/android/activation/pom.xml`
  （Maven Central 同版本 POM：`https://repo1.maven.org/maven2/com/sun/mail/android-activation/1.6.7/android-activation-1.6.7.pom`）
- 源码文件头示例（同样声明 EDL v1.0 / `SPDX-License-Identifier: BSD-3-Clause`）：
  `https://github.com/jakartaee/mail-api/blob/1.6.7/android/activation/src/main/java/javax/activation/DataHandler.java`

## 与 android-mail 许可的区别

`android-activation-1.6.7.jar` 与 `android-mail-1.6.7.jar` 都内嵌字节相同的 `META-INF/NOTICE.md` 与 `META-INF/LICENSE.md`，其内容标题为 “Notices for Jakarta Mail”，声明 Jakarta Mail 使用 `EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0`。该共享 NOTICE 不能覆盖 `android-activation` 自身 POM 文件头与源码文件头的明确声明；因此本组件按 **EDL v1.0 / BSD-3-Clause** 单独列出，`android-mail` 仍按 EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0 单独列出。
