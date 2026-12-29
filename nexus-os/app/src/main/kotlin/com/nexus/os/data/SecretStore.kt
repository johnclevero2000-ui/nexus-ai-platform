package com.nexus.os.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Guarda la clave de OpenUncensored cifrada con AES-256-GCM. La clave de cifrado vive en Android Keystore y no puede
 * salir del teléfono; por eso la app también se excluye de las copias de seguridad.
 */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    fun apiKey(): String? {
        val stored = prefs.getString(API_KEY, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV))
            cipher.doFinal(bytes, IV, bytes.size - IV).decodeToString()
        }.getOrElse {
            // Clave de cifrado perdida (restauración, cambio de bloqueo): el valor ya es irrecuperable.
            clear()
            null
        }
    }

    fun setApiKey(value: String) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(value.trim().toByteArray())
        prefs.edit { putString(API_KEY, Base64.encodeToString(bytes, Base64.NO_WRAP)) }
    }

    fun hasApiKey(): Boolean = prefs.contains(API_KEY)
    fun clear() = prefs.edit { remove(API_KEY) }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "nexus_api_key"
        const val API_KEY = "openuncensored"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
