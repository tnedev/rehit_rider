package com.tisho.ride.road

import com.tisho.ride.bike.BikeConnection
import com.tisho.ride.bike.PowerModel
import com.tisho.ride.data.Profile
import com.tisho.ride.data.Ride
import com.tisho.ride.data.Sample
import com.tisho.ride.hr.HeartRateMonitor
import com.tisho.ride.workout.Cues
import com.tisho.ride.workout.EnergyModel
import com.tisho.ride.workout.Metrics
import com.tisho.ride.workout.SessionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class RoadPhase { COUNTDOWN, RIDING, PAUSED, FINISHED }

data class RoadState(
    val phase: RoadPhase = RoadPhase.COUNTDOWN,
    val countdown: Int = 3,
    val elapsed: Int = 0,
    val rpm: Int = 0,
    val watts: Double = 0.0,
    val hr: Int = 0,
    /** m/s */
    val speed: Double = 0.0,
    /** Metres along the whole route. */
    val at: Double = 0.0,
    val grade: Double = 0.0,
    val gear: Int = 1,
    val autoGears: Boolean = true,
    val kcal: Double = 0.0,
    val activeKcal: Double = 0.0,
    val kj: Double = 0.0,
    /** Not pedalling and rolled to a stop: the clock is held. */
    val waiting: Boolean = true,
    /** Where the rival is along the route; null without a rival. */
    val rivalAt: Double? = null,
    /** Seconds ahead of (+) or behind (−) the rival. */
    val gap: Int = 0,
)

/** One ride along a filmed road. Pedalling moves the rider; the rider's place drives the video and the brake. */
class RoadSession(
    private val scope: CoroutineScope,
    private val bike: BikeConnection,
    private val hrm: HeartRateMonitor,
    power: PowerModel,
    val profile: Profile,
    val route: RoadRoute,
    val section: Section,
    val track: Track,
    val rival: Rival?,
    /** Metres into the section to start from, when continuing an earlier ride. */
    startMetres: Double,
    hillFeel: Int,
    private val cues: Cues,
) {
    val from = section.from
    val to = section.end(track)
    val startAt = (from + startMetres).coerceIn(from, to)
    val fromTheStart = startMetres <= 1

    private val physics = RoadPhysics(profile.weightKg)
    private val gears = Gearbox(physics, power::watts, profile.ftp, hillFeel / 100.0).also { it.begin(track.gradeAt(startAt)) }
    private val energy = EnergyModel(profile)
    private val _state = MutableStateFlow(RoadState(at = startAt, grade = track.gradeAt(startAt), gear = gears.gear))
    val state: StateFlow<RoadState> = _state.asStateFlow()

    private val samples = ArrayList<Sample>()
    private val watts = ArrayList<Float>()
    private val metres = ArrayList<Float>().apply { add(0f) }
    private val zoneSeconds = IntArray(6)
    private val startedAt = System.currentTimeMillis()
    private var job: Job? = null
    private var brakedGear = 0
    private var manualPause = false
    private var secondPart = 0.0
    private var lastHrWarning = -100
    private var saidLastKm = false
    private var result: SessionResult? = null

    fun start() {
        job = scope.launch {
            control(0.1)
            for (c in 3 downTo 1) { _state.value = _state.value.copy(countdown = c); cues.beep(short = true); delay(1000) }
            cues.beep(short = false)
            _state.value = _state.value.copy(phase = RoadPhase.RIDING)
            var last = System.nanoTime()
            while (isActive && _state.value.phase != RoadPhase.FINISHED) {
                delay(TICK_MS)
                val now = System.nanoTime()
                // A long gap means the tablet was busy or asleep, not that the rider covered that road.
                val dt = ((now - last) / 1e9).coerceIn(0.0, 0.5)
                last = now
                tick(dt)
            }
        }
    }

    fun togglePause() = pause(!manualPause)
    fun pause(on: Boolean) {
        if (_state.value.phase == RoadPhase.FINISHED || _state.value.phase == RoadPhase.COUNTDOWN) return
        manualPause = on
        _state.value = _state.value.copy(phase = if (on) RoadPhase.PAUSED else RoadPhase.RIDING)
    }

    fun shift(up: Boolean) { gears.shift(up); publishGears(); brake() }
    fun setAuto(on: Boolean) { gears.auto = on; publishGears() }
    private fun publishGears() { _state.value = _state.value.copy(gear = gears.gear, autoGears = gears.auto) }

    /** The brake motor needs about 2 s, so set it for the slope the rider is about to reach. */
    private fun gradeAhead() = track.gradeAt(min(to, _state.value.at + max(5.0, physics.speed * 2)))

    private fun brake() {
        val want = gears.brake(gradeAhead())
        // Small ripples in the road aren't worth moving the motor for; a gear change always is.
        if (abs(want - bike.resistance) >= DEAD_BAND || (gears.gear != brakedGear && want != bike.resistance)) { brakedGear = gears.gear; bike.setResistance(want) }
    }

    private fun control(dt: Double) {
        gears.tick(bike.telemetry.value.rpm, gradeAhead(), dt)
        brake()
    }

    private fun tick(dt: Double) {
        val s = _state.value
        val t = bike.telemetry.value
        // Old readings mean the cable or board dropped out; don't keep riding on them.
        val live = System.currentTimeMillis() - t.at < 3000
        val rpm = if (live) t.rpm else 0
        val w = if (live && rpm > 0) t.watts else 0.0
        val strap = hrm.bpm.value
        val hr = if (strap > 0) strap else t.gripHr
        if (s.phase != RoadPhase.RIDING) { _state.value = s.copy(rpm = rpm, watts = w, hr = hr); return }

        control(dt)
        val grade = track.gradeAt(s.at)
        // Nobody takes hairpins flat out: on descents the rider brakes to somewhat above the camera's own speed.
        val limit = if (grade < -1.5) max(6.0, track.filmSpeedAt(s.at) * 1.5) else 22.0
        val at = min(to, s.at + physics.step(w, grade, dt, limit))
        val waiting = physics.speed < 0.05 && rpm == 0
        _state.value = s.copy(rpm = rpm, watts = w, hr = hr, speed = physics.speed, at = at, grade = grade, gear = gears.gear, autoGears = gears.auto, waiting = waiting)
        if (!waiting) {
            secondPart += dt
            while (secondPart >= 1) { secondPart -= 1; second() }
        }
        if (at >= to - 0.5) finish()
    }

    private fun second() {
        val s = _state.value
        val w = s.watts.toFloat()
        watts += w
        metres += (s.at - startAt).toFloat()
        samples += Sample(0, s.elapsed, w, s.rpm, PowerModel.levelForInnate(bike.telemetry.value.innate), s.hr)
        zoneSeconds[Metrics.hrZone(s.hr, profile.maxHr)]++
        if (s.hr > 0 && s.hr >= profile.maxHr * 0.95 && s.elapsed - lastHrWarning > 60) {
            lastHrWarning = s.elapsed
            cues.say("Heart rate very high. Ease off if you feel unwell.")
        }
        if (!saidLastKm && to - from > 3000 && to - s.at < 1000) { saidLastKm = true; cues.say("One kilometre to go") }
        val burned = energy.kcalPerSecond(s.watts, s.hr)
        val elapsed = s.elapsed + 1
        // Someone continuing part-way races the rival's time from that same point.
        val offset = rival?.timeAt(startAt - from) ?: 0.0
        _state.value = s.copy(
            elapsed = elapsed, kj = s.kj + w / 1000.0, kcal = s.kcal + burned,
            activeKcal = s.activeKcal + (burned - energy.bmrPerSecond).coerceAtLeast(0.0),
            rivalAt = rival?.let { from + it.distanceAt(offset + elapsed) },
            gap = rival?.let { (it.timeAt(s.at - from) - offset - elapsed).toInt() } ?: 0,
        )
    }

    val completed get() = _state.value.at >= to - 1
    /** Metres covered at each second, for saving a complete ride as a rival. */
    val trace: List<Float> get() = metres

    fun finish(): SessionResult {
        result?.let { return it }
        _state.value = _state.value.copy(phase = RoadPhase.FINISHED)
        job?.cancel()
        bike.setResistance(0)
        cues.say(if (completed) "You made it. Great ride!" else "Ride finished.")
        return build().also { result = it }
    }

    private fun build(): SessionResult {
        val s = _state.value
        val dur = s.elapsed
        val np = Metrics.normalized(watts)
        val ftp = profile.ftp
        val hrs = samples.filter { it.hr > 0 }
        val whole = section.from <= 0 && section.to <= 0
        val ride = Ride(
            profileId = profile.id, workoutId = "road:${route.id}:${section.id}",
            workoutName = if (whole) route.name else "${route.name} · ${section.name}",
            startedAt = startedAt, durationSec = dur, kj = s.kj, kcal = s.kcal, activeKcal = s.activeKcal, distanceM = s.at - startAt,
            avgWatts = if (dur > 0) s.kj * 1000 / dur else 0.0, maxWatts = watts.maxOrNull()?.toDouble() ?: 0.0, normalizedWatts = np,
            avgRpm = if (dur > 0) samples.sumOf { it.rpm }.toDouble() / dur else 0.0, maxRpm = samples.maxOfOrNull { it.rpm } ?: 0,
            avgHr = if (hrs.isNotEmpty()) hrs.sumOf { it.hr } / hrs.size else 0, maxHr = hrs.maxOfOrNull { it.hr } ?: 0,
            tss = Metrics.tss(dur, np, ftp), intensityFactor = if (ftp > 0) np / ftp else 0.0,
            peak5s = Metrics.peak(watts, 5), peak20s = Metrics.peak(watts, 20), peak1m = Metrics.peak(watts, 60),
            peak5m = Metrics.peak(watts, 300), peak20m = Metrics.peak(watts, 1200),
            hrZoneSeconds = zoneSeconds.drop(1).joinToString(","), ftpAtRide = ftp,
        )
        val vo2 = Metrics.vo2FromHeartRate(samples, profile)
        return SessionResult(ride.copy(vo2Estimate = vo2 ?: 0.0, vo2Source = if (vo2 != null) 1 else 0), samples.toList())
    }

    private companion object { const val TICK_MS = 100L; const val DEAD_BAND = 6 }
}
