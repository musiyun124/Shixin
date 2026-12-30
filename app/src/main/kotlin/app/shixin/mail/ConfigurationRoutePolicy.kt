package app.shixin.mail

/** The same routing policy is used by LocalVault reads, writes and bulk removals. */
internal object ConfigurationRoutePolicy {
    private const val CONFIG = "config"
    private const val SETTINGS = "settings"

    fun cachesRow(owner: String, kind: String, ref: String): Boolean =
        owner == "app" && (kind == CONFIG || (kind == SETTINGS &&
            (ref.startsWith("ai-") || ref.startsWith("translation-") ||
                ref == "reader_translation_engine")))

    // SETTINGS refs include unrelated preferences: never cache their whole ref list.
    fun cachesRefs(owner: String, kind: String): Boolean = owner == "app" && kind == CONFIG

    // A bulk SETTINGS mutation can remove a whitelisted row, unlike refs() enumeration.
    fun invalidatesKind(owner: String, kind: String): Boolean =
        owner == "app" && (kind == CONFIG || kind == SETTINGS)
}
