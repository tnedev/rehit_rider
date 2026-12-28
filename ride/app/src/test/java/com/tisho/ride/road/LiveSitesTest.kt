package com.tisho.ride.road

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Checks that every route's files are still where the app expects them. Needs internet: run with ROAD_LIVE=1. */
class LiveSitesTest {
    @Test fun everyRouteResolves() {
        assumeTrue(System.getenv("ROAD_LIVE") == "1")
        for (r in Routes.all) {
            val url = r.source.video
            assertTrue(r.id, Http.all(r.picture).size > 5000)
            val entries = if (r.source.zip) RemoteZip.list(url) else emptyList()
            val gpx = if (r.source.zip) RemoteZip.small(url, entries.first { it.name.endsWith(".gpx") }) else Http.all(r.source.gpx)
            val t = Track.build(Gpx.parse(String(gpx)), r.videoSeconds, r.sync)
            assertEquals(r.id, r.km, t.length / 1000, 0.3)
            val mp4 = entries.firstOrNull { it.name.endsWith(".mp4") }
            val total = mp4?.size ?: Http.size(url)
            assertEquals(r.id, r.videoBytes, total)
            assertEquals(r.id, mp4 != null && !mp4.stored, r.id in RoadStore.WHOLE_ONLY)
            if (r.id in RoadStore.WHOLE_ONLY) { println("${r.id}: whole file, ${VideoFetcher.gb(mp4!!.packed)}"); continue }
            val base = mp4?.let { RemoteZip.dataStart(it) { a, b -> Http.bytes(url, a, b) } } ?: 0
            val index = Mp4Index.load(total) { a, b -> Http.bytes(url, base + a, base + b) }
            assertTrue("${r.id} ${index.seconds}", index.seconds >= r.videoSeconds - 1 && index.seconds < r.videoSeconds + 10)
            for (s in r.sections) {
                val b = index.bytes(t.timeAt(s.from), t.timeAt(s.end(t)) + VideoFetcher.TAIL_SEC)
                println("${r.id}/${s.id}: ${VideoFetcher.gb(b.last - b.first)} of ${VideoFetcher.gb(total)}, ${(s.end(t) - s.from).toInt()} m")
            }
        }
    }
}
