#!/usr/bin/env python3
"""170 static production wiring gates, not device/functional tests.

Check actual call sites and ordering, not a Python simulation of Kotlin behavior.
These checks cannot establish network timing, cancellation races or visual results.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / 'app/src/main/kotlin/app/shixin/mail'


def source(name):
    # Ignore comments without turning https:// inside string literals into a comment.
    raw = (MAIN / (name + '.kt')).read_text(encoding='utf-8')
    tokens = r'(""".*?"""|"(?:\\.|[^"\\\n])*")|/\*.*?\*/|//[^\n]*'
    return re.sub(tokens, lambda m: m.group(1) or '', raw, flags=re.S)


def between(text, start, end):
    left = text.index(start)
    return text[left:text.index(end, left + len(start))]


class Mail170SourceTests(unittest.TestCase):
    def ordered(self, text, *tokens):
        offset = 0
        for token in tokens:
            pos = text.find(token, offset)
            self.assertNotEqual(pos, -1, f'Missing or out of order: {token}')
            offset = pos + len(token)

    def test_explicit_probe_only_opens_read_only_inbox_and_checks_validity(self):
        verify = source('ImapSetupVerify')
        probe = between(verify, 'object RealImapVerifyTransport', 'class ImapVerifyRuntime')
        self.ordered(probe, 'withMailStore(user, secret, cfg, session)', 'session.notifyInbox()',
                     'store.getFolder(cfg.imapPrefix + "INBOX")', 'folder.open(Folder.READ_ONLY)',
                     'session.ensureActive()', 'if (folder.uidValidity <= 0L) throw')
        self.assertNotRegex(verify, r'MailRouting\.|READ_WRITE|\.setFlag|\.getMessage|\.fetch\(|receive\(|\.saveBody\(')
        self.ordered(verify, 'normalizeExplicitImapConfig(cfg, user)', 'ImapVerifyError.CONFIG',
                     'transport.verify(explicit, user, secret, session)', 'session.completeVerified()')

    def test_probe_keeps_tls_checks_and_tracks_live_store_and_sockets(self):
        store = between(source('Qq'), 'verify:ImapVerifySession?', 'internal fun receive(')
        self.ordered(store, 'explicit ?: MailRouting.of(user)', '"mail.imap.starttls.required","true"',
                     'ImapTrackingSslSocketFactory(verify)', 'ImapTrackingSocketFactory(verify)',
                     'verify.attach{ val _ = runCatching { store.close() } }', 'store.connect(host,cfg.imapPort,user,key)')
        for scheme in ('imap', 'imaps'):
            self.assertIn(f'"mail.{scheme}.ssl.checkserveridentity","true"', store)
            self.assertIn(f'"mail.{scheme}.ssl.socketFactory.fallback","false"', store)
        verify = source('ImapSetupVerify')
        self.assertIn('SSLSocketFactory.getDefault()', verify)
        self.assertIn('params.endpointIdentificationAlgorithm = "HTTPS"', verify)
        self.assertGreaterEqual(verify.count('session.attach { val _ = runCatching { socket.close() } }'), 2)

    def test_cancellation_and_deadline_stop_worker_and_share_one_terminal_decision(self):
        verify = source('ImapSetupVerify')
        self.assertIn('IMAP_VERIFY_TIMEOUT_MS = 20_000L', verify)
        self.ordered(verify, 'private fun finish(', 'synchronized(lock)', 'if (state != State.RUNNING) return false',
                     'state = next', 'resources.asReversed()', 'closeAsync { closing.forEach')
        self.ordered(verify, 'timeoutMs: Long = IMAP_VERIFY_TIMEOUT_MS', 'suspendCancellableCoroutine {',
                     'runtime.closeAsync(close)', 'session.setInboxCallback(onInbox)',
                     'if (!done.compareAndSet(false, true)) return', 'continuation.invokeOnCancellation',
                     'session.cancel()', 'taskFuture.getAndSet(null)?.cancel(true)', 'runtime.schedule(timeoutMs',
                     'if (session.timeout())', 'taskFuture.getAndSet(null)?.cancel(true)',
                     'complete(ImapVerifyResult.TimedOut)', 'runtime.submit {')
        self.assertNotRegex(verify, r'\.(?:localizedMessage|message)\b|printStackTrace\(')

    def test_new_setup_verifies_before_pending_commit_and_rechecks_visit_and_generation(self):
        main = source('MainActivity')
        self.ordered(main, 'fun submitAccount(', 'if (visit.isNew)', 'submitNewImapAccount(', 'return', 'job(')
        setup = between(main, 'fun submitNewImapAccount(', 'fun submitAccount(')
        self.ordered(setup, 'ImapSetupStage.VERIFYING', 'AccountSetupClaims.claim(', 'verifyNewImapAccount(',
                     'verification !is ImapVerifyResult.Verified', 'return@job imapVerifyFailureMessage(verification)',
                     'imapSetupBeginCommit(', 'imapVerifyVisit!==visit', 'active!==visit', 'if(!commitReady)return@job',
                     'visit.resolve(stores.headers(),address)', 'checked.generation!=target.generation', 'ensureActive()',
                     'NonCancellable', 'db.beginPendingSetup(identity,secret)', 'db.saveAccountSettings(',
                     'published=db.completeSetupPending(identity)', 'if(published) "" else',
                     'if(!published && db.rollbackPendingSetup(identity))MailRouting.remove(checked.address)',
                     'AccountSetupClaims.release(target.slot,identity.gen)')
        self.assertNotRegex(setup, r'receive\(|MailRouting\.put\(|\.syncNewImapAccount\(')
        self.assertNotRegex(setup.split('verifyNewImapAccount(', 1)[0], r'beginPendingSetup|saveAccountSettings|updateMeta')

    def test_verification_cancel_is_visit_scoped_and_not_available_during_commit(self):
        ui = source('ImapSetupUi')
        self.assertIn('stage == ImapSetupStage.VERIFYING && busy && sameVisit', ui)
        self.assertIn('if (stage == ImapSetupStage.VERIFYING) ImapSetupStage.COMMITTING else null', ui)
        self.ordered(source('AccountUi'), 'if (verifying)', 'Action("取消验证", enabled = true', 'cancelVerify()')
        main = source('MainActivity')
        self.ordered(main, 'fun cancelNewAccountVerification(', 'if(!imapSetupCanCancel(',
                     'imapVerifyVisit===visit', 'activeJob?.cancel()')
        self.assertEqual(main.count('cancelVerify={cancelNewAccountVerification(visit,false)}'), 2)
        self.assertGreaterEqual(main.count('cancelNewAccountVerification(visit,true)'), 2)
        self.ordered(main, 'verifyNewImapAccount(normalized,address,secret,onInbox={', 'scope.launch(Dispatchers.Main)',
                     'attempt?.isActive==true', 'imapSetupCanCancel(imapSetupStage,busy,imapVerifyVisit===visit)',
                     'note="正在检查收件箱…"')

    def test_first_sync_follows_publication_for_exact_identity_outside_setup_job(self):
        main = source('MainActivity')
        self.ordered(main, 'fun launchNewImapBackgroundSync(', 'NewImapSyncNotice(success.slot,success.identity,',
                     'scope.launch{', 'snapshotFlow{snapshot.accounts.any(pending::matchesAccount)}.first{it}',
                     'if(!published)NEW_IMAP_FIRST_SYNC_RETRY else', 'stores.syncNewImapAccount(success.slot,success.identity,limit)',
                     'if(newImapSyncNoticeState===pending)', 'newImapSyncNoticeState?.displayFor(accounts,scopeSlot)')
        self.ordered(main, 'fun submitNewImapAccount(', 'done = { result ->', 'if(result.isEmpty())',
                     'launchNewImapBackgroundSync(ImapSetupSuccess(target.slot,identity),limit)')
        self.assertIn('newImapFirstSync(this,slot,expected,limit)', source('Accounts'))
        self.ordered(source('ImapSetupUi'), 'fun NewImapSyncNotice.matchesAccount(', 'account.slot == slot',
                     'account.address == identity.user', 'account.oauth == identity.oauth', 'account.generation == identity.gen',
                     '(scopeSlot < 0 || scopeSlot == slot) && accounts.any { matchesAccount(it) }')

    def test_first_envelope_commit_precedes_optional_body_fill_outside_sync_lock(self):
        sync = source('NewImapSync')
        self.ordered(sync, 'fun readNewImapAccount(', '!isPublishedAccount(meta)', 'ident != expected',
                     'fun newImapFirstSync(', 'MailSyncCoordinator.run(owner, SyncPolicy.WAIT',
                     'readNewImapAccount(cache, expected)', 'receive(', 'published.secret, limit, false, published.settings.autoCache,',
                     'expected = expected, cancelled = cancelled', '!isPublishedAccount(meta) || accountIdentity(meta) != expected',
                     'is SyncRun.Completed -> run.value', 'SyncRun.Skipped -> NEW_IMAP_FIRST_SYNC_BUSY')
        self.assertNotRegex(sync, r'\.list\(|BodyPrefetch|submitImapBodies|NewImapBackground|NewImapBodyScheduler')
        self.assertIn('setProperty("$prefix.peek","true")', source('Qq'))
        receive = between(source('Qq'), 'internal fun receive(', 'internal fun imapFolderBody(')
        self.ordered(receive, 'if(one>0&&mark) Folder.READ_WRITE else Folder.READ_ONLY', 'if(one>0){',
                     'db.find(one)', 'row.sameSource(source)', 'val content=text(msg)',
                     'if(mark)msg.setFlag(Flags.Flag.SEEN,true)', 'db.saveBody(ident,base,content,mark)')
        listing = receive.split('val coverage=if(validityReset)', 1)[1]
        self.assertNotRegex(listing, r'\btext\(|\.content\b|\.inputStream\b|imapFolderBody|saveBody\(|\.list\(|\.setFlag|\.copy\(body=')
        self.ordered(listing, 'runImapInboxCoverage(', 'commit={state,messages,reset,head->', 'val rows=messages.map',
                     'm.imapEnvelope(id,db.slot)', 'if(cancelled())throw', 'db.withLock{', 'checkLocal()',
                     'db.commit(ident,synced,rows,reset,old){checkCancelled()}', 'if(eager && cfg.autoCache && rows.isNotEmpty()',
                     'submitImapBodies(db,ident,validity,sourceTag,cfg,key,rows)', 'runImapReconcile(')
        self.assertEqual(receive.count('submitImapBodies('), 1)
        queue = source('BodyPrefetch')
        self.ordered(queue, 'PARALLELISM = 2', 'running.size >= PARALLELISM', 'it.slot !in running',
                     '!MailSyncCoordinator.isRunning(it.owner)', 'running[page.slot] = page', 'scope.launch { execute(page)',
                     'fun <T> foreground(', 'it.stopped = true', 'interrupted.work.cancel()', 'fun execute(',
                     'MailSyncCoordinator.isRunning(page.owner)', 'page.work.run { !page.stopped }', 'page.work.renewed()')
        background = source('ImapBodyPrefetch')
        self.assertNotRegex(queue + background, r'MailSyncCoordinator\.run\(|READ_WRITE|\.setFlag|\.list\(')
        self.ordered(background, 'fun submitImapBodies(', '.register(CachedImapBodies(cache), rows)',
                     'fingerprint(slot.toString(), expected.user.lowercase())', 'fun register(',
                     'BodyPrefetch.submit(id, owner, work)', 'store.withLock', 'if (!eligible(store.info()))',
                     'store.hasBody(mail)',
                     'fingerprint("imap", owner, expected.gen, source, validity.toString()', 'submit(slot, owner, ImapBodyWork(')
        self.ordered(background, 'withMailStore(plan.expected.user, plan.secret, plan.settings, session)',
                     'folder.open(Folder.READ_ONLY)', 'folder.getUIDNotSticky()', 'folder.uidValidity != plan.validity',
                     'checkSelection()', 'folder.getMessageByUID(mail.uid)', 'checkSelection()', 'folder.getUID(message) != mail.uid',
                     'message.imapEnvelope(mail.uid, mail.slot).sameSource(mail)', 'checkSelection()',
                     'imapFolderBody(message)', 'checkSelection()', 'folder.getUID(message) == mail.uid')

    def test_background_rechecks_published_source_and_yields_to_existing_foreground_body(self):
        sync = source('ImapBodyPrefetch')
        self.ordered(sync, 'class CachedImapBodies', 'override fun save(', 'cache.saveBody(expected, current, body, false)',
                     'fun eligible(meta:', '!isPublishedAccount(meta)', 'accountIdentity(meta) != expected',
                     'meta.optLong("v") != validity', 'meta.optString("key") != secret',
                     'latest.autoCache && latest == settings', 'imapCoverageSource(meta) == source',
                     'ImapInboxCoverage.fromJson(meta.optJSONObject(IMAP_COVERAGE_KEY), validity, source) != null')
        self.ordered(sync, 'private fun current(candidate:', 'MailSyncCoordinator.isRunning(plan.owner)',
                     'if (!plan.eligible(store.info())) throw AccountChanged()',
                     'store.find(candidate.uid)', 'row.uid != candidate.uid', 'row.sourceKey() != candidate.sourceKey',
                     'store.hasBody(row)', 'return row')
        self.ordered(sync, 'override fun cancel()', 'stopped = true', 'tracked?.cancel()', 'override fun renewed()',
                     'override fun run(', '!stopped && active()', 'if (!live()', 'delay(BODY_RECHECK_MS)',
                     'eligible()', 'this@ImapBodyWork.cancel()', 'while (live()', 'MAX_CONSECUTIVE_DISCONNECTS',
                     'MAX_DISCONNECTS', 'store.withLock { current(candidate) }', 'base != null && live()',
                     'fetch(candidate, base, ::live)', 'body != null && live()', 'store.withLock', 'current(candidate)',
                     'row.sameSource(base) && live()', 'store.save(plan.expected, row, body)', 'watcher.cancel()', 'closeConnection()')
        self.ordered(sync, 'private fun fetch(', 'tracked ?: ImapVerifySession()', 'if (!live())', 'AtomicBoolean()',
                     'ImapVerifyRuntime.shared.schedule(timeoutMs)', 'done.compareAndSet(false, true)', 'session.timeout()',
                     'reader ?: open(session)', 'store.withLock { current(candidate)?.sameSource(base)',
                     'session.ensureActive()', 'match && live()', 'connection.fetch(base)', 'deadline.cancel(false)',
                     '!done.compareAndSet(false, true)', 'if (!live())', 'expired ->', 'ImapVerifyError.AUTH',
                     'return result.getOrNull()', 'closeConnection()', 'consecutive++', 'disconnects++')

    def test_inbox_prewarm_is_bounded_visible_idle_and_cancellable(self):
        policy = source('ReaderFirstPaintPolicy')
        self.ordered(policy, 'INBOX_WARM_LIMIT = 3', 'if (out.size >= limit) break', 'if (mail.hasBody) continue',
                     'if (!seen.add(mail.identity)) continue', 'fun inboxWarmAllowed(', 'route == "home"',
                     'page == 0', 'openIdentity == 0L', '!remoteFilter', 'query.isEmpty()', 'ready &&',
                     '!busy', '!preparing', 'accountCount > 0', '!scrolling')
        self.ordered(source('MainActivity'), 'if(!inboxWarmAllowed(', 'entryMain=entryState==AppEntryState.MAIN',
                     'if(list.isScrollInProgress)emptyList', 'list.layoutInfo.visibleItemsInfo', 'collectLatest{ keys',
                     'delay(150)', 'inboxWarmSelection(out.map{it.mail},INBOX_WARM_LIMIT)',
                     'accountNow.generation!=target.mail.generation', 'withContext(Dispatchers.IO)',
                     '.warmBody(target.letter,target.mail.generation)')

    def test_prewarm_only_fills_local_memory_and_hydrate_checks_memory_first(self):
        cache = source('Cache')
        warm = between(cache, 'fun warmBody(', 'fun loadBodyText(')
        self.ordered(warm, 'synchronized(lock)', 'warmBodyAllowed(isPublishedAccount(meta),accountIdentity(meta)?.gen,expectedGeneration)',
                     'envelope.sameSource(mail)', 'memoryBodyLocked(envelope)', 'readStoredBodyLocked(envelope)', 'rememberBodyLocked(')
        self.assertNotRegex(warm, r'MailDataBus|receive\(|\.sync\(|markRead|saveBody|writeBody|putBody')
        self.assertIn('if(before!=after)clearBodyMemoryLocked()', cache)
        self.assertIn('if(cached.key!=mail.sourceKey())', cache)
        hydrate = between(cache, 'fun hydrate(', 'fun warmBody(')
        self.ordered(hydrate, 'envelope.sameSource(mail)', 'memoryBodyLocked(envelope)', 'return@synchronized memory',
                     'readStoredBodyLocked(envelope)')

    def test_settled_reader_uses_local_body_before_sync_and_only_retries_failure(self):
        main = source('MainActivity')
        self.ordered(main, 'pagerState.settledPage', 'readerBodyLoadKey(settle,sourceKey,generation)', 'readerBeginHydrate(',
                     'withContext(Dispatchers.IO)', '.hydrate(target)', 'readerFinishHydrate(', 'if(!stillValid())return@collectLatest',
                     'ReaderLocalBody(settle,sourceKey,generation,hydratedBody,hydratedHtml)', 'readerPostHydrateAction(',
                     'sync(id=syncMail.uid', 'readerMarkFailed(', 'readerLocalBodyFor(readerLocalBody,mail.identity,pageSourceKey,pageAcc.generation)',
                     'readerBodyDecision(', 'ReaderBodyView.FAILED->Action("重试下载正文"', 'readerRetryTick++')
        policy = source('ReaderFirstPaintPolicy')
        self.ordered(policy, 'if (hasContent) return ReaderBodyDecision(ReaderBodyView.CONTENT, false, false, false)',
                     'downloading ->', 'hydrating ->', 'failed -> ReaderBodyDecision(ReaderBodyView.FAILED, hasPreview, true, false)',
                     'it.identity == identity && it.sourceKey == sourceKey && it.generation == generation')

    def test_attachment_listing_is_silent_but_keeps_cache_errors_retry_and_transfer_cancel(self):
        files = source('AttachmentUi')
        listing = between(files, 'LaunchedEffect(enabled, attempt)', 'fun begin(file:')
        self.ordered(listing, 'if (!enabled || files != null)', 'vault.read(owner, LocalVault.FILES',
                     'withContext(Dispatchers.IO) { source().list() }', 'vault.write(owner, LocalVault.FILES',
                     'catch (e:CancellationException) { throw e }', 'error=trouble(e)')
        self.assertNotRegex(listing, r'delay\(|progress\s*=|listing\s*=')
        self.assertNotIn('正在获取附件列表', files)
        self.ordered(files, 'progress="正在读取附件', 'Action(if(cancelling)', 'Action("重试",ready)', 'attempt++')

    def test_html_first_paint_keeps_local_render_isolated_from_remote_and_legacy_html(self):
        reader = source('Reader')
        self.ordered(reader, 'fun HtmlReader(', 'key(owner,html){', 'if(html.startsWith(MAIL_HTML_VERSION))html else',
                     'withContext(Dispatchers.Default){parseBody(html,true)', 'ReaderDocument(source,',
                     'fun rememberReaderLoad(', 'if(!enabled)return ReaderLoad.Idle',
                     'RenderMemoryCache.shared.get(owner,renderCacheKey(html,remote))', 'loadSharedRender(owner,html,remote,vault)')
        self.ordered(reader, 'fun ReaderDocument(', 'rememberReaderLoad(owner,html,true,vault,needRemote)',
                     'readerRequiresLocalLayout(html)', 'rememberReaderLoad(owner,html,false,vault,needsLocal && remoteLoaded==null)',
                     'readerSafePreview(html)', 'readerDisplayedRender(needRemote,remoteLoaded?.mail,localLoaded?.mail,',
                     'key(renderedContent)', 'withContext(Dispatchers.Default){readerRenderHasVisibleContent(', 'if(pendingContent)return')
        self.ordered(source('Pictures'), 'fun readerSafePreview(', '!html.startsWith(MAIL_HTML_VERSION)) return null',
                     'return RenderedMail(html,0,null)')

    def test_image_policy_gates_automatic_manual_and_https_download_paths(self):
        pictures = source('Pictures')
        self.ordered(pictures, 'uri.scheme.equals("https",true)&&uri.userInfo==null&&uri.port in listOf(-1,443)',
                     'policy==2 || (policy==1 && onWifi)', 'remote && hasRemoteImages',
                     'policy!=3 && hasRemoteImages && !remote', 'policy==3 && !remote && hasRemoteImages && !renderedHasContent',
                     'fun pictures(', 'if(remote)', 'it.startsWith("https://",true)', 'downloadPicture(url,cap)')
        self.ordered(source('Reader'), 'getInt("remoteImages",2)', 'TRANSPORT_WIFI', 'readerRemoteImagesAllowed(policy,wifi)',
                     'readerNeedsRemoteRender(remote,hasRemoteImages)', 'val manual=readerManualImageActionAllowed(policy,remote,hasRemoteImages)',
                     'if(manual)Action("加载本封图片"){remote=true}', 'readerMissingPage(policy,remote,hasRemoteImages,',
                     'ReaderMissingPage.BLOCKED->T("已按设置不加载远程图片"')

    def test_webview_blocks_network_file_content_and_requires_link_confirmation(self):
        reader = source('Reader')
        self.ordered(reader, 'Confirm("在浏览器打开外部链接？"', 'Intent(Intent.ACTION_VIEW, link)',
                     'Content-Security-Policy', 'googleIncrementalCsp(nonce)', 'allowFileAccess=false', 'allowContentAccess=false',
                     'domStorageEnabled=false', 'blockNetworkLoads=true', 'blockNetworkImage=true',
                     'override fun shouldOverrideUrlLoading(', 'r.hasGesture()&&r.isForMainFrame&&u.scheme in listOf("https","http")',
                     'u.userInfo==null)onLink(view,u)', 'return true', 'loadDataWithBaseURL("https://mail.invalid/"')
        self.assertNotRegex(reader, r'blockNetwork(?:Loads|Image)\s*=\s*false|addJavascriptInterface\(')

    def test_unknown_or_empty_accounts_cannot_enter_business_navigation_from_notifications(self):
        self.ordered(source('AppEntryPolicy'), 'if (!loaded)', 'if (loading) AppEntryState.LOADING else AppEntryState.LOAD_FAILED',
                     'if (accountCount > 0) AppEntryState.MAIN else AppEntryState.ADD_ACCOUNT')
        main = source('MainActivity')
        self.ordered(main, 'appEntryState(ready, busy, accounts.size)', 'LaunchedEffect(pendingOpenSlot,',
                     'if(entryState==AppEntryState.ADD_ACCOUNT){pendingOpen.value=null;return@LaunchedEffect}',
                     'if(entryState!=AppEntryState.MAIN || !ready || busy)return@LaunchedEffect',
                     'if(pendingRefresh>0 && ready && !busy && entryState==AppEntryState.MAIN) sync()',
                     'when (entryState)', 'AppEntryState.MAIN ->', 'AppEntryState.ADD_ACCOUNT ->',
                     'BackHandler(enabled = true)', 'AccountSetup(visit,', 'AppEntryState.LOADING ->', 'AppEntryState.LOAD_FAILED ->')


if __name__ == '__main__':
    unittest.main()
