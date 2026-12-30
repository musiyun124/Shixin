package app.shixin.mail

/** Exact per-panel selection; never infer a first provider/model from an unresolved choice. */
internal fun translationPanelSelection(
    engines: List<Engine>, selection: Pair<Engine, String>?,
): Engine? {
    val (chosen, model) = selection ?: return null
    val stored = engines.firstOrNull { it.id == chosen.id } ?: return null
    if (model.isBlank() || model !in stored.models) return null
    val expected = chosen.withModel(model)
    return stored.withModel(model, expected.thinking).takeIf { it.encode() == expected.encode() }
}

/**
 * Keep an explicit temporary id/model only while its provider is unchanged. Rebind the
 * current stored engine to today's effective task thinking; never carry the old strength
 * into a new revision, retain old credentials, or choose a different provider implicitly.
 */
internal fun reloadTranslationPanelSelection(
    engines: List<Engine>, selection: Pair<Engine, String>?, thinking: String,
): Pair<Engine, String>? = translationPanelSelection(engines, selection)?.let { current ->
    current.withModel(current.model, normalizeThinking(thinking)) to current.model
}

/** Does not compare against the global default: a panel may explicitly pick an unsaved model. */
internal fun translationConfigurationIsCurrent(
    revision: Long, currentRevision: Long, expected: Engine, stored: List<Engine>,
): Boolean = revision == currentRevision &&
    translationPanelSelection(stored, expected to expected.model) != null

internal fun validateTranslationEngine(engine: Engine) {
    // The same strict rules as saving, but only for the chosen request, never every saved row.
    Engine.create(engine.name, engine.base, engine.model, engine.key, engine.preset,
        engine.protocol, engine.modelsUrl, engine.models, engine.headers, engine.id, engine.thinking)
}
