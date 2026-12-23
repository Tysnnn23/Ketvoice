package com.ketvoice.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("private-sessions", Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("ketvoice.sessions", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("ketvoice.sessions", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun put(name: String, value: String) = synchronized(lock) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encoded = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
        prefs.edit().putString(name, encoded).apply()
        opened[name] = encoded to value
    }
    fun get(name: String): String? = synchronized(lock) {
        val encoded = prefs.getString(name, null) ?: return null
        opened[name]?.takeIf { it.first == encoded }?.let { return it.second }
        open(encoded)?.also { opened[name] = encoded to it }
    }

    private fun open(encoded: String): String? = runCatching {
        val parts = encoded.split(':')
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        }
        String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)))
    }.getOrNull()
    fun remove(name: String) = synchronized(lock) { opened.remove(name); prefs.edit().remove(name).apply() }

    companion object {
        /**
         * 9.3: a session opened once is not asked of the keystore again (its keys live in another process: each opening
         * made the start wait). The sessions hold these values in memory while they are signed in anyway.
         */
        private val opened = HashMap<String, Pair<String, String>>()
        private val lock = Any()

        /** The sessions the start asks for, opened beside the main thread. */
        fun warm(context: Context) { SecureSessionStore(context).run { listOf("account-session", "youtube-cookie", "publisher-refresh").forEach(::get) } }
    }
}
