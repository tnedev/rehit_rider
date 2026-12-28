package com.tisho.ride.road

/** Part of a route that can be ridden (and downloaded) on its own. [to] = 0 means the end of the route. */
data class Section(val id: String, val name: String, val from: Double = 0.0, val to: Double = 0.0) {
    fun end(track: Track) = if (to <= 0) track.length else minOf(to, track.length)
}

/** Where the files live: either plain files, or a zip bundle that holds the video and GPX. */
data class Source(val video: String, val gpx: String = "", val zip: Boolean = false)

data class RoadRoute(
    val id: String,
    val name: String,
    val place: String,
    val about: String,
    /** 1..5 */
    val difficulty: Int,
    val km: Double,
    val climbM: Int,
    val videoSeconds: Double,
    val videoBytes: Long,
    val source: Source,
    val picture: String,
    val credit: String,
    val sections: List<Section>,
    /** GPS second to video second, where the film doesn't run with the GPS clock (see [Track.build]). */
    val sync: List<Pair<Double, Double>> = emptyList(),
) {
    fun section(id: String) = sections.firstOrNull { it.id == id } ?: sections.first()
}

/**
 * The routes on offer. Only these facts and links ship with the app; GPS tracks, pictures and videos are fetched
 * from the people who filmed them. All five are H.264 or HEVC at 1080p or below, which the bike's tablet decodes in hardware.
 */
object Routes {
    private const val MEISTER = "https://meisterlampe0082.ebeling-hoppe.de/rlv/media"
    private const val GESTEL = "https://cycling.vangestel.online"
    private const val MEISTER_CREDIT = "Filmed by meisterlampe0082 · meisterlampe0082.ebeling-hoppe.de"
    private const val GESTEL_CREDIT = "Filmed by Fred Van Gestel · cycling.vangestel.online · CC BY-NC-SA 4.0"

    val all = listOf(
        RoadRoute(
            "buergerholz", "Bürgerholz gravel", "Hannover, Germany",
            "Flat forest tracks and field roads. Good for a steady endurance ride or your first time on a real road.",
            1, 21.2, 40, 3404.0, 3_468_530_496,
            Source("$MEISTER/rlv-gravel-hemmingen-buergerholz/rlv-gravel-hemmingen-buergerholz.mp4", "$MEISTER/rlv-gravel-hemmingen-buergerholz/rlv-gravel-hemmingen-buergerholz.gpx"),
            "$MEISTER/rlv-gravel-hemmingen-buergerholz/rlv-gravel-hemmingen-buergerholz.png", MEISTER_CREDIT,
            listOf(Section("short", "Short ride", 0.0, 7000.0), Section("half", "First half", 0.0, 10200.0), Section("full", "Whole route")),
            // The filmer cut the waits at a street, a traffic light and a crossing.
            listOf(25.0 to 0.0, 236.0 to 211.0, 279.0 to 211.5, 294.0 to 226.0, 311.0 to 229.0, 700.0 to 617.5, 875.0 to 792.0, 880.0 to 792.5,
                1700.0 to 1612.0, 2050.0 to 1960.0, 2400.0 to 2308.5, 2615.0 to 2523.5, 2656.0 to 2524.0, 3350.0 to 3217.0),
        ),
        RoadRoute(
            "menee", "Châtillon to Menée", "Drôme, French Alps",
            "Rolling valley road below the Vercors cliffs with steady rises of up to 6%. A moderate ride with a mountain view.",
            2, 16.9, 270, 2756.0, 3_244_308_396,
            Source("$GESTEL/rlv/FR_Menee_Part_1.zip", zip = true), "$GESTEL/img/menee_1_tn.jpg", GESTEL_CREDIT,
            listOf(Section("full", "Whole route")),
            listOf(0.0 to 0.0, 1180.0 to 1180.3, 1650.0 to 1654.5, 2640.0 to 2643.3),
        ),
        RoadRoute(
            "benther", "Benther Berg gravel", "Hannover, Germany",
            "A flat run-in, then repeated short climbs through the woods. The second half is a natural interval session.",
            3, 25.6, 195, 4400.0, 4_479_391_898,
            Source("$MEISTER/benther-berg-gravel-hd/benther-berg-gravel-hd.mp4", "$MEISTER/benther-berg-gravel-hd/benther-berg-gravel-hd.gpx"),
            "$MEISTER/benther-berg-gravel-hd/benther-berg-gravel-hd.jpg", MEISTER_CREDIT,
            listOf(Section("hills", "The hills", 14000.0, 0.0), Section("full", "Whole route")),
            listOf(1.0 to 0.0),
        ),
        RoadRoute(
            "deister", "Deister and Nienstedter Pass", "Hannover, Germany",
            "An autumn road ride over the Deister ridge: long flat approach, then two proper climbs.",
            4, 59.9, 645, 8179.0, 6_823_990_554,
            Source("$MEISTER/harkenbleck-deister-messenkamp/harkenbleck-deister-messenkamp.mp4", "$MEISTER/harkenbleck-deister-messenkamp/harkenbleck-deister-messenkamp.gpx"),
            "$MEISTER/harkenbleck-deister-messenkamp/harkenbleck-deister-messenkamp.webp", MEISTER_CREDIT,
            listOf(Section("pass", "First climb", 26500.0, 31200.0), Section("ridge", "Both climbs", 26500.0, 53000.0), Section("full", "Whole route")),
            listOf(0.0 to 1.0),
        ),
        RoadRoute(
            "pennes", "Col de Pennes", "Drôme, French Alps",
            "A quiet Alpine pass to 1,040 m, climbed from both sides. Around an hour of steady climbing each way.",
            5, 46.1, 1210, 10354.0, 11_213_871_761,
            Source("$GESTEL/rlv/FR_Col_de_Pennes.zip", zip = true), "$GESTEL/img/col_de_pennes_tn.jpg", GESTEL_CREDIT,
            listOf(Section("north", "First climb, via Jansac", 0.0, 11230.0), Section("south", "Second climb, via Aucelon", 18130.0, 32510.0), Section("full", "Whole route")),
            listOf(1.0 to 0.0, 4260.0 to 4258.5, 4850.0 to 4846.0, 10350.0 to 10346.0),
        ),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id }
}
