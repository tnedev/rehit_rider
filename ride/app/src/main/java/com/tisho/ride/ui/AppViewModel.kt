package com.tisho.ride.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.tisho.ride.RideApp
import com.tisho.ride.data.Profile
import com.tisho.ride.data.Ride
import com.tisho.ride.data.Settings
import com.tisho.ride.road.CameraRider
import com.tisho.ride.road.Rival
import com.tisho.ride.ui.screens.km
import com.tisho.ride.road.RoadRoute
import com.tisho.ride.road.RoadSession
import com.tisho.ride.road.Section
import com.tisho.ride.road.Track
import com.tisho.ride.workout.Metrics
import com.tisho.ride.workout.RideSession
import com.tisho.ride.workout.SessionResult
import com.tisho.ride.workout.Workout
import com.tisho.ride.workout.WorkoutLibrary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
private const val MIN_SAVE_SEC = 20

private const val VO2_METHOD = 2

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val ride = app as RideApp
    val repo = ride.repo
    val bike = ride.bike
    val hrm = ride.hrm
    val power = ride.power
    val cues = ride.cues
    val health = ride.health
    val sync = ride.sync
    val roads = ride.roads

    val settings: StateFlow<Settings> = repo.settings
    val profiles = repo.profiles.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val profile: StateFlow<Profile?> = combine(repo.settings, profiles) { s, list -> list.firstOrNull { it.id == s.activeProfile } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val rides: StateFlow<List<Ride>> = profile.flatMapLatest { p -> if (p == null) flowOf(emptyList()) else repo.rides(p.id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val workouts: StateFlow<List<Workout>> = repo.customWorkouts.map { WorkoutLibrary.all + it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, WorkoutLibrary.all)

    /** Every rider's score for the leaderboard. */
    val leaderboard: StateFlow<List<Metrics.RiderScore>> = combine(profiles, repo.db.rides().all()) { ps, all ->
        val byRider = all.groupBy { it.profileId }
        ps.filterNot { it.guest }.map { Metrics.riderScore(it, byRider[it.id].orEmpty()) }.sortedByDescending { it.total }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    var session: RideSession? = null
        private set
    var lastResult: SessionResult? = null
        private set

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { recalculateVo2() }
        // Reconnect the rider's own heart-rate strap whenever the active profile changes.
        viewModelScope.launch {
            profile.collect { p ->
                val addr = p?.hrSensorAddress
                if (addr != null) hrm.connect(addr) else hrm.disconnect()
            }
        }
    }

    /** Re-run the heart-rate VO₂max estimate on stored rides when the method changes (once per method version). */
    private suspend fun recalculateVo2() {
        val prefs = getApplication<Application>().getSharedPreferences("ride", android.content.Context.MODE_PRIVATE)
        if (prefs.getInt("vo2Method", 0) >= VO2_METHOD) return
        for (p in repo.db.profiles().allNow()) for (r in repo.db.rides().forProfileNow(p.id)) {
            if (r.vo2Source == 2 && r.durationSec >= com.tisho.ride.workout.RAMP_WARMUP_SEC + com.tisho.ride.workout.MIN_RAMP_SEC) continue
            val est = if (r.workoutId == "ramp") null else Metrics.vo2FromHeartRate(repo.samples(r.id), p)
            repo.updateRide(r.copy(vo2Estimate = est ?: 0.0, vo2Source = if (est != null) 1 else 0))
        }
        prefs.edit().putInt("vo2Method", VO2_METHOD).apply()
    }

    fun selectProfile(id: Long) = repo.updateSettings(settings.value.copy(activeProfile = id))

    /** Ride as the shared guest rider (created on first use with average defaults). */
    fun startGuest(onReady: () -> Unit) = viewModelScope.launch {
        val existing = profiles.value.firstOrNull { it.guest }
        val id = existing?.id ?: repo.saveProfile(Profile(name = "Guest", color = 7, guest = true))
        selectProfile(id)
        onReady()
    }

    fun saveProfile(p: Profile, select: Boolean = false) = viewModelScope.launch {
        val id = repo.saveProfile(p)
        if (select) selectProfile(id)
    }

    /**
     * Health Connect belongs to the tablet's Google account, so exactly one rider may sync to it.
     * Turning it on for [p] turns it off for every other rider.
     */
    fun setHealthOwner(p: Profile, on: Boolean) = viewModelScope.launch {
        if (on) for (other in profiles.value) if (other.id != p.id && other.healthSync) repo.saveProfile(other.copy(healthSync = false))
        repo.saveProfile(p.copy(healthSync = on))
    }

    fun deleteProfile(p: Profile) = viewModelScope.launch { sync.unlinkProfile(p.id); roads.forget(p.id); repo.deleteProfile(p) }

    fun updateSettings(s: Settings) {
        repo.updateSettings(s)
        cues.voice = s.voice
        cues.sounds = s.sounds
        if (bike.simulate != s.demo) bike.simulate = s.demo
    }

    fun workout(id: String): Workout? = workouts.value.firstOrNull { it.id == id }

    fun startRide(w: Workout): RideSession? {
        roadOutcome = null
        val p = profile.value ?: return null
        session?.finish()
        val workout = if (w.id == "ramp") rampFor(p).copy(name = w.name, protocol = w.protocol) else w
        return RideSession(viewModelScope, bike, hrm, power, p, workout, cues).also { session = it; it.start() }
    }

    /** Id of the auto-saved ride for the summary screen; null while saving or when too short to keep. */
    var savedRideId by androidx.compose.runtime.mutableStateOf<Long?>(null)
        private set

    /**
     * Ramp scaled to the rider so it reaches predicted maximal aerobic power in ~10 min: start 50% FTP,
     * steps of ~6% of predicted max per minute. A rider-set FTP wins; the heart-rate estimate is used only
     * while FTP is still the weight-based guess.
     */
    private fun rampFor(p: Profile): com.tisho.ride.workout.Workout {
        val fit = Metrics.fitness(p, rides.value)
        val fromHr = if (fit.kind == Metrics.FitnessSource.HEART_RATE) (fit.vo2 - 7) * p.weightKg / 10.8 else 0.0
        val predMap = maxOf(100.0, if (p.ftpIsEstimated && fromHr > 0) fromHr else p.ftp / 0.75)
        val ftp = predMap * 0.75
        fun round5(x: Double) = (Math.round(x / 5) * 5).toInt()
        return WorkoutLibrary.ramp(
            startWatts = round5(ftp * 0.5).coerceAtLeast(30),
            stepWatts = (predMap * 0.0625).roundToInt().coerceIn(6, 25),
            warmupWatts = round5(ftp * 0.4).coerceAtLeast(25),
        )
    }

    /** Ends the ride and saves it straight away (rides under 20 s are dropped as accidental starts). */
    fun finishRide(): SessionResult? {
        val r = session?.finish() ?: return null
        session = null
        lastResult = r
        savedRideId = null
        if (r.ride.durationSec >= MIN_SAVE_SEC) viewModelScope.launch { savedRideId = save(r) }
        return r
    }

    var road: RoadSession? = null
        private set

    /** How the last road ride went against the rider's best and the rival; null after other workouts. */
    var roadOutcome: List<String>? = null
        private set

    fun startRoad(r: RoadRoute, s: Section, t: Track, rival: Rival?, startMetres: Double): RoadSession? {
        val p = profile.value ?: return null
        session?.finish(); session = null
        road?.finish()
        return RoadSession(viewModelScope, bike, hrm, power, p, r, s, t, rival, startMetres, roads.hillFeel, cues).also { road = it; it.start() }
    }

    /** Ends a road ride: saves it like any other, remembers the spot, and keeps the time if it's the rider's best. */
    fun finishRoad(): SessionResult? {
        val s = road ?: return null
        val r = s.finish()
        road = null
        lastResult = r
        savedRideId = null
        roadOutcome = null
        if (r.ride.durationSec >= MIN_SAVE_SEC) {
            viewModelScope.launch { savedRideId = save(r) }
            roads.savePlace(s.profile.id, s.route, s.section, if (s.completed) 0.0 else s.state.value.at - s.from)
            val sec = r.ride.durationSec
            roadOutcome = when {
                !s.completed -> listOf("You stopped after ${km(s.state.value.at - s.from)}. Continue from there next time.")
                !s.fromTheStart -> listOf("You reached the end of ${s.section.name.lowercase()}.")
                else -> {
                    val before = roads.bests.offer("${s.route.id}_${s.section.id}", s.profile, s.trace)
                    listOfNotNull(
                        when { before == null -> null; before == 0 -> "First time on this road: ${fmtTime(sec)}"; else -> "New best time: ${fmtTime(sec)}, ${fmtTime(before - sec)} faster" },
                        s.rival?.let { v -> val d = v.seconds - sec; val who = if (v.name == s.profile.name) "your best" else v.name.replaceFirstChar { c -> if (v is CameraRider) c.lowercase() else c.toString() }
                            if (v is CameraRider) (if (d >= 0) "You beat the $who by ${fmtTime(d)}" else "The $who was ${fmtTime(-d)} faster")
                            else if (d >= 0) "You beat $who by ${fmtTime(d)}" else "${fmtTime(-d)} behind $who" },
                    )
                }
            }
        }
        return r
    }

    fun discardRoad() { road?.finish(); road = null; lastResult = null }

    fun discardRide() { session?.finish(); session = null; lastResult = null }

    private suspend fun save(r: SessionResult): Long {
        val id = repo.saveRide(r.ride, r.samples)
        // Always the rider who rode, read fresh from the database, never whoever is selected now.
        val p = repo.db.profiles().get(r.ride.profileId)
        if (p?.healthSync == true && !p.guest) health.write(r.ride, r.samples, r.ride.workoutName)
        if (p != null && r.newSprintInnate != null && r.newSprintInnate != p.sprintInnate) repo.saveProfile(p.copy(sprintInnate = r.newSprintInnate))
        return id
    }

    /** Effort rating and notes from the summary screen. */
    fun annotateRide(id: Long, rpe: Int, notes: String) = viewModelScope.launch {
        repo.db.rides().get(id)?.let { repo.updateRide(it.copy(rpe = rpe, notes = notes)) }
    }

    fun applyFtp(profileId: Long, ftp: Int) = viewModelScope.launch {
        repo.db.profiles().get(profileId)?.let { repo.saveProfile(it.copy(ftpOverride = ftp)) }
    }

    fun deleteFinishedRide() {
        savedRideId?.let { deleteRide(it) }
        if (roadOutcome != null) roads.bests.undoLast()
        savedRideId = null
        lastResult = null
    }

    fun deleteRide(id: Long) = viewModelScope.launch { repo.deleteRide(id) }
    fun updateRide(r: Ride) = viewModelScope.launch { repo.updateRide(r) }
}
