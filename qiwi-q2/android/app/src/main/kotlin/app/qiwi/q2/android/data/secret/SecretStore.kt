package app.qiwi.q2.android.data.secret

import app.qiwi.q2.model.AppText

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.io.IOException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Segredos (chave de API Moonraker) cifrados com AES-256/GCM cuja chave vive no Android Keystore.
 * Só o texto cifrado + IV ficam em SharedPreferences privadas (excluídas de backup).
 * NUNCA registrar em log o valor, o texto cifrado ou exceções que o contenham.
 */
class SecretStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Segredos nomeados (token do servidor de fatiamento, token do Thingiverse...). */
    fun putNamed(name: String, value: String) = putApiKey(namedId(name), value)

    fun getNamed(name: String): String? = getApiKey(namedId(name))

    fun hasNamed(name: String): Boolean = hasApiKey(namedId(name))

    fun removeNamed(name: String) = remove(namedId(name))

    private fun namedId(name: String): String {
        require(name.matches(Regex("[a-z0-9_]{1,40}"))) { AppText.get("nome de segredo inválido") }
        return "n_$name"
    }

    @Synchronized
    fun putApiKey(printerId: String, apiKey: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(apiKey.toByteArray(Charsets.UTF_8))
        val saved = prefs.edit()
            .putString(ctKey(printerId), B64E.encodeToString(ct))
            .putString(ivKey(printerId), B64E.encodeToString(cipher.iv))
            .commit()
        if (!saved) throw IOException("Secret storage commit failed")
    }

    /** null quando não há chave ou quando ela não pode mais ser decifrada (ex.: Keystore limpo). */
    @Synchronized
    fun getApiKey(printerId: String): String? {
        val ct = prefs.getString(ctKey(printerId), null) ?: return null
        val iv = prefs.getString(ivKey(printerId), null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, B64D.decode(iv)))
            String(cipher.doFinal(B64D.decode(ct)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    fun hasApiKey(printerId: String): Boolean = prefs.contains(ctKey(printerId))

    @Synchronized
    fun remove(printerId: String) {
        val removed = prefs.edit().remove(ctKey(printerId)).remove(ivKey(printerId)).commit()
        if (!removed) {
            throw IOException("Secret storage commit failed")
        }
    }

    /** Apaga todos os segredos e a chave do Keystore ("Apagar todos os dados"). */
    @Synchronized
    fun clearAll() {
        val cleared = prefs.edit().clear().commit()
        if (!cleared) throw IOException("Secret storage commit failed")
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        }
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun ctKey(id: String) = "ct_$id"
    private fun ivKey(id: String) = "iv_$id"

    companion object {
        const val SLICER_TOKEN = "slicer_token"
        const val THINGIVERSE_TOKEN = "thingiverse_token"
        private const val PREFS = "qiwi_secrets"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "qiwi_q2_secrets_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private val B64E: Base64.Encoder = Base64.getEncoder()
        private val B64D: Base64.Decoder = Base64.getDecoder()
    }
}
