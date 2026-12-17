// JVM test adapter only; not in the Android main source set.
package org.json
import com.google.gson.*

class JSONObject(private val j:JsonObject) {
    constructor(raw:String="{}") : this(JsonParser.parseString(raw).asJsonObject)
    fun put(k:String,v:String) = apply { j.addProperty(k,v) }
    fun put(k:String,v:Boolean) = apply { j.addProperty(k,v) }
    fun put(k:String,v:Int) = apply { j.addProperty(k,v) }
    fun put(k:String,v:JSONArray) = apply { j.add(k,v.j) }
    fun has(k:String)=j.has(k)
    fun getString(k:String)=j.get(k).asString
    fun getInt(k:String)=j.get(k).asInt
    fun getJSONObject(k:String)=JSONObject(j.getAsJsonObject(k))
    fun getJSONArray(k:String)=JSONArray(j.getAsJsonArray(k))
    fun optJSONObject(k:String)=j.get(k)?.takeIf { it.isJsonObject }?.let { JSONObject(it.asJsonObject) }
    fun optJSONArray(k:String)=j.get(k)?.takeIf { it.isJsonArray }?.let { JSONArray(it.asJsonArray) }
    fun optString(k:String)=j.get(k)?.asString.orEmpty()
    fun optString(k:String, fallback:String)=j.get(k)?.takeIf { !it.isJsonNull }?.asString ?: fallback
    fun optLong(k:String, fallback:Long)=j.get(k)?.asLong ?: fallback
    fun optBoolean(k:String)=j.get(k)?.asBoolean ?: false
    override fun toString()=j.toString()
}
class JSONArray(val j:JsonArray=JsonArray()) {
    constructor(raw:String) : this(JsonParser.parseString(raw).asJsonArray)
    fun length()=j.size()
    fun put(value:JSONObject)=apply { j.add(JsonParser.parseString(value.toString())) }
    fun getJSONObject(i:Int)=JSONObject(j.get(i).asJsonObject)
    fun optJSONObject(i:Int)=j.get(i)?.takeIf { it.isJsonObject }?.let { JSONObject(it.asJsonObject) }
    fun opt(i:Int):Any? {
        val e = j.get(i) ?: return null
        return when {
            e.isJsonArray -> JSONArray(e.asJsonArray)
            e.isJsonObject -> JSONObject(e.asJsonObject)
            e.isJsonNull -> null
            else -> e.asString
        }
    }
    fun optString(i:Int)=opt(i) as? String ?: ""
    fun optString(i:Int, fallback:String)=opt(i) as? String ?: fallback
}
