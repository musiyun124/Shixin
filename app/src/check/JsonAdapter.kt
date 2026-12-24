// JVM test adapter only; not in the Android main source set.
package org.json
import com.google.gson.*

private fun JsonElement.optValue():Any? = when {
    isJsonNull -> null
    isJsonArray -> JSONArray(asJsonArray)
    isJsonObject -> JSONObject(asJsonObject)
    else -> {
        val p = asJsonPrimitive
        when {
            p.isBoolean -> p.asBoolean
            p.isNumber -> {
                val s = p.asString
                if (s.contains('.') || s.contains('e') || s.contains('E')) p.asDouble
                else s.toLongOrNull()?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else it } ?: p.asDouble
            }
            else -> p.asString
        }
    }
}

class JSONException(message:String?=null): Exception(message)
private fun parseJsonObject(raw:String): JsonObject = try {
    JsonParser.parseString(raw).asJsonObject
} catch (e:Exception) {
    throw JSONException(e.message)
}
private fun parseJsonArray(raw:String): JsonArray = try {
    JsonParser.parseString(raw).asJsonArray
} catch (e:Exception) {
    throw JSONException(e.message)
}
class JSONObject(private val j:JsonObject) {
    constructor(raw:String="{}") : this(parseJsonObject(raw))
    companion object {
        @JvmField val NULL: Any = Any()
    }
    fun put(k:String,v:String) = apply { j.addProperty(k,v) }
    fun put(k:String,v:Boolean) = apply { j.addProperty(k,v) }
    fun put(k:String,v:Int) = apply { j.addProperty(k,v) }
    fun put(k:String,v:Long) = apply { j.addProperty(k,v) }
    fun put(k:String,v:Any?) = apply {
        when (v) {
            null -> j.remove(k)
            JSONObject.NULL -> j.add(k, JsonNull.INSTANCE)
            is String -> j.addProperty(k, v)
            is Boolean -> j.addProperty(k, v)
            is Int -> j.addProperty(k, v)
            is Long -> j.addProperty(k, v)
            is Float -> j.addProperty(k, v)
            is Double -> j.addProperty(k, v)
            is Number -> j.addProperty(k, v)
            is JSONObject -> j.add(k, v.j)
            is JSONArray -> j.add(k, v.j)
            else -> j.addProperty(k, v.toString())
        }
    }
    fun put(k:String,v:JSONObject) = apply { j.add(k,v.j) }
    fun put(k:String,v:JSONArray) = apply { j.add(k,v.j) }
    fun remove(k:String) = apply { j.remove(k) }
    fun has(k:String)=j.has(k)
    fun keys(): Iterator<String> = j.keySet().iterator()
    fun isNull(k:String)=!j.has(k) || j.get(k).isJsonNull
    fun get(k:String): Any? = j.get(k)?.optValue()
    fun getString(k:String)=j.get(k).asString
    fun getInt(k:String)=j.get(k).asInt
    fun getBoolean(k:String)=j.get(k).asBoolean
    fun getJSONObject(k:String)=JSONObject(j.getAsJsonObject(k))
    fun getJSONArray(k:String)=JSONArray(j.getAsJsonArray(k))
    fun opt(k:String):Any? = j.get(k)?.optValue()
    fun optJSONObject(k:String)=j.get(k)?.takeIf { it.isJsonObject }?.let { JSONObject(it.asJsonObject) }
    fun optJSONArray(k:String)=j.get(k)?.takeIf { it.isJsonArray }?.let { JSONArray(it.asJsonArray) }
    fun optString(k:String)=j.get(k)?.asString.orEmpty()
    fun optString(k:String, fallback:String)=j.get(k)?.takeIf { !it.isJsonNull }?.asString ?: fallback
    fun optLong(k:String, fallback:Long)=j.get(k)?.asLong ?: fallback
    fun optInt(k:String, fallback:Int)=j.get(k)?.asInt ?: fallback
    fun optBoolean(k:String)=j.get(k)?.asBoolean ?: false
    fun optBoolean(k:String, fallback:Boolean)=j.get(k)?.takeIf { !it.isJsonNull }?.asBoolean ?: fallback
    override fun toString()=j.toString()
}
class JSONArray(val j:JsonArray=JsonArray()) {
    constructor(raw:String) : this(parseJsonArray(raw))
    fun length()=j.size()
    fun put(value:JSONObject)=apply { j.add(JsonParser.parseString(value.toString())) }
    fun put(value:String)=apply { j.add(value) }
    fun put(value:Int)=apply { j.add(value) }
    fun put(value:Boolean)=apply { j.add(value) }
    fun getJSONObject(i:Int)=JSONObject(j.get(i).asJsonObject)
    fun optJSONObject(i:Int)=j.get(i)?.takeIf { it.isJsonObject }?.let { JSONObject(it.asJsonObject) }
    fun opt(i:Int):Any? = j.get(i)?.optValue()
    fun optString(i:Int)=opt(i) as? String ?: ""
    fun optString(i:Int, fallback:String)=opt(i) as? String ?: fallback
}
