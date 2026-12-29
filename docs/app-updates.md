# 拾信「关于 → 检查更新」规则与发布元数据

本文档说明拾信应用内检查更新的安全边界、发布资产格式，以及生成 `update.json` 的工具。实现只做**用户主动点击后的检查、下载与校验**，不自动下载、不自动安装、不自动发布。

## 适用范围与版本比较

- 只有 GitHub 正式 Release 参与更新：固定仓库 `musiyun124/Shixin`，固定 API `https://api.github.com/repos/musiyun124/Shixin/releases/latest`，发布页固定为 `https://github.com/musiyun124/Shixin/releases` 及其对应标签页。
- 拒绝 `draft` 与 `prerelease`；标签只允许正式数字点版本（可带一个可选前缀 `v`，例如 `v0.6.160` 或 `0.6.160`），拒绝预发布后缀、构建元数据、前导零等。
- **尚未发布的构建不参与更新**：当前开发构建的 `versionCode` / `versionName` 高于最新正式发布时，界面显示“未发现比当前版本更新的正式版”，不会读取低版本 APK 进行降级安装。
- 只有清单 `versionCode` 高于当前版本才提供更新；等于或低于当前版本返回 `Current`。清单 `versionCode` 与 `versionName` 的先后关系必须与当前版本一致，出现“版本名更低但版本码更高”等矛盾时按失败处理（fail closed）。
- 旧发布没有附带 `update.json` 时，不把该发布伪称为最新版本，**不能应用内更新**：优先提示“该发布版本暂未提供应用内更新信息”，并引导用户前往 GitHub 发布页查看，不会读取低版本 APK 降级。首次实施时最新正式 Release 同样没有 `update.json`，因此只会出现该提示，不会在应用内下载或安装。
- **首次实施说明**：此前已经发布的旧版本没有 `update.json`。下一次**明确发布**新版本时，需要在发布前由人工运行 `tools/make-update-manifest.py` 生成 `update.json`，再随已签 APK 一起作为同一 Release 的资产上传；CI 不会自动运行该工具、生成 `update.json`、创建标签或 Release，也不会自动上传发布资产。本次改动不修改现有签名工作流、不创建标签、不创建 Release，也不会自动发布任何内容。

## Release 元数据契约

### Release JSON（GitHub API）

`UpdatePolicy.parseRelease` 严格校验：

- `draft == false`、`prerelease == false`（必须为布尔值）。
- `tag_name` 为正式数字点版本（`v` 可选）；`html_url` 必须精确等于
  `https://github.com/musiyun124/Shixin/releases/tag/<tag>`。
- `body` 为字符串或 `null`（缺失时按空说明处理）。
- `assets` 必须为数组；每个资产必须有字符串 `name`、字符串 `browser_download_url`、整数 `size`。资产名只允许安全字符 `[A-Za-z0-9][A-Za-z0-9._-]{0,127}`，重复资产名直接拒绝。
- 每个资产下载地址必须精确为
  `https://github.com/musiyun124/Shixin/releases/download/<tag>/<name>`，拒绝 HTTP、跨仓库/跨标签、用户信息、端口、query、fragment、路径穿越、百分号编码等。
- `manifestUrl` 只来自官方资产列表中名为 `update.json` 的资产；缺失时为 `null`（由服务提示用户前往发布页），不会当作“最新版本”。

### `update.json`（`schemaVersion = 1`）

清单只能包含以下 8 个字段，缺失或出现未知字段（包括任何自定义下载 URL 字段）都会被拒绝：

| 字段 | 要求 |
| --- | --- |
| `schemaVersion` | 整数 `1`（不接受字符串或浮点） |
| `versionCode` | 正整数（严格整数，不接受字符串/浮点/科学计数法，Long 范围内） |
| `versionName` | 正式数字点版本，必须等于 Release 标签去掉可选 `v` 前缀后的值 |
| `minSdk` | 整数 `31` |
| `abi` | 字符串 `arm64-v8a` |
| `apkName` | 安全资产文件名，必须以 `.apk` 结尾，且在 Release 资产列表中唯一匹配 |
| `apkBytes` | 正整数，不得超过 `150 MiB`（157286400），且必须与匹配资产 `size` 一致 |
| `sha256` | 64 位小写十六进制 SHA-256 |

APK 下载地址**不从清单读取**：由 `apkName` 在官方 Release 资产列表中唯一匹配得到，并再次校验为
`https://github.com/musiyun124/Shixin/releases/download/<tag>/<apkName>`。`AppUpdate.releaseUrl` 取已校验的官方发布标签页地址。下载阶段的重定向允许列表由更新服务另行校验，本策略只接受精确的官方下载 URL。

## 生成 `update.json`

工具：`tools/make-update-manifest.py`（仅使用 Python 标准库，不需要签名密钥）。

它只从**给定的已签 APK 文件**和 `aapt2 dump badging` 读取包信息，不读取 Gradle 版本，也不接受手写包名/版本参数：

- 校验包名必须为 `app.shixin.mail`；
- 拒绝可调试 APK（`application-debuggable`）；
- 校验 `minSdk` 为 `31`，ABI 只能且必须为 `arm64-v8a`；兼容新版 `aapt2` 输出的 `minSdkVersion:'31'` 与旧版 `sdkVersion:'31'`，两者必须且只能出现其一（同时出现即使值相同也拒绝）；
- 校验版本号为严格正整数、版本名为正式数字点版本；
- 字节数和 SHA-256 直接从 APK 文件流式计算，超过 150 MiB 拒绝；
- APK 文件名必须为安全资产名并以 `.apk` 结尾（该文件名即 `apkName`）；
- 可选 `--tag` 用于校验发布标签与 APK `versionName` 一致（`v` 可选）；
- 先在输出目录写临时文件并 `fsync`，再原子替换目标文件；失败时不会留下半成品，也不会改动已有输出或 APK。

用法：

```bash
python3 tools/make-update-manifest.py \
  --apk /path/to/shixin-0.6.160-arm64-v8a-release.apk \
  --aapt2 /path/to/aapt2 \
  --output /path/to/update.json \
  --tag v0.6.160
```

参数：

- `--apk`（必填）：已签 Release APK 路径，文件名会成为 `apkName`。
- `--aapt2`（必填）：`aapt2` 可执行文件路径或命令名。
- `--output`（必填）：输出的 `update.json` 路径。
- `--tag`（可选）：GitHub Release 标签；给出时必须是正式数字点版本且与 APK `versionName` 匹配。

输出示例：

```json
{
  "schemaVersion": 1,
  "versionCode": 180,
  "versionName": "0.6.160",
  "minSdk": 31,
  "abi": "arm64-v8a",
  "apkName": "shixin-0.6.160-arm64-v8a-release.apk",
  "apkBytes": 12345678,
  "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
}
```

下一次正式发布时，将生成的 `update.json` 与对应已签 APK 一起作为同一 Release 的资产上传，并保持资产文件名与 `apkName` 完全一致。现有签名工作流不在本工具中修改；`tools/make-update-manifest.py` 保持发布前人工运行，CI 不会自动生成或上传 `update.json`。

轻量回归测试（可选）：

```bash
python3 tools/test_update_manifest.py -v
```

## 测试

- Kotlin 测试已编写但尚未运行：`UpdatePolicyTest.kt`（38 项）、`UpdateTransportPolicyTest.kt`（16 项）、`ThirdPartyLicensePolicyTest.kt`（20 项）与 `AppUpdateUiStateTest.kt`（6 项），共 4 组 80 项，覆盖 Release 解析、清单字段严格类型与边界、版本矛盾与不降级、重复/跨仓库/非信任 URL、资产唯一匹配与 `trustedDownloadUrl`、有限 HTTPS 与重定向/超时/取消、第三方许可索引与离线文档校验、更新界面状态等。
- Python 工具回归：`tools/test_update_manifest.py`（17 项）与 `tools/test_verify_third_party.py`（15 项）共 32 项已在本地实际通过；前者使用伪 `aapt2` 校验成功路径、调试包/错误包名/ABI/minSdk/版本拒绝、标签绑定、大小上限、原子输出与失败不改动已有输出，并覆盖新版 `minSdkVersion` 与旧版 `sdkVersion` 字段兼容、两字段同时出现拒绝及新版字段错误值拒绝。工作流 YAML 已通过 `actionlint` 静态检查。
- CI 轻量回归：`.github/workflows/apk.yml` 与 `.github/workflows/shrink-evaluation.yml` 使用独立 step（环境变量 `PYTHONDONTWRITEBYTECODE=1`）运行 `tools/test_update_manifest.py`（17 项）、`tools/test_verify_third_party.py`（15 项）与 `tools/verify-third-party.py --assets-root app/src/main/assets` 真实 assets 静态核查，日志写入 `evaluation/tool-tests.log`，不混入原有 `evaluation/checker-tests.log`（仍只运行 16 项 Shrink checker 测试）。CI 不含 `.tools/release159`，`test_verify_third_party.py` 中依赖证据用例按设计跳过；Release 精确依赖覆盖由独立 step 在 `evaluation/release-dependencies.txt` 生成后运行 `verify-third-party.py --dependencies evaluation/release-dependencies.txt` 强制核对当前依赖树。Debug 不生成依赖报告，仅检查真实 assets。
- APK 包内核查：两个工作流在构建后以独立 inline Python step 校验实际 APK 中 `assets/third_party/index.json`、索引引用的全部文档以及 `assets/third_party/` 下文件的存在性和 SHA-256 与仓库一致；无实际 APK 时检查失败而不是跳过。该检查不修改 `tools/check-shrink-evaluation.py` 原有的 3 个 `licenses/coui-load-older/` 文件计数逻辑。
- 按项目约定，本子任务不执行 Kotlin/JVM 编译或 Gradle 测试；Kotlin 测试需在云端 GitHub Actions 中运行。
