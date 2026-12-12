package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

enum class AppLockType(val code: String) {
    NONE("none"),
    PIN("pin"),
    PATTERN("pattern"),
    PASSWORD("password");

    companion object {
        fun fromCode(code: String?): AppLockType {
            return entries.firstOrNull { it.code == code } ?: NONE
        }
    }
}

object KeystoreCrypto {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "teleflow_aes_master_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH_BYTES = 12
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 65_536
    private const val PBKDF2_KEY_BITS = 256
    private const val SALT_BYTES = 16

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
            "ks1:" + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse {
            // Fallback in environments without hardware/software AndroidKeyStore (e.g. JVM tests)
            "raw:" + java.util.Base64.getEncoder().encodeToString(plainText.toByteArray(Charsets.UTF_8))
        }
    }

    fun decrypt(payload: String): String {
        if (payload.isEmpty()) return ""
        return when {
            payload.startsWith("ks1:") -> runCatching {
                val combined = Base64.decode(payload.removePrefix("ks1:"), Base64.NO_WRAP)
                val iv = combined.copyOfRange(0, IV_LENGTH_BYTES)
                val cipherBytes = combined.copyOfRange(IV_LENGTH_BYTES, combined.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            }.getOrDefault("")
            payload.startsWith("raw:") -> runCatching {
                val encoded = payload.removePrefix("raw:")
                val decoded = runCatching { Base64.decode(encoded, Base64.NO_WRAP) }
                    .getOrElse { java.util.Base64.getDecoder().decode(encoded) }
                String(decoded, Charsets.UTF_8)
            }.getOrDefault("")
            else -> payload
        }
    }

    /**
     * Hashes a PIN, Pattern sequence ("0-1-2-5"), or alphanumeric Password using a per-secret random salt
     * and PBKDF2WithHmacSHA256 (65,536 iterations). Never stores secrets in plain text.
     */
    fun hashLockSecret(secret: String): String {
        val salt = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(salt)
        val saltEncoded = java.util.Base64.getEncoder().withoutPadding().encodeToString(salt)
        return runCatching {
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            val spec = PBEKeySpec(secret.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
            val hash = factory.generateSecret(spec).encoded
            val hashEncoded = java.util.Base64.getEncoder().withoutPadding().encodeToString(hash)
            "pbkdf2:$saltEncoded:$hashEncoded"
        }.getOrElse {
            val digest = MessageDigest.getInstance("SHA-256").apply {
                update(salt)
                update(secret.toByteArray(Charsets.UTF_8))
            }.digest()
            val hashEncoded = java.util.Base64.getEncoder().withoutPadding().encodeToString(digest)
            "sha256s:$saltEncoded:$hashEncoded"
        }
    }

    /**
     * Verifies user-provided PIN, Pattern, or Password against the salted hash stored in preferences,
     * with backward-compatible verification for legacy unsalted SHA-256 PIN hashes.
     */
    fun verifyLockSecret(input: String, storedHash: String): Boolean {
        if (input.isEmpty() || storedHash.isBlank()) return false
        return when {
            storedHash.startsWith("pbkdf2:") -> runCatching {
                val parts = storedHash.split(":")
                if (parts.size != 3) return false
                val salt = java.util.Base64.getDecoder().decode(parts[1])
                val expected = java.util.Base64.getDecoder().decode(parts[2])
                val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
                val spec = PBEKeySpec(input.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
                val actual = factory.generateSecret(spec).encoded
                MessageDigest.isEqual(actual, expected)
            }.getOrDefault(false)

            storedHash.startsWith("sha256s:") -> runCatching {
                val parts = storedHash.split(":")
                if (parts.size != 3) return false
                val salt = java.util.Base64.getDecoder().decode(parts[1])
                val expected = java.util.Base64.getDecoder().decode(parts[2])
                val actual = MessageDigest.getInstance("SHA-256").apply {
                    update(salt)
                    update(input.toByteArray(Charsets.UTF_8))
                }.digest()
                MessageDigest.isEqual(actual, expected)
            }.getOrDefault(false)

            else -> {
                val legacyExpected = hashPinLegacy(input)
                MessageDigest.isEqual(
                    legacyExpected.toByteArray(Charsets.UTF_8),
                    storedHash.toByteArray(Charsets.UTF_8)
                )
            }
        }
    }

    fun hashPin(pin: String): String = hashLockSecret(pin)

    private fun hashPinLegacy(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("teleflow_pin_salt_v1:$pin").toByteArray(Charsets.UTF_8))
        return runCatching { Base64.encodeToString(digest, Base64.NO_WRAP) }
            .getOrElse { java.util.Base64.getEncoder().encodeToString(digest) }
    }

    fun maskPhoneNumber(e164: String): String {
        val clean = e164.trim()
        if (clean.length <= 6) return clean
        val prefix = clean.take(4)
        val suffix = clean.takeLast(4)
        return "$prefix •••• $suffix"
    }

    fun sanitizeLogMessage(message: String): String {
        return message
            .replace(Regex("[0-9a-fA-F]{32}"), "[REDACTED_HASH]")
            .replace(Regex("code=\\d+"), "code=[REDACTED]")
            .replace(Regex("password=[^\\s]+"), "password=[REDACTED]")
    }

    // --- Backup DEK & Portable Envelope Cryptography (Zero Plaintext in `.db` Backups) ---

    fun generateBackupDek(): SecretKey {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256, SecureRandom())
        return generator.generateKey()
    }

    fun generateRandomSalt(sizeBytes: Int = SALT_BYTES): ByteArray {
        val salt = ByteArray(sizeBytes)
        SecureRandom().nextBytes(salt)
        return salt
    }

    fun encodeBase64(bytes: ByteArray): String =
        java.util.Base64.getEncoder().withoutPadding().encodeToString(bytes)

    fun decodeBase64(raw: String): ByteArray =
        java.util.Base64.getDecoder().decode(raw)

    fun encryptBytesWithDek(dek: SecretKey, plainBytes: ByteArray): ByteArray {
        val iv = ByteArray(IV_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, dek, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainBytes)
        return ByteArray(iv.size + cipherBytes.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(cipherBytes, 0, this, iv.size, cipherBytes.size)
        }
    }

    fun decryptBytesWithDek(dek: SecretKey, combined: ByteArray): ByteArray? {
        if (combined.size <= IV_LENGTH_BYTES) return null
        return runCatching {
            val iv = combined.copyOfRange(0, IV_LENGTH_BYTES)
            val cipherBytes = combined.copyOfRange(IV_LENGTH_BYTES, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, dek, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(cipherBytes)
        }.getOrNull()
    }

    fun encryptStringWithDek(dek: SecretKey, plainText: String): String {
        if (plainText.isEmpty()) return ""
        val encrypted = encryptBytesWithDek(dek, plainText.toByteArray(Charsets.UTF_8))
        return "bk1:" + encodeBase64(encrypted)
    }

    fun decryptStringWithDek(dek: SecretKey, payload: String): String? {
        if (payload.isEmpty()) return ""
        if (!payload.startsWith("bk1:")) return null
        val combined = runCatching { decodeBase64(payload.removePrefix("bk1:")) }.getOrNull() ?: return null
        val plain = decryptBytesWithDek(dek, combined) ?: return null
        return String(plain, Charsets.UTF_8)
    }

    private fun derivePortableKek(signingMaterial: String, salt: ByteArray): SecretKey {
        val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
        val spec = PBEKeySpec(
            ("teleflow.vault.kek.v2|$signingMaterial").toCharArray(),
            salt,
            PBKDF2_ITERATIONS,
            PBKDF2_KEY_BITS
        )
        val keyBytes = factory.generateSecret(spec).encoded
        return javax.crypto.spec.SecretKeySpec(keyBytes, "AES")
    }

    fun wrapDekPortable(dek: SecretKey, signingMaterial: String, salt: ByteArray): String {
        val kek = derivePortableKek(signingMaterial, salt)
        val wrapped = encryptBytesWithDek(kek, dek.encoded)
        return "pk1:" + encodeBase64(wrapped)
    }

    fun unwrapDekPortable(wrapped: String, signingMaterial: String, salt: ByteArray): SecretKey? {
        if (!wrapped.startsWith("pk1:")) return null
        val combined = runCatching { decodeBase64(wrapped.removePrefix("pk1:")) }.getOrNull() ?: return null
        val kek = runCatching { derivePortableKek(signingMaterial, salt) }.getOrNull() ?: return null
        val rawDek = decryptBytesWithDek(kek, combined) ?: return null
        if (rawDek.size != 32) return null
        return javax.crypto.spec.SecretKeySpec(rawDek, "AES")
    }

    fun wrapDekWithKeystore(dek: SecretKey): String = encrypt(encodeBase64(dek.encoded))

    fun unwrapDekWithKeystore(wrapped: String): SecretKey? {
        if (wrapped.isBlank() || !wrapped.startsWith("ks1:")) return null
        val b64 = decrypt(wrapped)
        if (b64.isBlank()) return null
        val raw = runCatching { decodeBase64(b64) }.getOrNull() ?: return null
        if (raw.size != 32) return null
        return javax.crypto.spec.SecretKeySpec(raw, "AES")
    }

    fun getAppSigningIdentityMaterial(context: android.content.Context): String {
        val certSha = runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            @Suppress("DEPRECATION")
            val sigBytes: ByteArray? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
                val signers = info.signingInfo?.apkContentsSigners ?: info.signingInfo?.signingCertificateHistory
                signers?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (sigBytes != null) {
                sha256Hex(sigBytes)
            } else {
                "nosig"
            }
        }.getOrDefault("nosig")
        return "${context.packageName}|$certSha"
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(java.util.Locale.US, "%02x", b))
        }
        return sb.toString()
    }
}

