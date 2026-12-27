package com.openfinance360.common

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM for secrets stored in the database (passwords, Money files). Key from ENCRYPTION_KEY. */
@Component
class Crypto(props: AppProperties) {
    private val key: SecretKeySpec
    private val random = SecureRandom()

    init {
        val raw = props.encryptionKey.ifBlank {
            LoggerFactory.getLogger(Crypto::class.java).warn("ENCRYPTION_KEY is not set: stored secrets use a development key")
            "openfinance360-development-key"
        }
        key = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()), "AES")
    }

    fun encrypt(plain: String): String = "v1:" + Base64.getEncoder().encodeToString(encrypt(plain.toByteArray()))

    /** The IV, then the encrypted bytes. */
    fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        return iv + c.doFinal(plain)
    }

    fun decrypt(bytes: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12)) }
        return c.doFinal(bytes, 12, bytes.size - 12)
    }

    fun decrypt(enc: String): String {
        require(enc.startsWith("v1:")) { "Unknown secret format" }
        return String(decrypt(Base64.getDecoder().decode(enc.removePrefix("v1:"))))
    }
}
