package dev.j3pf.rp.push

import android.content.Context
import android.util.Log
import dev.j3pf.rp.data.crypto.CommonPushEnvelopeCrypto
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.RpJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * App-private, no-backup store for queued prompt answers awaiting [AnswerWorker] delivery.
 *
 * Eliminates the 10 KiB WorkManager `Data` ceiling and avoids persisting plaintext answers in
 * `androidx_work_db`. Files are stored in `noBackupFilesDir/rp_pending_answers` keyed by a
 * SHA-256 digest of `(relayId, promptId)` and sealed with AES-256-GCM via
 * [CommonPushEnvelopeCrypto] whenever the session's `pushKey` is supplied.
 */
@OptIn(ExperimentalEncodingApi::class)
object PendingAnswerStore {
    private const val TAG = "PendingAnswerStore"
    private const val DIR_NAME = "rp_pending_answers"
    private const val UNSCOPED_RELAY_ID = "__unscoped__"
    private const val STALE_TTL_MS = 24L * 3600L * 1000L
    private const val NONCE_BYTES = 12
    private val rng = SecureRandom()
    private val ioLock = Any()

    internal fun storeDir(context: Context): File = File(context.noBackupFilesDir, DIR_NAME)

    fun save(
        context: Context,
        relayId: String?,
        promptId: String,
        answer: Answer,
        pushKey: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val dir = storeDir(context)
        val rawJson = RpJson.encodeToString(Answer.serializer(), answer)
        val payload =
            if (!pushKey.isNullOrBlank()) {
                val nonce = ByteArray(NONCE_BYTES).also { rng.nextBytes(it) }
                val cipher = CommonPushEnvelopeCrypto.encrypt(pushKey, nonce, rawJson)
                buildJsonObject {
                    put("v", JsonPrimitive(1))
                    put("n", JsonPrimitive(Base64.encode(nonce)))
                    put("c", JsonPrimitive(cipher))
                }.toString()
            } else {
                buildJsonObject {
                    put("v", JsonPrimitive(0))
                    put("a", JsonPrimitive(rawJson))
                }.toString()
            }

        synchronized(ioLock) {
            if (!dir.exists() && !dir.mkdirs()) {
                Log.w(TAG, "Unable to create pending answer store directory")
                return
            }
            pruneStaleLocked(dir, nowMs)
            val target = entryFile(dir, relayId, promptId)
            val tmp = File(dir, "${target.name}.tmp")
            runCatching {
                tmp.writeText(payload, Charsets.UTF_8)
                restrictOwnerOnly(tmp)
                if (!tmp.renameTo(target)) {
                    target.writeText(payload, Charsets.UTF_8)
                    restrictOwnerOnly(target)
                    tmp.delete()
                }
            }.onFailure { err ->
                runCatching { tmp.delete() }
                Log.w(TAG, "Failed to persist pending answer for promptId=$promptId", err)
            }
        }
    }

    fun load(
        context: Context,
        relayId: String?,
        promptId: String,
        pushKey: String? = null,
    ): Answer? {
        val dir = storeDir(context)
        val raw =
            synchronized(ioLock) {
                val scoped = entryFile(dir, relayId, promptId)
                val file =
                    when {
                        scoped.isFile -> scoped
                        relayId.isNullOrBlank() -> null
                        else -> entryFile(dir, null, promptId).takeIf { it.isFile }
                    } ?: return null
                runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            }
        val obj = runCatching { RpJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val version = (obj["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull() ?: return null
        val answerJson =
            when (version) {
                1 -> {
                    if (pushKey.isNullOrBlank()) return null
                    val nonce = (obj["n"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                    val cipher = (obj["c"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                    CommonPushEnvelopeCrypto.decrypt(pushKey, nonce, cipher) ?: return null
                }
                0 -> (obj["a"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                else -> return null
            }
        return runCatching { RpJson.decodeFromString(Answer.serializer(), answerJson) }.getOrNull()
    }

    fun delete(
        context: Context,
        relayId: String?,
        promptId: String,
    ) {
        val dir = storeDir(context)
        synchronized(ioLock) {
            runCatching { entryFile(dir, relayId, promptId).delete() }
            if (!relayId.isNullOrBlank()) {
                runCatching { entryFile(dir, null, promptId).delete() }
            }
        }
    }

    fun clearAll(context: Context) {
        val dir = storeDir(context)
        synchronized(ioLock) {
            if (!dir.exists()) return
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    private fun entryFile(
        dir: File,
        relayId: String?,
        promptId: String,
    ): File {
        val key = "${relayId?.takeIf { it.isNotBlank() } ?: UNSCOPED_RELAY_ID}\u0000$promptId"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$hex.ans")
    }

    private fun pruneStaleLocked(
        dir: File,
        nowMs: Long,
    ) {
        val cutoff = nowMs - STALE_TTL_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() in 1L until cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    private fun restrictOwnerOnly(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
        }
    }
}
