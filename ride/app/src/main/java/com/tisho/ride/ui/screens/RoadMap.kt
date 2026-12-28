package com.tisho.ride.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tisho.ride.road.MapTiles
import com.tisho.ride.road.Mercator
import com.tisho.ride.road.Tile
import com.tisho.ride.road.Track
import com.tisho.ride.ui.C
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

private const val EVERY = 3
private const val FOLLOW_ZOOM = 14.3
private const val MAX_ZOOM = 17
/** Turns the light map dark while water stays blue and woods stay green. */
private val darkMap = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    0.52f, -1.29f, -0.13f, 0f, 245f,
    -0.38f, -0.39f, -0.13f, 0f, 245f,
    -0.38f, -1.29f, 0.77f, 0f, 245f,
    0f, 0f, 0f, 1f, 0f,
)))

/** Where the map looks: middle in [Mercator] units, and screen pixels per world width. */
private data class Look(val x: Double, val y: Double, val scale: Double)

/**
 * The route on a real map, north up. Shows all of the part from [from] to [to], or with [follow] the surroundings of
 * the rider at [at]. With [movable] it can be dragged and pinched.
 */
@Composable
fun RouteMap(tiles: MapTiles, t: Track, from: Double, to: Double, modifier: Modifier, at: Double? = null, rival: Double? = null, follow: Boolean = false, dark: Boolean = C.palette.dark, movable: Boolean = false) {
    val n = (t.lat.size - 1) / EVERY + 1
    val xs = remember(t) { DoubleArray(n) { Mercator.x(t.lon[it * EVERY]) } }
    val ys = remember(t) { DoubleArray(n) { Mercator.y(t.lat[it * EVERY]) } }
    val a = (from / Track.STEP / EVERY).toInt().coerceIn(0, n - 1)
    val b = (to / Track.STEP / EVERY).toInt().coerceIn(a, n - 1)
    val density = LocalDensity.current.density
    BoxWithConstraints(modifier.clipToBounds().background(if (dark) Color(0xFF22262B) else Color(0xFFF2EFE9))) {
        val w = constraints.maxWidth; val h = constraints.maxHeight
        val all = remember(xs, a, b, w, h) {
            val part = a..b
            val x0 = part.minOf { xs[it] }; val x1 = part.maxOf { xs[it] }; val y0 = part.minOf { ys[it] }; val y1 = part.maxOf { ys[it] }
            val pad = 22 * density
            Look((x0 + x1) / 2, (y0 + y1) / 2, minOf((w - 2 * pad) / (x1 - x0).coerceAtLeast(1e-6), (h - 2 * pad) / (y1 - y0).coerceAtLeast(1e-6), 256.0 * density * 2.0.pow(16)))
        }
        var moved by remember(all) { mutableStateOf<Look?>(null) }
        val look = if (follow && at != null) Look(Mercator.x(t.lonAt(at)), Mercator.y(t.latAt(at)), 256.0 * density * 2.0.pow(FOLLOW_ZOOM)) else moved ?: all

        val z = log2(look.scale / (256 * density)).roundToInt().coerceIn(2, MAX_ZOOM)
        val side = 2.0.pow(z)
        fun col(x: Double) = floor(x * side).toInt().coerceIn(0, side.toInt() - 1)
        val x0 = col(look.x - w / 2 / look.scale); val x1 = col(look.x + w / 2 / look.scale)
        val y0 = col(look.y - h / 2 / look.scale); val y1 = col(look.y + h / 2 / look.scale)
        val shown = remember { mutableStateMapOf<Tile, ImageBitmap>() }
        LaunchedEffect(z, x0, x1, y0, y1) {
            var want = (x0..x1).flatMap { x -> (y0..y1).map { y -> Tile(z, x, y) } }.filter { q -> tiles.ready(q)?.let { shown[q] = it.asImageBitmap() } == null }
            // Don't ask the map server for squares that are only passed by while dragging or zooming.
            if (movable && moved != null && want.isNotEmpty()) delay(250)
            while (true) {
                want = coroutineScope { want.map { q -> async { q.takeIf { tiles.load(q)?.let { shown[q] = it.asImageBitmap() } == null } } }.awaitAll().filterNotNull() }
                shown.keys.filter { it.z != z || it.x !in x0 - 1..x1 + 1 || it.y !in y0 - 1..y1 + 1 }.forEach { shown.remove(it) }
                if (want.isEmpty()) break
                delay(31_000)
            }
        }

        val gestures = if (!movable) Modifier else Modifier.pointerInput(all) {
            detectTransformGestures { mid, pan, zoom, _ ->
                val l = moved ?: all
                val s = (l.scale * zoom).coerceIn(all.scale / 4, 256.0 * density * 2.0.pow(MAX_ZOOM + 0.4))
                // The place under the fingers stays under the fingers.
                val px = l.x + (mid.x - pan.x - w / 2) / l.scale; val py = l.y + (mid.y - pan.y - h / 2) / l.scale
                moved = Look((px - (mid.x - w / 2) / s).coerceIn(0.0, 1.0), (py - (mid.y - h / 2) / s).coerceIn(0.0, 1.0), s)
            }
        }
        val accent = C.accent; val good = C.good
        Canvas(Modifier.fillMaxSize().then(gestures)) {
            fun px(x: Double) = (x - look.x) * look.scale + w / 2
            fun py(y: Double) = (y - look.y) * look.scale + h / 2
            // Squares of another zoom level fill in below while the right ones load.
            for ((q, image) in shown.entries.sortedBy { it.key.z == z }) {
                val k = 2.0.pow(q.z)
                val l = px(q.x / k).roundToInt(); val u = py(q.y / k).roundToInt()
                val r = px((q.x + 1) / k).roundToInt(); val d = py((q.y + 1) / k).roundToInt()
                if (r < 0 || d < 0 || l > w || u > h) continue
                drawImage(image, dstOffset = IntOffset(l, u), dstSize = IntSize(r - l, d - u), colorFilter = if (dark) darkMap else null)
            }
            fun path(i: Int, j: Int) = Path().apply { for (m in i..j) { val x = px(xs[m]).toFloat(); val y = py(ys[m]).toFloat(); if (m == i) moveTo(x, y) else lineTo(x, y) } }
            fun line(p: Path, c: Color, width: Float) = drawPath(p, c, style = Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            fun dot(d: Double, c: Color, r: Float) {
                val o = Offset(px(Mercator.x(t.lonAt(d))).toFloat(), py(Mercator.y(t.latAt(d))).toFloat())
                drawCircle(Color.White, (r + 2.5f).dp.toPx(), o); drawCircle(c, r.dp.toPx(), o)
            }
            if (a > 0 || b < n - 1) line(path(0, n - 1), Color(0xFF6B7584), 3f)
            path(a, b).let { line(it, Color.White, 7.5f); line(it, accent, 4.5f) }
            dot(to, Color(0xFF0F1419), 5f)
            dot(from, good, 6f)
            if (rival != null) dot(rival, Color(0xFF6A5AF0), 6f)
            if (at != null) dot(at, accent, 8f)
        }
        Text(
            "© OpenStreetMap contributors", fontSize = 10.sp, lineHeight = 13.sp, color = if (dark) Color(0xFFD0D6DE) else Color(0xFF333A42),
            modifier = Modifier.align(Alignment.BottomEnd).background(if (dark) Color(0xB3181D25) else Color(0xCCFFFFFF), RoundedCornerShape(topStart = 6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** The map on nearly the whole screen, to look around in. */
@Composable
fun BigMap(tiles: MapTiles, t: Track, from: Double, to: Double, name: String, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    Box(Modifier.fillMaxSize(0.94f).clip(RoundedCornerShape(24.dp))) {
        RouteMap(tiles, t, from, to, Modifier.fillMaxSize(), movable = true)
        Text(name, style = MaterialTheme.typography.titleLarge, color = C.text, modifier = Modifier.align(Alignment.TopStart).padding(16.dp).background(C.surface.copy(alpha = 0.9f), RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 10.dp))
        IconButton(onClose, Modifier.align(Alignment.TopEnd).padding(16.dp).size(52.dp).background(C.surface.copy(alpha = 0.9f), CircleShape)) { Icon(Icons.Filled.Close, "Close map", tint = C.text) }
    }
}
