package com.example.cloud

import android.util.Base64
import com.example.data.TeleflowRepository
import com.example.data.db.AccountEntity
import com.example.data.db.AutomationTaskEntity
import com.example.security.KeystoreCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class CloudHealthResponse(
    val ok: Boolean = false,
    val service: String = "",
    val activeWorkers: Int = 0,
    val serverTimeMs: Long = 0L
)

@Serializable
data class CloudTaskPayload(
    val id: Long,
    val accountSlot: Int,
    val name: String,
    val taskCategory: String,
    val targetPeerIds: List<Long>,
    val messageText: String,
    val scheduleType: String,
    val scheduledTimestampMs: Long,
    val timeHour: Int,
    val timeMinute: Int,
    val timeSecond: Int,
    val weekdaysCsv: String,
    val dayOfMonth: Int,
    val intervalSeconds: Int,
    val minIntervalSeconds: Int,
    val maxIntervalSeconds: Int,
    val inlineKeyword: String,
    val inlineMatchMode: String,
    val maxClicks: Int,
    val nextRunAtMs: Long,
    val isEnabled: Boolean,
    val timezoneId: String
)

@Serializable
data class CloudAccountCredentialsPayload(
    val slotId: Int,
    val apiId: Int,
    val apiHash: String,
    val phoneE164: String
)

@Serializable
data class CloudVaultPlaintext(
    val accounts: List<CloudAccountCredentialsPayload>,
    val tasks: List<CloudTaskPayload>,
    val syncedAtMs: Long
)

@Serializable
data class CloudEncryptedEnvelope(
    val algorithm: String = "AES-256-GCM-PBKDF2",
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String
)

@Serializable
data class CloudSyncResponse(
    val ok: Boolean = false,
    val queuedTasks: Int = 0,
    val serverTimeMs: Long = 0L,
    val message: String = ""
)

class CloudBackendClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun testConnection(baseUrl: String, bearerToken: String): Result<CloudHealthResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanUrl = validateServerUrl(baseUrl)
                val reqBuilder = Request.Builder()
                    .url("$cleanUrl/api/v1/health")
                    .get()
                if (bearerToken.isNotBlank()) {
                    reqBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
                }
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: ${bodyStr.take(120)}")
                    }
                    json.decodeFromString<CloudHealthResponse>(bodyStr)
                }
            }
        }

    suspend fun syncEncryptedTasks(
        baseUrl: String,
        bearerToken: String,
        accounts: List<AccountEntity>,
        tasks: List<AutomationTaskEntity>
    ): Result<CloudSyncResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = validateServerUrl(baseUrl)
            val token = bearerToken.trim()
            require(token.length >= 8) { "Bearer token (min 8 chars) is required for encrypted Cloud Relay sync." }

            val tzId = TimeZone.getDefault().id
            val accountPayloads = accounts.mapNotNull { acc ->
                val apiId = KeystoreCrypto.decrypt(acc.encryptedApiId).toIntOrNull() ?: return@mapNotNull null
                val apiHash = KeystoreCrypto.decrypt(acc.encryptedApiHash)
                val phone = KeystoreCrypto.decrypt(acc.encryptedPhoneE164)
                if (apiId <= 0 || apiHash.isBlank() || phone.isBlank()) null
                else CloudAccountCredentialsPayload(
                    slotId = acc.slotId,
                    apiId = apiId,
                    apiHash = apiHash,
                    phoneE164 = phone
                )
            }

            val taskPayloads = tasks.filter { it.isEnabled }.map { task ->
                CloudTaskPayload(
                    id = task.id,
                    accountSlot = task.accountSlot,
                    name = task.name,
                    taskCategory = task.taskCategory,
                    targetPeerIds = TeleflowRepository.decodeLongList(task.targetPeerIdsJson),
                    messageText = task.messageText,
                    scheduleType = task.scheduleType,
                    scheduledTimestampMs = task.scheduledTimestampMs,
                    timeHour = task.timeHour,
                    timeMinute = task.timeMinute,
                    timeSecond = task.timeSecond,
                    weekdaysCsv = task.weekdaysCsv,
                    dayOfMonth = task.dayOfMonth,
                    intervalSeconds = task.intervalSeconds,
                    minIntervalSeconds = task.minIntervalSeconds,
                    maxIntervalSeconds = task.maxIntervalSeconds,
                    inlineKeyword = task.inlineKeyword,
                    inlineMatchMode = task.inlineMatchMode,
                    maxClicks = task.maxClicks,
                    nextRunAtMs = task.nextRunAtMs,
                    isEnabled = task.isEnabled,
                    timezoneId = tzId
                )
            }

            val vault = CloudVaultPlaintext(
                accounts = accountPayloads,
                tasks = taskPayloads,
                syncedAtMs = System.currentTimeMillis()
            )
            val envelope = encryptVaultEnvelope(json.encodeToString(vault), token)
            val bodyJson = json.encodeToString(envelope)

            val request = Request.Builder()
                .url("$cleanUrl/api/v1/sync")
                .header("Authorization", "Bearer $token")
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}: ${respBody.take(120)}")
                }
                json.decodeFromString<CloudSyncResponse>(respBody)
            }
        }
    }

    internal fun validateServerUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        require(trimmed.startsWith("https://") || trimmed.startsWith("http://127.0.0.1") || trimmed.startsWith("http://localhost")) {
            "Cloud Relay URL must start with https://"
        }
        return trimmed
    }

    internal fun encryptVaultEnvelope(plaintextJson: String, secretToken: String): CloudEncryptedEnvelope {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(secretToken.toCharArray(), salt, 100_000, 256)
        val keyBytes = factory.generateSecret(spec).encoded
        val secretKey = SecretKeySpec(keyBytes, "AES")

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))

        return CloudEncryptedEnvelope(
            saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP),
            ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP),
            ciphertextBase64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        )
    }
}
