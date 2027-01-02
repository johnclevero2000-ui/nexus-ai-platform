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
 * Guarda la clave de OpenUncensored, y el permiso opcional de GitHub, cifrados con AES-256-GCM. La clave de cifrado vive en Android Keystore y no puede
 * salir del teléfono; por eso la app también se excluye de las copias de seguridad.
 */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    fun apiKey(): String? = read(API_KEY)
    /** Permiso de solo lectura de GitHub, opcional. Lo pega el usuario: NEXUS nunca lo toma de Termux ni de otro sitio. */
    fun githubToken(): String? = read(GITHUB)

    private fun read(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        fun open() = runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV))
            cipher.doFinal(bytes, IV, bytes.size - IV).decodeToString()
        }
        // El almacén de claves de Android a veces falla por un instante: se prueba otra vez antes de rendirse.
        return open().getOrNull() ?: open().getOrElse { e ->
            // Solo se borra lo que ya es irrecuperable (restauración, cambio de bloqueo). Con cualquier otro fallo, la clave sigue ahí para la próxima.
            if (e is javax.crypto.AEADBadTagException || e is android.security.keystore.KeyPermanentlyInvalidatedException || e is IllegalArgumentException) prefs.edit { remove(name) }
            null
        }
    }

    fun setApiKey(value: String) = write(API_KEY, value)
    fun setGithubToken(value: String?) = if (value.isNullOrBlank()) prefs.edit { remove(GITHUB) } else write(GITHUB, value)
    fun hasGithubToken(): Boolean = prefs.contains(GITHUB)

    /** Permiso de NEXUS CODE para trabajar en los repositorios que elijas. Va aparte del que usa el radar, que solo lee. */
    fun codeToken(): String? = read(GITHUB_CODE)
    fun setCodeToken(value: String?) = if (value.isNullOrBlank()) prefs.edit { remove(GITHUB_CODE) } else write(GITHUB_CODE, value)
    fun hasCodeToken(): Boolean = prefs.contains(GITHUB_CODE)

    private fun write(name: String, value: String) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(value.trim().toByteArray())
        prefs.edit { putString(name, Base64.encodeToString(bytes, Base64.NO_WRAP)) }
    }

    /** Claves de otros proveedores de IA y las que usa el motor para hablar con NEXUS dentro del teléfono. */
    fun extra(name: String): String? = read("extra_$name")
    fun setExtra(name: String, value: String?) = if (value.isNullOrBlank()) prefs.edit { remove("extra_$name") } else write("extra_$name", value)
    fun hasExtra(name: String): Boolean = prefs.contains("extra_$name")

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
        const val GITHUB = "github"
        const val GITHUB_CODE = "github_code"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
