package app.shixin.mail

internal data class SettingsChoiceOption(val value: Int, val label: String)

internal val SETTINGS_PAGE_LIMIT_RANGE = 1..100
internal const val SETTINGS_PAGE_LIMIT_DEFAULT = 50

internal fun settingsPageLimitSelection(limit: Int): Int =
    if (limit in SETTINGS_PAGE_LIMIT_RANGE) limit else SETTINGS_PAGE_LIMIT_DEFAULT

internal val settingsPageLimitOptions: List<SettingsChoiceOption> =
    SETTINGS_PAGE_LIMIT_RANGE.map { value -> SettingsChoiceOption(value, "$value 封") }

internal const val REMOTE_IMAGE_DEFAULT = 2

internal val REMOTE_IMAGE_OPTIONS: List<SettingsChoiceOption> = listOf(
    SettingsChoiceOption(0, "每封手动加载"),
    SettingsChoiceOption(1, "仅 WLAN 自动加载"),
    SettingsChoiceOption(2, "始终自动加载"),
    SettingsChoiceOption(3, "不加载"),
)

internal fun remoteImageSelection(mode: Int): Int =
    if (REMOTE_IMAGE_OPTIONS.any { it.value == mode }) mode else REMOTE_IMAGE_DEFAULT

internal fun remoteImageLabel(mode: Int): String =
    REMOTE_IMAGE_OPTIONS.first { it.value == remoteImageSelection(mode) }.label
