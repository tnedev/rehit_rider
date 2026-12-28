package com.tisho.ride.road

import kotlin.math.abs

/**
 * Decides how fast the video plays so the picture matches the rider's place on the road. Aims at where the rider
 * will be [HORIZON] seconds from now, so small errors correct themselves without visible jumps.
 */
class VideoSync {
    sealed interface Command {
        data object Hold : Command
        data class Play(val rate: Float) : Command
        data class Seek(val seconds: Double) : Command
    }

    private var rate = 1.0
    private var sinceSeek = 99.0

    /** [now] and [ahead] are the video times for the rider's place now and in [HORIZON] s; [position] is the player's. */
    fun decide(now: Double, ahead: Double, position: Double, moving: Boolean, dt: Double): Command {
        sinceSeek += dt
        if (abs(position - now) > MAX_ERROR && sinceSeek > 3) { sinceSeek = 0.0; return Command.Seek(now) }
        if (!moving) return Command.Hold
        val want = (ahead - position) / HORIZON
        if (want < MIN_RATE) return Command.Hold
        rate += (want.coerceAtMost(MAX_RATE) - rate) * 0.35
        return Command.Play(rate.coerceIn(MIN_RATE, MAX_RATE).toFloat())
    }

    companion object {
        const val HORIZON = 1.5
        /** Further out than this (for example where the camera waited at a light) jumps instead of racing through. */
        const val MAX_ERROR = 4.0
        const val MIN_RATE = 0.08
        /** Twice 30 fps is what the tablet's 1080p decoder is rated for. */
        const val MAX_RATE = 2.0
    }
}
