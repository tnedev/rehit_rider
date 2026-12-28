package com.tisho.ride.road

import com.tisho.ride.data.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class RoadTest {
    private val table = DataInputStream(File("src/main/assets/power_table.bin").inputStream().buffered()).use { i -> FloatArray(65536) { i.readFloat() } }
    private fun power(rpm: Int, innate: Int) = if (rpm <= 0) 0.0 else table[(innate shl 8) or rpm.coerceIn(0, 255)].toDouble()

    private fun settle(kg: Double, w: Double, grade: Double) = RoadPhysics(kg).run { repeat(6000) { step(w, grade, 0.1) }; speed * 3.6 }

    @Test fun speedsMatchRealCycling() {
        assertEquals(33.0, settle(75.0, 200.0, 0.0), 2.5)
        assertEquals(12.0, settle(75.0, 200.0, 7.0), 1.0)
        assertTrue(settle(75.0, 0.0, -5.0) in 35.0..60.0)
        assertEquals(0.0, settle(75.0, 0.0, 3.0), 0.01)
    }

    @Test fun rollsOutWhenPedallingStops() {
        val p = RoadPhysics(75.0); repeat(1000) { p.step(200.0, 0.0, 0.1) }
        var m = 0.0; repeat(100) { m += p.step(0.0, 0.0, 0.1) }
        assertTrue("$m", m in 60.0..95.0)
        repeat(6000) { p.step(0.0, 0.0, 0.1) }; assertEquals(0.0, p.speed, 0.0)
    }

    @Test fun hillsFeelHeavierAndLowGearsLighter() {
        val g = Gearbox(RoadPhysics(75.0), ::power, 200, 1.0); g.begin(0.0)
        assertTrue(g.brake(4.0) > g.brake(0.0) + 20)
        val b = g.brake(4.0); g.shift(false); assertTrue(g.brake(4.0) < b); assertTrue(!g.auto)
        repeat(30) { g.shift(true) }; assertEquals(Gearbox.COUNT, g.gear); assertTrue(g.brake(15.0) <= Gearbox.MAX_BRAKE)
        repeat(30) { g.shift(false) }; assertEquals(1, g.gear); assertTrue(g.brake(-15.0) == Gearbox.MIN_BRAKE)
    }

    @Test fun trackIgnoresStandingStillAndKeepsTime() {
        val pts = (0..300).map { i -> val d = if (i < 100) i * 8.0 else if (i < 160) 800.0 else 800 + (i - 160) * 8.0; GpxPoint(50 + d / 111194.9, 8.0, 100 + d * 0.05, i.toDouble()) }
        val t = Track.build(pts, 280.0)
        assertEquals(1760.0, t.length, 11.0); assertEquals(5.0, t.gradeAt(1200.0), 0.2)
        assertEquals(50.0, t.timeAt(400.0), 1.5); assertEquals(400.0, t.distanceAtTime(50.0), 12.0); assertEquals(8.0, t.filmSpeedAt(400.0), 0.3)
    }

    @Test fun cutsInTheFilmAreFollowed() {
        // 8 m/s with a wait at 100-160 s that was cut from the film, which also starts 20 s late.
        val pts = (0..300).map { i -> val d = if (i < 100) i * 8.0 else if (i < 160) 800.0 else 800 + (i - 160) * 8.0; GpxPoint(50 + d / 111194.9, 8.0, 100.0, i.toDouble()) }
        val t = Track.build(pts, 200.0, listOf(20.0 to 0.0, 100.0 to 80.0, 160.0 to 80.5))
        assertEquals((80 + 119.5) * 8, t.length, 15.0)
        assertEquals(40.0, t.timeAt(320.0), 1.5); assertEquals(105.5, t.timeAt(840.0), 1.5); assertEquals(8.0, t.filmSpeedAt(640.0), 0.6)
    }

    @Test fun rivals() {
        val r = BestRide(1, "A", 10, List(11) { it * 5f })
        assertEquals(12.5, r.distanceAt(2.5), 0.01); assertEquals(2.5, r.timeAt(12.5), 0.01); assertEquals(50.0, r.distanceAt(99.0), 0.01)
    }

    /** Rides every section of the real routes (GPX folder in ROAD_GPX) with riders of different strength. */
    @Test fun rideRealRoutes() {
        val dir = System.getenv("ROAD_GPX")?.let(::File); assumeTrue(dir != null && dir.isDirectory)
        val names = mapOf("buergerholz" to "rlv-gravel-hemmingen-buergerholz", "benther" to "benther-berg-gravel-hd", "deister" to "harkenbleck-deister-messenkamp", "pennes" to "col-de-pennes", "menee" to "menee-1")
        val out = StringBuilder("\n")
        for (r in Routes.all) {
            val f = File(dir, "${names[r.id]}.gpx"); if (!f.exists()) { out.append("${r.id}: no gpx\n"); continue }
            val t = Track.build(Gpx.parse(f.readText()), r.videoSeconds, r.sync)
            out.append("%s: %.1f km, %.0f m climbing\n".format(r.id, t.length / 1000, t.climb(0.0, t.length)))
            assertEquals(r.id, r.km * 1000, t.length, r.km * 25)
            for (s in r.sections) for (ftp in listOf(130, 250)) out.append(ride(r, s, t, ftp))
        }
        println(out)
    }

    private fun ride(r: RoadRoute, s: Section, t: Track, ftp: Int): String {
        val to = s.end(t)
        val phys = RoadPhysics(78.0); val g = Gearbox(phys, ::power, ftp, 0.8); g.begin(t.gradeAt(s.from))
        var at = s.from; var brake = 4.0; var set = 4; var clock = 0.0; var lastSet = -9.0; var sets = 0
        var rpm = 80.0; var kj = 0.0; var peakW = 0.0; var lowRpm = 0.0; var shifts = 0; var gear = g.gear; var braked = 0
        val sync = VideoSync(); var pos = t.timeAt(at); var rate = 0.0; var seeks = 0; var fast = 0.0; var worst = 0.0; var n = 0
        while (at < to - 0.5 && clock < 8 * 3600) {
            val ahead = t.gradeAt(min(to, at + max(5.0, phys.speed * 2)))
            g.tick(rpm.toInt(), ahead, 0.1); if (g.gear != gear) { gear = g.gear; shifts++ }
            val want = g.brake(ahead)
            if ((abs(want - set) >= 6 || (g.gear != braked && want != set)) && clock - lastSet >= 2) { braked = g.gear; set = want; lastSet = clock; sets++ }
            brake += (set - brake).coerceIn(-6.0, 6.0)
            // A steady rider aims for 75% of FTP and moves cadence towards whatever gives it, within human limits.
            val goal = ftp * 0.75
            val ideal = (50..110).minBy { abs(power(it, brake.toInt()) - goal) }.toDouble()
            rpm += (ideal - rpm).coerceIn(-1.0, 1.0)
            val w = power(rpm.toInt(), brake.toInt())
            val grade = t.gradeAt(at)
            at += phys.step(w, grade, 0.1, if (grade < -1.5) max(6.0, t.filmSpeedAt(at) * 1.5) else 22.0)
            clock += 0.1; kj += w / 10000; peakW = max(peakW, w); if (rpm < 55) lowRpm += 0.1
            pos += rate * 0.1
            if (n++ % 3 == 0) when (val c = sync.decide(t.timeAt(at), t.timeAt(at + phys.speed * VideoSync.HORIZON), pos, true, 0.3)) {
                VideoSync.Command.Hold -> rate = 0.0
                is VideoSync.Command.Play -> rate = c.rate.toDouble()
                is VideoSync.Command.Seek -> { pos = c.seconds; seeks++ }
            }
            worst = max(worst, abs(pos - t.timeAt(at))); if (rate > 1.95) fast += 0.1
        }
        assertTrue("${r.id}/${s.id} never finished", at >= to - 1)
        return "%-11s %-5s ftp %d: %3d min (camera %3d) avg %3d W max %3d W, %2d shifts, %3d brake moves, cadence<55 %3ds, video jumps %d, at 2x %2.0f%%, worst %.1fs\n".format(
            r.id, s.id, ftp, (clock / 60).toInt(), ((t.timeAt(to) - t.timeAt(s.from)) / 60).toInt(), (kj * 1000 / clock).toInt(), peakW.toInt(), shifts, sets, lowRpm.toInt(), seeks, fast / clock * 100, worst)
    }
}

class BestRidesTest {
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    @Test fun keepsOnlyTheFastestPerRider() {
        val b = BestRides(tmp.newFolder()); val a = Profile(id = 1, name = "A"); val c = Profile(id = 2, name = "C")
        fun ride(sec: Int) = List(sec + 1) { it * 5f }
        assertEquals(0, b.offer("r_s", a, ride(100))); assertEquals(null, b.offer("r_s", a, ride(120))); assertEquals(100, b.offer("r_s", a, ride(90)))
        b.offer("r_s", c, ride(80)); assertEquals(listOf(80, 90), b.all("r_s").map { it.seconds })
        assertEquals(90, b.offer("r_s", a, ride(70))); b.undoLast(); assertEquals(listOf(80, 90), b.all("r_s").map { it.seconds })
        b.forget(1); assertEquals(listOf(2L), b.all("r_s").map { it.profileId })
    }
}
