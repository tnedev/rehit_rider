package com.tisho.ride.workout

import com.tisho.ride.data.Profile

/**
 * Per-rider energy expenditure, integrated once a second.
 *
 * - Resting: Mifflin-St Jeor BMR from weight, height, age and sex.
 * - Pedalling: ~0.3 kcal/min for moving the legs with no load, plus measured power at ~24.5% net (delta)
 *   efficiency (Coyle 1992; Ettema & Lorås 2009). Power from the bike is far more accurate than any
 *   heart-rate formula, so it drives the number.
 * - Heart rate (Keytel et al. 2005) is used only to credit the elevated cost of recovery after hard
 *   efforts, when power is low but heart rate is still high.
 */
class EnergyModel(private val p: Profile) {
    /** Resting kcal per second. */
    val bmrPerSecond: Double = run {
        val base = 10 * p.weightKg + 6.25 * p.heightCm - 5 * p.age
        ((if (p.sex == "F") base - 161 else base + 5) / 86_400.0).coerceAtLeast(0.0)
    }

    /** Total (gross) kcal burned in one second at [watts] and heart rate [hr] (0 = unknown). */
    fun kcalPerSecond(watts: Double, hr: Int): Double {
        val unloaded = if (watts > 0) 0.3 / 60 else 0.0
        val work = bmrPerSecond + unloaded + watts.coerceAtLeast(0.0) / NET_EFFICIENCY / 4184.0
        if (watts < 60 && hr in 90..210 && p.weightKg > 0) {
            val heart = keytelPerMinute(hr) / 60.0
            if (heart > work) return heart
        }
        return work
    }

    private fun keytelPerMinute(hr: Int): Double {
        val a = p.age.toDouble()
        val w = p.weightKg
        val kj = if (p.sex == "F") -20.4022 + 0.4472 * hr - 0.1263 * w + 0.074 * a
        else -55.0969 + 0.6309 * hr + 0.1988 * w + 0.2017 * a
        return (kj / 4.184).coerceAtLeast(0.0)
    }

    companion object {
        const val NET_EFFICIENCY = 0.245
    }
}
