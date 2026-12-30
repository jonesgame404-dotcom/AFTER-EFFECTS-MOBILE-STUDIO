package app.tauri.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON object used for values returned to the web app. Source-compatible with Tauri's JSObject
 * for the API surface the OpenUltron plugins use (put, getString, ...), plus toJSON() for the bridge.
 */
open class JSObject() {
    private val map: MutableMap<String, Any?> = LinkedHashMap()

    constructor(json: JSONObject) : this() {
        for (key in json.keys()) put(key, json.opt(key).takeIf { it !== JSONObject.NULL })
    }

    open fun put(key: String, value: Any?): JSObject {
        map[key] = value
        return this
    }

    fun put(key: String, value: Boolean): JSObject { map[key] = value; return this }
    fun put(key: String, value: Int): JSObject { map[key] = value; return this }
    fun put(key: String, value: Long): JSObject { map[key] = value; return this }
    fun put(key: String, value: Double): JSObject { map[key] = value; return this }

    fun has(key: String): Boolean = map.containsKey(key)
    fun getString(key: String): String? = map[key]?.toString()
    fun getBoolean(key: String): Boolean = when (val v = map[key]) {
        is Boolean -> v; is String -> v.equals("true", true); is Number -> v.toInt() != 0; else -> false
    }
    fun getInt(key: String): Int = (map[key] as? Number)?.toInt() ?: (map[key]?.toString()?.toIntOrNull() ?: 0)
    fun getDouble(key: String): Double = (map[key] as? Number)?.toDouble() ?: (map[key]?.toString()?.toDoubleOrNull() ?: 0.0)
    fun getLong(key: String): Long = (map[key] as? Number)?.toLong() ?: (map[key]?.toString()?.toLongOrNull() ?: 0L)
    fun getJSObject(key: String): JSObject? = (map[key] as? JSObject)
    fun getJSArray(key: String): JSArray? = (map[key] as? JSArray)
    fun opt(key: String): Any? = map[key]
    fun keys(): Set<String> = map.keys

    fun toJSON(): JSONObject {
        val out = JSONObject()
        for ((k, v) in map) out.put(k, wrap(v))
        return out
    }

    override fun toString(): String = toJSON().toString()

    companion object {
        internal fun wrap(v: Any?): Any = when (v) {
            null -> JSONObject.NULL
            is JSObject -> v.toJSON()
            is JSArray -> v.toJSON()
            is JSONObject, is JSONArray -> v
            is Map<*, *> -> JSONObject(v)
            is Collection<*> -> JSONArray(v)
            else -> v
        }
    }
}

/** JSON array (Tauri's JSArray). */
open class JSArray() {
    private val list: MutableList<Any?> = ArrayList()
    constructor(vararg items: Any?) : this() { items.forEach { put(it) } }

    open fun put(v: Any?): JSArray { list.add(v); return this }
    fun put(v: JSObject): JSArray { list.add(v); return this }
    fun length(): Int = list.size
    fun toJSON(): JSONArray = JSONArray().also { arr -> list.forEach { arr.put(JSObject.wrap(it)) } }
    override fun toString(): String = toJSON().toString()
}
