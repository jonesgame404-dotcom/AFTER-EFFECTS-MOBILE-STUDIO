package com.personalai.assistant.browser

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Website logins and the sites the user approved to log in to, encrypted on the phone.
 *
 * AES-256-GCM with a key generated in Android Keystore (the key never leaves the Keystore),
 * saved in no-backup storage so it stays on this phone and out of cloud backups.
 *
 * The one rule: a password is never returned to JavaScript in general, never put in a prompt,
 * never logged. The browser engine asks for a login by id and fills the form itself. The page
 * only ever sees the site, the username, and whether a password is saved.
 */
class WebVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("assistant_webvault", Context.MODE_PRIVATE)
    private val lock = Any()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ALIAS_STORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ALIAS_STORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun readAll(): JSONObject {
        val ivB64 = prefs.getString(IV, null)
        val ctB64 = prefs.getString(CT, null)
        if (ivB64.isNullOrEmpty() || ctB64.isNullOrEmpty()) return JSONObject()
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)))
            JSONObject(String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun writeAll(root: JSONObject) {
        if (root.length() == 0) {
            prefs.edit().clear().commit()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ct = cipher.doFinal(root.toString().toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(CT, Base64.encodeToString(ct, Base64.NO_WRAP))
            .commit()
    }

    /** The bare host of a site ("github.com"). Logins are per host. */
    fun hostOf(url: String): String {
        val h = try {
            android.net.Uri.parse(url).host ?: ""
        } catch (_: Exception) {
            ""
        }
        return h.lowercase().removePrefix("www.")
    }

    /** Is the user allowed to log in to this site? Every site needs its own approval first. */
    fun isApproved(url: String): Boolean {
        val host = hostOf(url)
        if (host.isEmpty()) return false
        synchronized(lock) {
            val root = readAll()
            val arr = root.optJSONArray("approved") ?: return false
            for (i in 0 until arr.length()) if (arr.optString(i) == host) return true
            return false
        }
    }

    /**
     * The login for this site, or null when none is saved. Credentials are served one at a time
     * to the browser engine, which keeps them out of JS.
     */
    fun login(url: String): Creds? {
        val host = hostOf(url)
        if (host.isEmpty()) return null
        synchronized(lock) {
            val root = readAll()
            val arr = root.optJSONArray("logins") ?: return null
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("host") == host && item.optString("password").isNotEmpty()) {
                    return Creds(item.optString("username"), item.optString("password"))
                }
            }
            return null
        }
    }

    /** Usernames saved for this site, and whether a password exists. Never the password. */
    fun summary(url: String): List<Pair<String, Boolean>> {
        val host = hostOf(url)
        if (host.isEmpty()) return emptyList()
        val out = ArrayList<Pair<String, Boolean>>()
        synchronized(lock) {
            val arr = readAll().optJSONArray("logins") ?: return out
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("host") == host) out.add(item.optString("username") to item.optString("password").isNotEmpty())
            }
        }
        return out
    }

    /** Remembers a login. Returns the username saved. */
    fun saveLogin(url: String, username: String, password: String) {
        val host = hostOf(url)
        if (host.isEmpty() || username.isBlank()) return
        synchronized(lock) {
            val root = readAll()
            val arr = root.optJSONArray("logins") ?: JSONArray()
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (!(item.optString("host") == host && item.optString("username") == username)) next.put(item)
            }
            next.put(
                JSONObject()
                    .put("id", UUID.randomUUID().toString())
                    .put("host", host)
                    .put("username", username)
                    .put("password", password)
            )
            root.put("logins", next)
            writeAll(root)
        }
    }

    fun removeLogin(url: String, username: String? = null) {
        val host = hostOf(url)
        if (host.isEmpty()) return
        synchronized(lock) {
            val root = readAll()
            val arr = root.optJSONArray("logins") ?: return
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val same = item.optString("host") == host && (username == null || item.optString("username") == username)
                if (!same) next.put(item)
            }
            root.put("logins", next)
            writeAll(root)
        }
    }

    fun approve(url: String) {
        val host = hostOf(url)
        if (host.isEmpty()) return
        synchronized(lock) {
            val root = readAll()
            val arr = root.optJSONArray("approved") ?: JSONArray()
            for (i in 0 until arr.length()) if (arr.optString(i) == host) return
            arr.put(host)
            root.put("approved", arr)
            writeAll(root)
        }
    }

    fun unapprove(url: String) {
        val host = hostOf(url)
        if (host.isEmpty()) return
        synchronized(lock) {
            val root = readAll()
            val arr = root.optJSONArray("approved") ?: return
            val next = JSONArray()
            for (i in 0 until arr.length()) if (arr.optString(i) != host) next.put(arr.optString(i))
            root.put("approved", next)
            writeAll(root)
        }
    }

    /** Forget everything: every saved login and every approval. */
    fun clear() {
        synchronized(lock) {
            prefs.edit().clear().commit()
            try {
                KeyStore.getInstance(ALIAS_STORE).apply { load(null) }.deleteEntry(ALIAS)
            } catch (_: Exception) {
            }
        }
    }

    class Creds(val username: String, val password: String)

    companion object {
        private const val ALIAS_STORE = "AndroidKeyStore"
        private const val ALIAS = "com.personalai.assistant.webvault"
        private const val IV = "iv"
        private const val CT = "ct"
    }
}
