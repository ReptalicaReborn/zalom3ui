package com.zalom3ui.app.ui

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts and decrypts small secrets. Decrypting throws when the secret cannot be read. */
interface KeyCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/** How an API key is stored in preferences: Base64 of (IV + ciphertext), never the key itself. */
object SealedKey {
    fun seal(cipher: KeyCipher, key: String): String =
        Base64.getEncoder().encodeToString(cipher.encrypt(key.toByteArray(Charsets.UTF_8)))

    /** The key, or null when nothing is stored or it cannot be decrypted (for example the Keystore key is gone). */
    fun open(cipher: KeyCipher, stored: String?): String? {
        if (stored.isNullOrEmpty()) return null
        return try {
            String(cipher.decrypt(Base64.getDecoder().decode(stored)), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * AES-GCM with a key that lives in the Android Keystore and never leaves it, so a copied preferences file or a backup
 * is useless on its own. The Keystore key does not move to another phone, so a restored backup shows "enter your key
 * again" instead of an old key.
 */
class KeystoreCipher(private val alias: String = "zalom_translation_keys") : KeyCipher {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        // The Keystore picks a fresh random IV per encryption; it is stored in front of the ciphertext.
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
