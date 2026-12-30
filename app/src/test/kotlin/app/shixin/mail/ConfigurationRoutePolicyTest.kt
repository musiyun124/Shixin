package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

class ConfigurationRoutePolicyTest {
    @Test fun actualVaultKindsAndAllConfigurationRefsAreRouted() {
        assertEquals("config", LocalVault.CONFIG)
        assertEquals("settings", LocalVault.SETTINGS)
        assertTrue(ConfigurationRoutePolicy.cachesRow("app", "config", "provider-id"))
        listOf("ai-default-model", "ai-default-thinking", "ai-task-summary-options",
            "ai-task-reply-selection", "translation-style", "translation-model",
            "translation-prompt", "reader_translation_engine").forEach { ref ->
            assertTrue(ref, ConfigurationRoutePolicy.cachesRow("app", "settings", ref))
        }
        assertEquals("reader_translation_engine", READER_TRANSLATION_ENGINE_KEY)
    }

    @Test fun unrelatedSettingsAndMailboxContentNeverEnterTheCache() {
        listOf("signature", "theme", "reader-font", "").forEach { ref ->
            assertFalse(ConfigurationRoutePolicy.cachesRow("app", "settings", ref))
        }
        listOf("draft", "translation", "ai-summary", "mail", "attachment").forEach { kind ->
            assertFalse(ConfigurationRoutePolicy.cachesRow("app", kind, "ai-default-model"))
            assertFalse(ConfigurationRoutePolicy.invalidatesKind("app", kind))
        }
        assertFalse(ConfigurationRoutePolicy.cachesRow("account", "config", "provider"))
        assertFalse(ConfigurationRoutePolicy.cachesRow("account", "settings", "ai-default-model"))
    }

    @Test fun settingsRefEnumerationIsUncachedButBulkDeletionStillEvictsConfiguration() {
        assertTrue(ConfigurationRoutePolicy.cachesRefs("app", "config"))
        assertFalse(ConfigurationRoutePolicy.cachesRefs("app", "settings"))
        assertFalse(ConfigurationRoutePolicy.cachesRefs("account", "config"))
        assertTrue(ConfigurationRoutePolicy.invalidatesKind("app", "config"))
        assertTrue(ConfigurationRoutePolicy.invalidatesKind("app", "settings"))
        assertFalse(ConfigurationRoutePolicy.invalidatesKind("account", "settings"))
    }

    @Test fun actualRoutingCannotRetainAStaleSettingsRefList() {
        val cache = ConfigurationMemoryCache()
        val rows = mutableMapOf("ai-default-model" to "p1")
        var refReads = 0
        fun refs(): List<String> {
            val loader = { refReads++; rows.keys.toList() }
            return if (ConfigurationRoutePolicy.cachesRefs("app", "settings"))
                cache.read("settings-refs", loader) else loader()
        }
        fun write(ref: String, value: String) {
            val action = { rows[ref] = value; Unit }
            if (ConfigurationRoutePolicy.cachesRow("app", "settings", ref)) cache.mutate(action)
            else action()
        }
        assertEquals(listOf("ai-default-model"), refs())
        write("theme", "dark")
        assertEquals(listOf("ai-default-model", "theme"), refs())
        rows.remove("theme") // Uncached non-configuration delete takes the same direct route.
        assertEquals(listOf("ai-default-model"), refs())
        assertEquals(3, refReads)
        cache.read("snapshot") { rows.toMap() }
        if (ConfigurationRoutePolicy.invalidatesKind("app", "settings")) cache.mutate { rows.clear() }
        assertNull(cache.peek<Any>("snapshot"))
    }
}
