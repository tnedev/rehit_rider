package com.tisho.ride.road

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.tan

/** Web map maths: the whole world is a square from 0 to 1, north at the top. */
object Mercator {
    fun x(lon: Double) = (lon + 180) / 360
    fun y(lat: Double) = (1 - asinh(tan(Math.toRadians(lat))) / PI) / 2
}

data class Tile(val z: Int, val x: Int, val y: Int)

/**
 * OpenStreetMap squares, kept on the tablet for as long as the map server says they are good for. Following its usage
 * policy, only squares that are on screen are ever asked for: nothing is fetched ahead.
 */
class TileFiles(private val dir: File, private val site: String = "https://tile.openstreetmap.org", private val now: () -> Long = System::currentTimeMillis) {
    private val failed = ConcurrentHashMap<Tile, Long>()
    private var saves = 0

    /** The square's picture, or null when it isn't here and can't be fetched now. An outdated one beats none. */
    fun get(t: Tile): File? {
        val f = File(dir, "${t.z}_${t.x}_${t.y}.png")
        val note = File(f.path + ".txt")
        val (until, etag) = runCatching { note.readLines().let { it[0].toLong() to it.getOrNull(1)?.ifEmpty { null } } }.getOrDefault(0L to null)
        if (f.exists() && now() < until) return f
        if (now() - (failed[t] ?: Long.MIN_VALUE / 2) >= RETRY_MS) try {
            val r = Http.page("$site/${t.z}/${t.x}/${t.y}.png", etag.takeIf { f.exists() })
            dir.mkdirs()
            r.bytes?.let { b -> val tmp = File(f.path + ".tmp"); tmp.writeBytes(b); if (!tmp.renameTo(f)) throw IOException("Couldn't save the map") }
            note.writeText("${now() + (r.maxAgeSec ?: WEEK_SEC) * 1000}\n${r.etag ?: etag ?: ""}")
            failed.remove(t)
            trim()
        } catch (e: IOException) { failed[t] = now() }
        return f.takeIf { it.exists() }
    }

    @Synchronized private fun trim() {
        if (saves++ % 100 != 0) return
        val all = dir.listFiles().orEmpty().sortedBy { it.lastModified() }
        var size = all.sumOf { it.length() }
        for (f in all) { if (size <= MAX_BYTES) break; size -= f.length(); f.delete() }
    }

    companion object { const val RETRY_MS = 30_000L; const val WEEK_SEC = 7 * 86400L; const val MAX_BYTES = 80_000_000L }
}

class MapTiles(dir: File) {
    private val files = TileFiles(dir)
    private val memory = LruCache<Tile, Bitmap>(60)
    private val few = Semaphore(2)

    fun ready(t: Tile): Bitmap? = memory.get(t)

    suspend fun load(t: Tile): Bitmap? = memory.get(t) ?: few.withPermit {
        withContext(Dispatchers.IO) { files.get(t)?.let { BitmapFactory.decodeFile(it.path) } }?.also { memory.put(t, it) }
    }
}
