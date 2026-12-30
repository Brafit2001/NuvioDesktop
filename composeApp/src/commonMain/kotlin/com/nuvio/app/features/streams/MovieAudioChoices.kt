package com.nuvio.app.features.streams

import com.nuvio.media.rankMovieSources
import com.nuvio.media.resolutionLabel
import com.nuvio.app.features.debrid.DebridSettings
import com.nuvio.app.features.debrid.DebridStreamFacts
import com.nuvio.app.features.debrid.DebridStreamMetadata
import com.nuvio.app.features.debrid.DebridStreamQuality
import com.nuvio.app.features.player.countryToLanguageCode
import com.nuvio.app.features.player.languageLabelResForCode
import com.nuvio.app.features.player.normalizeLanguageCode
import com.nuvio.app.features.watchprogress.WatchProgressEntry

internal data class MovieAudioChoice(
    val language: String,
    val resolution: Int,
    val streams: List<StreamItem>,
) {
    val media get() = streams.firstOrNull()?.behaviorHints?.nuvioMedia
    val qualityLabel get() = media.resolutionLabel(resolution)
}

private val lowQuality = setOf(
    DebridStreamQuality.CAM, DebridStreamQuality.TS, DebridStreamQuality.TC, DebridStreamQuality.SCR,
)

private fun readyPlaybackSources(
    streams: List<StreamItem>,
    settings: DebridSettings,
    p2pEnabled: Boolean,
): List<StreamItem> {
    val ready = StreamAutoPlaySelector.evaluateAutoPlayStream(
        streams = streams,
        mode = StreamAutoPlayMode.FIRST_STREAM,
        regexPattern = "",
        source = StreamAutoPlaySource.ALL_SOURCES,
        installedAddonNames = emptySet(),
        selectedAddons = emptySet(),
        selectedPlugins = emptySet(),
        debridEnabled = settings.canResolvePlayableLinks,
        activeResolverProviderId = settings.activeResolverProviderId,
    ).readyStreams
    return ready.filterNot {
        it.behaviorHints.nuvioMedia?.cached == false || it.shouldOpenExternally ||
            (it.needsLocalDebridResolve && !it.isCachedDebridTorrentStream && !p2pEnabled)
    }
}

/** Refresh the link and its headers from the add-on, keeping the previous release first. */
internal fun resumePlaybackSources(
    streams: List<StreamItem>,
    settings: DebridSettings,
    p2pEnabled: Boolean,
    previous: WatchProgressEntry?,
    title: String,
): List<StreamItem> {
    val ready = readyPlaybackSources(streams, settings, p2pEnabled)
    val same = previous?.let { saved ->
        ready.firstOrNull { it.playableDirectUrl != null && it.playableDirectUrl == saved.lastSourceUrl }
            ?: ready.firstOrNull {
                it.addonId == saved.providerAddonId && !saved.lastStreamSubtitle.isNullOrBlank() &&
                    it.streamSubtitle?.lineSequence()?.firstOrNull() == saved.lastStreamSubtitle.lineSequence().firstOrNull()
            }
    }
    val language = previous?.lastAudioLanguage
    val matches = if (language == null) emptyList() else {
        movieAudioChoices(streams, settings, p2pEnabled, title).firstOrNull { it.language == language }?.streams.orEmpty()
    }
    return (listOfNotNull(same) + matches + ready).distinct()
}

internal fun movieAudioChoices(
    streams: List<StreamItem>,
    settings: DebridSettings,
    p2pEnabled: Boolean,
    movieTitle: String,
): List<MovieAudioChoice> {
    val ready = readyPlaybackSources(streams, settings, p2pEnabled)
    val preferences = DebridStreamMetadata.effectivePreferences(settings)
    val candidates = ready.map { it to DebridStreamMetadata.facts(it, preferences) }
    val titlePattern = movieTitle.split(Regex("""[^\p{L}\d]+""")).filter(String::isNotEmpty)
        .takeIf { it.isNotEmpty() }?.let { words ->
            Regex(
                words.joinToString("""[^\p{L}\d]+""", prefix = """(?<![\p{L}\d])""", postfix = """(?![\p{L}\d])"""),
                RegexOption.IGNORE_CASE,
            )
        }
    val choices = linkedMapOf<String, MutableList<Pair<StreamItem, DebridStreamFacts>>>()
    for (candidate in candidates) {
        for (code in candidate.first.audioLanguages(titlePattern)) {
            choices.getOrPut(code) { mutableListOf() }.add(candidate)
        }
    }
    return choices.map { (code, sources) ->
        val ranked = sources.rankMovieSources(
            language = code,
            media = { it.first.behaviorHints.nuvioMedia },
            lowQuality = { it.second.quality in lowQuality },
            resolutionRank = { it.second.resolutionRank },
            qualityRank = { it.second.qualityRank },
            indirect = { it.first.playableDirectUrl == null },
        )
        MovieAudioChoice(code, ranked.first().second.resolution.value, ranked.map { it.first })
    }.sortedBy { when (it.language) {
            "en" -> 0
            "es" -> 1
            "es-419" -> 2
            else -> 3
        } }
}

private val flag = Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}")
private val subtitleSuffix = Regex("""(?i)(?:📝|\b(?:sub(?:s|titles?)?|subtítulos?|subtitulos?|subbed|vose)\b).*""")
private val audioTag = Regex(
    """(?i)(?<![\p{L}\d])(?:es[-_](?:419|la|mx)|latino|latam|castellano|español|espanol|esp|spa|spanish|eng|english|inglés|ingles|fra|fre|french|deu|ger|german|ita|italian|jpn|japanese|rus|russian|kor|korean|hin|hindi|portuguese|pt-br|mandarin|chinese|zho|chi|pol|polish|tur|turkish|ara|arabic)(?![\p{L}\d])|\[([a-z]{2})\]""",
)

private fun audioCode(value: String): String? {
    val code = when (value.trim().lowercase()) {
        "esp", "español", "es-es" -> "es"
        "la", "latino", "latam", "es-mx" -> "es-419"
        "inglés", "ingles" -> "en"
        else -> normalizeLanguageCode(value)
    }
    return code?.takeIf { languageLabelResForCode(it) != null }
}

private fun flagLanguage(value: String): String? {
    // Each regional indicator is a UTF-16 surrogate pair, with the same high surrogate.
    fun letter(index: Int) = 'a' + (value[index] - '\uDDE6')
    val country = "${letter(1)}${letter(3)}"
    return when (country) {
        "gb", "us", "au", "ca" -> "en"
        "mx", "ar", "cl", "co", "pe", "ve" -> "es-419"
        "br" -> "pt-br"
        "sa", "eg" -> "ar"
        "bg", "hr", "sk", "id" -> country
        "si" -> "sl"
        "rs" -> "sr"
        "vn" -> "vi"
        else -> countryToLanguageCode(country)
    }?.let(::audioCode)
}

private fun StreamItem.audioLanguages(titlePattern: Regex?): Set<String> {
    val media = behaviorHints.nuvioMedia
    if (media?.measured == true) return media.audio.mapNotNull(::audioCode).toSet()
    val raw = clientResolve?.stream?.raw
    val declared = raw?.parsed?.languages.orEmpty().mapNotNull(::audioCode).toSet()
    if (declared.isNotEmpty()) return declared

    // Add-ons often list audio as flags on a separate line. Never infer audio from external subtitles.
    val text = listOfNotNull(
        name, title, description, behaviorHints.filename, clientResolve?.filename, clientResolve?.torrentName,
        raw?.filename, raw?.torrentName, debridCacheStatus?.cachedName,
    ).joinToString("\n") {
        val audio = subtitleSuffix.replace(it.take(4096), "")
        titlePattern?.replaceFirst(audio, " ") ?: audio
    }
    val flags = flag.findAll(text).mapNotNull { flagLanguage(it.value) }.toSet()
    return flags.ifEmpty {
        audioTag.findAll(text).mapNotNull { audioCode(it.groupValues[1].ifBlank { it.value }) }.toSet()
    }
}
