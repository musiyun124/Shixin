package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class AppEntryPolicyTest {
    @Test fun coldStartEmptyPlaceholderStaysLoading() {
        assertEquals(
            AppEntryState.LOADING,
            appEntryState(loaded = false, loading = true, accountCount = 0),
        )
    }

    @Test fun loadFailureIsNeverTreatedAsNoAccounts() {
        assertEquals(
            AppEntryState.LOAD_FAILED,
            appEntryState(loaded = false, loading = false, accountCount = 0),
        )
        assertEquals(
            AppEntryState.LOAD_FAILED,
            appEntryState(loaded = false, loading = false, accountCount = 1),
        )
        assertEquals(
            AppEntryState.LOAD_FAILED,
            appEntryState(loaded = false, loading = false, accountCount = 3),
        )
    }

    @Test fun initialLoadingWithExistingCountDoesNotExposeMain() {
        assertEquals(
            AppEntryState.LOADING,
            appEntryState(loaded = false, loading = true, accountCount = 1),
        )
        assertEquals(
            AppEntryState.LOADING,
            appEntryState(loaded = false, loading = true, accountCount = 4),
        )
    }

    @Test fun loadRetryShowsLoadingThenEmptyLoadedShowsAddAccount() {
        assertEquals(
            AppEntryState.LOADING,
            appEntryState(loaded = false, loading = true, accountCount = 0),
        )
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = false, accountCount = 0),
        )
    }

    @Test fun loadedEmptyStateShowsAddAccountWhetherIdleOrAdding() {
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = false, accountCount = 0),
        )
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = true, accountCount = 0),
        )
    }

    @Test fun loadedSingleAndMultipleAccountsShowMain() {
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 1),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 2),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 5),
        )
    }

    @Test fun backgroundBusyDoesNotEvictExistingAccounts() {
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = true, accountCount = 1),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = true, accountCount = 4),
        )
    }

    @Test fun failedOrCancelledAddWithoutAccountsStaysAddAccount() {
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = false, accountCount = 0),
        )
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = true, accountCount = 0),
        )
    }

    @Test fun addingFirstAccountSwitchesFromAddAccountToMain() {
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = true, accountCount = 0),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 1),
        )
    }

    @Test fun removingLastAccountReturnsToAddAccount() {
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 1),
        )
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = false, accountCount = 0),
        )
    }

    @Test fun removingNonLastAccountKeepsMain() {
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 2),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 1),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 3),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 2),
        )
    }

    @Test fun fullLifecycleAndRepeatedInputsStayStable() {
        assertEquals(
            AppEntryState.LOADING,
            appEntryState(loaded = false, loading = true, accountCount = 0),
        )
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = false, accountCount = 0),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 1),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 2),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 1),
        )
        assertEquals(
            AppEntryState.ADD_ACCOUNT,
            appEntryState(loaded = true, loading = false, accountCount = 0),
        )
        assertEquals(
            AppEntryState.MAIN,
            appEntryState(loaded = true, loading = false, accountCount = 1),
        )

        val repeated = appEntryState(loaded = true, loading = true, accountCount = 0)
        assertEquals(AppEntryState.ADD_ACCOUNT, repeated)
        assertEquals(AppEntryState.ADD_ACCOUNT, appEntryState(loaded = true, loading = true, accountCount = 0))
        assertEquals(AppEntryState.LOADING, appEntryState(loaded = false, loading = true, accountCount = 2))
        assertEquals(AppEntryState.LOADING, appEntryState(loaded = false, loading = true, accountCount = 2))
        assertEquals(AppEntryState.LOAD_FAILED, appEntryState(loaded = false, loading = false, accountCount = 2))
        assertEquals(AppEntryState.LOAD_FAILED, appEntryState(loaded = false, loading = false, accountCount = 2))
        assertEquals(AppEntryState.MAIN, appEntryState(loaded = true, loading = false, accountCount = 1))
        assertEquals(AppEntryState.MAIN, appEntryState(loaded = true, loading = false, accountCount = 1))
    }
}
