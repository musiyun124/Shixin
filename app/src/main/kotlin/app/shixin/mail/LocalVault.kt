package app.shixin.mail

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal fun fingerprint(vararg fields:String):String {
    val digest = MessageDigest.getInstance("SHA-256")
    fields.forEach { s ->
        val bytes = s.toByteArray()
        digest.update("${bytes.size}:".toByteArray()); digest.update(bytes)
    }
    return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
}
internal val Account.owner get() = fingerprint(slot.toString(), address.lowercase())

// Independent of the IMAP cache: a mailbox UID reset must not erase a local draft.
internal class LocalVault private constructor(ctx:Context) : SQLiteOpenHelper(ctx,"extras.db",null,1) {
    companion object {
        private var instance:LocalVault? = null
        @Synchronized fun get(ctx:Context):LocalVault = instance ?: LocalVault(ctx.applicationContext).also { instance = it }
        const val CONFIG = "config"
        const val SETTINGS = "settings"
        const val DRAFT = "draft"
        const val TRANSLATION = "translation"
        const val RENDER = CacheStorageRules.RENDER
        const val FILES = CacheStorageRules.FILES
        const val FOLDER = "folder"
    }
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE local_data(owner TEXT, kind TEXT, ref TEXT, updated INTEGER, data BLOB NOT NULL, PRIMARY KEY(owner,kind,ref))")
    }
    override fun onUpgrade(db:SQLiteDatabase, old:Int, new:Int) = Unit
    private val key: SecretKey by lazy {
        val alias = "shixin.extras.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private fun decode(owner:String, kind:String, ref:String, bytes:ByteArray):String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes,0,12))
        c.updateAAD("$owner:$kind:$ref".toByteArray())
        return String(c.doFinal(bytes,12,bytes.size-12), Charsets.UTF_8)
    }
    fun read(owner:String,kind:String,ref:String):String? = readableDatabase.rawQuery(
        "SELECT data FROM local_data WHERE owner=? AND kind=? AND ref=?",arrayOf(owner,kind,ref)
    ).use { if (it.moveToFirst()) decode(owner,kind,ref,it.getBlob(0)) else null }
    fun write(owner:String,kind:String,ref:String,value:String,max:Int=900000) {
        val bytes=value.toByteArray(); require(bytes.size < max)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,key); require(c.iv.size==12)
        c.updateAAD("$owner:$kind:$ref".toByteArray())
        writableDatabase.execSQL("INSERT OR REPLACE INTO local_data VALUES(?,?,?,?,?)",
            arrayOf(owner,kind,ref,System.currentTimeMillis(),c.iv+c.doFinal(bytes)))
    }
    fun refs(owner:String,kind:String):List<String> = readableDatabase.rawQuery(
        "SELECT ref FROM local_data WHERE owner=? AND kind=? ORDER BY updated DESC",arrayOf(owner,kind)
    ).use { cur -> buildList { while(cur.moveToNext()) add(cur.getString(0)) } }
    fun delete(owner:String,kind:String,ref:String) = writableDatabase.delete("local_data","owner=? AND kind=? AND ref=?",arrayOf(owner,kind,ref))
    fun <R> atomic(action: () -> R): R {
        val database = writableDatabase
        database.beginTransaction()
        try {
            val value = action()
            database.setTransactionSuccessful()
            return value
        } finally { database.endTransaction() }
    }
    fun removeKind(owner: String, kind: String) = writableDatabase.delete("local_data", "owner=? AND kind=?", arrayOf(owner, kind))
    // Keep the newest rows for one owner/kind within count and encoded-byte budgets.
    fun trimKind(owner: String, kind: String, maxEntries: Int, maxBytes: Long) {
        if (maxEntries < 0 || maxBytes < 0) return
        val database = writableDatabase
        database.beginTransaction()
        try {
            val stale = ArrayList<String>()
            var kept = 0
            var bytes = 0L
            database.rawQuery(
                "SELECT ref,length(data) FROM local_data WHERE owner=? AND kind=? ORDER BY updated DESC",
                arrayOf(owner, kind)
            ).use { cur ->
                while (cur.moveToNext()) {
                    val ref = cur.getString(0)
                    val size = cur.getLong(1)
                    if (kept >= maxEntries || bytes + size > maxBytes) stale.add(ref)
                    else { kept++; bytes += size }
                }
            }
            for (ref in stale) database.delete("local_data", "owner=? AND kind=? AND ref=?", arrayOf(owner, kind, ref))
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
    }
    fun removeAccount(owner:String) = writableDatabase.delete("local_data","owner=?",arrayOf(owner))
    fun clearTranslations() = synchronized(GoogleCacheLock) {
        GoogleCacheLock.generation++
        writableDatabase.delete("local_data","kind=?",arrayOf(TRANSLATION))
    }
    // Positive whitelist: only rebuildable RENDER/FILES rows are estimated or deleted.
    fun reclaimableCacheStats(): CacheEstimate {
        if (CacheStorageRules.RECLAIMABLE_KINDS.isEmpty()) return CacheEstimate(0, 0)
        return readableDatabase.rawQuery(CacheStorageRules.statsSql(), CacheStorageRules.selectionArgs())
            .use { cur ->
                if (cur.moveToFirst()) CacheEstimate(cur.getLong(0), cur.getLong(1)) else CacheEstimate(0, 0)
            }
    }
    fun clearReclaimableCache(): Int {
        if (CacheStorageRules.RECLAIMABLE_KINDS.isEmpty()) return 0
        return writableDatabase.delete(
            "local_data", CacheStorageRules.selectionSql(), CacheStorageRules.selectionArgs()
        )
    }
}
