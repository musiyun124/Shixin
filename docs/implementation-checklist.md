# 实施检查清单：关于页更新与第三方许可

本文记录本轮功能实施的统一状态（关于页手动检查更新、第三方许可离线入口及 CI 接入）。未标注日期的条目均以当前工作树静态审查为准，不代表已完成编译、云端或真机验证；整体维持**待验收**状态。

## 已实施（静态改动，待验收）

### 关于页与简介

- [x] 关于页简介修正为通用描述（“简洁专注的多账户邮件客户端”），不再将支持的邮箱服务写成仅限少数几家。
- [x] 关于页新增「更新」分组的手动「检查更新」入口，以及「第三方组件与许可」离线入口。
- [x] 更新只由用户主动点击触发：不后台检查、不自动下载、不静默安装；当前开发版高于正式版时显示“未发现比当前版本更新的正式版”，旧 Release 缺少 `update.json` 时优先提示“该发布版本暂未提供应用内更新信息”，不读取低版本 APK 降级。
- [x] 更新传输与下载边界：仅访问有限 HTTPS 官方地址并校验重定向/大小/超时；下载过程显示进度并支持取消；文件写入应用私有缓存目录。
- [x] 更新包校验：核对 SHA-256、包名、版本码/版本名、minSdk/ABI，签名信息与当前应用平台比对，拒绝 debuggable 或调试签名包；安装前再次校验。
- [x] 安装流程：首次需由用户前往系统设置允许“拾信”安装未知应用，返回后再次点击「安装」才会打开系统安装器，不自动拉起。

### 第三方许可与 CI

- [x] 应用内「设置 → 关于 → 第三方组件与许可」离线阅读入口：读取 `assets/third_party/index.json` 及随包许可/声明文档，当前索引覆盖 45 个组件、117 个 artifact 坐标、107 篇文档引用。
- [x] COUI-Kit 内置部分 ColorOS 系统图像/矢量授权未明，索引中标记为「待核实」，不构成“已完全合规”或“保证防侵权”的声明；公开发布前需处理相关资源授权或替换。
- [x] `.github/workflows/apk.yml`：为 `apk` job 设置 `PYTHONDONTWRITEBYTECODE: "1"`；新增独立 step `Run lightweight Python tool regressions`，运行 `tools/test_update_manifest.py`（17 项）、`tools/test_verify_third_party.py`（15 项）与真实 `app/src/main/assets` 静态检查，日志写入 `evaluation/tool-tests.log`，不混入原有 `evaluation/checker-tests.log`（仍仅运行 `test_shrink_checker.py` 的 16 项）。
- [x] `.github/workflows/apk.yml`：新增构建后独立 step `Verify third-party license index and packaged assets`，日志写入 `evaluation/third-party-check.log`；Debug 仅做真实 assets 静态检查，不要求 `evaluation/release-dependencies.txt`；Release 在既有 `evaluation/release-dependencies.txt` 生成后执行 `verify-third-party.py --dependencies evaluation/release-dependencies.txt` 核对当前依赖树，不引用 `.tools/release159`。
- [x] `.github/workflows/apk.yml`：新增 inline Python 检查实际构建 APK 中 `assets/third_party/index.json`、索引引用的全部文档和 `assets/third_party/` 随包文件的存在性与 SHA-256 一致性；无实际 APK 时失败而不是跳过。新日志已加入 Release 证据 artifact 上传列表。
- [x] `.github/workflows/shrink-evaluation.yml`：为 `evaluate` job 设置 `PYTHONDONTWRITEBYTECODE: "1"`；新增独立轻量回归 step 与日志 `evaluation/tool-tests.log`；在构建后新增独立第三方许可与包内资产核查 step（日志 `evaluation/third-party-check.log`），使用本工作流生成的 `evaluation/release-dependencies.txt` 并检查 `evaluation/baseline.apk` 与 `evaluation/shrunk-unsigned.apk` 两个实际 APK。
- [x] `.github/workflows/shrink-evaluation.yml`：原有 `evaluation/checker-tests.log` 仍只运行 `test_shrink_checker.py` 的 16 项，不混入新增工具测试。
- [x] 未修改隔离 `sign` job 的信任边界、checkout、项目脚本调用或签名材料；未新增 tag、GitHub Release 或自动发布步骤。
- [x] `tools/check-shrink-evaluation.py` 未改动，原有 `licenses/coui-load-older/` 的 3 文件计数逻辑保持不变。
- [x] `docs/app-updates.md`：明确未发现更新时的精确提示与旧 Release 无 `update.json` 的优先提示，不读取低版本 APK 降级；明确 `tools/make-update-manifest.py` 保持未来明确发布前人工运行，CI 不自动生成/上传 `update.json`；补充 CI 轻量回归与包内资产核查说明。

## 测试与静态核查

- [x] Python 工具回归实际通过：`PYTHONDONTWRITEBYTECODE=1 python3 tools/test_update_manifest.py -v` 17 项，`PYTHONDONTWRITEBYTECODE=1 python3 tools/test_verify_third_party.py -v` 15 项，合计 32 项。
- [x] `tools/make-update-manifest.py` 兼容新版 `aapt2` 的 `minSdkVersion:'31'` 与旧版 `sdkVersion:'31'`，两字段必须且只能出现其一，同时出现或新版字段值不为 `31` 均拒绝；对应 4 项回归已加入。
- [x] 使用真实旧 release159 已签 APK 静态生成 `update.json` 验证通过：`versionCode=179`、`versionName=0.6.159`、`apkBytes=6163965`、`sha256=3cb7757f0a5acba682070cd520a11c9f08028fb685e89a23ad584e2c02dccbed` 与 APK 文件大小及 `.sha256` 一致，输出 `.tools/release159/update-manifest-tool-check.json`；该检查仅针对旧 release159 APK 的清单生成，不是本轮 APK 构建、包内资产核查或真机验证。
- [x] 真实 assets 静态校验实际通过：`PYTHONDONTWRITEBYTECODE=1 python3 tools/verify-third-party.py --assets-root app/src/main/assets`，输出 `components=45 artifacts=117 documents=107 indexBytes=37144 maxDocumentBytes=370090`。
- [x] 工作流 YAML 已通过 `actionlint` 静态检查。
- [x] 新增 Kotlin JUnit 测试已编写但**尚未运行**，共 4 组 80 项：`UpdatePolicyTest.kt`（38 项）、`UpdateTransportPolicyTest.kt`（16 项）、`ThirdPartyLicensePolicyTest.kt`（20 项）、`AppUpdateUiStateTest.kt`（6 项）。
- [x] 未在本机运行 Gradle，未生成或检查本轮真实 APK；新增包内资产 inline 检查尚未针对真实 APK 执行（上述旧 release159 APK 仅用于清单生成静态验证，不改变此项）。

## 尚未验证

- [ ] 尚未执行 Kotlin/JVM 编译、Gradle 测试或 APK 打包；新增 4 组 80 项 JUnit 测试尚未运行。
- [ ] 尚未提交改动，未启动 GitHub Actions；上述两个 workflow 的云端实际运行结果未验证。
- [ ] 尚未在真机验证应用内检查更新、下载/取消/校验/安装流程、未知应用安装权限跳转及第三方许可页面。
- [ ] 尚未在真实 Release 构建上验证 `assets/third_party` 随包存在性与哈希核查。
- [ ] 尚未人工生成或上传 `update.json`，未创建 tag 或 GitHub Release。
