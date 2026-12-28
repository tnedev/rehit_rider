package com.tisho.ride.road

import com.tisho.ride.bike.PowerModel
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Rider and bike on a real slope: power in, speed out, with momentum (so descents roll without pedalling). */
class RoadPhysics(riderKg: Double) {
    private val mass = riderKg + BIKE_KG
    private val rolling = CRR * mass * G
    var speed = 0.0
        private set

    /** Advance [dt] seconds; returns metres covered. [maxSpeed] is where the rider would brake for the road. */
    fun step(watts: Double, gradePct: Double, dt: Double, maxSpeed: Double = 22.0): Double {
        val push = if (watts > 0) watts * DRIVETRAIN / max(speed, 0.5) else 0.0
        val resist = slopeForce(gradePct) + (if (speed > 0 || push > 0) rolling else 0.0) + AERO * speed * speed
        speed = (speed + (push - resist) / (mass + WHEEL_KG) * dt).coerceIn(0.0, max(speed - 3.0 * dt, maxSpeed))
        if (watts <= 0 && speed < 0.3 && gradePct > -1) speed = 0.0
        return speed * dt
    }

    /** Pedal power needed to hold [v] m/s; [hill] scales how much of the slope is felt. */
    fun watts(v: Double, gradePct: Double, hill: Double = 1.0): Double =
        v * (rolling + slopeForce(gradePct) * hill + AERO * v * v) / DRIVETRAIN

    private fun slopeForce(gradePct: Double) = mass * G * sin(atan(gradePct / 100))

    private companion object {
        const val G = 9.81
        const val BIKE_KG = 9.0
        const val WHEEL_KG = 1.5
        const val CRR = 0.004
        const val AERO = 0.5 * 1.225 * 0.32
        const val DRIVETRAIN = 0.97
    }
}

/**
 * Virtual gears. The brake is set to what the current gear would need on this slope at [REF_RPM], so a hill feels
 * heavier and a lighter gear feels lighter, while the brake motor only moves when slope or gear changes.
 */
class Gearbox(private val physics: RoadPhysics, private val power: (rpm: Int, innate: Int) -> Double, private val ftp: Int, private val hill: Double) {
    var gear = 5
        private set
    var auto = true
    private var slowFor = 0.0
    private var fastFor = 0.0
    private var hold = 0.0

    fun load(g: Int, gradePct: Double) = physics.watts(REF_RPM / 60.0 * development[g - 1], gradePct, hill)

    /** Start in a gear that suits the slope at an easy effort. */
    fun begin(gradePct: Double) { gear = heaviest(gradePct, 0.65 * ftp) }

    fun shift(up: Boolean) { auto = false; gear = (gear + if (up) 1 else -1).coerceIn(1, COUNT) }

    /** Automatic shifting: keeps cadence comfortable and never lets a climb arrive in far too hard a gear. */
    fun tick(rpm: Int, gradeAhead: Double, dt: Double) {
        if (!auto) return
        if (load(gear, gradeAhead) > 1.15 * ftp && gear > 1) {
            gear = min(gear - 1, heaviest(gradeAhead, 1.0 * ftp)).coerceAtLeast(1)
            hold = 4.0; slowFor = 0.0; fastFor = 0.0
            return
        }
        hold -= dt
        slowFor = if (rpm in 20..64) slowFor + dt else 0.0
        fastFor = if (rpm > 95) fastFor + dt else 0.0
        if (hold > 0) return
        if (slowFor >= 3 && gear > 1 && load(gear, gradeAhead) > 0.35 * ftp) {
            gear = max(1, gear - if (rpm < 55) 2 else 1); hold = 5.0; slowFor = 0.0
        } else if (fastFor >= 3 && gear < COUNT && load(gear + 1, gradeAhead) <= 1.1 * ftp) {
            gear = min(COUNT, gear + if (rpm > 108 && load(min(COUNT, gear + 2), gradeAhead) <= 1.1 * ftp) 2 else 1); hold = 5.0; fastFor = 0.0
        }
    }

    /** Raw brake setting for this gear and slope. */
    fun brake(gradePct: Double): Int {
        val want = load(gear, gradePct)
        for (i in MIN_BRAKE..MAX_BRAKE) if (power(REF_RPM, i) >= want) return i
        return MAX_BRAKE
    }

    private fun heaviest(gradePct: Double, watts: Double): Int = (COUNT downTo 1).firstOrNull { load(it, gradePct) <= watts } ?: 1

    companion object {
        const val REF_RPM = 80
        const val COUNT = 14
        /** Returning the brake to 0 costs a 4 s motor pause, so roll at the lightest non-zero setting instead. */
        const val MIN_BRAKE = 4
        const val MAX_BRAKE = PowerModel.MAX_INNATE - 20
        /** Metres per crank turn: 1.6 (mountain-bike low gear) to 9.4 (big ring, small sprocket). */
        val development = DoubleArray(COUNT) { 1.6 * 1.146.pow(it) }
    }
}
