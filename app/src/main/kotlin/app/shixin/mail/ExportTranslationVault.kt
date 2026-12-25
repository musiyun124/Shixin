package app.shixin.mail

/**
 * 只读复用已有译文，绝不发起网络请求。
 * 放在独立文件以便 check-mail.sh 只编译纯逻辑 ExportTranslation.kt（不引入 LocalVault/Translate.kt）。
 */
internal suspend fun loadExportTranslation(
    vault: LocalVault, account: Account, mail: Letter, language: String,
    engine: String, memory: ExportTranslationMemory? = null,
): ExportTranslationAvailability {
    val unavailable = ExportTranslationAvailability(null, EXPORT_NO_TRANSLATION_REASON)
    return try {
        // 1) 阅读页内存中的 AI 完整译文快照（仅当前引擎为 AI 且语言一致时复用）
        val source = mail.body.orEmpty()
        val html = mail.html
        if (engine == "ai") {
            runCatching { exportMemoryAiData(memory, source, html, language) }.getOrNull()?.let {
                return ExportTranslationAvailability(it, "")
            }
        }
        when (engine) {
            "google" -> {
                val code = googleLanguageCode(language)
                val plan = googleTextPlan(mail.title, source, html, code)
                val raw = vault.read(
                    account.owner, LocalVault.TRANSLATION,
                    googleCacheRef(account.owner, mail, code)
                )
                // 缓存 key 已含语言与引擎指纹；再核对 plan 目标语言一致，避免同数量错内容。
                exportGoogleData(plan, decodeGoogleResult(plan, raw))
            }
            "ai" -> {
                val selection = loadCurrentSelection(vault)
                    ?: return ExportTranslationAvailability(null, "尚未配置 AI 翻译服务，请先在设置中添加")
                val engineObj = selection.first.withModel(selection.second)
                val style = loadStylePrompt(vault)
                val plan = TextPlan.make(source, html)
                val key = translationRef(engineObj, source, html, language, style)
                val raw = vault.read(account.owner, LocalVault.TRANSLATION, key)
                val values = decodeAiExportValues(plan, raw)
                if (values != null) {
                    ExportTranslationAvailability(ExportTranslationData.Ai(plan, values), "")
                } else unavailable
            }
            else -> unavailable
        }
    } catch (e: Exception) {
        unavailable
    }
}
