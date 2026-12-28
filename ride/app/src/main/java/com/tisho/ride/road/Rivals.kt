package com.tisho.ride.road

import com.tisho.ride.data.Profile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Someone to race on a section: an earlier ride, or the person who filmed it. */
interface Rival {
    val name: String
    val seconds: Int
    /** Metres from the section start after [t] seconds. */
    fun distanceAt(t: Double): Double
    /** Seconds this rival needed for the first [d] metres. */
    fun timeAt(d: Double): Double
}

class CameraRider(private val track: Track, private val from: Double, private val to: Double) : Rival {
    private val t0 = track.timeAt(from)
    override val name = "Camera rider"
    override val seconds get() = (track.timeAt(to) - t0).toInt()
    override fun distanceAt(t: Double) = (track.distanceAtTime(t0 + t) - from).coerceIn(0.0, to - from)
    override fun timeAt(d: Double) = track.timeAt(from + d) - t0
}

@Serializable
data class BestRide(val profileId: Long, override val name: String, override val seconds: Int, /** Metres covered at each second. */ val metres: List<Float>) : Rival {
    override fun distanceAt(t: Double): Double {
        if (metres.isEmpty()) return 0.0
        val i = t.toInt().coerceIn(0, metres.lastIndex)
        val next = metres[(i + 1).coerceAtMost(metres.lastIndex)]
        return metres[i] + (next - metres[i]) * (t - i).coerceIn(0.0, 1.0)
    }

    override fun timeAt(d: Double): Double {
        val i = metres.indexOfFirst { it >= d }
        if (i < 0) return metres.lastIndex.toDouble()
        if (i == 0) return 0.0
        val span = metres[i] - metres[i - 1]
        return i - 1 + if (span > 0) (d - metres[i - 1]) / span else 1.0
    }
}

/** Each rider's fastest complete ride of each section, kept as small files on the tablet. */
class BestRides(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun folder(key: String) = File(dir, key.replace(Regex("[^A-Za-z0-9_-]"), "_"))

    fun all(key: String): List<BestRide> = folder(key).listFiles().orEmpty()
        .mapNotNull { f -> runCatching { json.decodeFromString(BestRide.serializer(), f.readText()) }.getOrNull() }.sortedBy { it.seconds }

    /** Keeps [metres] if it beats the rider's best; returns the previous best time when it was beaten or 0 if first. */
    fun offer(key: String, p: Profile, metres: List<Float>): Int? {
        val old = all(key).firstOrNull { it.profileId == p.id }
        val sec = metres.lastIndex
        undo = null
        if (sec <= 0 || (old != null && old.seconds <= sec)) return null
        val f = File(folder(key).apply { mkdirs() }, "${p.id}.json")
        val before = if (f.exists()) f.readText() else null
        undo = { if (before != null) f.writeText(before) else f.delete() }
        f.writeText(json.encodeToString(BestRide.serializer(), BestRide(p.id, p.name, sec, metres)))
        return old?.seconds ?: 0
    }

    private var undo: (() -> Unit)? = null

    /** Takes back the last best time, when the ride that set it is deleted right away. */
    fun undoLast() { undo?.invoke(); undo = null }

    fun forget(profileId: Long) = dir.listFiles().orEmpty().forEach { File(it, "$profileId.json").delete() }
}
