# 拾信项目记忆入口

本文件是 `/workspace/Shixin` 项目级记忆入口，只保留入口、稳定事实和安全约束，不记录聊天过程、凭据或一次性任务状态。

## 与 Eta 持久记忆的区别

- **Eta 宿主持久记忆**：`/data/data/io.github.mangi.eta/files/memory/MEMORY.md`。由 Eta 跨对话自动注入，保存用户协作偏好、项目索引、安全约束和规范入口。
- **项目缓存记忆**：`/workspace/Shixin/MEMORY.md`（本文件）。供项目内开发者和 Agent 阅读，说明项目入口与边界，不替代宿主记忆。
- 两者职责不同，不要互相覆盖或混为一谈。

## 启动读取顺序

开始拾信任务时先读：

1. `/workspace/Shixin/AGENTS.md`：主从 Agent 分工、Subagent prompt 模板、路由返回规则、Skills 加载和路径规则。
2. `/workspace/Shixin/MEMORY.md`：本入口与安全约束。
3. 构建/签名/校验/交付任务：`/workspace/Shixin/BUILD.md`（完整技术规范唯一事实来源）。
4. 功能说明：`README.md`；历史发布与根因：`HANDOFF.md` 对应版本章节。

项目文件不会被 Eta 自动注入，主 Agent 必须在任务开始时主动读取；Subagent 由任务 prompt 明确指定必读文件与 Skills。

## 当前稳定事实

- 工作区：`/workspace/Shixin`；`/workspace/shixin` 是兼容旧配置的符号链接。
- 应用包名：`app.shixin.mail`。
- 当前基线：`v0.6.111-background-data`（versionCode 131）；以 `app/build.gradle.kts` 和 `HANDOFF.md` 顶部为准。
- 当前 APK SHA-256：`778ab4e038502286bd5283eb4cb35f3242570633ab3676e47f76156fef59919c`；以 `output/release-SHA256SUMS` 为准。
- 签名证书 SHA-256：`8C:4B:56:31:53:BA:9C:0D:C8:82:AD:31:47:06:72:41:12:7C:47:5E:3C:63:AC:A9:95:9C:75:94:3C:3D:C4:17`。
- 工具链在 Git 忽略目录 `.tools/`；密钥与签名文件在 `.signing/`。

## 安全与修改边界

- 未经用户明确授权：不修改应用功能代码、不构建 APK、不安装 APK、不推送 GitHub。
- 禁止读取、输出、提交 `.signing/` 的密钥与密码内容；禁止把凭据、真实邮箱、API Key、OAuth 数据写入仓库、日志或聊天。
- 普通任务不读取用户私人邮件、账户数据库；必要取证只读、有界、脱敏。
- 构建、签名、校验、交付命令统一查 `BUILD.md`，不在本文件重复保存完整命令。
- 路由返回规则、Skills 映射、Subagent 委派模板统一查 `AGENTS.md`。

## 文档索引

- `AGENTS.md`：Agent 协作与任务规范。
- `BUILD.md`：Release 构建、签名、校验、ART 冒烟与交付唯一规范。
- `README.md`：功能说明与简明构建入口。
- `HANDOFF.md`：当前状态、历史发布记录、已验证范围、未完成事项。
- `TASK.md`：不常驻；仅实际执行具体任务时临时创建。
