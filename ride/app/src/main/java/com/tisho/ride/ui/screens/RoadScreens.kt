package com.tisho.ride.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.tisho.ride.bike.BikeStatus
import com.tisho.ride.road.CameraRider
import com.tisho.ride.road.Download
import com.tisho.ride.road.Rival
import com.tisho.ride.road.RoadRoute
import com.tisho.ride.road.RoadStore
import com.tisho.ride.road.Routes
import com.tisho.ride.road.Section
import com.tisho.ride.road.Track
import com.tisho.ride.road.VideoFetcher.Companion.gb
import com.tisho.ride.ui.AppViewModel
import com.tisho.ride.ui.C
import com.tisho.ride.ui.Chip
import com.tisho.ride.ui.Label
import com.tisho.ride.ui.Panel
import com.tisho.ride.ui.SectionTitle
import com.tisho.ride.ui.Stat
import com.tisho.ride.ui.fmtTime
import kotlin.math.max

/** Colour for a slope, from downhill blue to wall red. */
fun gradeColor(g: Double): Color = when {
    g < -2 -> Color(0xFF5AA2FF); g < 2 -> Color(0xFF45C486); g < 4 -> Color(0xFFE6B800); g < 7 -> Color(0xFFF08A24); else -> Color(0xFFE5484D)
}

private fun dots(r: RoadRoute) = "●".repeat(r.difficulty) + "○".repeat(5 - r.difficulty)

fun km(m: Double) = "%.1f km".format(m / 1000)

@Composable
fun rememberPicture(store: RoadStore, r: RoadRoute) = produceState<Bitmap?>(null, r.id) { value = store.picture(r) }

/** Home-screen shelf of filmed roads. */
@Composable
fun RoadShelf(vm: AppViewModel, onOpen: (RoadRoute) -> Unit) {
    val downloads by vm.roads.downloads.collectAsState()
    val rev by vm.roads.revision.collectAsState()
    SectionTitle("Real roads")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(Routes.all, key = { it.id }) { r ->
            val pic by rememberPicture(vm.roads, r)
            val stored = remember(rev, r.id) { vm.roads.storedBytes(r) > 0 }
            val ready = remember(rev, r.id) { vm.roads.anyReady(r) }
            Column(Modifier.width(300.dp).clip(RoundedCornerShape(20.dp)).background(C.surface).clickable { onOpen(r) }) {
                Box(Modifier.fillMaxWidth().height(150.dp).background(C.surface2)) {
                    pic?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Column(Modifier.padding(16.dp)) {
                    Text(r.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${"%.0f".format(r.km)} km · ${r.climbM} m climbing · ${dots(r)}", color = C.muted, maxLines = 1)
                    val d = downloads[r.id]
                    Text(
                        when {
                            d is Download.Active -> if (d.unpacking) "Unpacking…" else "Downloading ${d.done * 100 / d.total.coerceAtLeast(1)}%"
                            d is Download.Queued -> "Waiting to download"
                            d is Download.Failed -> "Download stopped"
                            ready -> "On this tablet"
                            stored -> "Partly downloaded"
                            else -> "Download to ride"
                        }, color = if (ready && d == null) C.good else C.accent, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun RoadDetailScreen(vm: AppViewModel, nav: NavHostController, id: String) {
    val r = Routes.byId(id) ?: return
    val store = vm.roads
    val profile by vm.profile.collectAsState()
    val p = profile ?: return
    val bike by vm.bike.status.collectAsState()
    val downloads by store.downloads.collectAsState()
    val rev by store.revision.collectAsState()
    val card by store.card.collectAsState()
    var attempt by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    val track by produceState<Track?>(null, id, attempt) {
        problem = null
        value = runCatching { store.track(r) }.onFailure { problem = "Couldn't load the route. Check the tablet's Wi-Fi." }.getOrNull()
    }
    val pic by rememberPicture(store, r)
    var section by remember(id) { mutableStateOf(r.sections.first()) }
    var rivalChoice by remember(id, section) { mutableStateOf("auto") }
    var fromSaved by remember(id, section) { mutableStateOf(true) }
    var hill by remember { mutableStateOf(store.hillFeel.toFloat()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var bigMap by remember { mutableStateOf(false) }
    val t = track

    if (bigMap && t != null) BigMap(store.map, t, section.from, section.end(t), r.name) { bigMap = false }

    Row(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1.35f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column {
                Text(r.name, style = MaterialTheme.typography.displaySmall)
                Text("${r.place} · ${dots(r)}", color = C.muted, style = MaterialTheme.typography.titleMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1.3f).height(230.dp).clip(RoundedCornerShape(20.dp)).background(C.surface2)) {
                    pic?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Box(Modifier.weight(1.2f).height(230.dp).clip(RoundedCornerShape(20.dp)).background(C.surface2), contentAlignment = Alignment.Center) {
                    if (t != null) {
                        RouteMap(store.map, t, section.from, section.end(t), Modifier.fillMaxSize().clickable { bigMap = true })
                        Icon(Icons.Filled.OpenInFull, "Bigger map", tint = C.text, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(10.dp)).background(C.surface.copy(alpha = 0.85f)).padding(8.dp).size(20.dp))
                    } else Text(if (problem != null) "No map" else "Loading map…", color = C.muted)
                }
            }
            Text(r.about, style = MaterialTheme.typography.bodyLarge)
            Panel {
                if (t != null) {
                    val a = section.from; val b = section.end(t)
                    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                        Stat("Distance", "%.1f".format((b - a) / 1000), "km", C.cadence)
                        Stat("Climbing", "${t.climb(a, b).toInt()}", "m", C.power)
                        Stat("Steepest", "%.0f".format(max(0.0, t.maxGrade(a, b))), "%", C.heart)
                        Stat("Camera rider", fmtTime((t.timeAt(b) - t.timeAt(a)).toInt()))
                    }
                    Spacer(Modifier.height(14.dp))
                    ElevationProfile(t, 0.0, t.length, Modifier.fillMaxWidth().height(120.dp), dimOutside = a..b)
                } else if (problem != null) {
                    Text(problem!!, color = C.power)
                    TextButton(onClick = { attempt++ }) { Text("Try again") }
                } else Text("Loading route…", color = C.muted)
            }
            Text(r.credit, color = C.muted, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
        }

        Column(Modifier.weight(1f)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Panel {
                    Label("What to ride")
                    Spacer(Modifier.height(8.dp))
                    for (s in r.sections) SectionRow(s, r, t, store, rev, s == section) { section = s }
                }
                if (t != null) {
                    val key = "${r.id}_${section.id}"
                    val bests = remember(key, rev) { store.bests.all(key) }
                    Panel(Modifier.fillMaxWidth()) {
                        Label("Race against")
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val mine = bests.firstOrNull { it.profileId == p.id }
                            val chosen = if (rivalChoice == "auto") (if (mine != null) "${p.id}" else "camera") else rivalChoice
                            for (b in bests.take(3)) FilterChip(chosen == "${b.profileId}", { rivalChoice = "${b.profileId}" }, { Text("${if (b.profileId == p.id) "My best" else b.name.substringBefore(' ')} ${fmtTime(b.seconds)}") })
                            FilterChip(chosen == "camera", { rivalChoice = "camera" }, { Text("Camera rider") })
                            FilterChip(chosen == "none", { rivalChoice = "none" }, { Text("Nobody") })
                        }
                    }
                }
                Panel {
                    Label("Hill feel: ${hill.toInt()}%")
                    Slider(hill, { hill = it }, valueRange = 30f..100f, steps = 6, onValueChangeFinished = { store.hillFeel = hill.toInt() })
                    Text("How much of each slope you feel in the pedals. Your speed always uses the real slope.", color = C.muted)
                }
                val stored = remember(rev, r.id, downloads[r.id] == null) { store.storedBytes(r) }
                if (stored > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    val at = remember(rev, r.id) { store.place(r) }
                    Text("${gb(stored)} on the ${at.name} · ${gb(at.free)} free", color = C.muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, null, tint = C.heart); Text(" Delete video", color = C.heart) }
                } else if (downloads[r.id] == null) card?.let { c ->
                    val onCard = remember(rev) { store.preferCard }
                    Panel(Modifier.fillMaxWidth()) {
                        Label("Save the video on")
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilterChip(onCard, { store.preferCard = true }, { Text("SD card · ${gb(c.free)} free") })
                            FilterChip(!onCard, { store.preferCard = false }, { Text("Tablet · ${gb(store.tabletFree)} free") })
                        }
                    }
                }
                if (remember(rev, r.id) { store.cardMissing(r) }) Text("This route's video is on an SD card that isn't in the tablet. Put the card back, or download the video again.", color = C.power)
            }
            Spacer(Modifier.height(12.dp))
            if (t != null) {
                val ready = remember(rev, section, downloads[r.id] == null) { store.ready(r, section, t) }
                val d = downloads[r.id]
                when {
                    ready -> {
                        val saved = store.savedPlace(p.id, r, section)
                        if (saved > 200) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(fromSaved, { fromSaved = true }, { Text("Continue from ${km(saved)}") })
                            FilterChip(!fromSaved, { fromSaved = false }, { Text("Start again") })
                        }
                        if (bike != BikeStatus.READY && bike != BikeStatus.SIMULATED)
                            Text("Bike not connected. Plug in the bike's USB cable, or turn on Demo bike in Settings.", color = C.power, modifier = Modifier.padding(bottom = 8.dp))
                        Big("Start ride", Icons.Filled.PlayArrow) {
                            val bests = store.bests.all("${r.id}_${section.id}")
                            val mine = bests.firstOrNull { it.profileId == p.id }
                            val camera = CameraRider(t, section.from, section.end(t))
                            val rival: Rival? = when (rivalChoice) {
                                "auto" -> mine ?: camera; "camera" -> camera; "none" -> null
                                else -> bests.firstOrNull { "${it.profileId}" == rivalChoice }
                            }
                            vm.startRoad(r, section, t, rival, if (saved > 200 && fromSaved) saved else 0.0)
                            nav.navigate("roadride")
                        }
                    }
                    d is Download.Active -> Column {
                        Text(
                            if (d.unpacking) "Unpacking ${gb(d.done)} of ${gb(d.total)}"
                            else if (d.bytesPerSec == 0L) "Connecting…"
                            else "${gb(d.done)} of ${gb(d.total)} · ${"%.0f".format(d.bytesPerSec * 8 / 1e6)} Mbit/s · ${eta((d.total - d.done) / d.bytesPerSec)} left",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        LinearProgressIndicator({ d.done.toFloat() / d.total.coerceAtLeast(1) }, Modifier.fillMaxWidth().padding(vertical = 12.dp).height(10.dp).clip(RoundedCornerShape(5.dp)), color = C.accent, trackColor = C.surface2)
                        OutlinedButton(onClick = { store.pause(r) }, Modifier.fillMaxWidth().height(56.dp)) { Icon(Icons.Filled.Pause, null); Text(" Pause download") }
                    }
                    d is Download.Queued -> Column {
                        Text("Waiting for the current download to finish", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { store.pause(r) }, Modifier.fillMaxWidth().height(56.dp)) { Text("Cancel") }
                    }
                    else -> Column {
                        if (d is Download.Failed) Text(d.message, color = C.power, modifier = Modifier.padding(bottom = 8.dp))
                        Big("Download ${gb(store.estimate(r, section, t))}" + if (card != null) " to the ${remember(rev, r.id) { store.place(r).name }}" else "", Icons.Filled.Download) { store.download(r, section) }
                    }
                }
            }
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this video?") },
        text = { Text("Your rides and best times stay. You can download it again any time.") },
        confirmButton = { TextButton(onClick = { store.delete(r); confirmDelete = false }) { Text("Delete", color = C.heart) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

private fun eta(sec: Long) = when { sec < 60 -> "under a minute"; sec < 3600 -> "${sec / 60 + 1} min"; else -> "${sec / 3600} h ${sec % 3600 / 60} min" }

@Composable
private fun Big(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().height(64.dp), colors = ButtonDefaults.buttonColors(containerColor = C.accent)) {
        Icon(icon, null); Spacer(Modifier.width(8.dp)); Text(text, style = MaterialTheme.typography.titleLarge)
    }

@Composable
private fun SectionRow(s: Section, r: RoadRoute, t: Track?, store: RoadStore, rev: Int, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape).background(if (selected) C.accent.copy(alpha = 0.12f) else C.surface)
            .border(1.dp, if (selected) C.accent else C.outline, shape).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(s.name, style = MaterialTheme.typography.titleMedium)
            if (t != null) Text("${km(s.end(t) - s.from)} · ${t.climb(s.from, s.end(t)).toInt()} m climbing", color = C.muted)
        }
        if (t != null) {
            val ready = remember(rev, s) { store.ready(r, s, t) }
            if (ready) Chip("Ready", C.good) else Text(gb(store.estimate(r, s, t)), color = C.muted)
        }
    }
}

/** Side view of the road, coloured by slope. [at] draws the rider, [rival] the opponent. */
@Composable
fun ElevationProfile(
    t: Track, from: Double, to: Double, modifier: Modifier, at: Double? = null, rival: Double? = null,
    dimOutside: ClosedFloatingPointRange<Double>? = null, marker: Color = C.text,
) {
    val bars = remember(t, from, to) {
        val n = 240
        List(n) { i -> val d = from + (to - from) * (i + 0.5) / n; Triple(d, t.eleAt(d), t.gradeAt(d)) }
    }
    val low = remember(bars) { bars.minOf { it.second } }
    // A nearly flat route should look flat, so never stretch less than 60 m of height to the full panel.
    val span = remember(bars) { max(60.0, bars.maxOf { it.second } - low) }
    Canvas(modifier) {
        val w = size.width / bars.size
        fun y(e: Double) = (size.height * (1 - 0.12 - 0.78 * (e - low) / span)).toFloat()
        bars.forEachIndexed { i, (d, e, g) ->
            val on = (dimOutside == null || d in dimOutside) && (at == null || d >= at)
            drawRect(gradeColor(g).copy(alpha = if (on) 0.95f else 0.3f), Offset(i * w, y(e)), Size(w + 0.6f, size.height - y(e)))
        }
        fun x(d: Double) = ((d - from) / (to - from) * size.width).toFloat()
        if (rival != null) drawCircle(Color(0xFF9D90FF), 7.dp.toPx(), Offset(x(rival), y(t.eleAt(rival)) - 2.dp.toPx()))
        if (at != null) {
            drawLine(marker, Offset(x(at), 0f), Offset(x(at), size.height), 2.dp.toPx())
            drawCircle(Color.White, 9.dp.toPx(), Offset(x(at), y(t.eleAt(at)) - 2.dp.toPx()))
            drawCircle(C.accent, 7.dp.toPx(), Offset(x(at), y(t.eleAt(at)) - 2.dp.toPx()))
        }
    }
}
