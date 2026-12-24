# 拾信 Release 构建、签名、校验与交付规范

本文件是拾信完整 Release 构建技术规范的唯一事实来源。`README.md` 只保留构建入口，`HANDOFF.md` 只记录历史发布结果，Eta 持久记忆只保留安全约束和本文件入口。除用户明确要求外，不得根据历史记忆猜命令；以本文件、`app/build.gradle.kts`、`check-mail.sh` 和实际脚本为准。

## 1. 环境与路径

- 真实工作区：`/workspace/Shixin`（项目根目录）。
- 工具链固定在 Git 忽略目录 `.tools/`：Gradle 9.6.0、Android SDK 37.1、Build Tools 37.0.0。
- `local.properties` 写 `sdk.dir=/workspace/Shixin/.tools/sdk`。
- 当前 `gradle.properties` 使用 `android.aapt2FromMavenOverride=/workspace/shixin/aapt2`。`/workspace/shixin` 是指向 `/workspace/Shixin` 的符号链接，已随现有环境验证；未确认真实构建受影响前不要修改该值。
- 项目根目录有 `aapt2` 包装脚本（通过 QEMU 运行 x86_64 AAPT2），固定 SDK Build Tools 37.0.0。
- 应用包名：`app.shixin.mail`。最低 Android 12（API 31），target/compile SDK 37（次要版本 1），ARM64。
- 需要 JDK 25、Rust 1.85、LLD、Gradle 9.6.0、Android Gradle Plugin 9.4.1、Kotlin Compose 2.4.20；离线测试还依赖 `check-mail.sh` 引用的本机 Gradle 缓存和工具链。

## 2. 版本号与提交前约束

每次交付 APK 前必须：

1. 递增 `app/build.gradle.kts` 中的 `versionCode` 和 `versionName`。
2. 同步 `README.md` 当前基线说明和 `HANDOFF.md` 本次发布记录。
3. 先运行离线回归；改代码后先由主 Agent 审核 diff 与测试断言，再构建。
4. 不得把 `.signing/`、`.tools/`、`output/`、`local.properties`、APK、真实邮箱数据加入 Git。
5. 未经用户明确要求不创建 Git tag、不发布 GitHub Release、不上传 APK、不推送。

## 3. 离线回归

在项目根目录运行：

```bash
bash check-mail.sh
```

要求退出码 0，无编译错误；新增/修改功能必须补充真实覆盖问题的断言。当前脚本编译纯 Kotlin 逻辑与测试（包括 Contacts、MailTabs、Selection、Move、MailLayout、RenderCache、InboxRows、VerifyCode、AccountFlow、Outbox、Attachment、FileFlow、Google 翻译系列、ReaderTransition、AI Stream/Incremental 等）。该脚本不访问真实邮箱，也不能替代 Android ART 冒烟或真机验证。

## 4. 正式 Release 构建

在项目根目录运行：

```bash
.tools/gradle-9.6.0/bin/gradle --offline --max-workers=4 \
  -PshixinDeviceApk=true :app:assembleRelease
```

- 构建提速配置：Gradle daemon 默认启用（不再使用 `--no-daemon`，后续构建复用同一 daemon 省去 JVM 与配置冷启动）；`gradle.properties` 已启用 build cache 与 configuration cache（`org.gradle.caching=true`、`org.gradle.configuration-cache=true`，并设 `org.gradle.configuration-cache.problems=warn`，遇不兼容的构建逻辑只告警并回退、不让构建失败）；`--max-workers=4` 适配本机 8 核，兼顾并行与内存；需要查看各任务耗时时追加 `--profile`（报告写入 `build/reports/profile/`）。
- 仅在缺少 Gradle 缓存依赖时去掉 `--offline`，先确认网络与依赖来源。
- 必须到 `assembleRelease` 成功，且包含 `lintVitalRelease`；不要用跳过 Lint 的结果冒充正式发布验证。
- 产出未签名包：`app/build/outputs/apk/release/app-release-unsigned.apk`。
- `build.sh` 是旧的手机本地 Debug/开发测试构建脚本（输出 `output/Shixin-debug.apk`），不属于正式 Release 交付流程；`SHIXIN_OFFLINE_DEVICE=1` 只用于开发测试，不得用于正式发布。
- `release.sh` 是旧归档流程，依赖 `.last-release` 并调用 Debug 构建，不代表当前新签名 Release 流程。
- `verify.sh` 只校验旧 Debug 输出，不可替代本文第 6 节的 Release 校验。

## 5. Release 签名

使用 Build Tools 的 `apksigner.jar`，私钥和密码文件均位于本机 Git 忽略目录：

- keystore：`.signing/shixin-release.jks`
- alias：`shixin-release`
- 密码文件：`.signing/apksigner-passwords.txt`（两行同密码，分别供 `--ks-pass` 和 `--key-pass`）
- 签名工具：`.tools/sdk/build-tools/37.0.0/lib/apksigner.jar`

命令模板（通过文件读取密码，禁止在命令行、日志、文档或聊天中输出密码内容）：

```bash
java -Xmx384m -jar .tools/sdk/build-tools/37.0.0/lib/apksigner.jar sign \
  --ks .signing/shixin-release.jks \
  --ks-key-alias shixin-release \
  --ks-pass file:.signing/apksigner-passwords.txt \
  --key-pass file:.signing/apksigner-passwords.txt \
  --v4-signing-enabled false \
  --out <临时签名APK> \
  app/build/outputs/apk/release/app-release-unsigned.apk < /dev/null
```

必须继续使用该新签名密钥；旧签名不同，不能覆盖旧证书安装。密钥和密码文件禁止提交、公开或输出；换环境前必须安全备份。

## 6. 签名、完整性与对齐校验

签名后逐项校验：

```bash
java -jar .tools/sdk/build-tools/37.0.0/lib/apksigner.jar verify --verbose --print-certs <apk>
```

要求：

- v3 签名通过（v1/v2/v4 为 false，v3 为 true）；
- 证书 SHA-256 必须完全等于：
  `8c4b563153ba9c0dc882ad3147067241127c475e3c63aca9959c75943c3dc417`
- 证书 SHA-1：
  `6C:7D:49:FB:30:5D:F3:1C:01:DC:D0:16:55:AE:97:AE:F9:E8:E5:49`

对齐与完整性：

```bash
# 用 QEMU 运行 Build Tools 的 x86_64 zipalign（按项目实际路径调用）
qemu-x86_64 /usr/x86_64-linux-gnu/lib/ld-linux-x86-64.so.2 \
  --library-path "$PWD/.tools/sdk/build-tools/37.0.0/lib64:/usr/x86_64-linux-gnu/lib" \
  "$PWD/.tools/sdk/build-tools/37.0.0/zipalign" -c -P 16 4 <apk>

unzip -tq <apk>
unzip -Z1 <apk> | grep -Fx 'lib/arm64-v8a/libshixin.so'
./aapt2 dump badging <apk> > output/release-badging.txt
sha256sum <apk> > output/release-SHA256SUMS
```

`aapt2 dump badging` 必须确认：

- `package: name='app.shixin.mail'`
- `versionCode` 与 `versionName` 等于本次 `app/build.gradle.kts` 的值
- 不出现 `application-debuggable`

最后记录 APK 的 SHA-256。

## 7. ART 冒烟测试

ART 冒烟用于验证 Android 运行时特有行为（ICU 正则、Nav3/COUI 类加载、D8 后的测试 jar 与签名 APK 配合）。测试只使用合成数据，不访问真实邮箱。按 HANDOFF 接手步骤：用 `javac --release 11` 编译冒烟源码，用 SDK D8 以 `--min-api 31` 打成测试 jar，在 Android 应用私有目录放只读测试 jar 与签名 APK 副本，再以 `app_process /system/bin <测试类>` 运行（`CLASSPATH` 指向测试 jar 和 APK）。

**当前 `app/src/check/` 中实际存在的 Smoke 源码（共 14 个）**：

- 最近固定 10 项（v0.6.90–v0.6.97 交付记录实际执行且全部 exit 0）：
  `ScopeSmoke`、`MailTabsSmoke`、`SelectionSmoke`、`MenuPositionSmoke`、`ReaderSmoke`、`SettingsSmoke`、`VerifyCodeSmoke`、`ProviderSmoke`、`NavSmoke`、`GoogleAndroidSmoke`
- 其他既有补充源码（不在最近固定 10 项中，涉及对应模块时才执行，不能写成最近已通过）：
  `FolderSourceSmoke`、`ImapMoveSmoke`、`MoveSmoke`、`PreviewSmoke`

新交付若改变上述固定集合，必须在 `HANDOFF.md` 写明实际执行的测试类清单与结果，不得只写“10 项通过”而省略名单。

## 8. 交付同步

1. 复制最终签名 APK 到 `output/Shixin-release.apk`。
2. 复制同一文件到手机共享目录 `/storage/emulated/0/Download/Shixin-release.apk`。
3. 用 `cmp` 和两端 `sha256sum` 复核一致。
4. 同步 `output/release-SHA256SUMS`、`output/release-badging.txt`；如需保留签名校验日志，放 `output/release-*-verify.txt`。
5. 更新 `HANDOFF.md` 本次章节：版本、根因、改动文件、验证命令结果、APK SHA-256、限制/未验证项。
6. 保持 `git diff --check` 通过；不自动安装 APK，不自动推送 GitHub。

## 9. 发布记录事实源

- 当前源码版本号：只看 `app/build.gradle.kts` 与 `HANDOFF.md` 顶部当前状态。
- 当前 APK 与 SHA-256：看 `output/release-SHA256SUMS`、`output/Shixin-release.apk`、`HANDOFF.md`。
- 历史版本与逐版本验证：看 `HANDOFF.md` 的 v0.6.xx 章节；不要把历史命令当成当前事实。
