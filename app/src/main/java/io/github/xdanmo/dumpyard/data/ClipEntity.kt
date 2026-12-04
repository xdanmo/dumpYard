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
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

enum class ClipIntakeStatus {
    QUEUED,
    DOWNLOADING,
    ANALYZING,
    INDEXING,
    READY,
    WAITING_QUOTA,
    FAILED,
}

enum class DownloadErrorKind {
    NETWORK,
    LOGIN_REQUIRED,
    RATE_LIMITED,
    EXTRACTOR_OUTDATED,
    REMOVED_OR_PRIVATE,
    GEMINI_AUTH,
    GEMINI_QUOTA,
    UNSUPPORTED,
    UNKNOWN,
}

@Entity(
    tableName = "clips",
    indices = [
        Index(value = ["canonicalId"], unique = true),
        Index(value = ["createdAtMs"]),
        Index(value = ["intakeStatus"]),
    ],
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
    val embedding: ByteArray? = null,
    val embeddingDim: Int? = null,
    val embeddingModel: String? = null,
    val searchDocument: String = "",
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ClipEntity) return false
        return id == other.id &&
            canonicalId == other.canonicalId &&
            platform == other.platform &&
            kind == other.kind &&
            normalizedUrl == other.normalizedUrl &&
            intakeStatus == other.intakeStatus &&
            createdAtMs == other.createdAtMs &&
            updatedAtMs == other.updatedAtMs &&
            title == other.title &&
            summary == other.summary &&
            tagsJson == other.tagsJson &&
            mentionsJson == other.mentionsJson &&
            errorKind == other.errorKind &&
            errorMessage == other.errorMessage &&
            retryActionLabel == other.retryActionLabel &&
            embedding.contentEquals(other.embedding) &&
            embeddingDim == other.embeddingDim &&
            embeddingModel == other.embeddingModel &&
            searchDocument == other.searchDocument
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + canonicalId.hashCode()
        result = 31 * result + createdAtMs.hashCode()
        result = 31 * result + updatedAtMs.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + (embedding?.contentHashCode() ?: 0)
        return result
    }
}

@Fts4(contentEntity = ClipEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "clips_fts")
data class ClipFtsEntity(
    val title: String,
    val summary: String?,
    val searchDocument: String,
)

/** Lightweight Room projection omitting large embedding blobs and FTS searchDocument text. */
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
    val hasEmbedding: Boolean = false,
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
    hasEmbedding = hasEmbedding,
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
    hasEmbedding = embedding != null,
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
    hasEmbedding: Boolean,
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
        timeLabel = formatTimeLabel(createdAtMs),
        isAnalyzing = parsedStatus == ClipIntakeStatus.QUEUED ||
            parsedStatus == ClipIntakeStatus.DOWNLOADING ||
            parsedStatus == ClipIntakeStatus.ANALYZING ||
            parsedStatus == ClipIntakeStatus.INDEXING,
        sourceUrl = normalizedUrl.ifBlank { null },
        createdAtMs = createdAtMs,
        hasEmbedding = hasEmbedding,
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
        canonicalId = canonicalId.ifBlank { id },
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
    )
    return base.copy(searchDocument = base.buildSearchDocument())
}

/** Single canonical text builder shared by Room FTS searchDocument and Gemini embeddings. */
fun buildIndexText(
    title: String,
    summary: String?,
    mentions: List<String>,
    tags: List<String>,
    extras: List<String> = emptyList(),
): String = (listOf(title, summary.orEmpty()) + mentions + tags + extras)
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.equals("not mentioned", ignoreCase = true) }
    .joinToString("\n")
    .take(8_000)

fun ClipEntity.buildSearchDocument(): String =
    buildIndexText(title, summary, decodeStringList(mentionsJson), decodeStringList(tagsJson))

fun normalizeL2(vector: FloatArray): FloatArray {
    var normSq = 0.0
    for (v in vector) {
        val dv = v.toDouble()
        normSq += dv * dv
    }
    val norm = sqrt(normSq)
    if (norm <= 1e-12) return vector.copyOf()
    return FloatArray(vector.size) { idx -> (vector[idx] / norm).toFloat() }
}

fun FloatArray.toBlob(): ByteArray {
    val normalized = normalizeL2(this)
    val buf = ByteBuffer.allocate(normalized.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    normalized.forEach { buf.putFloat(it) }
    return buf.array()
}

fun ByteArray?.toFloatArray(): FloatArray? {
    if (this == null || isEmpty() || size % 4 != 0) return null
    val buf = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    val out = FloatArray(size / 4)
    for (i in out.indices) {
        val v = buf.getFloat()
        if (!v.isFinite()) return null
        out[i] = v
    }
    return out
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
