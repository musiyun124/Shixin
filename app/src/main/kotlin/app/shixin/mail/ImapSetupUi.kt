package app.shixin.mail

// Pure UI/cancellation policy for first-time IMAP account setup. The verification
// phase may be cancelled from the cancel action or back; once the short commit phase
// begins, cancellation is ignored so the same-generation pending transaction cannot
// be interrupted halfway through publication.
internal enum class ImapSetupStage { IDLE, VERIFYING, COMMITTING }

internal fun imapSetupIsVerifying(stage: ImapSetupStage, busy: Boolean, sameVisit: Boolean): Boolean =
    stage == ImapSetupStage.VERIFYING && busy && sameVisit

internal fun imapSetupCanCancel(stage: ImapSetupStage, busy: Boolean, sameVisit: Boolean): Boolean =
    imapSetupIsVerifying(stage, busy, sameVisit)

internal fun imapSetupBeginCommit(stage: ImapSetupStage): ImapSetupStage? =
    if (stage == ImapSetupStage.VERIFYING) ImapSetupStage.COMMITTING else null

internal fun imapSetupCancel(stage: ImapSetupStage): Boolean =
    stage == ImapSetupStage.VERIFYING

internal data class ImapSetupSuccess(
    val slot: Int,
    val identity: AccountIdentity
)

// Dedicated non-blocking notice for the background first sync of a newly published
// account. It is bound to the exact account identity and scope, so an old notice
// can never leak into another mailbox or a reused slot.
internal data class NewImapSyncNotice(
    val slot: Int,
    val identity: AccountIdentity,
    val message: String
)

internal fun NewImapSyncNotice.matchesAccount(account: Account): Boolean =
    account.slot == slot &&
        account.address == identity.user &&
        account.oauth == identity.oauth &&
        account.generation == identity.gen

internal fun NewImapSyncNotice.displayFor(accounts: List<Account>, scopeSlot: Int): String? =
    if ((scopeSlot < 0 || scopeSlot == slot) && accounts.any { matchesAccount(it) }) message else null

internal fun newImapSyncNotice(
    slot: Int,
    identity: AccountIdentity,
    message: String,
    accounts: List<Account>
): NewImapSyncNotice? =
    if (accounts.any {
            it.slot == slot && it.address == identity.user &&
                it.oauth == identity.oauth && it.generation == identity.gen
        }
    ) NewImapSyncNotice(slot, identity, message) else null
