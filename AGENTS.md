# 拾信项目 Agent 规范

本文件是 `/workspace/Shixin` 项目中主 Agent 与 Subagent 协作规则的唯一事实来源。完整 Release 构建与签名技术规范见 `BUILD.md`；项目级入口与安全约束见 `MEMORY.md`；用户功能说明见 `README.md`；版本历史与验证记录见 `HANDOFF.md`。

## 1. 启动读取顺序与当前环境加载机制

以下区分“当前环境实际观察行为”和“未来 Eta 版本可能变化的行为”，不要把一次观察扩大成对所有 Eta 版本的保证：

- **根目录 `AGENTS.md`**：在当前 Eta 环境中会以 `<project_guide file="AGENTS.md">` 形式注入到会话上下文；主 Agent 仍应在任务开始时确认注入内容是否为当前版本。未来版本可能调整注入方式，不得假定所有 Eta 版本都必然注入。
- **Eta 宿主持久记忆**（`/data/data/io.github.mangi.eta/files/memory/MEMORY.md`）：在会话启动时注入快照。快照不会在同一会话内自动跟随持久记忆修改而刷新；需要最新内容时按下方“记忆刷新规则”主动 `memory_get`。它不是项目目录下的 `/workspace/Shixin/MEMORY.md`。
- **项目 `/workspace/Shixin/MEMORY.md`**：不会自动注入，主 Agent 必须主动读取；它是项目级入口索引与安全边界，不替代 Eta 持久记忆。
- **`BUILD.md`**：不会自动注入；涉及构建、签名、校验、APK 交付的任务必须主动读取，它是完整 Release 构建技术规范唯一事实来源。
- **`README.md`、`HANDOFF.md`**：不会自动注入；按任务需要主动读取（功能说明读 README，历史发布/根因读 HANDOFF 对应版本章节）。
- **Skills**：Eta 自动提供 Skills 索引（名称、描述、路径等元信息）；Skill 正文不会自动加载，任务匹配某个 Skill 时必须先 `skills_read` 读取正文，并保留实际读取记录后才能声称已加载。

主 Agent 启动读取顺序：

1. 确认当前注入的 `AGENTS.md` 内容；未自动注入时主动读取。
2. 主动读取项目 `MEMORY.md`。
3. 涉及构建、签名、校验、APK 交付时：主动读取 `BUILD.md`。
4. 涉及功能、代码结构、历史根因时：按需读取 `README.md`、`HANDOFF.md` 与对应源码。
5. 按任务类型读取并 `skills_read` 对应 Skill 正文。

Eta 宿主持久记忆与项目 `MEMORY.md` 职责不同：

- Eta 宿主持久记忆：跨对话的项目索引、核心事实、用户协作偏好、安全约束、规范入口；当前值以 `memory_get` 返回为准。
- 项目 `/workspace/Shixin/MEMORY.md`：项目自身的入口索引与安全边界，供项目内 Agent/开发者阅读。

## 2. 记忆刷新规则

以下场景主 Agent 必须主动调用 `memory_get` 读取最新 Eta 持久记忆：

- 用户要求继续以前的任务。
- 当前会话中修改过 Eta 持久记忆。
- 怀疑当前记忆快照过期。
- 持久记忆与项目文件发生冲突。
- 用户明确要求使用最新记忆。

普通任务不需要无条件重复调用 `memory_get`；使用会话已注入且与当前文件一致的快照即可。读取最新记忆后，仍必须核对项目当前文件、Git 状态和实际版本（`app/build.gradle.kts`、源码、测试等），不能仅凭记忆作出判断。

持久记忆备份位于 `/workspace/Shixin/backups/memory/`（Git 忽略目录），备份文件名包含对应 revision，恢复步骤见该目录 `RESTORE.md`。备份只保存记忆文本，不复制密钥、密码或签名文件。

## 3. 单一事实源规则

以下内容是唯一事实源，其他文件只能引用或缓存，不得覆盖：

- 当前版本号：`app/build.gradle.kts`。
- Release 构建及签名规范：`BUILD.md`。
- 历史版本记录：`HANDOFF.md`。
- 当前代码行为：实际源码和测试。
- 当前持久记忆：`memory_get` 返回的最新内容。
- 项目级索引：`MEMORY.md`。

发生冲突时按上述事实源裁决；不得用记忆覆盖代码/测试，也不得用历史文档覆盖当前源码和 `BUILD.md`。

## 4. 主 Agent 与 Subagent 分工

当前 Eta 工具不支持独立的 Subagent 角色配置文件。实际分工由本文件、主 Agent 的委派规则和每次任务 prompt 落实：

- 主 Agent 负责：拆解任务、确认授权、读取核心规范、设计 Subagent prompt、审查 diff 与测试断言、验收结果、向用户汇报。
- Subagent 负责：在授权范围与文件范围内执行具体排查、改码、测试、构建、校验、同步或文档更新。
- 任务较大或多个部分互不依赖时并行派发，并在每个 prompt 中写明“允许修改的文件”和“禁止修改的文件”，避免并行覆盖。
- 很小的单点文档修正可由主 Agent 直接处理，不必机械拆分。
- 任何 Subagent 改完代码后，主 Agent 必须先审核 diff、关键逻辑、测试断言、回归风险与方案一致性；审核通过后才能进入构建交付。构建、签名、校验、同步等执行继续交给 Subagent。
- 用户未明确说“动手改／开始构建／按这个改”等授权前，只给方案并询问，不修改代码、不构建。

## 5. Subagent 统一任务 Prompt 模板

每次派发 Subagent 时，prompt 必须包含以下项目（缺项不得派发）：

1. **任务目标**：一句话说明要解决的具体问题与期望结果。
2. **用户授权范围**：用户已授权的动作；未授权的动作明确禁止。
3. **必须读取的文件和 Skills**：按任务类型列出必读文件与 `skills_read` 名称；要求先定位真实路径再读取。
4. **允许修改的文件**：逐文件列出可修改/可新建路径。
5. **禁止修改的文件**：逐文件或逐目录列出，并明确禁止构建/签名/安装/推送等未授权动作。
6. **实现要求**：具体行为、错误处理、兼容约束、必须保留的旧逻辑、不能回退的修复。
7. **测试及验收标准**：必须运行的命令、必须新增或更新的断言、期望输出、失败处理方式。
8. **文件路径确认规则**：先 `ls`/`find`/`glob_files` 确认真实路径；禁止猜文件名/目录名；读取失败先换来源，不重复同一失败调用。
9. **完成后必须返回**：修改文件清单、关键 Diff、测试结果、风险和未验证点、产物路径（如有）。

派发时还必须写明：

- 只读任务设 `readonly=true` 时，禁止调用 `terminal`、禁止调用任何 MCP/网络工具；只能使用 `read_file`、`grep_files`、`glob_files`、`list_directory` 等本地只读工具。
- 需要终端、联网或 MCP 取证时不要设只读；可设 `readonly=false` 并在 prompt 中限定“只读调研，不得修改/构建/提交”。
- Subagent 不自动继承项目文件；`fork=false` 只收到 prompt，`fork=true` 继承当前会话前缀但仍应在 prompt 中写明要重新读取的规范文件。
- 到达步数上限时由主 Agent 用 `resume` 续接，不重新从零全面排查。

## 6. 任务类型与动态读取矩阵

只让相关任务读取相关规范，不要求所有 Subagent 无差别加载全部文件：

| 任务类型 | 必读文件/规范 | 必读 Skills |
| --- | --- | --- |
| 普通代码排查 | `AGENTS.md`、`MEMORY.md`、对应源码 | 按主题选择 |
| UI/Composable、状态提升、主题 | `AGENTS.md`、`MEMORY.md`、`README.md` 对应功能 | `compose-ui`；列表/重组性能加 `jetpack-compose-performance` |
| 阅读器、缓存、性能 | `AGENTS.md`、`MEMORY.md`、`HANDOFF.md` 最近相关版本 | `compose-ui`、`jetpack-compose-performance`、`kotlin-concurrency-expert` |
| WebView、Intent、权限、导出组件 | `AGENTS.md`、对应源码 | `android-intent-security`；权限相关加 `android-permissions-security` |
| 并发/生命周期/协程 | `AGENTS.md`、对应源码 | `kotlin-concurrency-expert` |
| 构建、Release、R8、Gradle | `AGENTS.md`、`BUILD.md`、`app/build.gradle.kts` | `gradle-build-performance`；R8/混淆加 `r8-analyzer` |
| 刘海/屏幕适配/系统栏 | `AGENTS.md`、对应源码 | `edge-to-edge` |
| 文档/规范维护 | `AGENTS.md`、`MEMORY.md`、`README.md`、`HANDOFF.md` | 无需强制 Skill |

Skills 加载原则：任务匹配某个 Skill 时，先 `skills_read` 读取正文，再按其执行；派发给 Subagent 时在 prompt 里点名要求读取哪些 Skill。主要映射：

- UI/Composable、状态提升、Modifier、主题 → `compose-ui`
- 重组多、列表滚动卡顿、掉帧、Lazy 列表 key → `jetpack-compose-performance`
- Intent 处理、深链接、分享、通知跳转、导出组件、WebView 配置 → `android-intent-security`
- 权限申请/清单/运行时权限 → `android-permissions-security`
- 卡顿/ANR/主线程阻塞排查、ANR trace → `anr-audit-and-fix`
- 协程、生命周期、并发/状态流审查 → `kotlin-concurrency-expert`
- Release 构建异常、混淆/keep 规则、R8 → `r8-analyzer`
- 构建慢、Gradle 配置 → `gradle-build-performance`
- Android 17 全面屏/系统栏适配 → `edge-to-edge`
- 新建或改进 Skill → `skill-creator`；查找/安装 Skill → `skill-installer`、`find-skills`

## 7. 路由返回硬规则

修复返回/状态类 bug 必须一次审计全部同类路由，禁止只修用户指出的那一页：

- `backFrom` 先 `pop()` 再清状态。
- 任何“状态为空就自动返回”的兜底 `LaunchedEffect` 必须以 `stack.lastOrNull()==当前路由` 为键和守卫。
- 返回箭头不要在 `pop()` 前清空状态。

## 8. 文件路径确认规则

- 禁止猜文件名或目录名直接 `read_file`/`list_directory`：先 `terminal(linux)` 的 `ls`/`find` 或 `glob_files` 确认实际路径，再读取；路径不存在时一步定位，不重试同一失败路径。
- 项目与脚本用 `environment="linux" identity="user"`（`/workspace`、`/storage/emulated/0` 在 Linux 可见）；宿主私有目录 `/data/**` 用 `environment="android" identity="root"`。不要把 `/workspace` 路径传给 Android 端，也不要把包名当目录名。
- 派发 Subagent 时，在任务说明中写明上述规则，要求先定位再读、失败先换来源而不是重复同一调用。

## 9. 项目路径与临时任务文件

- 真实工作区：`/workspace/Shixin`。`/workspace/shixin` 只是兼容旧配置的符号链接；文档与任务说明统一写真实路径。
- `TASK.md` 不是长期常驻文件。没有实际开发任务时不创建空文件；需要执行具体任务时按本次任务创建，任务结束后归档或清理，不把一次性任务状态写进长期规范。

## 10. 安全与禁止事项

- 禁止读取、输出、提交 `.signing/` 中密钥与密码内容，禁止写入项目文档或聊天记录。
- 禁止提交真实邮箱、账户导出、API Key、OAuth 凭据、真实邮件、APK、工具链、`local.properties`。
- 未获明确授权，禁止修改应用功能代码、构建 APK、安装 APK、推送 GitHub。
- 普通任务默认不读取用户私人邮件或数据库；需要取证时只读、有界、脱敏。
