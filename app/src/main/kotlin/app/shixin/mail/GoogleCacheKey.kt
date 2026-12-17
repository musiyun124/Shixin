package app.shixin.mail

/** Mail scope allows deletion of every content revision without exposing addresses in keys. */
internal fun googleMailScope(mail: Letter): String = fingerprint(
    mail.uid.toString(), mail.messageId, mail.time.toString(), mail.from, mail.title
)
internal fun googleCachePrefix(mail: Letter): String = "gtx-v1:${googleMailScope(mail)}:"
internal fun googleCacheRef(owner: String, mail: Letter): String = googleCachePrefix(mail) + fingerprint(
    owner, mail.title, mail.body.orEmpty(), mail.html.orEmpty(), "zh-CN", "google-gtx-v1"
)
