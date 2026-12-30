package com.nuvio.media

/**
 * Optional Stremio behaviorHints.nuvioMedia. A measured file with no identified audio
 * is different from a file for which we only have the add-on's description.
 */
data class NuvioMedia(
    val source: String?,
    val cached: Boolean?,
    val resolution: Int?,
    val audio: List<String>,
) {
    val measured = source == "local" || source == "stremthru"
    val castilian = measured && "es-es" in audio
    val knownResolution = resolution?.takeIf { it in resolutions }

    companion object {
        private val resolutions = setOf(2160, 1440, 1080, 720, 576, 480, 360)
    }
}

/** The caller already grouped Latin American audio separately. Among verified
 * tracks, use the preferred resolution first and Spain as the Spanish tie-break. */
fun <T> List<T>.rankMovieSources(
    language: String,
    media: (T) -> NuvioMedia?,
    lowQuality: (T) -> Boolean,
    resolutionRank: (T) -> Int,
    qualityRank: (T) -> Int,
    indirect: (T) -> Boolean,
): List<T> = sortedWith(compareBy<T>(
    lowQuality,
    { media(it)?.measured != true },
    resolutionRank,
    { language == "es" && media(it)?.castilian != true },
    qualityRank,
    indirect,
))

fun NuvioMedia?.resolutionLabel(resolution: Int): String? {
    val label = when (resolution) {
        0 -> return null
        2160 -> "4K"
        else -> "${resolution}p"
    }
    return when {
        this == null -> label
        measured && resolution == knownResolution -> "✓ $label"
        else -> "≈ $label"
    }
}

private val spain = Regex("""(?:^|[^a-z])(?:es[-_]es|castellano|castilian|españa|espana|spain|iberian)(?:$|[^a-z])""")
private val latin = Regex("""(?:^|[^a-z])(?:es[-_](?:419|la|mx|ar|cl|pe|co|ve|uy|bo|cr|cu|do|ec|gt|hn|ni|pa|pr|py|sv)|latin(?:oam[eé]rica(?:no|na)?|o|a)?|latam|mexico|méxico)(?:$|[^a-z])""")

/** Keep an explicitly named Spain track ahead of generic spa, even if spa is the default. */
fun spanishTrackRegion(code: String?, name: String?): String? {
    val language = code?.lowercase()?.replace('_', '-')
    val text = listOfNotNull(language, name?.lowercase()).joinToString(" ")
    return when {
        latin.containsMatchIn(text) -> "es-419"
        spain.containsMatchIn(text) -> "es-es"
        else -> null
    }
}
