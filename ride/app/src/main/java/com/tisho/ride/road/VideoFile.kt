package com.tisho.ride.road

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.Inflater

@Serializable
data class Have(val total: Long = 0, /** Merged [from, to) byte pairs already on disk. */ val bytes: List<List<Long>> = emptyList(), /** Ridable [from, to] pairs in metres. */ val metres: List<List<Double>> = emptyList())

/**
 * A route video that may be only partly present. On the tablet it is one file of full length from the start, with
 * holes that take no space. Memory cards usually can't have holes, or files over 4 GB, so there the same bytes are
 * spread over pieces of [piece] bytes and only the pieces with something in them exist.
 */
class VideoFile(val file: File, private val piece: Long = Long.MAX_VALUE) {
    private val single = piece == Long.MAX_VALUE
    val onCard get() = !single
    private val pieces = File(file.path + ".pieces")
    private val sidecar = File(file.path + ".json")
    val packed = File(file.path + ".zpart")
    private val json = Json { ignoreUnknownKeys = true }

    private fun part(i: Long) = if (single) file else File(pieces, "%04d".format(i))
    val exists: Boolean get() = if (single) file.exists() else pieces.exists()

    /** Nothing, if the notes are there but the video itself isn't. */
    fun have(): Have = if (!exists) Have() else runCatching { json.decodeFromString(Have.serializer(), sidecar.readText()) }.getOrDefault(Have())
    fun save(h: Have) {
        val t = File(sidecar.path + ".tmp")
        t.writeText(json.encodeToString(Have.serializer(), h))
        if (!t.renameTo(sidecar)) throw IOException("Couldn't save download progress")
    }

    fun has(from: Double, to: Double) = exists && have().metres.any { it[0] <= from + 1 && it[1] >= to - 1 }
    fun storedBytes() = have().bytes.sumOf { it[1] - it[0] } + packed.length()
    fun delete() { sidecar.delete(); file.delete(); pieces.deleteRecursively(); packed.delete(); File(file.path + ".tmp").delete() }

    inner class Writer(total: Long) : Closeable {
        private var at = -1L
        private var f: RandomAccessFile? = null

        init { if (single) open(0).let { if (it.length() != total) it.setLength(total) } else if (!pieces.isDirectory && !pieces.mkdirs()) throw IOException("Couldn't write to the memory card") }

        private fun open(i: Long): RandomAccessFile {
            f?.let { if (i == at) return it }
            close()
            return RandomAccessFile(part(i), "rw").also { f = it; at = i }
        }

        fun write(pos: Long, b: ByteArray, n: Int) {
            var done = 0
            while (done < n) {
                val p = pos + done
                val inside = p % piece
                val m = minOf((n - done).toLong(), piece - inside).toInt()
                open(p / piece).run { seek(inside); write(b, done, m) }
                done += m
            }
        }

        fun sync() { f?.fd?.sync() }
        override fun close() { f?.run { fd.sync(); close() }; f = null; at = -1 }
    }

    /** Reads the video as if it were one complete file; parts that were never downloaded read as zeros. */
    inner class Reader : Closeable {
        private val have = have()
        val length = have.total
        private var at = -1L
        private var f: RandomAccessFile? = null

        /** Up to [n] bytes from [pos]; -1 at the end. */
        fun read(pos: Long, b: ByteArray, offset: Int, n: Int): Int {
            if (pos >= length) return -1
            val inside = pos % piece
            val m = minOf(n.toLong(), piece - inside, length - pos).toInt()
            if (pos / piece != at) { close(); at = pos / piece; f = part(at).takeIf { it.exists() }?.let { RandomAccessFile(it, "r") } }
            val got = f?.run { seek(inside); read(b, offset, m) } ?: 0
            if (got > 0) return got
            if (have.bytes.any { pos >= it[0] && pos < it[1] }) throw IOException("Part of the video is missing")
            b.fill(0, offset, offset + m)
            return m
        }

        override fun close() { f?.close(); f = null; at = -1 }
    }

    companion object {
        fun add(list: List<List<Long>>, from: Long, to: Long): List<List<Long>> {
            val out = ArrayList<List<Long>>()
            var a = from; var b = to
            for (r in list.sortedBy { it[0] }) if (r[1] < a || r[0] > b) out += r else { a = minOf(a, r[0]); b = maxOf(b, r[1]) }
            out += listOf(a, b)
            return out.sortedBy { it[0] }
        }

        /** Parts of [from, to) not covered by [have]. */
        fun missing(have: List<List<Long>>, from: Long, to: Long): List<LongRange> {
            val out = ArrayList<LongRange>()
            var p = from
            for (r in have.sortedBy { it[0] }) {
                if (r[1] <= p) continue
                if (r[0] >= to) break
                if (r[0] > p) out += p until r[0]
                p = maxOf(p, r[1])
            }
            if (p < to) out += p until to
            return out
        }
    }
}

/** Downloads one section of a route's video, resuming and retrying as needed. */
class VideoFetcher(private val route: RoadRoute, private val out: VideoFile, private val reserve: Long = RESERVE, private val report: (Download) -> Unit) {
    private val url = route.source.video

    suspend fun fetch(track: Track, s: Section, free: Long) {
        val from = track.timeAt(s.from)
        val to = track.timeAt(s.end(track))
        val whole = s.from <= 0 && s.end(track) >= track.length - 1
        report(Download.Active(0, 1, 0))
        var base = 0L
        val total: Long
        if (route.source.zip) {
            val e = retry { RemoteZip.list(url) }.firstOrNull { it.name.endsWith(".mp4", true) } ?: throw SourceChangedException("No video in the bundle")
            val start = retry { RemoteZip.dataStart(e) { a, b -> Http.bytes(url, a, b) } }
            if (!e.stored) { fetchPacked(e, start, track, free); return }
            base = start; total = e.size
        } else total = retry { Http.size(url) }

        // If the video on the site was replaced, old pieces don't fit the new file.
        if (out.have().total.let { it != 0L && it != total }) out.delete()
        val index = retry { Mp4Index.load(total) { a, b -> Http.bytes(url, base + a, base + b) } }
        // The player buffers past the finish, so fetch a little beyond it.
        val body = if (whole) 0L until total else index.bytes((from - 5).coerceAtLeast(0.0), to + TAIL_SEC)
        val parts = if (whole) listOf(body) else index.header + listOf(body)
        val wanted = parts.flatMap { VideoFile.missing(out.have().bytes, it.first, it.last + 1) }
        val need = wanted.sumOf { it.last - it.first + 1 }
        val already = parts.sumOf { it.last - it.first + 1 } - need
        requireSpace(need, free)

        out.Writer(total).use { f ->
            if (out.have().total == 0L) out.save(Have(total))
            val meter = Meter(need + already, already)
            for (r in wanted) {
                var p = r.first
                while (p <= r.last) {
                    val end = minOf(r.last + 1, p + CHUNK)
                    val at = p
                    retry {
                        // Whatever arrived before a dropped connection is simply overwritten by the retry.
                        meter.rewind()
                        val job = currentCoroutineContext()
                        Http.range(url, base + at, base + end) { i -> var w = at; copy(i, end - at, job) { b, n -> f.write(w, b, n); w += n; meter.add(n) } }
                    }
                    meter.commit()
                    f.sync()
                    out.have().let { h -> out.save(h.copy(bytes = VideoFile.add(h.bytes, at, end))) }
                    p = end
                }
            }
        }
        out.have().let { h -> out.save(h.copy(metres = h.metres + listOf(listOf(s.from, s.end(track))))) }
    }

    private suspend fun fetchPacked(e: RemoteZip.Entry, start: Long, track: Track, free: Long) {
        val z = out.packed
        if (z.length() > e.packed) z.delete()
        requireSpace(e.packed - z.length() + e.size, free)
        val meter = Meter(e.packed, z.length())
        while (z.length() < e.packed) retry {
            val at = z.length()
            val end = minOf(e.packed, at + CHUNK)
            val job = currentCoroutineContext()
            meter.at(at)
            java.io.FileOutputStream(z, true).use { f -> Http.range(url, start + at, start + end) { i -> copy(i, end - at, job) { b, n -> f.write(b, 0, n); meter.add(n) } } }
        }
        val crc = CRC32()
        val inflater = Inflater(true)
        try {
            var done = 0L; var last = 0L
            val inBuf = ByteArray(1 shl 18); val outBuf = ByteArray(1 shl 18)
            z.inputStream().use { i ->
                out.Writer(e.size).use { o ->
                    while (!inflater.finished()) {
                        currentCoroutineContext().ensureActive()
                        if (inflater.needsInput()) { val n = i.read(inBuf); if (n < 0) break; inflater.setInput(inBuf, 0, n) }
                        val n = try { inflater.inflate(outBuf) } catch (x: java.util.zip.DataFormatException) { z.delete(); throw IOException("The download was damaged. Please try again.") }
                        if (done + n > e.size) { z.delete(); throw IOException("The download was damaged. Please try again.") }
                        crc.update(outBuf, 0, n); o.write(done, outBuf, n); done += n
                        if (done - last > 20_000_000) { last = done; report(Download.Active(done, e.size, 0, unpacking = true)) }
                    }
                }
            }
            if (done != e.size || crc.value != e.crc) { z.delete(); throw IOException("The download was damaged. Please try again.") }
        } finally { inflater.end() }
        // Only now does the video count as present; a half-unpacked one is simply written again.
        out.save(Have(e.size, listOf(listOf(0L, e.size)), listOf(listOf(0.0, track.length))))
        z.delete()
    }

    private fun requireSpace(need: Long, free: Long) {
        if (need + reserve > free) throw IOException("Not enough space: needs ${gb(need)} and ${gb((free - reserve).coerceAtLeast(0))} is free. Delete another route first.")
    }

    private inline fun copy(i: java.io.InputStream, n: Long, job: kotlin.coroutines.CoroutineContext, write: (ByteArray, Int) -> Unit) {
        val buf = ByteArray(1 shl 16)
        var left = n
        while (left > 0) {
            job.ensureActive()
            val r = i.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (r < 0) throw IOException("Connection closed early")
            write(buf, r); left -= r
        }
    }

    /** Rides out Wi-Fi drops: waits longer each time, gives up after about four minutes without progress. */
    private suspend fun <T> retry(block: suspend () -> T): T {
        var wait = 1000L
        repeat(9) {
            try { return block() } catch (e: SourceChangedException) { throw e } catch (e: IOException) { delay(wait); wait = (wait * 2).coerceAtMost(60_000) }
        }
        return try { block() } catch (e: SourceChangedException) { throw e } catch (e: IOException) { throw IOException("Lost the connection. Tap to carry on where it stopped.", e) }
    }

    private inner class Meter(private val total: Long, private var kept: Long = 0) {
        private var fresh = 0L
        private var window = System.currentTimeMillis()
        private var windowBytes = 0L
        private var rate = 0L
        fun at(n: Long) { kept = n; fresh = 0 }
        fun rewind() { fresh = 0 }
        fun commit() { kept += fresh; fresh = 0 }
        fun add(n: Int) {
            fresh += n; windowBytes += n
            val now = System.currentTimeMillis()
            if (now - window >= 1000) {
                val r = windowBytes * 1000 / (now - window)
                rate = if (rate == 0L) r else (rate * 3 + r) / 4
                window = now; windowBytes = 0
                report(Download.Active(kept + fresh, total, rate))
            }
        }
    }

    companion object {
        const val CHUNK = 16L * 1024 * 1024
        const val TAIL_SEC = 45.0
        const val RESERVE = 700_000_000L
        /** Nothing else needs room on a memory card. */
        const val CARD_RESERVE = 50_000_000L
        const val CARD_PIECE = 64L * 1024 * 1024
        fun gb(b: Long) = "%.1f GB".format(b / 1e9)
    }
}
