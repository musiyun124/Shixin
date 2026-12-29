package app.shixin.mail

internal enum class AppEntryState { LOADING, LOAD_FAILED, ADD_ACCOUNT, MAIN }

// Gate every business surface on the authoritative snapshot: an unloaded
// placeholder is never "no accounts", and an empty loaded snapshot always
// stays on the add-account screen.
internal fun appEntryState(loaded: Boolean, loading: Boolean, accountCount: Int): AppEntryState =
    if (!loaded) {
        if (loading) AppEntryState.LOADING else AppEntryState.LOAD_FAILED
    } else if (accountCount > 0) AppEntryState.MAIN else AppEntryState.ADD_ACCOUNT
