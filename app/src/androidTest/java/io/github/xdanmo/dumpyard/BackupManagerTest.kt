package io.github.xdanmo.dumpyard

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.ai.GeminiEmbedder
import io.github.xdanmo.dumpyard.backup.BackupManager
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.data.TxRunner
import io.github.xdanmo.dumpyard.data.toBlob
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class BackupManagerTest {
    private lateinit var context: Context
    private lateinit var db: DumpYardDatabase
    private lateinit var repository: ClipRepository
    private lateinit var snapshotDir: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java).build()
        repository = ClipRepository(db.clipDao(), TxRunner(db))
        snapshotDir = File(context.cacheDir, "test_snapshots_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        db.close()
        snapshotDir.deleteRecursively()
    }

    @Test
    fun v3RoundTripExportsCompleteFieldsPreservesMatchingEmbeddingsAndClearsMismatchedModel(): Unit = runBlocking {
        val vec768 = FloatArray(GeminiEmbedder.EMBEDDING_DIM) { if (it == 0) 1f else 0f }.toBlob()
        val existing = ClipEntity(
            id = "youtube:RoundTrip11",
            canonicalId = "youtube:RoundTrip11",
            platform = "YOUTUBE",
            kind = "Short",
            normalizedUrl = "https://www.youtube.com/shorts/RoundTrip11",
            intakeStatus = ClipIntakeStatus.READY.name,
            createdAtMs = 1000L,
            updatedAtMs = 2000L,
            title = "V3 Round Trip",
            summary = "Complete description",
            tagsJson = """["kotlin","android"]""",
            mentionsJson = """["Room (library)"]""",
            embedding = vec768,
            embeddingDim = GeminiEmbedder.EMBEDDING_DIM,
            embeddingModel = GeminiEmbedder.EMBEDDING_MODEL,
        )
        assertTrue(repository.insertNewSave(existing))

        val scheduler = RecordingScheduler()
        val manager = BackupManager(repository, workScheduler = scheduler, snapshotDir = snapshotDir)
        val out = ByteArrayOutputStream()
        val exported = manager.exportToZip(out)
        assertEquals(1, exported.clipCount)

        val zipBytes = out.toByteArray()
        val rawJson = ZipInputStream(ByteArrayInputStream(zipBytes)).use { zin ->
            val entry = zin.nextEntry!!
            assertEquals(BackupManager.ARCHIVE_ENTRY_NAME, entry.name)
            zin.bufferedReader().readText()
        }
        val root = JSONObject(rawJson)
        assertEquals(3, root.getInt("format_version"))
        assertEquals(GeminiEmbedder.EMBEDDING_MODEL, root.getString("embedding_model"))
        assertEquals(GeminiEmbedder.EMBEDDING_DIM, root.getInt("embedding_dim"))
        val firstClip = root.getJSONArray("clips").getJSONObject(0)
        assertTrue(firstClip.get("tags") is JSONArray)
        assertTrue(firstClip.get("mentions") is JSONArray)
        assertTrue(firstClip.getString("embedding_b64").isNotBlank())

        // Re-import into fresh repo preserves compatible embedding vector
        repository.clearAllClips()
        val reimported = manager.importFromZip(ByteArrayInputStream(zipBytes))
        assertEquals(1, reimported.importedCount)
        val saved = repository.findEntityById("youtube:RoundTrip11")!!
        assertEquals(GeminiEmbedder.EMBEDDING_MODEL, saved.embeddingModel)
        assertNotNull(saved.embedding)

        // Mismatched embedding model in file clears vector cleanly and triggers backfill
        root.put("embedding_model", "old-embed-model")
        val mismatchZip = zipOf(BackupManager.ARCHIVE_ENTRY_NAME to root.toString())
        repository.clearAllClips()
        manager.importFromZip(ByteArrayInputStream(mismatchZip))
        val cleared = repository.findEntityById("youtube:RoundTrip11")!!
        assertNull(cleared.embedding)
        assertNull(cleared.embeddingModel)
        assertTrue(scheduler.backfillCalls >= 1)
    }

    @Test
    fun rejectsUnsafeUrlsNewerVersionWrongEntriesAndMidImportCorruptionTransactionally(): Unit = runBlocking {
        // Seed initial state before corrupt / invalid import attempts
        assertTrue(
            repository.insertNewSave(
                ClipEntity(
                    id = "youtube:Initial1111",
                    canonicalId = "youtube:Initial1111",
                    platform = "YOUTUBE",
                    kind = "Short",
                    normalizedUrl = "https://www.youtube.com/shorts/Initial1111",
                    intakeStatus = ClipIntakeStatus.READY.name,
                    createdAtMs = 1L,
                    updatedAtMs = 1L,
                    title = "Initial Safe Clip",
                    summary = "Should stay intact",
                    tagsJson = "[\"keep\"]",
                    mentionsJson = "[]",
                ),
            ),
        )
        val manager = BackupManager(repository, snapshotDir = snapshotDir)

        // 1. Newer format_version aborts cleanly
        val futureZip = zipOf(
            BackupManager.ARCHIVE_ENTRY_NAME to """{"format_version":99,"clips":[{"normalized_url":"https://www.youtube.com/shorts/Future11111","summary":"x"}]}""",
        )
        try {
            manager.importFromZip(ByteArrayInputStream(futureZip))
            fail("Expected newer format_version failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("newer version", ignoreCase = true))
        }
        assertNull(repository.findByCanonicalId("youtube:Future11111"))

        // 2. Non-exact entry rejected for v3
        val nestedEntryZip = zipOf(
            "nested/dumpyard_library.json" to """{"format_version":3,"clips":[]}""",
        )
        try {
            manager.importFromZip(ByteArrayInputStream(nestedEntryZip))
            fail("Expected missing entry error")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains(BackupManager.ARCHIVE_ENTRY_NAME))
        }

        // 3. Unsafe URLs skipped & tampered canonical_id ignored; field lengths clamped; status derived from summary
        val vec = Base64.getEncoder().encodeToString(FloatArray(GeminiEmbedder.EMBEDDING_DIM) { 0.5f }.toBlob())
        val longTitle = "T".repeat(500)
        val mixedJson = JSONObject().apply {
            put("format_version", 3)
            put("embedding_model", GeminiEmbedder.EMBEDDING_MODEL)
            put("embedding_dim", GeminiEmbedder.EMBEDDING_DIM)
            put(
                "clips",
                JSONArray()
                    .put(JSONObject().put("normalized_url", "javascript:alert(1)").put("summary", "xss"))
                    .put(JSONObject().put("normalized_url", "file:///etc/passwd").put("summary", "local"))
                    .put(JSONObject().put("normalized_url", "intent://scan/#Intent;end").put("summary", "intent"))
                    .put(JSONObject().put("normalized_url", "https://evil.example/reel/BadHost1").put("summary", "bad"))
                    .put(
                        JSONObject()
                            .put("canonical_id", "tampered:wrong_id")
                            .put("normalized_url", "https://www.instagram.com/reel/ValidReel1/?igsh=strip")
                            .put("intake_status", "ANALYZING")
                            .put("title", longTitle)
                            .put("summary", "")
                            .put("tags", JSONArray(List(25) { "Tag$it" }))
                            .put("embedding_b64", vec),
                    ),
            )
        }.toString()

        val importRes = manager.importFromZip(ByteArrayInputStream(zipOf(BackupManager.ARCHIVE_ENTRY_NAME to mixedJson)))
        assertEquals(1, importRes.importedCount)
        assertEquals(4, importRes.invalidSkippedCount)
        assertNotNull(importRes.snapshotPath)
        assertNull(repository.findEntityById("tampered:wrong_id"))
        val valid = repository.findEntityById("instagram:ValidReel1")!!
        assertEquals(ClipIntakeStatus.FAILED.name, valid.intakeStatus)
        assertEquals(DownloadErrorKind.UNKNOWN.name, valid.errorKind)
        assertEquals(BackupManager.MISSING_ANALYSIS_MESSAGE, valid.errorMessage)
        assertEquals(BackupManager.MAX_TITLE_CHARS, valid.title.length)
        assertEquals(20, repository.findByCanonicalId("instagram:ValidReel1")!!.tags.size)

        // 4. Snapshot restore brings library back to pre-import [Initial1111] only
        manager.restoreSnapshot(importRes.snapshotPath!!)
        assertNotNull(repository.findEntityById("youtube:Initial1111"))
        assertNull(repository.findEntityById("instagram:ValidReel1"))

        // 5. Corrupt JSON mid-array rolls back transaction completely
        val corruptZip = zipOf(
            BackupManager.ARCHIVE_ENTRY_NAME to """{"format_version":3,"clips":[{"normalized_url":"https://youtu.be/RollBack111","title":"Half","summary":"Valid row"},{BROKEN_JSON""",
        )
        try {
            manager.importFromZip(ByteArrayInputStream(corruptZip))
            fail("Expected parse failure")
        } catch (_: Throwable) {
        }
        assertNull(repository.findEntityById("youtube:RollBack111"))
        assertEquals(1, repository.countClips())
    }

    @Test
    fun zipBombAbove50MbAbortsFastAndSnapshotsPruneToLatestThree(): Unit = runBlocking {
        // Stream 51 MB of compressed spaces directly to avoid heap-allocating a huge test string.
        val bombBaos = ByteArrayOutputStream()
        ZipOutputStream(bombBaos).use { zos ->
            zos.putNextEntry(ZipEntry(BackupManager.ARCHIVE_ENTRY_NAME))
            zos.write("""{"format_version":3,""".toByteArray(Charsets.UTF_8))
            val chunk = ByteArray(1024 * 1024) { ' '.code.toByte() }
            repeat(51) { zos.write(chunk) }
            zos.write(""""clips":[]}""".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val bombZip = bombBaos.toByteArray()
        val manager = BackupManager(repository, snapshotDir = snapshotDir)

        try {
            manager.importFromZip(ByteArrayInputStream(bombZip))
            fail("Expected 50 MB uncompressed limit failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("50 MB"))
        }

        // Pre-import snapshots retain at most 3 files across 5 imports
        assertTrue(
            repository.insertNewSave(
                ClipEntity(
                    id = "youtube:SnapKeep111",
                    canonicalId = "youtube:SnapKeep111",
                    platform = "YOUTUBE",
                    kind = "Short",
                    normalizedUrl = "https://www.youtube.com/shorts/SnapKeep111",
                    intakeStatus = ClipIntakeStatus.READY.name,
                    createdAtMs = 1L,
                    updatedAtMs = 1L,
                    title = "Snap",
                    summary = "Snap",
                    tagsJson = "[]",
                    mentionsJson = "[]",
                ),
            ),
        )
        val tinyZip = zipOf(BackupManager.ARCHIVE_ENTRY_NAME to """{"format_version":3,"clips":[]}""")
        repeat(5) {
            manager.importFromZip(ByteArrayInputStream(tinyZip))
        }
        val keptSnapshots = snapshotDir.listFiles { f -> f.name.startsWith("pre_import_") } ?: emptyArray()
        assertEquals(3, keptSnapshots.size)

        // Dispatch check: export/import invoke streams off Android main thread even when called on Dispatchers.Main
        var exportedOnMain = true
        runBlocking(Dispatchers.Main) {
            val checkStream = object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    exportedOnMain = Looper.getMainLooper().isCurrentThread
                    super.write(b, off, len)
                }
            }
            manager.exportToZip(checkStream)
        }
        assertFalse("Backup export must execute off Main thread", exportedOnMain)

        val tempOut = File(context.cacheDir, "uri_export_test.zip")
        val uriManager = BackupManager(
            repository = repository,
            contentResolver = context.contentResolver,
            snapshotDir = snapshotDir,
            ioDispatcher = Dispatchers.IO,
        )
        val res = uriManager.exportToUri(Uri.fromFile(tempOut))
        assertEquals(1, res.clipCount)
        assertTrue(tempOut.exists() && tempOut.length() > 0L)

        // Invalid zip must not create or evict pre-import snapshots
        val beforeSnaps = snapshotDir.listFiles { f -> f.name.startsWith("pre_import_") }?.map { it.name }?.toSet().orEmpty()
        val badZipFile = File(context.cacheDir, "not_a_backup.zip").apply {
            writeBytes(zipOf("other.txt" to "hello"))
        }
        try {
            uriManager.importFromUri(Uri.fromFile(badZipFile))
            fail("Expected missing backup entry error")
        } catch (_: IllegalStateException) {
        }
        val afterSnaps = snapshotDir.listFiles { f -> f.name.startsWith("pre_import_") }?.map { it.name }?.toSet().orEmpty()
        assertEquals(beforeSnaps, afterSnaps)

        // Archive with metadata .json preceding dumpyard_library.json imports cleanly
        val multiJsonZip = File(context.cacheDir, "multi_json.zip")
        ZipOutputStream(multiJsonZip.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("meta.json"))
            zos.write("""{"note":"extra"}""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry(BackupManager.ARCHIVE_ENTRY_NAME))
            zos.write("""{"format_version":3,"clips":[{"normalized_url":"https://www.youtube.com/shorts/ExtraJson11","title":"After Meta","summary":"Imported ok"}]}""".toByteArray())
            zos.closeEntry()
        }
        val multiRes = uriManager.importFromUri(Uri.fromFile(multiJsonZip))
        assertEquals(1, multiRes.importedCount)
        assertNotNull(repository.findByCanonicalId("youtube:ExtraJson11"))

        tempOut.delete()
        badZipFile.delete()
        multiJsonZip.delete()
    }

    private fun zipOf(entry: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry(entry.first))
            zos.write(entry.second.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }
}
