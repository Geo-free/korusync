package io.github.geofree.korusync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Raised when stored data cannot be authenticated or its Keystore key is unavailable. */
class CacheDecryptionException(cause: Throwable) : IllegalStateException(
    "Cannot decrypt cached data. The account key may be unavailable or the data may be damaged; clear this account's cache and fetch it again.",
    cause,
)

internal interface SecretKeyProvider {
    fun getOrCreate(accountId: String): SecretKey
    fun delete(accountId: String)
}

internal class AndroidKeystoreKeyProvider(private val databaseName: String) : SecretKeyProvider {
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized override fun getOrCreate(accountId: String): SecretKey {
        val alias = alias(accountId)
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    @Synchronized override fun delete(accountId: String) {
        store.deleteEntry(alias(accountId))
    }

    private fun alias(accountId: String): String {
        val input = "$databaseName\u0000$accountId".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return "korusync_" + digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

internal class PayloadCipher(private val keys: SecretKeyProvider) {
    fun encrypt(accountId: String, collection: String, id: String, plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keys.getOrCreate(accountId))
        cipher.updateAAD(aad(accountId, collection, id))
        val iv = cipher.iv
        require(iv.size == 12) { "Unexpected AES-GCM nonce length" }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(iv + ciphertext, Base64.NO_WRAP)
    }

    fun decrypt(accountId: String, collection: String, id: String, stored: String): String {
        try {
            require(stored.startsWith(PREFIX)) { "Unsupported cache ciphertext format" }
            val bytes = Base64.decode(stored.substring(PREFIX.length), Base64.NO_WRAP)
            require(bytes.size >= 12 + 16) { "Truncated cache ciphertext" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keys.getOrCreate(accountId), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(aad(accountId, collection, id))
            return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        } catch (error: GeneralSecurityException) {
            throw CacheDecryptionException(error)
        } catch (error: IllegalArgumentException) {
            throw CacheDecryptionException(error)
        }
    }

    fun deleteKey(accountId: String) = keys.delete(accountId)

    private fun aad(accountId: String, collection: String, id: String): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { stream ->
            listOf("KoruSync:gcm1", accountId, collection, id).forEach { value ->
                val bytes = value.toByteArray(Charsets.UTF_8)
                stream.writeInt(bytes.size)
                stream.write(bytes)
            }
        }
        return output.toByteArray()
    }

    companion object { private const val PREFIX = "gcm1:" }
}
