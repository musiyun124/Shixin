package app.shixin.mail

internal val SETTINGS_PAGE_LIMIT_PRESETS = listOf(10, 25, 50, 100)

/** Validate the whole input, never filter/truncate a paste into a different number. */
internal fun parseSettingsPageLimitInput(input: String): Int? {
    if (input.length !in 1..3 || input.any { it !in '0'..'9' }) return null
    return input.toIntOrNull()?.takeIf { it in SETTINGS_PAGE_LIMIT_RANGE }
}

/** Per-opening draft: editing and cancellation never expose a value to persistence. */
internal data class PageLimitDraft(val input: String, val active: Boolean = true) {
    val value: Int? get() = parseSettingsPageLimitInput(input)
    val error: String? get() = when {
        value != null -> null
        input.isEmpty() -> "请输入 1–100 的整数"
        else -> "数量须为 1–100 的整数"
    }

    fun edit(input: String): PageLimitDraft = if (active) copy(input = input) else this
    fun close(): PageLimitDraft = copy(active = false)

    fun confirm(enabled: Boolean, visible: Boolean): PageLimitConfirmation? {
        if (!active || !enabled || !visible) return null
        return value?.let { PageLimitConfirmation(close(), it) }
    }

    companion object {
        fun open(selection: Int): PageLimitDraft =
            PageLimitDraft(settingsPageLimitSelection(selection).toString())
    }
}

internal data class PageLimitConfirmation(val closedDraft: PageLimitDraft, val value: Int)

/** UI-thread confined owner. Replacing a stage also retires externally hidden openings. */
internal class PageLimitOpenings {
    private var current: PageLimitOpening? = null

    fun replace(selection: Int, visible: Boolean): PageLimitOpening {
        current?.invalidate()
        return PageLimitOpening(selection, visible).also { current = it }
    }
}

/**
 * Capture this object in every callback, not a delegated variable for the latest opening.
 * A hidden stage starts inactive; retired callbacks cannot mutate or dismiss a later one.
 * All consumption precedes external callbacks, including synchronous/reentrant callbacks.
 */
internal class PageLimitOpening(selection: Int, visible: Boolean) {
    var draft: PageLimitDraft = PageLimitDraft.open(selection).let { if (visible) it else it.close() }
        private set

    fun invalidate() {
        draft = draft.close()
    }

    fun edit(input: String, enabled: Boolean, visible: Boolean): Boolean {
        if (!draft.active || !enabled || !visible) return false
        draft = draft.edit(input)
        return true
    }

    // Dismissal is deliberately allowed while disabled so busy/disable can close, never save.
    fun dismiss(visible: Boolean, onClose: () -> Unit) {
        if (!draft.active || !visible) return
        invalidate()
        onClose()
    }

    fun accept(enabled: Boolean, visible: Boolean, onClose: () -> Unit, onConfirm: (Int) -> Unit) {
        val confirmation = draft.confirm(enabled, visible) ?: return
        draft = confirmation.closedDraft
        onClose()
        onConfirm(confirmation.value)
    }
}
