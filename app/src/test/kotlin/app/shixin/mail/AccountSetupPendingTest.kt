package app.shixin.mail

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSetupPendingTest {
    private fun accountMeta(user: String, oauth: Boolean, gen: String? = null): JSONObject =
        JSONObject().put("user", user).put("oauth", oauth).apply {
            if (gen != null) put("gen", gen)
        }

    @Test
    fun legacyAccountWithoutMarkerStaysPublished() {
        val meta = accountMeta("legacy@example.org", oauth = false)
        val identity = accountIdentity(meta)
        assertEquals(AccountIdentity("legacy@example.org", false, ""), identity)
        assertNull(setupPendingGeneration(meta))
        assertFalse(isSetupPending(meta))
        assertTrue(isPublishedAccount(meta))

        val expected = checkNotNull(identity)
        assertFalse(clearSetupPending(meta, expected))
        assertFalse(canRollbackSetupPending(meta, expected))
        assertTrue(isPublishedAccount(meta))
        assertFalse(meta.has(SETUP_PENDING_KEY))
    }

    @Test
    fun markingPendingHidesAccountButKeepsInternalIdentity() {
        val identity = AccountIdentity("new@example.org", false, "gen-1")
        val meta = accountMeta(identity.user, identity.oauth, identity.gen)
            .put("key", "secret")
        markSetupPending(meta, identity)

        assertEquals("gen-1", setupPendingGeneration(meta))
        assertTrue(isSetupPending(meta))
        assertFalse(isPublishedAccount(meta))
        // Sync internals keep using the original accountIdentity while pending.
        assertEquals(identity, accountIdentity(meta))

        val bad = AccountIdentity("new@example.org", false, " ")
        assertTrue(runCatching { markSetupPending(JSONObject(), bad) }.isFailure)
    }

    @Test
    fun completionRequiresExactIdentityAndGeneration() {
        val identity = AccountIdentity("new@example.org", true, "gen-1")
        val meta = accountMeta(identity.user, identity.oauth, identity.gen)
        markSetupPending(meta, identity)

        assertFalse(clearSetupPending(meta, AccountIdentity("new@example.org", true, "gen-2")))
        assertFalse(clearSetupPending(meta, AccountIdentity("new@example.org", false, "gen-1")))
        assertFalse(clearSetupPending(meta, AccountIdentity("other@example.org", true, "gen-1")))
        assertTrue(isSetupPending(meta))
        assertFalse(isPublishedAccount(meta))

        assertTrue(clearSetupPending(meta, identity))
        assertNull(setupPendingGeneration(meta))
        assertFalse(isSetupPending(meta))
        assertTrue(isPublishedAccount(meta))
        assertEquals(identity, accountIdentity(meta))
        assertFalse(clearSetupPending(meta, identity))
    }

    @Test
    fun rollbackOnlyTargetsMatchingPendingNeverCompletedOrOtherAccount() {
        val identity = AccountIdentity("new@example.org", false, "gen-1")
        val meta = accountMeta(identity.user, identity.oauth, identity.gen).put("key", "secret")
        markSetupPending(meta, identity)

        assertFalse(canRollbackSetupPending(meta, AccountIdentity("new@example.org", false, "gen-2")))
        assertFalse(canRollbackSetupPending(meta, AccountIdentity("other@example.org", false, "gen-1")))
        assertFalse(canRollbackSetupPending(meta, AccountIdentity("new@example.org", true, "gen-1")))
        assertTrue(canRollbackSetupPending(meta, identity))

        assertTrue(clearSetupPending(meta, identity))
        assertTrue(isPublishedAccount(meta))
        // A completed account can never be wiped by a late failure/cancellation.
        assertFalse(canRollbackSetupPending(meta, identity))

        val legacy = accountMeta("legacy@example.org", oauth = true)
        assertFalse(canRollbackSetupPending(legacy, checkNotNull(accountIdentity(legacy))))

        val mismatched = accountMeta("new@example.org", false, "gen-1")
        markSetupPending(mismatched, AccountIdentity("new@example.org", false, "gen-old"))
        assertFalse(canRollbackSetupPending(mismatched, identity))
        assertFalse(clearSetupPending(mismatched, identity))
        assertFalse(isPublishedAccount(mismatched))
    }

    @Test
    fun beginPendingSetupOnlyReclaimsEmptySlotOrMatchingPendingResidue() {
        // Empty slot: no identity and no marker can be claimed for a new setup.
        assertTrue(canBeginPendingSetup(JSONObject()))

        // Existing published account without a pending marker is never wiped.
        val legacy = accountMeta("legacy@example.org", oauth = false)
        assertFalse(canBeginPendingSetup(legacy))
        val published = accountMeta("old@example.org", oauth = true, gen = "gen-1")
        assertFalse(canBeginPendingSetup(published))

        // Completed account (marker cleared) is never reclaimed.
        val completed = accountMeta("new@example.org", false, "gen-1")
        markSetupPending(completed, AccountIdentity("new@example.org", false, "gen-1"))
        assertTrue(clearSetupPending(completed, AccountIdentity("new@example.org", false, "gen-1")))
        assertFalse(canBeginPendingSetup(completed))

        // Stale pending residue whose identity generation matches the marker is reclaimable.
        val residue = accountMeta("new@example.org", false, "gen-1").put("key", "secret")
        markSetupPending(residue, AccountIdentity("new@example.org", false, "gen-1"))
        assertTrue(canBeginPendingSetup(residue))

        // Identity generation and pending marker disagree: never wipe, cannot confirm residue.
        val mismatched = accountMeta("new@example.org", false, "gen-1")
        markSetupPending(mismatched, AccountIdentity("new@example.org", false, "gen-2"))
        assertFalse(canBeginPendingSetup(mismatched))

        // Marker with no identity generation (legacy/blank gen) is not a valid pending residue.
        val blankGen = accountMeta("new@example.org", false)
            .put(SETUP_PENDING_KEY, "gen-1")
        assertFalse(canBeginPendingSetup(blankGen))
    }

    @Test
    fun syncMergePreservesPendingMarkerAndNeverImportsOne() {
        val identity = AccountIdentity("new@example.org", false, "gen-1")
        val current = accountMeta(identity.user, identity.oauth, identity.gen)
            .put("key", "secret")
            .put("v", 10L)
            .put("last", 100L)
            .put("custom", "keep")
        markSetupPending(current, identity)
        val synced = JSONObject()
            .put("user", "other@example.org")
            .put("oauth", true)
            .put("gen", "gen-other")
            .put("setupPending", "gen-other")
            .put("key", "other-secret")
            .put("v", 20L)
            .put("last", 200L)
        val merged = mergeSyncMeta(current, synced)
        assertEquals(identity, accountIdentity(merged))
        assertEquals("gen-1", setupPendingGeneration(merged))
        assertTrue(isSetupPending(merged))
        assertEquals("secret", merged.getString("key"))
        assertEquals(20L, merged.optLong("v"))
        assertEquals(200L, merged.optLong("last"))
        assertEquals("keep", merged.optString("custom"))

        assertTrue(clearSetupPending(merged, identity))
        assertTrue(isPublishedAccount(merged))

        val legacy = accountMeta("legacy@example.org", oauth = false).put("v", 5L)
        val mergedLegacy = mergeSyncMeta(legacy, synced)
        assertFalse(mergedLegacy.has(SETUP_PENDING_KEY))
        assertTrue(isPublishedAccount(mergedLegacy))
        assertEquals("legacy@example.org", accountIdentity(mergedLegacy)?.user)
    }

    @Test
    fun slotClaimBlocksConcurrentReuseAndReleasesOnlyOwnGeneration() {
        val slot = 91_001
        assertTrue(runCatching { AccountSetupClaims.claim(slot, " ") }.isFailure)
        assertTrue(AccountSetupClaims.claim(slot, "gen-a"))
        assertFalse(AccountSetupClaims.claim(slot, "gen-a"))
        assertFalse(AccountSetupClaims.claim(slot, "gen-b"))
        assertTrue(AccountSetupClaims.isActive(slot))
        assertFalse(AccountSetupClaims.release(slot, "gen-b"))
        assertTrue(AccountSetupClaims.isActive(slot))
        assertTrue(AccountSetupClaims.release(slot, "gen-a"))
        assertFalse(AccountSetupClaims.isActive(slot))
        assertTrue(AccountSetupClaims.claim(slot, "gen-b"))
        assertTrue(AccountSetupClaims.release(slot, "gen-b"))
        assertFalse(AccountSetupClaims.isActive(slot))
    }

    @Test
    fun concurrentClaimsOnSameSlotHaveSingleWinner() {
        val slot = 91_002
        val start = CountDownLatch(1)
        val done = CountDownLatch(8)
        val winners = Collections.synchronizedList(mutableListOf<String>())
        val failures = Collections.synchronizedList(mutableListOf<Throwable>())
        val threads = (0 until 8).map { index ->
            Thread {
                try {
                    start.await()
                    val generation = "gen-$index"
                    if (AccountSetupClaims.claim(slot, generation)) winners.add(generation)
                } catch (t: Throwable) {
                    failures.add(t)
                } finally {
                    done.countDown()
                }
            }
        }
        try {
            threads.forEach { it.start() }
            start.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            threads.forEach { it.join(5_000) }
            assertTrue(failures.isEmpty())
            assertEquals(1, winners.size)
            val winner = winners.single()
            assertTrue(AccountSetupClaims.isActive(slot))
            assertFalse(AccountSetupClaims.release(slot, "wrong-$winner"))
            assertTrue(AccountSetupClaims.isActive(slot))
            assertTrue(AccountSetupClaims.release(slot, winner))
            assertFalse(AccountSetupClaims.isActive(slot))
        } finally {
            winners.toList().forEach { AccountSetupClaims.release(slot, it) }
        }
    }
}
