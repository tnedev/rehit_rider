package com.tisho.ride.road

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.path.createTempDirectory

class MapTest {
    @Test fun placesFallInTheRightSquare() {
        // Berlin, Brandenburg Gate: the well known square 12/2200/1343.
        assertEquals(2200, (Mercator.x(13.3777) * 4096).toInt())
        assertEquals(1343, (Mercator.y(52.5163) * 4096).toInt())
        assertEquals(0.5, Mercator.x(0.0), 1e-9); assertEquals(0.5, Mercator.y(0.0), 1e-9)
    }

    @Test fun squaresAreKeptAndAskedForAgainOnlyWhenOld() {
        val dir = createTempDirectory("map").toFile()
        var now = 1_000_000_000L
        val t = Tile(3, 4, 2)
        TestServer(mapOf("/3/4/2.png" to byteArrayOf(1, 2, 3))).use { s ->
            val m = TileFiles(dir, s.url) { now }
            assertArrayEquals(byteArrayOf(1, 2, 3), m.get(t)!!.readBytes())
            m.get(t); TileFiles(dir, s.url) { now }.get(t)
            assertEquals("kept, not fetched again", 3L, s.sent.get())
            now += 8 * 86_400_000L
            m.get(t)
            assertEquals("fetched again after a week", 6L, s.sent.get())
            assertNull("no such square", m.get(Tile(3, 0, 0)))
        }
        now += 8 * 86_400_000L
        assertTrue("an old square is better than none when offline", TileFiles(dir, "http://127.0.0.1:1") { now }.get(t)!!.exists())
        dir.deleteRecursively()
    }
}
