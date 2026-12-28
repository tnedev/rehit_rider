package com.tisho.ride.road

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/** The file on the server is not what we expected (moved, replaced); retrying won't help. */
class SourceChangedException(message: String) : IOException(message)

/** HTTP byte ranges. */
object Http {
    fun size(url: String): Long = again { open(url).run {
        requestMethod = "HEAD"
        try {
            check(this, 200)
            getHeaderField("Content-Length")?.toLongOrNull() ?: throw SourceChangedException("No size for $url")
        } finally { disconnect() }
    } }

    /** A dropped connection on a small request is common on Wi-Fi: try it a few times before giving up. */
    private fun <T> again(block: () -> T): T {
        for (wait in longArrayOf(300, 1000, 2500)) try { return block() } catch (e: SourceChangedException) { throw e } catch (e: IOException) { Thread.sleep(wait) }
        return block()
    }

    /** Streams bytes [from, to) and closes the connection when [use] returns. */
    fun <T> range(url: String, from: Long, to: Long, use: (InputStream) -> T): T {
        val c = open(url)
        c.setRequestProperty("Range", "bytes=$from-${to - 1}")
        c.setRequestProperty("Accept-Encoding", "identity")
        try { check(c, 206); return c.inputStream.use(use) } finally { c.disconnect() }
    }

    fun bytes(url: String, from: Long, to: Long): ByteArray = again { range(url, from, to) { readFully(it, (to - from).toInt()) } }

    fun all(url: String, limit: Int = 8_000_000): ByteArray = again {
        val c = open(url)
        try {
            check(c, 200)
            val out = ByteArrayOutputStream()
            c.inputStream.use { i ->
                val buf = ByteArray(65536)
                while (true) { val n = i.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > limit) throw IOException("File too large") }
            }
            out.toByteArray()
        } finally { c.disconnect() }
    }

    class Page(val bytes: ByteArray?, val etag: String?, val maxAgeSec: Long?)

    /** One small file, once. [Page.bytes] is null when the copy marked [etag] is still current. */
    fun page(url: String, etag: String?): Page {
        val c = open(url)
        if (etag != null) c.setRequestProperty("If-None-Match", etag)
        try {
            val same = etag != null && c.responseCode == 304
            if (!same) check(c, 200)
            val age = c.getHeaderField("Cache-Control")?.let { Regex("max-age=(\\d+)").find(it) }?.groupValues?.get(1)?.toLongOrNull()
            return Page(if (same) null else c.inputStream.use { it.readBytes() }, c.getHeaderField("ETag"), age)
        } finally { c.disconnect() }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000; readTimeout = 30000; setRequestProperty("User-Agent", "RoadRides/1.0 (Android)")
    }

    private fun check(c: HttpURLConnection, want: Int) {
        val code = c.responseCode
        if (code == want) return
        if (code in 400..499 && code != 408 && code != 429) throw SourceChangedException("The video site answered $code")
        throw IOException("HTTP $code")
    }

    fun readFully(i: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var p = 0
        while (p < n) { val r = i.read(b, p, n - p); if (r < 0) throw IOException("Connection closed early"); p += r }
        return b
    }
}

internal fun ByteArray.le16(i: Int) = (this[i].toInt() and 0xFF) or ((this[i + 1].toInt() and 0xFF) shl 8)
internal fun ByteArray.le32(i: Int) = le16(i).toLong() or (le16(i + 2).toLong() shl 16)
internal fun ByteArray.le64(i: Int) = le32(i) or (le32(i + 4) shl 32)
internal fun ByteArray.be32(i: Int) = ((this[i].toLong() and 0xFF) shl 24) or ((this[i + 1].toLong() and 0xFF) shl 16) or ((this[i + 2].toLong() and 0xFF) shl 8) or (this[i + 3].toLong() and 0xFF)
internal fun ByteArray.be64(i: Int) = (be32(i) shl 32) or be32(i + 4)

/** Looks inside a zip on a server without downloading it. */
object RemoteZip {
    data class Entry(val name: String, val stored: Boolean, val crc: Long, val packed: Long, val size: Long, val header: Long)

    fun list(url: String, total: Long = Http.size(url), read: (Long, Long) -> ByteArray = { a, b -> Http.bytes(url, a, b) }): List<Entry> {
        val tail = read(maxOf(0, total - 66_000), total)
        fun find(sig: Long): Int { for (i in tail.size - 20 downTo 0) if (tail.le32(i) == sig) return i; return -1 }
        val e = find(0x06054b50).also { if (it < 0) throw SourceChangedException("Not a zip file") }
        val e64 = find(0x06064b50)
        val dirSize = if (e64 >= 0) tail.le64(e64 + 40) else tail.le32(e + 12)
        val dirAt = if (e64 >= 0) tail.le64(e64 + 48) else tail.le32(e + 16)
        if (dirSize > 1_000_000 || dirAt + dirSize > total) throw SourceChangedException("Unexpected zip layout")
        val d = read(dirAt, dirAt + dirSize)
        val out = ArrayList<Entry>()
        var p = 0
        while (p + 46 <= d.size && d.le32(p) == 0x02014b50L) {
            val nameLen = d.le16(p + 28); val extraLen = d.le16(p + 30); val commentLen = d.le16(p + 32)
            var packed = d.le32(p + 20); var size = d.le32(p + 24); var header = d.le32(p + 42)
            // Files over 4 GB keep their real numbers in the zip64 extra field, in this order.
            var x = p + 46 + nameLen
            val xEnd = x + extraLen
            while (x + 4 <= xEnd) {
                if (d.le16(x) == 1) {
                    var q = x + 4
                    if (size == MAX32) { size = d.le64(q); q += 8 }
                    if (packed == MAX32) { packed = d.le64(q); q += 8 }
                    if (header == MAX32) header = d.le64(q)
                }
                x += 4 + d.le16(x + 2)
            }
            out += Entry(String(d, p + 46, nameLen), d.le16(p + 10) == 0, d.le32(p + 16), packed, size, header)
            p = xEnd + commentLen
        }
        return out
    }

    /** First byte of the entry's data. */
    fun dataStart(e: Entry, read: (Long, Long) -> ByteArray): Long {
        val h = read(e.header, e.header + 30)
        if (h.le32(0) != 0x04034b50L) throw SourceChangedException("Unexpected zip layout")
        return e.header + 30 + h.le16(26) + h.le16(28)
    }

    fun small(url: String, e: Entry): ByteArray {
        if (e.size > 8_000_000) throw IOException("File too large")
        val at = dataStart(e) { a, b -> Http.bytes(url, a, b) }
        val raw = Http.bytes(url, at, at + e.packed)
        return if (e.stored) raw else InflaterInputStream(raw.inputStream(), Inflater(true)).readBytes()
    }

    private const val MAX32 = 0xFFFFFFFFL
}

/** Finds which bytes of an MP4 hold a stretch of video, so a section can be fetched without the rest. */
class Mp4Index private constructor(private val moov: ByteArray, /** Bytes needed before anything can play. */ val header: List<LongRange>) {
    private val sampleTime: LongArray
    private val sampleAt: LongArray
    private val sampleSize: LongArray
    private val keyframes: IntArray
    private val scale: Double

    init {
        val trak = children(0, moov.size).filter { it.type == "trak" }.firstOrNull { t ->
            val hdlr = path(t, "mdia", "hdlr"); hdlr != null && String(moov, hdlr.body + 8, 4) == "vide"
        } ?: throw SourceChangedException("No video track")
        val mdhd = path(trak, "mdia", "mdhd")!!
        scale = (if (moov[mdhd.body].toInt() == 1) moov.be32(mdhd.body + 20) else moov.be32(mdhd.body + 12)).toDouble()
        val stbl = path(trak, "mdia", "minf", "stbl")!!
        val kids = children(stbl.body, stbl.end).associateBy { it.type }
        val stsz = kids.getValue("stsz").body
        val fixed = moov.be32(stsz + 4)
        val n = moov.be32(stsz + 8).toInt()
        sampleSize = LongArray(n) { if (fixed > 0) fixed else moov.be32(stsz + 12 + 4 * it) }
        sampleTime = LongArray(n)
        val stts = kids.getValue("stts").body
        var s = 0; var t = 0L
        for (i in 0 until moov.be32(stts + 4).toInt()) {
            val count = moov.be32(stts + 8 + 8 * i).toInt(); val delta = moov.be32(stts + 12 + 8 * i)
            for (k in 0 until count) if (s < n) { sampleTime[s++] = t; t += delta }
        }
        val co64 = kids["co64"]
        val chunks = (co64 ?: kids.getValue("stco")).body
        val chunkCount = moov.be32(chunks + 4).toInt()
        val stsc = kids.getValue("stsc").body
        val runs = moov.be32(stsc + 4).toInt()
        sampleAt = LongArray(n)
        s = 0
        for (r in 0 until runs) {
            val first = moov.be32(stsc + 8 + 12 * r).toInt(); val per = moov.be32(stsc + 12 + 12 * r).toInt()
            val last = if (r + 1 < runs) moov.be32(stsc + 8 + 12 * (r + 1)).toInt() - 1 else chunkCount
            for (c in first..last) {
                var at = if (co64 != null) moov.be64(chunks + 8 + 8 * (c - 1)) else moov.be32(chunks + 8 + 4 * (c - 1))
                for (k in 0 until per) if (s < n) { sampleAt[s] = at; at += sampleSize[s]; s++ }
            }
        }
        keyframes = kids["stss"]?.body?.let { b -> IntArray(moov.be32(b + 4).toInt()) { moov.be32(b + 8 + 4 * it).toInt() - 1 } } ?: IntArray(0)
    }

    val seconds: Double get() = sampleTime.last() / scale

    /** Byte range [first, last] holding the video from [a] to [b] seconds, starting at a keyframe. */
    fun bytes(a: Double, b: Double): LongRange {
        fun sampleAtTime(sec: Double): Int = sampleTime.binarySearch((sec * scale).toLong()).let { if (it >= 0) it else -it - 2 }.coerceIn(0, sampleTime.lastIndex)
        val want = sampleAtTime(a)
        val from = if (keyframes.isEmpty()) want else keyframes.lastOrNull { it <= want } ?: 0
        var lo = Long.MAX_VALUE; var hi = 0L
        for (i in from..sampleAtTime(b)) { lo = minOf(lo, sampleAt[i]); hi = maxOf(hi, sampleAt[i] + sampleSize[i]) }
        return lo until hi
    }

    private class Box(val type: String, val body: Int, val end: Int)

    private fun children(from: Int, to: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            var size = moov.be32(p); var head = 8
            if (size == 1L) { size = moov.be64(p + 8); head = 16 }
            if (size < head || p + size > to) break
            out += Box(String(moov, p + 4, 4), p + head, (p + size).toInt())
            p += size.toInt()
        }
        return out
    }

    private fun path(from: Box, vararg names: String): Box? {
        var b = from
        for (n in names) b = children(b.body, b.end).firstOrNull { it.type == n } ?: return null
        return b
    }

    companion object {
        /** [read] returns bytes [from, to) of the MP4 file. */
        fun load(total: Long, read: (Long, Long) -> ByteArray): Mp4Index {
            var p = 0L
            val header = ArrayList<LongRange>()
            var moov: ByteArray? = null
            while (p + 16 <= total) {
                val h = read(p, p + 16)
                var size = h.be32(0)
                if (size == 1L) size = h.be64(8) else if (size == 0L) size = total - p
                if (size < 8 || p + size > total) throw SourceChangedException("Unexpected video layout")
                when (String(h, 4, 4)) {
                    // Media data itself is fetched per section; only its 16-byte box header is needed to walk the file.
                    "mdat" -> header += p until p + 16
                    "moov" -> {
                        if (size > 64_000_000) throw SourceChangedException("Unexpected video layout")
                        header += p until p + size
                        val whole = read(p, p + size)
                        moov = whole.copyOfRange(if (whole.be32(0) == 1L) 16 else 8, whole.size)
                    }
                    else -> header += p until p + size
                }
                p += size
            }
            return Mp4Index(moov ?: throw SourceChangedException("Unexpected video layout"), header)
        }
    }
}
