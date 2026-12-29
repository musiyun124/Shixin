package app.shixin.mail

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTransportPolicyTest {
    private fun assertUpdateFailure(block: () -> Unit): AppUpdateException =
        assertThrows(AppUpdateException::class.java) { block() }

    @Test
    fun metadataHostsExcludeRawGitHubAndUseExactAllowList() {
        assertFalse("raw.githubusercontent.com" in UpdateTransportPolicy.METADATA_HOSTS)
        assertEquals(
            setOf(
                "api.github.com",
                "github.com",
                "release-assets.githubusercontent.com",
                "objects.githubusercontent.com",
            ),
            UpdateTransportPolicy.METADATA_HOSTS
        )
        assertEquals(
            setOf(
                "github.com",
                "release-assets.githubusercontent.com",
                "objects.githubusercontent.com",
            ),
            UpdateTransportPolicy.DOWNLOAD_HOSTS
        )
    }

    @Test
    fun validateHttpsUriAcceptsOfficialHostsAndRejectsUnsafeForms() {
        val valid = listOf(
            "https://api.github.com/repos/musiyun124/Shixin/releases/latest",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/app.apk",
            "https://release-assets.githubusercontent.com/assets/123?token=abc",
            "https://objects.githubusercontent.com/path/file.apk",
            "https://github.com:443/musiyun124/Shixin/releases/latest",
        )
        for (url in valid) {
            assertEquals(url, UpdateTransportPolicy.validateHttpsUri(
                url,
                UpdateTransportPolicy.METADATA_HOSTS,
                "untrusted"
            ).toString())
        }

        val invalid = listOf(
            "http://github.com/musiyun124/Shixin/releases/latest",
            "https://github.com/musiyun124/Shixin/releases/latest#frag",
            "https://github.com/musiyun124/Shixin/releases/latest#",
            "https://user@github.com/musiyun124/Shixin/releases/latest",
            "https://github.com@evil.example/path",
            "https://github.com:444/musiyun124/Shixin/releases/latest",
            "https://github.com./musiyun124/Shixin/releases/latest",
            "https://evil.example/musiyun124/Shixin/releases/latest",
            "https://sub.github.com/musiyun124/Shixin/releases/latest",
            "https://raw.githubusercontent.com/musiyun124/Shixin/main/update.json",
            "https://github.com/%ZZ",
            "https:github.com/musiyun124/Shixin/releases/latest",
        )
        for (url in invalid) {
            val error = assertUpdateFailure {
                UpdateTransportPolicy.validateHttpsUri(
                    url,
                    UpdateTransportPolicy.METADATA_HOSTS,
                    "untrusted"
                )
            }
            assertEquals("untrusted", error.message)
        }
    }

    @Test
    fun redirectTrackerFollowsAllowedCrossHostAndRelativeRedirects() {
        val tracker = RedirectTracker(
            allowedHosts = UpdateTransportPolicy.DOWNLOAD_HOSTS,
            maxRedirects = 5,
            untrustedMessage = "untrusted"
        )
        val start = tracker.start(
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/app.apk"
        )
        val crossHost = tracker.follow(
            start,
            "https://release-assets.githubusercontent.com/assets/123?token=abc"
        )
        assertEquals(
            "https://release-assets.githubusercontent.com/assets/123?token=abc",
            crossHost.toString()
        )
        val relative = tracker.follow(
            crossHost,
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/other.apk"
        )
        assertEquals(
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/other.apk",
            relative.toString()
        )
        val sameHostRelative = tracker.follow(relative, "/musiyun124/Shixin/releases/download/v0.6.160/final.apk")
        assertEquals(
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/final.apk",
            sameHostRelative.toString()
        )
    }

    @Test
    fun redirectTrackerRejectsInvalidTargetsAndMissingLocation() {
        fun newTracker(): Pair<RedirectTracker, java.net.URI> {
            val tracker = RedirectTracker(
                allowedHosts = UpdateTransportPolicy.DOWNLOAD_HOSTS,
                maxRedirects = 5,
                untrustedMessage = "untrusted"
            )
            val start = tracker.start("https://github.com/a/b")
            return tracker to start
        }

        val (tracker, current) = newTracker()
        assertEquals(
            "服务器返回了无效的重定向",
            assertUpdateFailure { tracker.follow(current, null) }.message
        )
        assertEquals(
            "服务器返回了无效的重定向",
            assertUpdateFailure { tracker.follow(current, "  ") }.message
        )
        assertEquals(
            "服务器返回了无效的重定向",
            assertUpdateFailure { tracker.follow(current, "http://[bad") }.message
        )

        val untrustedTargets = listOf(
            "http://release-assets.githubusercontent.com/assets/1",
            "https://evil.example/assets/1",
            "https://raw.githubusercontent.com/a/b",
            "https://github.com/a/b#fragment",
            "https://user@github.com/a/b",
            "https://github.com:8443/a/b",
        )
        for (target in untrustedTargets) {
            assertEquals(
                "untrusted",
                assertUpdateFailure { tracker.follow(current, target) }.message
            )
        }
    }

    @Test
    fun redirectTrackerRejectsLoopsIncludingCaseAndDotSegments() {
        val tracker = RedirectTracker(
            allowedHosts = UpdateTransportPolicy.DOWNLOAD_HOSTS,
            maxRedirects = 5,
            untrustedMessage = "untrusted"
        )
        val start = tracker.start("https://github.com/a/b")
        assertEquals(
            "更新地址发生重定向环路",
            assertUpdateFailure { tracker.follow(start, "https://github.com/a/b") }.message
        )
        assertEquals(
            "更新地址发生重定向环路",
            assertUpdateFailure { tracker.follow(start, "https://GITHUB.COM/a/b") }.message
        )
        assertEquals(
            "更新地址发生重定向环路",
            assertUpdateFailure { tracker.follow(start, "https://github.com/x/../a/b") }.message
        )

        val otherTracker = RedirectTracker(
            allowedHosts = UpdateTransportPolicy.DOWNLOAD_HOSTS,
            maxRedirects = 5,
            untrustedMessage = "untrusted"
        )
        val first = otherTracker.start("https://github.com/a")
        val second = otherTracker.follow(first, "https://github.com/b")
        assertEquals(
            "更新地址发生重定向环路",
            assertUpdateFailure { otherTracker.follow(second, "https://github.com/a") }.message
        )
    }

    @Test
    fun redirectTrackerEnforcesMaxRedirectCount() {
        val tracker = RedirectTracker(
            allowedHosts = UpdateTransportPolicy.DOWNLOAD_HOSTS,
            maxRedirects = 2,
            untrustedMessage = "untrusted"
        )
        val first = tracker.start("https://github.com/0")
        val second = tracker.follow(first, "https://github.com/1")
        val third = tracker.follow(second, "https://github.com/2")
        assertEquals(
            "更新地址重定向次数过多",
            assertUpdateFailure { tracker.follow(third, "https://github.com/3") }.message
        )
    }

    @Test
    fun validateDeclaredDownloadLengthChecksUnknownLimitAndExpected() {
        UpdateTransportPolicy.validateDeclaredDownloadLength(-1L, 100L, 1000L)
        UpdateTransportPolicy.validateDeclaredDownloadLength(100L, 100L, 1000L)
        UpdateTransportPolicy.validateDeclaredDownloadLength(1000L, 1000L, 1000L)

        assertEquals(
            "更新包大小超出限制，已取消下载",
            assertUpdateFailure {
                UpdateTransportPolicy.validateDeclaredDownloadLength(1001L, 100L, 1000L)
            }.message
        )
        assertEquals(
            "更新包大小与更新信息不一致，请重新检查更新",
            assertUpdateFailure {
                UpdateTransportPolicy.validateDeclaredDownloadLength(99L, 100L, 1000L)
            }.message
        )
    }

    @Test
    fun validateDeclaredMetadataLengthRejectsTooLarge() {
        UpdateTransportPolicy.validateDeclaredMetadataLength(-1L, 100L)
        UpdateTransportPolicy.validateDeclaredMetadataLength(100L, 100L)
        assertEquals(
            "更新信息过大，请前往发布页查看",
            assertUpdateFailure {
                UpdateTransportPolicy.validateDeclaredMetadataLength(101L, 100L)
            }.message
        )
    }

    @Test
    fun remainingTimeoutMsRoundsUpAndExpiresAtDeadline() {
        assertEquals(10L, UpdateTransportPolicy.remainingTimeoutMs(10_000_000L, 0L))
        assertEquals(1L, UpdateTransportPolicy.remainingTimeoutMs(10_000_000L, 9_000_001L))
        assertEquals(1L, UpdateTransportPolicy.remainingTimeoutMs(10_000_000L, 9_999_999L))
        assertNull(UpdateTransportPolicy.remainingTimeoutMs(10_000_000L, 10_000_000L))
        assertNull(UpdateTransportPolicy.remainingTimeoutMs(10_000_000L, 10_000_001L))
    }

    @Test
    fun readMetadataUtf8DecodesStrictUtf8AndRejectsInvalidEncoding() {
        val json = "{\"versionName\":\"0.6.160\",\"notes\":\"修复问题\"}"
        val bytes = json.toByteArray(Charsets.UTF_8)
        val decoded = UpdateTransportPolicy.readMetadataUtf8(
            input = ByteArrayInputStream(bytes),
            maxBytes = 1024L,
            deadlineNanos = 1_000L,
            timeoutMessage = "timeout",
            nowNanos = { 0L },
            checkActive = {}
        )
        assertEquals(json, decoded)

        val error = assertUpdateFailure {
            UpdateTransportPolicy.readMetadataUtf8(
                input = ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28)),
                maxBytes = 1024L,
                deadlineNanos = 1_000L,
                timeoutMessage = "timeout",
                nowNanos = { 0L },
                checkActive = {}
            )
        }
        assertTrue(error.message!!.contains("编码"))
    }

    @Test
    fun readMetadataUtf8RejectsOversizeAndDeadlineAfterFinalRead() {
        assertEquals(
            "更新信息过大，请前往发布页查看",
            assertUpdateFailure {
                UpdateTransportPolicy.readMetadataUtf8(
                    input = ByteArrayInputStream("12345".toByteArray()),
                    maxBytes = 4L,
                    deadlineNanos = 1_000L,
                    timeoutMessage = "timeout",
                    nowNanos = { 0L },
                    checkActive = {}
                )
            }.message
        )

        val deadline = 100L
        var now = 0L
        val finalReadPastDeadline = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                now = deadline
                return -1
            }
        }
        assertEquals(
            "timeout",
            assertUpdateFailure {
                UpdateTransportPolicy.readMetadataUtf8(
                    input = finalReadPastDeadline,
                    maxBytes = 100L,
                    deadlineNanos = deadline,
                    timeoutMessage = "timeout",
                    nowNanos = { now },
                    checkActive = {}
                )
            }.message
        )
    }

    @Test
    fun readMetadataUtf8HonorsCancellation() {
        assertThrows(CancellationException::class.java) {
            UpdateTransportPolicy.readMetadataUtf8(
                input = ByteArrayInputStream("{}".toByteArray()),
                maxBytes = 100L,
                deadlineNanos = 1_000L,
                timeoutMessage = "timeout",
                nowNanos = { 0L },
                checkActive = { throw CancellationException("cancelled") }
            )
        }
        // Cancellation after the input read must also propagate.
        var active = true
        assertThrows(CancellationException::class.java) {
            UpdateTransportPolicy.readMetadataUtf8(
                input = object : InputStream() {
                    override fun read(): Int = -1
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        active = false
                        return -1
                    }
                },
                maxBytes = 100L,
                deadlineNanos = 1_000L,
                timeoutMessage = "timeout",
                nowNanos = { 0L },
                checkActive = { if (!active) throw CancellationException("cancelled") }
            )
        }
    }

    @Test
    fun copyDownloadBodyCopiesExactBytesAndReportsProgress() {
        val payload = "hello world".toByteArray()
        val output = ByteArrayOutputStream()
        val progress = ArrayList<Pair<Long, Long>>()
        val written = UpdateTransportPolicy.copyDownloadBody(
            input = ByteArrayInputStream(payload),
            output = output,
            expectedBytes = payload.size.toLong(),
            maxBytes = 100L,
            deadlineNanos = 1_000L,
            timeoutMessage = "timeout",
            nowNanos = { 0L },
            checkActive = {},
            onProgress = { done, total -> progress.add(done to total) }
        )
        assertEquals(payload.size.toLong(), written)
        assertTrue(payload.contentEquals(output.toByteArray()))
        assertEquals(0L to payload.size.toLong(), progress.first())
        assertEquals(payload.size.toLong() to payload.size.toLong(), progress.last())
    }

    @Test
    fun copyDownloadBodyRejectsWrongSizeAndOversize() {
        assertEquals(
            "更新包下载不完整，请重新下载",
            assertUpdateFailure {
                UpdateTransportPolicy.copyDownloadBody(
                    input = ByteArrayInputStream("abc".toByteArray()),
                    output = ByteArrayOutputStream(),
                    expectedBytes = 5L,
                    maxBytes = 10L,
                    deadlineNanos = 1_000L,
                    timeoutMessage = "timeout",
                    nowNanos = { 0L },
                    checkActive = {},
                    onProgress = { _, _ -> }
                )
            }.message
        )
        assertEquals(
            "更新包大小超出预期，已中止下载",
            assertUpdateFailure {
                UpdateTransportPolicy.copyDownloadBody(
                    input = ByteArrayInputStream("abcdef".toByteArray()),
                    output = ByteArrayOutputStream(),
                    expectedBytes = 5L,
                    maxBytes = 10L,
                    deadlineNanos = 1_000L,
                    timeoutMessage = "timeout",
                    nowNanos = { 0L },
                    checkActive = {},
                    onProgress = { _, _ -> }
                )
            }.message
        )
        assertEquals(
            "更新包大小超出预期，已中止下载",
            assertUpdateFailure {
                UpdateTransportPolicy.copyDownloadBody(
                    input = ByteArrayInputStream("abcdef".toByteArray()),
                    output = ByteArrayOutputStream(),
                    expectedBytes = 10L,
                    maxBytes = 5L,
                    deadlineNanos = 1_000L,
                    timeoutMessage = "timeout",
                    nowNanos = { 0L },
                    checkActive = {},
                    onProgress = { _, _ -> }
                )
            }.message
        )
    }

    @Test
    fun copyDownloadBodyHonorsCancellationAndDeadlineIncludingFinalRead() {
        assertThrows(CancellationException::class.java) {
            UpdateTransportPolicy.copyDownloadBody(
                input = ByteArrayInputStream("abc".toByteArray()),
                output = ByteArrayOutputStream(),
                expectedBytes = 3L,
                maxBytes = 10L,
                deadlineNanos = 1_000L,
                timeoutMessage = "timeout",
                nowNanos = { 0L },
                checkActive = { throw CancellationException("cancelled") },
                onProgress = { _, _ -> }
            )
        }

        val deadline = 100L
        var now = 0L
        val finalReadPastDeadline = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                now = deadline
                return -1
            }
        }
        assertEquals(
            "timeout",
            assertUpdateFailure {
                UpdateTransportPolicy.copyDownloadBody(
                    input = finalReadPastDeadline,
                    output = ByteArrayOutputStream(),
                    expectedBytes = 0L,
                    maxBytes = 10L,
                    deadlineNanos = deadline,
                    timeoutMessage = "timeout",
                    nowNanos = { now },
                    checkActive = {},
                    onProgress = { _, _ -> }
                )
            }.message
        )
    }

    @Test
    fun cacheCleanupPredicatesOnlyTargetOwnedStaleFiles() {
        val now = 10L * 24L * 60L * 60L * 1000L
        val maxAge = UpdateTransportPolicy.CACHE_MAX_AGE_MS
        val name = "shixin-180-01234567-89ab-cdef-0123-456789abcdef.apk"
        assertTrue(UpdateTransportPolicy.isStaleCacheApk(name, now - maxAge - 1L, now))
        assertFalse(UpdateTransportPolicy.isStaleCacheApk(name, now - maxAge, now))
        assertFalse(UpdateTransportPolicy.isStaleCacheApk(name, now - 1L, now))
        assertFalse(UpdateTransportPolicy.isStaleCacheApk("other-$name", now - maxAge - 1L, now))
        assertFalse(UpdateTransportPolicy.isStaleCacheApk("shixin-180.apk.part", now - maxAge - 1L, now))
        assertTrue(UpdateTransportPolicy.isStaleCacheApk(name, 0L, now))

        assertTrue(UpdateTransportPolicy.isLeftoverPartFile("$name.part"))
        assertFalse(UpdateTransportPolicy.isLeftoverPartFile(name))
        assertFalse(UpdateTransportPolicy.isLeftoverPartFile("other.part"))
    }
}
