package ai.antigem.data.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The key of the app's local MCP / REST server ([AndroidLocalBridgeServer]), which its clients send in the
 * `X-Device-Id` header: the agents' AntiGem MCP presets, rish / android-su and the browser-plugin host.
 *
 *  - An install that existed before this key keeps its old value (the phone's ANDROID_ID), so the MCP servers already
 *    added to the agents keep working. A new install gets a random key.
 *  - [rotate] makes a new random key. Edit and save MCP servers added with the old key to update their headers.
 */
object LocalServerAuth {

    private const val PREFS = "local_server_auth"
    private const val KEY = "key"
    private const val KEY_ENC = "key_enc"
    private const val KEYSTORE_ALIAS = "antigem_local_server_auth_key"
    private const val GCM_TAG_BITS = 128

    private val cached = MutableStateFlow<String?>(null)
    internal val currentKey = cached.asStateFlow()

    fun key(context: Context): String {
        cached.value?.let { return it }
        synchronized(this) {
            cached.value?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val encrypted = prefs.getString(KEY_ENC, null)
            if (!encrypted.isNullOrBlank()) {
                val decrypted = runCatching { decrypt(encrypted) }.getOrNull()
                if (!decrypted.isNullOrBlank()) {
                    cached.value = decrypted
                    return decrypted
                }
            }
            val legacyPlain = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() }
            val resolved = legacyPlain ?: (if (isFreshInstall(context)) "" else androidId(context)).takeIf { it.length > 5 } ?: randomKey() // keep pre-key installs working, now stored encrypted
            persistEncrypted(prefs, resolved)
            cached.value = resolved
            return resolved
        }
    }

    /** Replaces the key with a new random one and returns it. */
    fun rotate(context: Context): String = synchronized(this) {
        val key = randomKey()
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        persistEncrypted(prefs, key)
        cached.value = key
        key
    }

    private fun persistEncrypted(prefs: android.content.SharedPreferences, plaintext: String) {
        val enc = runCatching { encrypt(plaintext) }.getOrNull()
        val editor = prefs.edit()
        if (enc != null) {
            editor.putString(KEY_ENC, enc).remove(KEY)
        } else {
            editor.putString(KEY, plaintext)
        }
        editor.commit()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ct, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(encoded: String): String {
        val parts = encoded.split(":", limit = 2)
        require(parts.size == 2) { "Invalid encrypted token format" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    /** Constant-time check of a presented `X-Device-Id` value. */
    fun matches(context: Context, presented: String?): Boolean {
        if (presented.isNullOrEmpty()) return false
        return MessageDigest.isEqual(presented.toByteArray(Charsets.UTF_8), key(context).toByteArray(Charsets.UTF_8))
    }

    private fun randomKey(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Installed and never updated: no MCP server can have been added with an older key. Unknown counts as updated. */
    @Suppress("DEPRECATION")
    private fun isFreshInstall(context: Context): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.firstInstallTime == info.lastUpdateTime
    }.getOrDefault(false)

    private fun androidId(context: Context): String = runCatching {
        android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
    }.getOrNull().orEmpty()
}
