package app.shixin.mail

// Simulates LocalVault's key namespaces and transaction boundary, not Android encryption.
internal class LocalVault {
    companion object { const val DRAFT="draft" }
    private val rows = mutableMapOf<Triple<String,String,String>,String>()
    fun refs(owner:String,kind:String) = rows.keys.filter { it.first==owner && it.second==kind }.map { it.third }
    fun read(owner:String,kind:String,ref:String)=rows[Triple(owner,kind,ref)]
    fun write(owner:String,kind:String,ref:String,value:String){require(value.toByteArray().size<900000);rows[Triple(owner,kind,ref)]=value}
    fun delete(owner:String,kind:String,ref:String)=rows.remove(Triple(owner,kind,ref))
    fun removeKind(owner:String,kind:String){refs(owner,kind).forEach{delete(owner,kind,it)}}
    fun <R> atomic(action:()->R):R {
        val saved=rows.toMap()
        try { return action() } catch (e:Exception) { rows.clear();rows.putAll(saved);throw e }
    }
}
