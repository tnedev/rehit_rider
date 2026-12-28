package com.tisho.ride.ui.screens

import android.app.Activity
import android.net.Uri
import android.util.Log
import android.view.SurfaceView
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C as MediaC
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.navigation.NavHostController
import com.tisho.ride.road.CameraRider
import com.tisho.ride.road.Place
import com.tisho.ride.road.RoadPhase
import com.tisho.ride.road.RoadSession
import com.tisho.ride.road.RoadState
import com.tisho.ride.road.VideoFile
import com.tisho.ride.road.VideoFileSource
import com.tisho.ride.road.VideoSync
import com.tisho.ride.ui.AppViewModel
import com.tisho.ride.ui.C
import com.tisho.ride.ui.fmtTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

private val glass = Color(0xB30E1116)
private val soft = Color(0xFFC9D0DA)

@Composable
fun RoadRideScreen(vm: AppViewModel, nav: NavHostController) {
    // Kept for the life of the screen: finishing clears vm.road, and that must not pop the summary.
    val session = remember { vm.road } ?: run { LaunchedEffect(Unit) { nav.popBackStack("home", false) }; return }
    val st by session.state.collectAsState()
    var confirmStop by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var videoProblem by remember { mutableStateOf(false) }

    fun finish() {
        if (finished) return
        finished = true
        vm.finishRoad()
        nav.navigate("summary") { popUpTo("home") }
    }
    LaunchedEffect(st.phase) { if (st.phase == RoadPhase.FINISHED) finish() }
    BackHandler { confirmStop = true }
    FullScreen()

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) session.pause(true) }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            RoadVideo(session, remember { vm.roads.video(session.route) }, vm.roads.card) { videoProblem = it }
            Hud(vm, session, st, onPause = { session.togglePause() }, onStop = { confirmStop = true })
            if (videoProblem) Text("The video can't be played right now. Your ride carries on.", color = Color.White, modifier = Modifier.align(Alignment.Center).background(glass, RoundedCornerShape(12.dp)).padding(16.dp))
            if (st.phase == RoadPhase.COUNTDOWN) Text("${st.countdown}", fontSize = 220.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.align(Alignment.Center))
            if (st.phase == RoadPhase.PAUSED) Column(Modifier.align(Alignment.Center).background(glass, RoundedCornerShape(24.dp)).padding(horizontal = 48.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Paused", style = MaterialTheme.typography.displaySmall, color = Color.White)
                Spacer(Modifier.height(16.dp))
                RoundButton(Icons.Filled.PlayArrow, "Continue", C.accent, 88) { session.togglePause() }
            }
            if (st.phase == RoadPhase.RIDING && st.waiting) Text("Start pedalling", style = MaterialTheme.typography.headlineMedium, color = Color.White, modifier = Modifier.align(Alignment.Center).background(glass, RoundedCornerShape(18.dp)).padding(horizontal = 32.dp, vertical = 16.dp))
        }
        ElevationProfile(session.track, session.from, session.to, Modifier.fillMaxWidth().weight(1f).background(Color(0xFF0E1116)), at = st.at, rival = st.rivalAt, marker = Color.White)
    }

    if (confirmStop) AlertDialog(
        onDismissRequest = { confirmStop = false },
        title = { Text("Finish here?") },
        text = { Text(if (st.elapsed < 20) "Rides under 20 seconds aren't saved." else "Your ride is saved, and you can continue from this spot another day.") },
        confirmButton = { TextButton(onClick = { confirmStop = false; finish() }) { Text("Finish") } },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmStop = false; finished = true; vm.discardRoad(); nav.popBackStack("home", false) }) { Text("Discard", color = C.heart) }
                TextButton(onClick = { confirmStop = false }) { Text("Keep riding") }
            }
        },
    )
}

@Composable
private fun BoxScope.Hud(vm: AppViewModel, session: RoadSession, st: RoadState, onPause: () -> Unit, onStop: () -> Unit) {
    // Route and progress
    Column(Modifier.align(Alignment.TopStart).padding(20.dp).background(glass, RoundedCornerShape(18.dp)).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(session.route.name, color = Color.White, style = MaterialTheme.typography.titleLarge)
        Text("${fmtTime(st.elapsed)} · ${km(st.at - session.from)} of ${km(session.to - session.from)}", color = soft, style = MaterialTheme.typography.titleMedium)
        session.rival?.let { r ->
            Text(
                (if (abs(st.gap) < 1) "Level with " else "${fmtTime(abs(st.gap))} ${if (st.gap > 0) "ahead of" else "behind"} ") +
                    (if (r is CameraRider) "the camera rider" else if (r.name == session.profile.name) "your best" else r.name),
                color = if (st.gap >= 0) Color(0xFF45DC8A) else Color(0xFFFFB627), style = MaterialTheme.typography.titleMedium,
            )
        }
    }
    // Pause, stop, map
    Column(Modifier.align(Alignment.TopEnd).padding(20.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RoundButton(if (st.phase == RoadPhase.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Pause, "Pause", glass, 60, onPause)
            RoundButton(Icons.Filled.Stop, "Finish", glass, 60, onStop)
        }
        // Follows the rider; a tap shows the whole route instead.
        var whole by remember { mutableStateOf(false) }
        RouteMap(vm.roads.map, session.track, session.from, session.to, Modifier.size(280.dp, 200.dp).clip(RoundedCornerShape(18.dp)).clickable { whole = !whole }, at = st.at, rival = st.rivalAt, follow = !whole, dark = false)
    }
    // Numbers and gears
    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
        Row(Modifier.weight(1f).background(glass, RoundedCornerShape(20.dp)).padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Num("Speed", "%.0f".format(st.speed * 3.6), "km/h", Color.White)
            Num("Power", "${st.watts.toInt()}", "W", Color(0xFFFFB627))
            Num("Cadence", "${st.rpm}", "rpm", Color(0xFF45DED8))
            Num("Heart", if (st.hr > 0) "${st.hr}" else "—", "bpm", Color(0xFFFF7C94))
            Num("Slope", "%.1f".format(if (abs(st.grade) < 0.05) 0.0 else st.grade), "%", gradeColor(st.grade))
        }
        Row(Modifier.background(glass, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.Filled.Remove, "Easier gear", Color(0xFF3A4452), 68) { session.shift(false) }
            Column(Modifier.width(96.dp).clip(RoundedCornerShape(14.dp)).clickable { session.setAuto(!st.autoGears) }.padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${st.gear}", color = Color.White, fontSize = 40.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold)
                Text(if (st.autoGears) "Auto gear" else "Manual gear", color = if (st.autoGears) Color(0xFF45DC8A) else soft, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            RoundButton(Icons.Filled.Add, "Harder gear", C.accent, 68) { session.shift(true) }
        }
    }
}

@Composable
private fun Num(label: String, value: String, unit: String, color: Color) {
    Column(Modifier.width(132.dp)) {
        Text(label, color = soft, style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = color, fontSize = 46.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(" $unit", color = soft, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp), maxLines = 1)
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, color: Color, size: Int, onClick: () -> Unit) =
    FilledIconButton(onClick, Modifier.size(size.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = Color.White)) {
        Icon(icon, label, Modifier.size((size * 0.52f).dp))
    }

/** Plays the route's video at whatever speed keeps the picture at the rider's place. */
@OptIn(UnstableApi::class)
@Composable
private fun RoadVideo(session: RoadSession, video: VideoFile, card: StateFlow<Place?>, onProblem: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(ctx)
            // A short buffer: sections may end where the downloaded part of the file ends.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(6000, 15000, 250, 500).build())
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .build().apply {
                // Road noise at changing speeds is unpleasant, and without sound the speed can change smoothly.
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(MediaC.TRACK_TYPE_AUDIO, true).build()
                setMediaSource(ProgressiveMediaSource.Factory { VideoFileSource(video) }.createMediaSource(MediaItem.fromUri(Uri.fromFile(video.file))), (session.track.timeAt(session.startAt) * 1000).toLong())
                playWhenReady = false
                prepare()
            }
    }
    DisposableEffect(player) {
        var retries = 0
        val l = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                Log.w("RoadVideo", "playback", e)
                if (retries++ < 5) { player.seekTo((session.track.timeAt(session.state.value.at) * 1000).toLong()); player.prepare() } else onProblem(true)
            }
        }
        var dropped = 0
        val a = object : AnalyticsListener {
            override fun onDroppedVideoFrames(t: AnalyticsListener.EventTime, n: Int, ms: Long) { dropped += n; Log.i("RoadVideo", "dropped $n in $ms ms (total $dropped) at rate ${player.playbackParameters.speed}") }
            override fun onVideoDecoderInitialized(t: AnalyticsListener.EventTime, name: String, at: Long, ms: Long) { Log.i("RoadVideo", "decoder $name") }
        }
        player.addListener(l)
        player.addAnalyticsListener(a)
        onDispose { player.release() }
    }
    // When the memory card is taken out, let go of the video at once: Android closes apps that still use the card.
    if (video.onCard) LaunchedEffect(player) {
        var gone = false
        card.collect { c ->
            if (c == null) { gone = true; player.stop(); onProblem(true) } else if (gone) { gone = false; player.prepare(); onProblem(false) }
        }
    }
    LaunchedEffect(player) {
        val sync = VideoSync()
        var n = 0
        while (true) {
            delay(250)
            if (player.playbackState == Player.STATE_IDLE) continue
            val s = session.state.value
            val now = session.track.timeAt(s.at)
            val riding = s.phase == RoadPhase.RIDING && s.speed > 0.1
            val cmd = sync.decide(now, session.track.timeAt(s.at + s.speed * VideoSync.HORIZON), player.currentPosition / 1000.0, riding, 0.25)
            when (cmd) {
                VideoSync.Command.Hold -> if (player.playWhenReady) player.playWhenReady = false
                is VideoSync.Command.Seek -> player.seekTo((cmd.seconds * 1000).toLong())
                is VideoSync.Command.Play -> {
                    if (abs(player.playbackParameters.speed - cmd.rate) > 0.02f) player.setPlaybackSpeed(cmd.rate)
                    if (!player.playWhenReady) player.playWhenReady = true
                }
            }
            if (n++ % 40 == 0 && riding) Log.i("RoadVideo", "at %.0f m, video off by %.2f s, rate %.2f".format(s.at, player.currentPosition / 1000.0 - now, player.playbackParameters.speed))
        }
    }
    AndroidView({ SurfaceView(it).also { v -> player.setVideoSurfaceView(v) } }, Modifier.fillMaxSize())
}

/** Hides the system bars while this screen is showing. */
@Suppress("DEPRECATION")
@Composable
private fun FullScreen() {
    val view = (LocalContext.current as? Activity)?.window?.decorView ?: return
    DisposableEffect(view) {
        val full = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        view.systemUiVisibility = view.systemUiVisibility or full
        // Dialogs and switching apps bring the bars back; hide them again when the ride is in front.
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { has -> if (has) view.systemUiVisibility = view.systemUiVisibility or full }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        onDispose {
            view.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
            view.systemUiVisibility = view.systemUiVisibility and full.inv()
        }
    }
}
