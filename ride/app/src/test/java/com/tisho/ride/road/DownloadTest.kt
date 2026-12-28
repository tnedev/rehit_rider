package com.tisho.ride.road

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Every case runs twice: as one file on the tablet, and in small pieces as on a memory card. */
@RunWith(Parameterized::class)
class DownloadTest(private val piece: Long) {
    @get:Rule val tmp = TemporaryFolder()
    private val clip = javaClass.getResource("/clip.mp4")!!.readBytes()
    /** 1200 m in 120 s, matching the clip's length. */
    private val track = Track.build((0..120).map { GpxPoint(50 + it * 10 / 111194.9, 8.0, 100.0, it.toDouble()) }, 120.0)
    private val plenty = 100_000_000_000L

    private fun route(video: String, zip: Boolean = false) = RoadRoute("t", "T", "", "", 1, 1.2, 0, 120.0, clip.size.toLong(), Source(video, zip = zip), "", "", listOf(Section("a", "A")))
    private fun zip(stored: Boolean) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z ->
            z.putNextEntry(ZipEntry("ride.gpx")); z.write("<gpx/>".repeat(50).toByteArray()); z.closeEntry()
            val e = ZipEntry("ride.mp4")
            if (stored) { e.method = ZipEntry.STORED; e.size = clip.size.toLong(); e.crc = CRC32().apply { update(clip) }.value }
            z.putNextEntry(e); z.write(clip); z.closeEntry()
        }
    }.toByteArray()

    private fun get(url: String, s: Section, f: VideoFile, zip: Boolean = false, free: Long = plenty) = runBlocking { VideoFetcher(route(url, zip), f) {}.fetch(track, s, free) }
    private fun file() = VideoFile(tmp.newFolder().resolve("v.mp4"), piece)
    private fun VideoFile.all(): ByteArray = Reader().use { r ->
        val out = ByteArrayOutputStream(); val b = ByteArray(5000)
        while (true) { val n = r.read(out.size().toLong(), b, 0, b.size); if (n < 0) break; out.write(b, 0, n) }
        out.toByteArray()
    }

    @Test fun wholeFileSurvivesDroppedConnections() = TestServer(mapOf("/v.mp4" to clip), dropEvery = 3).use {
        val f = file(); get("${it.url}/v.mp4", Section("w", "W"), f)
        assertArrayEquals(clip, f.all()); assertTrue(f.has(0.0, track.length))
    }

    @Test fun sectionHoldsItsVideoAndNothingElse() = TestServer(mapOf("/v.mp4" to clip)).use {
        val f = file(); get("${it.url}/v.mp4", Section("m", "M", 100.0, 400.0), f)
        assertTrue(f.has(100.0, 400.0)); assertFalse(f.has(0.0, 400.0)); assertFalse(f.has(100.0, 900.0))
        val got = f.all()
        assertEquals(clip.size, got.size)
        val index = Mp4Index.load(clip.size.toLong()) { a, b -> clip.copyOfRange(a.toInt(), b.toInt()) }
        val need = index.bytes(track.timeAt(100.0), track.timeAt(400.0) + VideoFetcher.TAIL_SEC)
        for (r in index.header + listOf(need)) for (i in r) assertEquals(clip[i.toInt()], got[i.toInt()])
        assertTrue("fetched ${it.sent.get()} of ${clip.size}", it.sent.get() < clip.size * 0.85)
        // The rest arrives later without fetching the first part again.
        val before = it.sent.get()
        get("${it.url}/v.mp4", Section("w", "W"), f)
        assertArrayEquals(clip, f.all())
        assertTrue(it.sent.get() - before < clip.size * 0.6)
    }

    @Test fun storedZipIsReadInPlace() = TestServer(mapOf("/b.zip" to zip(true))).use {
        val f = file(); get("${it.url}/b.zip", Section("w", "W"), f, zip = true); assertArrayEquals(clip, f.all())
    }

    @Test fun compressedZipIsUnpackedAndCleanedUp() = TestServer(mapOf("/b.zip" to zip(false)), dropEvery = 4).use {
        val f = file(); get("${it.url}/b.zip", Section("w", "W"), f, zip = true)
        assertArrayEquals(clip, f.all()); assertFalse(f.packed.exists()); assertTrue(f.has(0.0, track.length))
        val e = RemoteZip.list("${it.url}/b.zip").first { e -> e.name == "ride.gpx" }
        assertEquals("<gpx/>".repeat(50), String(RemoteZip.small("${it.url}/b.zip", e)))
    }

    @Test fun refusesWhenSpaceIsShort() = TestServer(mapOf("/v.mp4" to clip)).use {
        val f = file()
        val e = assertThrows(IOException::class.java) { get("${it.url}/v.mp4", Section("w", "W"), f, free = 1000) }
        assertTrue(e.message!!.startsWith("Not enough space")); assertFalse(f.exists)
    }

    @Test fun missingFileAndServersWithoutRangesFailAtOnce() {
        TestServer(emptyMap()).use { assertThrows(SourceChangedException::class.java) { get("${it.url}/v.mp4", Section("w", "W"), file()) } }
    }

    @Test fun replacedVideoStartsOver() {
        val f = file()
        TestServer(mapOf("/v.mp4" to clip)).use { get("${it.url}/v.mp4", Section("w", "W"), f) }
        val other = clip + ByteArray(8).also { b -> b[3] = 8; "free".toByteArray().copyInto(b, 4) }
        TestServer(mapOf("/v.mp4" to other)).use { get("${it.url}/v.mp4", Section("w", "W"), f) }
        assertArrayEquals(other, f.all())
    }

    @Test fun indexKnowsTheLength() {
        val i = Mp4Index.load(clip.size.toLong()) { a, b -> clip.copyOfRange(a.toInt(), b.toInt()) }
        assertEquals(120.0, i.seconds, 0.3)
        val all = i.bytes(0.0, 500.0)
        assertTrue(all.first < 2000 || all.first < clip.size / 10); assertTrue(all.last <= clip.size)
    }

    @Test fun rangesMerge() {
        var h = VideoFile.add(emptyList(), 0, 10); h = VideoFile.add(h, 20, 30); h = VideoFile.add(h, 10, 20)
        assertEquals(listOf(listOf(0L, 30L)), h)
        assertEquals(listOf(30L until 40L), VideoFile.missing(h, 5, 40))
        assertEquals(emptyList<LongRange>(), VideoFile.missing(h, 5, 30))
    }

    @Test fun missingPiecesAreNoticedAndDeletingLeavesNothing() = TestServer(mapOf("/v.mp4" to clip)).use {
        val f = file(); get("${it.url}/v.mp4", Section("m", "M", 100.0, 400.0), f)
        val dir = f.file.parentFile!!
        if (piece < Long.MAX_VALUE) {
            val all = dir.resolve("v.mp4.pieces").listFiles()!!
            assertTrue("no piece is too big", all.all { p -> p.length() <= piece })
            assertTrue("only pieces with something in them", all.size < clip.size / piece)
            all.first().delete()
            assertThrows(IOException::class.java) { f.all() }
        }
        f.delete()
        assertEquals(emptyList<String>(), dir.list()!!.toList()); assertFalse(f.has(100.0, 400.0))
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "piece {0}") fun pieces() = listOf(arrayOf(Long.MAX_VALUE), arrayOf(10_007L))
    }
}
