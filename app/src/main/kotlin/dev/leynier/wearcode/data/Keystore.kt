package dev.leynier.wearcode.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.leynier.wearcode.core.auth.DpopKeyFactory
import dev.leynier.wearcode.core.auth.DpopProof
import dev.leynier.wearcode.core.auth.DpopSigner
import dev.leynier.wearcode.core.client.SignerProvider
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val ANDROID_KEYSTORE = "AndroidKeyStore"

/** DPoP keys never leave the Keystore; only the public point is read. */
class KeystoreDpopSigner(private val privateKey: PrivateKey, publicKey: ECPublicKey) : DpopSigner {
    override val publicX: ByteArray = DpopProof.toFixed(publicKey.w.affineX.toByteArray())
    override val publicY: ByteArray = DpopProof.toFixed(publicKey.w.affineY.toByteArray())

    override fun signDer(data: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(data)
            sign()
        }
}

object KeystoreKeys : DpopKeyFactory, SignerProvider {
    private val keyStore: KeyStore get() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun create(alias: String): DpopSigner {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build(),
        )
        val pair = generator.generateKeyPair()
        return KeystoreDpopSigner(pair.private, pair.public as ECPublicKey)
    }

    override fun signer(alias: String): DpopSigner? {
        val store = keyStore
        val key = store.getKey(alias, null) as? PrivateKey ?: return null
        val publicKey = store.getCertificate(alias)?.publicKey as? ECPublicKey ?: return null
        return KeystoreDpopSigner(key, publicKey)
    }

    fun delete(alias: String) {
        runCatching { keyStore.deleteEntry(alias) }
    }

    /** AES-GCM key that encrypts stored sessions at rest. */
    fun storageKey(alias: String = "wearcode-storage"): SecretKey {
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, storageKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    fun decrypt(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, storageKey(), GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12)
    }
}
