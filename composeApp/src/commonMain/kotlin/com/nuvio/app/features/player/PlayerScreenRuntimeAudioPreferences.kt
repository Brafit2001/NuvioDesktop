package com.nuvio.app.features.player

import com.nuvio.media.spanishTrackRegion

internal val PlayerScreenRuntime.contentLanguage: String?
    get() {
        val metadata = listOfNotNull(metaUiState.meta, playerMeta).filter {
            it.id == parentMetaId && it.type == parentMetaType
        }
        return metadata.firstNotNullOfOrNull { normalizeLanguageCode(it.language) }
            ?: normalizeLanguageCode(args.contentLanguage)
            ?: metadata.firstNotNullOfOrNull { countryToLanguageCode(it.country) }
    }

internal val PlayerScreenRuntime.preferredAudioLanguageTargets: List<String>
    get() = args.quickPlayLanguage?.let { listOf(it) } ?: resolvePreferredAudioLanguageTargets(
        preferredAudioLanguage = playerSettingsUiState.preferredAudioLanguage,
        secondaryPreferredAudioLanguage = playerSettingsUiState.secondaryPreferredAudioLanguage,
        deviceLanguages = DeviceLanguagePreferences.preferredLanguageCodes(),
        contentOriginalLanguage = contentLanguage,
    )

internal fun movieAudioTrackIndex(tracks: List<AudioTrack>, language: String): Int {
    val tagged = tracks.map { track ->
        val code = normalizeLanguageCode(track.language)?.takeUnless { it == "und" || it == "unknown" }
        val identified = code ?: normalizeLanguageCode(track.label)
        val variant = SubtitleLanguageMatching.detectTrackLanguageVariant(identified, track.label, track.id)
        if (variant == "es" || variant.startsWith("es-")) {
            spanishTrackRegion(track.language, track.label) ?: variant
        } else variant
    }
    if (language == "es" || language == "es-419") {
        val preferred = if (language == "es") "es-es" else language
        val region = tagged.indexOf(preferred)
        if (region >= 0) return tracks[region].index
        // Explicit Latin American and European tracks are not interchangeable.
        val generic = tagged.indexOf("es")
        return if (generic >= 0 && language == "es") tracks[generic].index else -1
    }
    val exact = tagged.indexOf(language)
    if (exact >= 0) return tracks[exact].index
    val compatible = tagged.indexOfFirst { languageMatchesPreference(it, language) }
    if (compatible >= 0) return tracks[compatible].index
    return tracks.firstOrNull {
        val code = normalizeLanguageCode(it.language)
        (code == null || code == "und" || code == "unknown") && audioTrackMatchesLanguage(it, language)
    }?.index ?: -1
}

internal val PlayerScreenRuntime.awaitingMovieAudio: Boolean
    get() = args.quickPlayLanguage != null && !initialLoadCompleted && activeSourceUrl == autoSelectedSourceUrl &&
        !isUserExplicitAudioSelection && (playerControllerSourceUrl != activeSourceUrl || !preferredAudioSelectionApplied)

internal data class AppliedAudioPreferences(
    val controller: PlayerEngineController,
    val languages: List<String>,
    val tracks: List<AudioTrack>,
)

internal fun PlayerScreenRuntime.applyPreferredAudioTrack(targets: List<String>) {
    if (isUserExplicitAudioSelection) return
    val controller = playerController ?: return
    val preferences = AppliedAudioPreferences(
        controller = controller,
        languages = targets,
        tracks = audioTracks.map { it.copy(isSelected = false) },
    )
    val language = args.quickPlayLanguage
    if (language != null && activeSourceUrl == autoSelectedSourceUrl) {
        val tracks = serverAudioTracks.ifEmpty { audioTracks }
        val index = movieAudioTrackIndex(tracks, language)
        // Selecting a track is asynchronous. Only the engine can confirm which one is active.
        preferredAudioSelectionApplied = index >= 0 && tracks.any { it.index == index && it.isSelected }
        if (!preferredAudioSelectionApplied && appliedAudioPreferences != preferences && serverAudioTracks.isEmpty()) {
            if (index >= 0) controller.selectAudioTrack(index)
            else if (tracks.isEmpty()) controller.applyAudioLanguagePreferences(targets)
        }
        appliedAudioPreferences = preferences
        return
    }
    if (appliedAudioPreferences != preferences) {
        controller.applyAudioLanguagePreferences(targets)
        appliedAudioPreferences = preferences
        preferredAudioSelectionApplied = false
    } else {
        preferredAudioSelectionApplied = true
    }
}

internal fun PlayerScreenRuntime.restorePersistedAudioPreference(preference: PersistedPlayerTrackPreference) {
    if (args.quickPlayLanguage != null || audioTracks.isEmpty()) return
    val restoredIndex = findPersistedAudioTrackIndex(audioTracks, preference)
    if (restoredIndex < 0) return
    playerController?.selectAudioTrack(restoredIndex)
    selectedAudioIndex = restoredIndex
    isUserExplicitAudioSelection = true
    preferredAudioSelectionApplied = true
}

internal fun PlayerScreenRuntime.refreshAudioTracksIfChanged() {
    if (playbackSnapshot.isLoading) return
    val controller = playerController ?: return
    if (!preferredAudioSelectionApplied) {
        refreshTracks()
        return
    }
    val tracks = controller.getAudioTracks()
    val subTracks = controller.getSubtitleTracks()
    // The engine caches its track list, so the same instance means nothing changed.
    val audioChanged = tracks !== audioTracks && tracks != audioTracks
    val subsChanged = subTracks !== subtitleTracks && (
        subtitleTracksStructureKey(subTracks) != subtitleTracksStructureKey(subtitleTracks) ||
            (!useCustomSubtitles && subTracks != subtitleTracks)
        )
    if (audioChanged || subsChanged) {
        refreshTracks()
    }
}
