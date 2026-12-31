# Jackson Core 2.23.1 内嵌代码许可与来源

`com.fasterxml.jackson.core:jackson-core:2.23.1` 的 POM 声明 **Apache License 2.0**。下列第三方说明区分 Jackson 发布包中的原文、内嵌库自身的原文，以及源码指向的补充归属。SHA-256 均列前 16 位。

- Maven Central：`https://repo.maven.apache.org/maven2/com/fasterxml/jackson/core/jackson-core/2.23.1/`。`jackson-core-2.23.1.jar`（`1c12e69c46a89eef`）、`jackson-core-2.23.1-sources.jar`（`fa4e5123c85cc949`）、`jackson-core-2.23.1.pom`（`a704e608b228628a`）。
- 标签 `jackson-core-2.23.1`，提交 `bbf2184c3016bb0bbd8cf718ce7d935a42a9a776`：`https://github.com/FasterXML/jackson-core/tree/jackson-core-2.23.1/src/main/resources/META-INF`。

## Jackson JAR 内的原文

| JAR 中的 `META-INF/` 条目 | 随包文件 | 字节 | SHA-256 前 16 位 |
| --- | --- | ---: | --- |
| `LICENSE` | `third_party/licenses/Apache-2.0.txt` | 11358 | `cfc7749b96f63bd3` |
| `NOTICE` | `NOTICE.txt` | 1616 | `e6aef1c0f4cf5b0f` |
| `FastDoubleParser-LICENSE` | `FastDoubleParser-LICENSE.txt` | 3228 | `59067508e44346bf` |
| `FastDoubleParser-ThirdParty-LICENSE` | `FastDoubleParser-ThirdParty-LICENSE.txt` | 4578 | `dbc36f9422a40d58` |
| `Schubfach-LICENSE` | `Schubfach-LICENSE.txt` | 1064 | `12d39a6615219d73` |

以上原文逐字节收录。源码包和仓库资源中的 `jackson-core-LICENSE`、`jackson-core-NOTICE` 对应发布 JAR 的 `LICENSE`、`NOTICE`。

## FastDoubleParser 与第三方部分

Jackson 标签下的 `pom.xml` 指定 `ch.randelshofer:fastdoubleparser:2.0.1`，发布 JAR 将其部分代码打包在内部命名空间。`FastDoubleParser-NOTICE.txt`（`aa057961a9ac52f1`）和 `thirdparty-LICENSE.txt`（`6e0e5b6e6389568c`）是 **FastDoubleParser 2.0.1 自身** JAR 的 `META-INF/NOTICE` 和 `META-INF/thirdparty-LICENSE`，并非 Jackson 2.23.1 JAR 内同名文件。

- `https://repo.maven.apache.org/maven2/ch/randelshofer/fastdoubleparser/2.0.1/`
- `https://github.com/wrandelshofer/FastDoubleParser/tree/v2.0.1`

**FastDoubleParser（MIT）**：Jackson 的 NOTICE 载明 Werner Randelshofer 2023 年版权，内嵌的 `FastDoubleParser-LICENSE` 则含 2024 年 MIT 全文及第三方说明。两者按原文保留。`FastDoubleParser-Pinned-LICENSE.txt`（`5f7260e2124be5a5`）是说明中链接的 2023 年版：
`https://github.com/wrandelshofer/FastDoubleParser/blob/522be16e145f43308c43b23094e31d5efcaa580e/LICENSE`

**fast_double_parser（Boost Software License 1.0）**：原文为 `Copyright (c) Daniel Lemire`，第三方说明另标注 2022 年。Jackson 的 `FastDoubleParser-ThirdParty-LICENSE` 已含全文，另保留上游 `LICENSE.BSL` 原件 `FastDoubleParser-BSL-1.0.txt`（`c343ed99bee51b85`）：
`https://github.com/lemire/fast_double_parser/blob/07d9189a8fb815fe800cb15ca022e7a07093236e/LICENSE.BSL`

**fast_float（MIT）**：`Copyright (c) 2021 The fast_float authors`。`FastDoubleParser-LICENSE` 与 `FastDoubleParser-ThirdParty-LICENSE` 分别引用 `cc1e01e9`、`35d52319` 两次提交的 `LICENSE-MIT`，两份上游原件相同（`e562f3f974ced7e6`）。随 Jackson 收录的 MIT 正文与其分行不同，文字一致。

**bigint（BSD-2-Clause）**：FastDoubleParser 声明只使用可按两条款 BSD 许可的部分。第三方说明标注 `Copyright 2020 Tim Buktu`，随附许可正文标注 `Copyright 2022 Tim Buktu`，原文均保留。

## Schubfach 与移植代码

`Schubfach-LICENSE.txt` 是 Jackson 随附的 MIT 许可，`Copyright 2018-2020 Raffaello Giulietti`。Jackson 源码 `io/schubfach/MathUtils.java` 还将 `multiplyHigh` 标明为从 jsoniter-scala 的 `JsonWriter.scala` 移植。按该注释指向的提交补充 `jsoniter-scala-LICENSE.txt`（MIT，`e7e7ed3b0ac219f4`），不是 Jackson JAR 内嵌的许可文件。

- `https://github.com/FasterXML/jackson-core/blob/jackson-core-2.23.1/src/main/java/com/fasterxml/jackson/core/io/schubfach/MathUtils.java#L188`
- `https://github.com/plokhotnyuk/jsoniter-scala/blob/c70a293ac802dc2eb44165471d76d7df2d4657b6/LICENSE`
