package io.github.xdanmo.dumpyard.data

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.xdanmo.dumpyard.intake.ClipPlatform
import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.SavedClip
import org.json.JSONArray
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

enum class ClipIntakeStatus {
    QUEUED,
    DOWNLOADING,
    ANALYZING,
    INDEXING,
    READY,
    WAITING_QUOTA,
    FAILED,
    SAMPLE,
}

enum class DownloadErrorKind {
    NETWORK,
    LOGIN_REQUIRED,
    RATE_LIMITED,
    REMOVED_OR_PRIVATE,
    GEMINI_AUTH,
    GEMINI_QUOTA,
    UNSUPPORTED,
    UNKNOWN,
}

@Entity(
    tableName = "clips",
    indices = [Index(value = ["canonicalId"], unique = true)],
)
data class ClipEntity(
    @PrimaryKey val id: String,
    val canonicalId: String,
    val platform: String,
    val kind: String,
    val normalizedUrl: String,
    val intakeStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val title: String,
    val summary: String? = null,
    val tagsJson: String = "[]",
    val mentionsJson: String = "[]",
    val errorKind: String? = null,
    val errorMessage: String? = null,
    val retryActionLabel: String? = null,
    val sampleDateLabel: String? = null,
    val isSample: Boolean = false,
    val embeddingText: String? = null,
    val searchDocument: String = "",
)

@Fts4(contentEntity = ClipEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "clips_fts")
data class ClipFtsEntity(
    val title: String,
    val summary: String?,
    val searchDocument: String,
)

/** Lightweight Room projection omitting large embedding vectors and search index text. */
data class ClipListRow(
    val id: String,
    val canonicalId: String,
    val platform: String,
    val kind: String,
    val normalizedUrl: String,
    val intakeStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val title: String,
    val summary: String? = null,
    val tagsJson: String = "[]",
    val mentionsJson: String = "[]",
    val errorKind: String? = null,
    val errorMessage: String? = null,
    val retryActionLabel: String? = null,
    val sampleDateLabel: String? = null,
    val isSample: Boolean = false,
)

fun ClipListRow.toSavedClip(): SavedClip = mapToSavedClip(
    id = id,
    canonicalId = canonicalId,
    kind = kind,
    normalizedUrl = normalizedUrl,
    intakeStatus = intakeStatus,
    createdAtMs = createdAtMs,
    title = title,
    summary = summary,
    tagsJson = tagsJson,
    mentionsJson = mentionsJson,
    errorKind = errorKind,
    errorMessage = errorMessage,
    retryActionLabel = retryActionLabel,
    sampleDateLabel = sampleDateLabel,
    isSample = isSample,
)

fun ClipEntity.toSavedClip(): SavedClip = mapToSavedClip(
    id = id,
    canonicalId = canonicalId,
    kind = kind,
    normalizedUrl = normalizedUrl,
    intakeStatus = intakeStatus,
    createdAtMs = createdAtMs,
    title = title,
    summary = summary,
    tagsJson = tagsJson,
    mentionsJson = mentionsJson,
    errorKind = errorKind,
    errorMessage = errorMessage,
    retryActionLabel = retryActionLabel,
    sampleDateLabel = sampleDateLabel,
    isSample = isSample,
)

private fun mapToSavedClip(
    id: String,
    canonicalId: String,
    kind: String,
    normalizedUrl: String,
    intakeStatus: String,
    createdAtMs: Long,
    title: String,
    summary: String?,
    tagsJson: String,
    mentionsJson: String,
    errorKind: String?,
    errorMessage: String?,
    retryActionLabel: String?,
    sampleDateLabel: String?,
    isSample: Boolean,
): SavedClip {
    val parsedKind = runCatching { ClipKind.valueOf(kind) }.getOrDefault(ClipKind.Reel)
    val parsedStatus = runCatching { ClipIntakeStatus.valueOf(intakeStatus) }.getOrDefault(ClipIntakeStatus.QUEUED)
    val parsedErrorKind = errorKind?.let { name -> DownloadErrorKind.entries.firstOrNull { it.name == name } }

    return SavedClip(
        id = id,
        canonicalId = canonicalId,
        title = title,
        snippet = summary,
        mentions = decodeStringList(mentionsJson),
        tags = decodeStringList(tagsJson),
        intakeStatus = parsedStatus,
        errorKind = parsedErrorKind,
        errorMessage = errorMessage,
        retryActionLabel = retryActionLabel,
        kind = parsedKind,
        timeLabel = if (isSample) {
            (sampleDateLabel ?: "").substringAfter("· ", sampleDateLabel ?: "").ifBlank { "Sample" }
        } else {
            formatTimeLabel(createdAtMs)
        },
        isAnalyzing = parsedStatus == ClipIntakeStatus.QUEUED ||
            parsedStatus == ClipIntakeStatus.DOWNLOADING ||
            parsedStatus == ClipIntakeStatus.ANALYZING ||
            parsedStatus == ClipIntakeStatus.INDEXING,
        isSample = isSample,
        sourceUrl = normalizedUrl.ifBlank { null },
        createdAtMs = createdAtMs,
    )
}

fun SavedClip.toEntity(platformFallback: ClipPlatform = ClipPlatform.INSTAGRAM): ClipEntity {
    val platformName = when {
        sourceUrl?.contains("youtube", ignoreCase = true) == true ||
            sourceUrl?.contains("youtu.be", ignoreCase = true) == true -> ClipPlatform.YOUTUBE.name
        kind == ClipKind.Short || kind == ClipKind.Video -> ClipPlatform.YOUTUBE.name
        else -> platformFallback.name
    }
    val base = ClipEntity(
        id = id,
        canonicalId = canonicalId.ifBlank { "sample:$id" },
        platform = platformName,
        kind = kind.name,
        normalizedUrl = sourceUrl.orEmpty(),
        intakeStatus = intakeStatus.name,
        createdAtMs = createdAtMs,
        updatedAtMs = createdAtMs,
        title = title,
        summary = snippet,
        tagsJson = encodeStringList(tags),
        mentionsJson = encodeStringList(mentions),
        errorKind = errorKind?.name,
        errorMessage = errorMessage,
        retryActionLabel = retryActionLabel,
        sampleDateLabel = if (isSample) timeLabel else null,
        isSample = isSample,
    )
    return base.copy(searchDocument = base.buildSearchDocument())
}

fun ClipEntity.buildSearchDocument(): String =
    (listOf(title, summary.orEmpty()) + decodeStringList(mentionsJson) + decodeStringList(tagsJson))
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.equals("not mentioned", ignoreCase = true) }
        .joinToString(" ")

fun encodeEmbedding(vector: FloatArray): String {
    val buf = ByteBuffer.allocate(vector.size * 4)
    vector.forEach { buf.putFloat(it) }
    return Base64.getEncoder().encodeToString(buf.array())
}

fun decodeEmbedding(encoded: String?): FloatArray? {
    if (encoded.isNullOrBlank()) return null
    return runCatching {
        val bytes = Base64.getDecoder().decode(encoded)
        if (bytes.isEmpty() || bytes.size % 4 != 0) return null
        val buf = ByteBuffer.wrap(bytes)
        FloatArray(bytes.size / 4) { buf.getFloat() }
    }.getOrNull()
}

internal fun encodeStringList(items: List<String>): String = JSONArray(items).toString()

internal fun decodeStringList(json: String): List<String> = runCatching {
    val array = JSONArray(json)
    List(array.length()) { idx -> array.optString(idx) }.filter { it.isNotBlank() }
}.getOrDefault(emptyList())

private fun formatTimeLabel(createdAtMs: Long): String {
    if (createdAtMs <= 0L) return "Just now"
    val ageMs = System.currentTimeMillis() - createdAtMs
    return when {
        ageMs < 60_000L -> "Just now"
        ageMs < 3_600_000L -> "${ageMs / 60_000L}m ago"
        ageMs < 86_400_000L -> "today"
        else -> SimpleDateFormat("MMM d", Locale.US).format(Date(createdAtMs))
    }
}
