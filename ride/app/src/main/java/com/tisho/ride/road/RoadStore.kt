package com.tisho.ride.road

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Download {
    data object Queued : Download
    data class Active(val done: Long, val total: Long, val bytesPerSec: Long, val unpacking: Boolean = false) : Download
    data class Failed(val message: String) : Download
}

/** Where videos can be kept: the tablet itself or a memory card. */
class Place(val dir: File, val card: Boolean) {
    val free: Long get() = dir.usableSpace
    val name get() = if (card) "SD card" else "tablet"
    fun video(r: RoadRoute) = File(dir, "${r.id}.mp4").let { if (card) VideoFile(it, VideoFetcher.CARD_PIECE) else VideoFile(it) }
}

/** Routes on this tablet: GPS tracks, pictures, downloaded video and best rides. */
class RoadStore(private val context: Context) {
    private val dir = File(context.filesDir, "roads").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val map = MapTiles(File(context.cacheDir, "map"))
    val bests = BestRides(File(dir, "best"))
    private val prefs = context.getSharedPreferences("roads", Context.MODE_PRIVATE)

    private val _downloads = MutableStateFlow<Map<String, Download>>(emptyMap())
    val downloads: StateFlow<Map<String, Download>> = _downloads.asStateFlow()
    /** Goes up whenever files on disk change, so screens re-check what is ready. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private val jobs = HashMap<String, Job>()
    private val oneAtATime = Mutex()
    private val tracks = HashMap<String, Track>()
    private val fetching = Mutex()

    private val tablet = Place(dir, false)
    private val _card = MutableStateFlow(findCard())
    /** The memory card, while there is one in the tablet. */
    val card: StateFlow<Place?> = _card.asStateFlow()
    /** Where each running download is writing. */
    private val writing = HashMap<String, Place>()

    init {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                _card.value = if (i.action == Intent.ACTION_MEDIA_EJECT) null else findCard()
                // Let go of a card that is being taken out, or Android closes the app.
                if (_card.value == null) synchronized(jobs) { writing.filterValues { it.card }.keys.forEach { jobs[it]?.cancel() } }
                _revision.update { it + 1 }
            }
        }
        context.registerReceiver(r, IntentFilter().apply {
            for (a in listOf(Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL)) addAction(a)
            addDataScheme("file")
        })
    }

    private fun findCard(): Place? = runCatching {
        context.getExternalFilesDirs("roads").drop(1).filterNotNull()
            .firstOrNull { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED && Environment.isExternalStorageRemovable(it) }?.let { Place(it, true) }
    }.getOrNull()

    /** New videos go to the memory card when there is one, unless the rider chose the tablet. */
    var preferCard: Boolean
        get() = prefs.getBoolean("card", true)
        set(v) { prefs.edit().putBoolean("card", v).apply(); _revision.update { it + 1 } }

    /** Where this route's video is, or would be saved. */
    fun place(r: RoadRoute): Place {
        val c = _card.value ?: return tablet
        val all = if (preferCard) listOf(c, tablet) else listOf(tablet, c)
        return all.firstOrNull { p -> p.video(r).let { it.exists && it.have().metres.isNotEmpty() } } ?: all.firstOrNull { it.video(r).storedBytes() > 0 } ?: all[0]
    }

    /** The video was saved on a card that isn't in the tablet now. */
    fun cardMissing(r: RoadRoute) = _card.value == null && prefs.getBoolean("oncard_${r.id}", false) && storedBytes(r) == 0L

    private fun files(r: RoadRoute) = place(r).video(r)
    fun video(r: RoadRoute): VideoFile = files(r)
    fun ready(r: RoadRoute, s: Section, track: Track) = files(r).has(s.from, s.end(track))
    fun anyReady(r: RoadRoute) = files(r).let { it.exists && it.have().metres.isNotEmpty() }
    fun storedBytes(r: RoadRoute) = files(r).storedBytes()
    val tabletFree: Long get() = tablet.free

    /** The route's GPS track, fetched once and then kept. Throws when offline and not yet fetched. */
    suspend fun track(r: RoadRoute): Track = fetching.withLock {
        tracks[r.id] ?: withContext(Dispatchers.IO) {
            val f = File(dir, "${r.id}.gpx")
            if (!f.exists()) {
                val bytes = if (r.source.zip) {
                    val e = RemoteZip.list(r.source.video).firstOrNull { it.name.endsWith(".gpx", true) } ?: throw SourceChangedException("No GPS track in the bundle")
                    RemoteZip.small(r.source.video, e)
                } else Http.all(r.source.gpx)
                save(f, bytes)
            }
            runCatching { Track.build(Gpx.parse(f.readText()), r.videoSeconds, r.sync) }.onFailure { f.delete() }.getOrThrow()
        }.also { tracks[r.id] = it }
    }

    suspend fun picture(r: RoadRoute): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(dir, "${r.id}.img")
            if (!f.exists()) save(f, Http.all(r.picture))
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, size)
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((size.outWidth / 640).coerceAtLeast(1)) })
        }.onFailure { Log.w(TAG, "picture ${r.id}", it) }.getOrNull()
    }

    private fun save(f: File, bytes: ByteArray) {
        val t = File(f.path + ".tmp"); t.writeBytes(bytes); if (!t.renameTo(f)) throw java.io.IOException("Couldn't save ${f.name}")
    }

    /** Rough size of a section, from its share of the filming time. Zip bundles that must be unpacked come whole. */
    fun estimate(r: RoadRoute, s: Section, track: Track): Long {
        if (r.id in WHOLE_ONLY) return r.videoBytes
        val t = track.timeAt(s.end(track)) - track.timeAt(s.from)
        return (r.videoBytes * (t / r.videoSeconds)).toLong().coerceAtMost(r.videoBytes)
    }

    fun download(r: RoadRoute, s: Section) {
        synchronized(jobs) {
            if (jobs[r.id]?.isActive == true) return
            set(r.id, Download.Queued)
            jobs[r.id] = scope.launch {
                try {
                    oneAtATime.withLock {
                        val track = track(r)
                        val p = place(r)
                        synchronized(jobs) { writing[r.id] = p }
                        prefs.edit().putBoolean("oncard_${r.id}", p.card).apply()
                        VideoFetcher(r, p.video(r), if (p.card) VideoFetcher.CARD_RESERVE else VideoFetcher.RESERVE) { set(r.id, it) }.fetch(track, s, p.free)
                    }
                    set(r.id, null)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    set(r.id, null); throw e
                } catch (e: Exception) {
                    Log.w(TAG, "download ${r.id}", e)
                    set(r.id, Download.Failed(e.message ?: "Download failed"))
                } finally { synchronized(jobs) { writing.remove(r.id) }; _revision.update { it + 1 } }
            }
        }
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }

    /** Stops for now; what has arrived is kept and the next download carries on from there. */
    fun pause(r: RoadRoute) { synchronized(jobs) { jobs[r.id]?.cancel() } }

    fun delete(r: RoadRoute) = scope.launch {
        synchronized(jobs) { jobs[r.id] }?.let { it.cancel(); it.join() }
        files(r).delete()
        prefs.edit().remove("oncard_${r.id}").apply()
        set(r.id, null)
        _revision.update { it + 1 }
    }

    private fun set(id: String, d: Download?) = _downloads.update { if (d == null) it - id else it + (id to d) }

    // Where a rider stopped part-way, so long routes can be continued another day.
    private fun placeKey(profile: Long, r: RoadRoute, s: Section) = "at_${profile}_${r.id}_${s.id}"
    fun savedPlace(profile: Long, r: RoadRoute, s: Section) = prefs.getFloat(placeKey(profile, r, s), 0f).toDouble()
    fun savePlace(profile: Long, r: RoadRoute, s: Section, metres: Double) = prefs.edit().putFloat(placeKey(profile, r, s), metres.toFloat()).apply()

    /** Clears a rider's best times and saved places (their rides are being deleted). */
    fun forget(profile: Long) {
        bests.forget(profile)
        prefs.edit().apply { prefs.all.keys.filter { it.startsWith("at_${profile}_") }.forEach { remove(it) } }.apply()
        _revision.update { it + 1 }
    }

    /** Share of the slope felt in the pedals, percent. */
    var hillFeel: Int
        get() = prefs.getInt("hill", 80)
        set(v) = prefs.edit().putInt("hill", v).apply()

    companion object {
        const val TAG = "Roads"
        /** Compressed inside its bundle, so it can't be fetched in parts. */
        val WHOLE_ONLY = setOf("menee")
    }
}
