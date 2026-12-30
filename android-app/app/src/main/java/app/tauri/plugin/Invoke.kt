package app.tauri.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * A stream of values from Kotlin back to the web app, matching Tauri's Channel.
 *
 * On the JS side a Tauri Channel object is passed as an argument; the bridge serialises it to a
 * number (its callback id), and invoke.parseArgs() hands the plugin this Channel whose [send]
 * forwards one JSON payload to the registered JS callback for that id.
 */
class Channel {
    var id: Int = -1

    fun send(data: JSObject) {
        val sink = commsSink
        if (sink != null && id >= 0) sink(id, data.toJSON())
    }

    companion object {
        /** Set once by the bridge: delivers (channelId, payload) to the page. */
        @Volatile
        var commsSink: ((channelId: Int, message: JSONObject) -> Unit)? = null
    }
}

/**
 * One web -> native plugin call, mirroring the subset of Tauri's Invoke the plugins use:
 * parseArgs (fills an @InvokeArg class), resolve(), resolve(JSObject), reject(String).
 */
class Invoke(
    val command: String,
    private val rawArgs: JSONObject,
    private val reply: (ok: Boolean, payload: JSObject?, error: String?) -> Unit,
) {
    private val args: Map<String, Any?> = HashMap<String, Any?>().also { m ->
        for (key in rawArgs.keys()) m[key] = rawArgs.opt(key).takeIf { it !== JSONObject.NULL }
    }

    /** Fill a class annotated with @InvokeArg from the incoming JSON arguments. */
    fun <T> parseArgs(cls: Class<T>): T {
        val obj = cls.getDeclaredConstructor().newInstance()
        for (field in cls.declaredFields) {
            if (java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
            val v = args[field.name] ?: continue
            field.isAccessible = true
            try {
                val t = field.type
                when {
                    t == String::class.java -> field.set(obj, v.toString())
                    t == Int::class.java || t == Int::class.javaPrimitiveType ->
                        field.setInt(obj, (v as? Number)?.toInt() ?: v.toString().toIntOrNull() ?: 0)
                    t == Long::class.java || t == Long::class.javaPrimitiveType ->
                        field.setLong(obj, (v as? Number)?.toLong() ?: v.toString().toLongOrNull() ?: 0L)
                    t == Float::class.java || t == Float::class.javaPrimitiveType ->
                        field.setFloat(obj, (v as? Number)?.toFloat() ?: v.toString().toFloatOrNull() ?: 0f)
                    t == Double::class.java || t == Double::class.javaPrimitiveType ->
                        field.setDouble(obj, (v as? Number)?.toDouble() ?: v.toString().toDoubleOrNull() ?: 0.0)
                    t == Boolean::class.java || t == Boolean::class.javaPrimitiveType ->
                        field.setBoolean(obj, (v as? Boolean) ?: v.toString().equals("true", true))
                    t == Channel::class.java -> field.set(obj, channel(v))
                    t.isArray -> field.set(obj, parseObjectArray(t.componentType!!, v))
                    else -> field.set(obj, v)
                }
            } catch (_: Exception) {
                // Leave the field's default value.
            }
        }
        return obj
    }

    /** A JS channel argument arrives as "__CHANNEL__:<id>" (Tauri's toJSON), a number, or {"id": n}. */
    private fun channel(v: Any): Channel {
        val ch = Channel()
        ch.id = when (v) {
            is Number -> v.toInt()
            is JSONArray -> if (v.length() > 0) v.opt(0).toString().removePrefix("__CHANNEL__:").toIntOrNull() ?: -1 else -1
            is String -> v.removePrefix("__CHANNEL__:").toIntOrNull() ?: -1
            is JSONObject -> v.optInt("id", -1)
            else -> -1
        }
        return ch
    }

    /** Arrays of simple @InvokeArg objects, e.g. PilotPlugin's `routes: Array<RouteArgs>`. */
    private fun parseObjectArray(comp: Class<*>, v: Any): Any {
        val arr: JSONArray = when (v) {
            is JSONArray -> v
            is Collection<*> -> JSONArray(v)
            else -> return java.lang.reflect.Array.newInstance(comp, 0)!!
        }
        val out = java.lang.reflect.Array.newInstance(comp, arr.length())!!
        for (i in 0 until arr.length()) {
            val el = arr.opt(i)
            val converted: Any? = if (el is JSONObject && comp != String::class.java) {
                val o = comp.getDeclaredConstructor().newInstance()
                for (f in comp.declaredFields) {
                    if (!el.has(f.name)) continue
                    f.isAccessible = true
                    val ev = el.opt(f.name)
                    try {
                        when {
                            f.type == String::class.java -> f.set(o, ev?.toString() ?: "")
                            f.type == Int::class.javaPrimitiveType -> f.setInt(o, (ev as? Number)?.toInt() ?: 0)
                            f.type == Long::class.javaPrimitiveType -> f.setLong(o, (ev as? Number)?.toLong() ?: 0L)
                            f.type == Boolean::class.javaPrimitiveType -> f.setBoolean(o, ev as? Boolean ?: false)
                            else -> f.set(o, if (ev === JSONObject.NULL) null else ev)
                        }
                    } catch (_: Exception) {
                    }
                }
                o
            } else el?.toString()
            java.lang.reflect.Array.set(out, i, converted)
        }
        return out
    }

    fun resolve() = reply(true, null, null)
    fun resolve(data: JSObject) = reply(true, data, null)
    fun reject(msg: String) = reply(false, null, msg)
    fun reject(code: String, msg: String) = reply(false, null, msg)
}
