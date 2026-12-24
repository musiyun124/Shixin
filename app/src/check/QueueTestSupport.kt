// JVM-only test support: in-memory LocalVault and SharedPreferences/Context stubs.
// This file lives under app/src/check and is never compiled into the Android app.
package app.shixin.mail

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import javax.crypto.AEADBadTagException

internal class QueueTestPrefs(private val name: String) : SharedPreferences {
    private val data = LinkedHashMap<String, Any>()
    var failCommit: Boolean = false
    var commitCalls: Int = 0
    var applyCalls: Int = 0
    val raw: Map<String, Any> get() = data.toMap()
    override val all: Map<String, *> get() = data.toMap()

    override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue
    override fun getLong(key: String, defValue: Long): Long = (data[key] as? Long) ?: defValue

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val ops = ArrayList<Pair<String, Any?>>()
        override fun putString(key: String, value: String): SharedPreferences.Editor {
            ops.add(key to value); return this
        }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
            ops.add(key to value); return this
        }
        override fun remove(key: String): SharedPreferences.Editor {
            ops.add(key to null); return this
        }
        override fun commit(): Boolean {
            commitCalls++
            if (failCommit) return false
            for ((k, v) in ops) if (v == null) data.remove(k) else data[k] = v
            return true
        }
        override fun apply() {
            applyCalls++
            for ((k, v) in ops) if (v == null) data.remove(k) else data[k] = v
        }
    }

    fun resetCounters() { commitCalls = 0; applyCalls = 0 }
    fun seedString(key: String, value: String) { data[key] = value }
    override fun toString(): String = "QueueTestPrefs($name, keys=${data.keys})"
}

internal class QueueTestContext : Context() {
    private val prefs = HashMap<String, QueueTestPrefs>()
    override val applicationContext: Context get() = this
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        prefs.getOrPut(name) { QueueTestPrefs(name) }
    fun prefs(name: String): QueueTestPrefs = getSharedPreferences(name, 0) as QueueTestPrefs
}

// In-memory stand-in for the production encrypted LocalVault. It mirrors the
// transaction rollback and size limits so MailQueueStore runs its real logic.
internal class LocalVault private constructor() {
    companion object {
        private var instance: LocalVault? = null
        @Synchronized
        fun get(ctx: Context): LocalVault = instance ?: LocalVault().also { instance = it }
    }

    private data class Key(val owner: String, val kind: String, val ref: String)
    private data class Row(val value: String, val updated: Long)
    private val rows = LinkedHashMap<Key, Row>()
    private var seq = 0L

    var writeCalls = 0
    var readCalls = 0
    var deleteCalls = 0
    var refsCalls = 0
    var failWriteAt: Int = -1
    var writeFailure: ((String, String, String) -> Throwable?)? = null
    var deleteFailure: ((String, String, String) -> Throwable?)? = null
    var readFailure: ((String, String, String) -> Throwable?)? = null
    var failRefsException: Throwable? = null
    val corruptRefs = HashSet<String>()

    fun resetCounters() { writeCalls = 0; readCalls = 0; deleteCalls = 0; refsCalls = 0 }

    fun clearFaults() {
        failWriteAt = -1
        writeFailure = null
        deleteFailure = null
        readFailure = null
        failRefsException = null
        corruptRefs.clear()
    }

    fun read(owner: String, kind: String, ref: String): String? {
        readCalls++
        if (ref in corruptRefs) throw AEADBadTagException("bad tag")
        readFailure?.invoke(owner, kind, ref)?.let { throw it }
        return rows[Key(owner, kind, ref)]?.value
    }

    fun write(owner: String, kind: String, ref: String, value: String, max: Int = 900000) {
        writeCalls++
        if (failWriteAt == writeCalls) throw IOException("injected write failure")
        writeFailure?.invoke(owner, kind, ref)?.let { throw it }
        val bytes = value.toByteArray()
        require(bytes.size < max) { "payload too large" }
        rows[Key(owner, kind, ref)] = Row(value, ++seq)
    }

    fun refs(owner: String, kind: String): List<String> {
        refsCalls++
        failRefsException?.let { throw it }
        return rows.entries
            .filter { it.key.owner == owner && it.key.kind == kind }
            .sortedByDescending { it.value.updated }
            .map { it.key.ref }
    }

    fun delete(owner: String, kind: String, ref: String): Int {
        deleteCalls++
        deleteFailure?.invoke(owner, kind, ref)?.let { throw it }
        return if (rows.remove(Key(owner, kind, ref)) != null) 1 else 0
    }

    fun <R> atomic(action: () -> R): R {
        val snapshot = LinkedHashMap(rows)
        val seqSnapshot = seq
        try {
            return action()
        } catch (e: Throwable) {
            rows.clear()
            rows.putAll(snapshot)
            seq = seqSnapshot
            throw e
        }
    }

    fun count(owner: String, kind: String): Int =
        rows.keys.count { it.owner == owner && it.kind == kind }

    fun raw(owner: String, kind: String, ref: String): String? = rows[Key(owner, kind, ref)]?.value
}

internal fun resetCompanionInstance(className: String) {
    val outer = Class.forName(className)
    val direct = outer.declaredFields.firstOrNull { it.name == "instance" }
    if (direct != null) {
        direct.isAccessible = true
        direct.set(null, null)
        return
    }
    val companionField = outer.declaredFields.firstOrNull { it.name == "Companion" } ?: return
    companionField.isAccessible = true
    val companion = companionField.get(null) ?: return
    val instanceField = companion.javaClass.declaredFields.firstOrNull { it.name == "instance" } ?: return
    instanceField.isAccessible = true
    instanceField.set(companion, null)
}

internal fun resetMailQueueStoreSingletonForTest() =
    resetCompanionInstance("app.shixin.mail.MailQueueStore")

internal fun resetMailSyncStatusStoreSingletonForTest() =
    resetCompanionInstance("app.shixin.mail.MailSyncStatusStore")
