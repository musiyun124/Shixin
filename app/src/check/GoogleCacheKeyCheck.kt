package app.shixin.mail

fun main() {
    val mail = Letter(7L, "sender@example.org", "Hello", 123L, false, false,
        "Hello 😀 https://example.org", 2, "<p>Hello</p>", messageId="<fixed-sample>")
    val owner = fingerprint("2", "account-a@example.org")
    val key = googleCacheRef(owner, mail)
    check(key.startsWith(googleCachePrefix(mail)))
    check(key == googleCacheRef(owner, mail.copy(unread=true, star=true)))
    check(key != googleCacheRef(fingerprint("2", "account-b@example.org"), mail))
    check(key != googleCacheRef(fingerprint("3", "account-a@example.org"), mail))
    check(key != googleCacheRef(owner, mail.copy(body="Changed")))
    check(key != googleCacheRef(owner, mail.copy(html="<p>Changed</p>")))
    check(key != googleCacheRef(owner, mail.copy(title="Changed")))
    check(key != googleCacheRef(owner, mail.copy(messageId="<other>")))
    check(key != googleCacheRef(owner, mail.copy(uid=8)))
    check(googleCachePrefix(mail) == googleCachePrefix(mail.copy(body="Changed")))
    check(!key.contains("example") && !key.contains("Hello"))
    check(key.startsWith("gtx-v2:") && googleCachePrefix(mail).startsWith("gtx-v2:"))
    val legacyPrefix = googleLegacyCachePrefix(mail)
    check(legacyPrefix.startsWith("gtx-v1:") && legacyPrefix.endsWith(googleMailScope(mail) + ":"))
    check(googleCachePrefixes(mail) == listOf(googleCachePrefix(mail), legacyPrefix))
    val legacyKey = legacyPrefix + fingerprint(owner, mail.title, mail.body.orEmpty(), mail.html.orEmpty(), "zh-CN", "google-gtx-v1")
    check(key != legacyKey && legacyKey.startsWith(legacyPrefix))
    println("Google GTX cache keys: v2 prefix, legacy v1 cleanup, owner/mail isolation, source invalidation and stable flag changes passed")
}
