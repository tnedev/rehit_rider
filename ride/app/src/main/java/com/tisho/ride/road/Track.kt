package com.tisho.ride.road

import java.time.Instant
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class GpxPoint(val lat: Double, val lon: Double, val ele: Double, /** Seconds since the first point. */ val t: Double)

/** Minimal GPX track reader: position, elevation and time of every track point. */
object Gpx {
    fun parse(xml: String): List<GpxPoint> {
        val out = ArrayList<GpxPoint>()
        var first = 0.0
        var i = xml.indexOf("<trkpt")
        while (i >= 0) {
            val end = xml.indexOf("</trkpt>", i).takeIf { it > 0 } ?: break
            val lat = attr(xml, "lat", i, end)
            val lon = attr(xml, "lon", i, end)
            val ele = tag(xml, "ele", i, end)?.toDoubleOrNull()
            val time = tag(xml, "time", i, end)?.let { s -> runCatching { Instant.parse(s) }.getOrNull() }
            if (lat != null && lon != null && time != null) {
                val sec = time.epochSecond + time.nano / 1e9
                if (out.isEmpty()) first = sec
                out += GpxPoint(lat, lon, ele ?: out.lastOrNull()?.ele ?: 0.0, sec - first)
            }
            i = xml.indexOf("<trkpt", end)
        }
        return out
    }

    private fun attr(s: String, name: String, from: Int, to: Int): Double? {
        val a = s.indexOf("$name=\"", from)
        if (a < 0 || a > to) return null
        val b = a + name.length + 2
        return s.substring(b, s.indexOf('"', b)).toDoubleOrNull()
    }

    private fun tag(s: String, name: String, from: Int, to: Int): String? {
        val a = s.indexOf("<$name>", from)
        if (a < 0 || a > to) return null
        val b = a + name.length + 2
        return s.substring(b, s.indexOf('<', b)).trim()
    }
}

/**
 * A filmed road, resampled every [STEP] metres: where it goes, how steep it is, and at which second of the
 * video the camera passed each spot. Everything during a ride is looked up by distance.
 */
class Track private constructor(
    val lat: DoubleArray, val lon: DoubleArray, val ele: DoubleArray,
    /** Percent. */
    val grade: DoubleArray,
    private val time: DoubleArray,
) {
    val length: Double get() = (ele.size - 1) * STEP

    fun eleAt(d: Double) = at(ele, d)
    fun gradeAt(d: Double) = at(grade, d)
    fun latAt(d: Double) = at(lat, d)
    fun lonAt(d: Double) = at(lon, d)

    /** Second of the video at which the camera was [d] metres into the route. */
    fun timeAt(d: Double) = at(time, d)

    /** Distance the camera had covered at second [t] of the video. */
    fun distanceAtTime(t: Double): Double {
        var lo = 0
        var hi = time.lastIndex
        if (t <= time[0]) return 0.0
        if (t >= time[hi]) return length
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (time[m] <= t) lo = m else hi = m }
        val span = time[hi] - time[lo]
        return (lo + if (span > 0) (t - time[lo]) / span else 0.0) * STEP
    }

    /** How fast the camera was moving around [d], m/s. */
    fun filmSpeedAt(d: Double): Double {
        val a = max(0.0, d - 30)
        val b = min(length, d + 30)
        val dt = timeAt(b) - timeAt(a)
        return if (dt <= 0) 5.0 else (b - a) / dt
    }

    fun climb(from: Double, to: Double): Double {
        var up = 0.0
        for (i in (from / STEP).toInt() until min(ele.lastIndex, (to / STEP).toInt())) up += max(0.0, ele[i + 1] - ele[i])
        return up
    }

    fun maxGrade(from: Double, to: Double): Double =
        ((from / STEP).toInt()..min(grade.lastIndex, (to / STEP).toInt())).maxOfOrNull { grade[it] } ?: 0.0

    private fun at(a: DoubleArray, d: Double): Double {
        val x = (d / STEP).coerceIn(0.0, a.lastIndex.toDouble())
        val i = min(x.toInt(), a.lastIndex - 1).coerceAtLeast(0)
        return if (a.size == 1) a[0] else a[i] + (a[i + 1] - a[i]) * (x - i)
    }

    companion object {
        const val STEP = 10.0
        /** Below this the camera was standing still (GPS jitter), so no distance is counted. */
        private const val STILL = 0.6
        private const val SMOOTH_M = 50.0
        const val MAX_GRADE = 15.0

        /**
         * [sync] pairs GPS seconds with video seconds where the two clocks differ (waits cut out of the film, a late
         * camera start); in between it is interpolated. Anything outside the video's [videoSeconds] is left out.
         */
        fun build(all: List<GpxPoint>, videoSeconds: Double, sync: List<Pair<Double, Double>> = emptyList()): Track {
            val pts = all.map { if (sync.isEmpty()) it else it.copy(t = videoTime(it.t, sync)) }.filter { it.t in 0.0..videoSeconds }
            require(pts.size > 10) { "Track has too few points" }
            val dist = DoubleArray(pts.size)
            for (i in 1 until pts.size) {
                val a = pts[i - 1]; val b = pts[i]
                val s = metres(a.lat, a.lon, b.lat, b.lon)
                val dt = b.t - a.t
                // Points squeezed together by a cut in the film are the camera standing still, too.
                dist[i] = dist[i - 1] + if ((dt > 0 && s / dt < STILL) || (dt < 0.05 && s < 5)) 0.0 else s
            }
            val n = (dist.last() / STEP).toInt() + 1
            val lat = DoubleArray(n); val lon = DoubleArray(n); val raw = DoubleArray(n); val time = DoubleArray(n)
            var j = 0
            for (i in 0 until n) {
                val d = i * STEP
                while (j < pts.size - 2 && dist[j + 1] < d) j++
                val span = dist[j + 1] - dist[j]
                val f = if (span > 0) ((d - dist[j]) / span).coerceIn(0.0, 1.0) else 0.0
                val a = pts[j]; val b = pts[j + 1]
                lat[i] = a.lat + (b.lat - a.lat) * f
                lon[i] = a.lon + (b.lon - a.lon) * f
                raw[i] = a.ele + (b.ele - a.ele) * f
                time[i] = a.t + (b.t - a.t) * f
            }
            val ele = smooth(raw)
            val grade = DoubleArray(n) { i ->
                val a = max(0, i - 3); val b = min(n - 1, i + 3)
                if (b == a) 0.0 else ((ele[b] - ele[a]) / ((b - a) * STEP) * 100).coerceIn(-MAX_GRADE, MAX_GRADE)
            }
            return Track(lat, lon, ele, grade, time)
        }

        private fun videoTime(gps: Double, sync: List<Pair<Double, Double>>): Double {
            val i = sync.indexOfLast { it.first <= gps }
            if (i < 0) return gps - sync.first().first + sync.first().second
            val a = sync[i]
            val b = sync.getOrNull(i + 1) ?: return gps - a.first + a.second
            return a.second + (b.second - a.second) * (gps - a.first) / (b.first - a.first)
        }

        /** Gaussian smoothing: bike-computer altitude is stepped, which would read as walls and drops. */
        private fun smooth(e: DoubleArray): DoubleArray {
            val r = (3 * SMOOTH_M / STEP).toInt()
            val w = DoubleArray(2 * r + 1) { val x = (it - r) * STEP; exp(-x * x / (2 * SMOOTH_M * SMOOTH_M)) }
            return DoubleArray(e.size) { i ->
                var s = 0.0; var k = 0.0
                for (q in -r..r) {
                    val p = i + q
                    if (p in e.indices) { s += w[q + r] * e[p]; k += w[q + r] }
                }
                s / k
            }
        }

        fun metres(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
            val r = PI / 180
            return 6_371_000 * hypot((la2 - la1) * r, (lo2 - lo1) * r * cos(la1 * r))
        }
    }
}
