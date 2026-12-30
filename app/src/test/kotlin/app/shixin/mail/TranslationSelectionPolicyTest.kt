package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

class TranslationSelectionPolicyTest {
    private fun engine(id:String="chosen",base:String="https://api.example.test/v1",
        key:String="not-a-real-credential",model:String="default",models:List<String> = listOf("default","temporary"),
        headers:List<Pair<String,String>> = emptyList(),protocol:String=AI_CHAT,
        modelsUrl:String="",thinking:String="default"):Engine =
        Engine(id,id,base,model,key,protocol=protocol,modelsUrl=modelsUrl,models=models,
            headers=headers,thinking=thinking)

    @Test fun invalidOrUnresolvedSelectionsNeverFallbackToFirstProviderOrModel() {
        val first=engine("first")
        val chosen=engine()
        assertNull(translationPanelSelection(listOf(first,chosen),null))
        assertNull(translationPanelSelection(listOf(first),chosen to "default"))
        assertNull(translationPanelSelection(listOf(first,chosen),chosen to "removed"))
        assertNull(translationPanelSelection(listOf(first,chosen),chosen to ""))
    }

    @Test fun explicitTemporaryModelDoesNotNeedToEqualProviderOrGlobalDefault() {
        val otherDefault=engine("global")
        val stored=engine()
        val selected=stored.withModel("temporary","high")
        assertEquals("temporary",translationPanelSelection(listOf(otherDefault,stored),
            selected to "temporary")?.model)
        assertTrue(translationConfigurationIsCurrent(8,8,selected,listOf(otherDefault,stored)))
        validateTranslationEngine(selected)
    }

    @Test fun reloadPreservesExplicitTemporaryModelButRebindsCurrentEffectiveThinking() {
        val stored=engine(thinking="low")
        val previous=stored.withModel("temporary","high")
        val otherDefault=engine("global",thinking="max")
        val reloaded=reloadTranslationPanelSelection(listOf(otherDefault,stored),
            previous to "temporary","medium")!!
        assertEquals(stored.id,reloaded.first.id)
        assertEquals("temporary",reloaded.second)
        assertEquals("temporary",reloaded.first.model)
        assertEquals("medium",reloaded.first.thinking)
        assertEquals(stored.withModel("temporary","medium").encode(),reloaded.first.encode())
        assertTrue(translationConfigurationIsCurrent(12,12,reloaded.first,listOf(otherDefault,stored)))
        assertFalse(translationConfigurationIsCurrent(10,12,previous,listOf(otherDefault,stored)))
    }

    @Test fun reloadUsesNewStoredEngineAndThinkingInsteadOfOldSnapshot() {
        val old=engine(thinking="high")
        val stored=engine(model="temporary",thinking="off")
        val reloaded=reloadTranslationPanelSelection(listOf(stored),old to "default","low")!!
        assertEquals(stored.withModel("default","low").encode(),reloaded.first.encode())
        assertEquals("low",reloaded.first.thinking)
        assertEquals("default",reloaded.second)
    }

    @Test fun reloadClearsChangedProviderOrMissingModelWithoutCredentialReuseOrFallback() {
        val chosen=engine().withModel("temporary","high")
        val first=engine("first")
        val changed=listOf(
            engine(base="https://changed.example.test/v1"),engine(key="changed-placeholder"),
            engine(models=listOf("default")),engine(headers=listOf("X-Test" to "new")),
            engine(protocol=AI_RESPONSES),engine(modelsUrl="https://api.example.test/changed"),
        )
        changed.forEach { stored ->
            assertNull(reloadTranslationPanelSelection(listOf(first,stored),chosen to "temporary","low"))
        }
        assertNull(reloadTranslationPanelSelection(listOf(first),chosen to "temporary","low"))
        assertNull(reloadTranslationPanelSelection(listOf(first,engine()),null,"low"))
    }

    @Test fun everyPersistedServiceFieldIsRecheckedNotOnlyIdAndModel() {
        val selected=engine()
        val changes=listOf(
            engine(base="https://changed.example.test/v1"), engine(key="different-placeholder"),
            engine(model="temporary"),engine(models=listOf("default")),
            engine(headers=listOf("X-Example" to "changed")),engine(protocol=AI_RESPONSES),
            engine(modelsUrl="https://api.example.test/models-new"),
            Engine(selected.id,"renamed",selected.base,selected.model,selected.key,models=selected.models),
        )
        // The provider's default model is not the panel's chosen model. Changing only that
        // default is harmless to the explicit choice; revision still rejects in-flight work.
        changes.forEachIndexed { index, changed ->
            if(index!=2)assertFalse("field $index",translationConfigurationIsCurrent(8,8,selected,listOf(changed)))
            assertFalse("revision $index",translationConfigurationIsCurrent(8,9,selected,listOf(changed)))
        }
        assertFalse(translationConfigurationIsCurrent(8,8,selected,emptyList()))
    }

    @Test fun editDeleteAndEvenRestoreDuringGenerationRejectLateResultsAndApplication() {
        val selected=engine()
        assertTrue(translationConfigurationIsCurrent(10,10,selected,listOf(selected)))
        assertFalse(translationConfigurationIsCurrent(10,12,selected,listOf(engine(key="edited-placeholder"))))
        assertFalse(translationConfigurationIsCurrent(10,14,selected,emptyList()))
        assertFalse(translationConfigurationIsCurrent(10,16,selected,listOf(selected)))
    }

    @Test fun storedDecodeChecksShapeWithoutRequiringEveryUnusedProviderToBeUsable() {
        val unused=Engine.decodeStored("legacy-unused",
            """{"base":"obsolete://unused","model":"","key":"","modelsUrl":"old-invalid-url","models":[]}""")
        val usable=engine()
        assertEquals("legacy-unused",unused.id)
        assertThrows(IllegalArgumentException::class.java){validateTranslationEngine(unused)}
        val selection=resolveAiSelection(listOf(unused,usable),encodeAiSelection(usable.id,"temporary"),
            "default",allowFirstFallback=false)
        assertEquals(usable.id,selection?.first?.id)
        assertEquals("temporary",selection?.second)
        validateTranslationEngine(selection!!.first)
    }

    @Test fun malformedJsonAndRecordShapeFailInsteadOfPublishingAnEmptyConfiguration() {
        val malformed=listOf("not-json", "[]", "{}",
            """{"base":5,"model":"m","key":"placeholder"}""",
            """{"base":"https://example.test","model":"m","key":"placeholder","models":"not-array"}""",
            """{"base":"https://example.test","model":"m","key":"placeholder","models":[5]}""",
            """{"base":"https://example.test","model":"m","key":"placeholder","headers":[["X-Test"]]}""")
        malformed.forEach { raw ->
            assertThrows(Exception::class.java){Engine.decodeStored("bad-id",raw)}
        }
        val cache=ConfigurationMemoryCache()
        assertThrows(Exception::class.java){cache.read("snapshot"){Engine.decodeStored("bad-id",malformed.first())}}
        assertNull(cache.peek<Any>("snapshot"))
    }
}
