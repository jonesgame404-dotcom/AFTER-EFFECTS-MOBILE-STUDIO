package com.personalai.assistant.plugins

import android.app.Activity
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@InvokeArg
class MemoryArgs {
    var data: String = ""
}

/**
 * Encrypted personal memory store: preferences, routines and personal notes the user chose to
 * save. AES-256-GCM with a key held in Android Keystore, in no-backup storage — so it stays on
 * the phone and out of cloud backups. Erasing it wipes everything at once.
 */
@TauriPlugin
class MemoryPlugin(private val activity: Activity) : Plugin(activity) {
    private val prefs by lazy { activity.getSharedPreferences("assistant_memory", Context.MODE_PRIVATE) }
    private val lock = Any()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    @Command
    fun get(invoke: Invoke) {
        synchronized(lock) {
            try {
                val ivB64 = prefs.getString(IV, null)
                val ctB64 = prefs.getString(CT, null)
                if (ivB64.isNullOrEmpty() || ctB64.isNullOrEmpty()) {
                    invoke.resolve(JSObject().apply { put("data", "") })
                    return
                }
                val iv = Base64.decode(ivB64, Base64.NO_WRAP)
                val ct = Base64.decode(ctB64, Base64.NO_WRAP)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                invoke.resolve(JSObject().apply { put("data", String(cipher.doFinal(ct), Charsets.UTF_8)) })
            } catch (e: Exception) {
                invoke.resolve(JSObject().apply { put("data", "") })
            }
        }
    }

    @Command
    fun set(invoke: Invoke) {
        val data = invoke.parseArgs(MemoryArgs::class.java).data
        synchronized(lock) {
            try {
                if (data.isEmpty()) {
                    prefs.edit().clear().commit()
                } else {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, key())
                    val ct = cipher.doFinal(data.toByteArray(Charsets.UTF_8))
                    prefs.edit()
                        .putString(IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                        .putString(CT, Base64.encodeToString(ct, Base64.NO_WRAP))
                        .commit()
                }
                invoke.resolve()
            } catch (e: Exception) {
                invoke.reject(e.javaClass.simpleName)
            }
        }
    }

    @Command
    fun clear(invoke: Invoke) {
        synchronized(lock) {
            prefs.edit().clear().commit()
            try {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                ks.deleteEntry(ALIAS)
            } catch (_: Exception) {
            }
        }
        invoke.resolve()
    }

    companion object {
        private const val ALIAS = "com.personalai.assistant.memory"
        private const val IV = "iv"
        private const val CT = "ct"
    }
}
