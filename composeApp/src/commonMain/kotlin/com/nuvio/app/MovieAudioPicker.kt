package com.nuvio.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.poster.playbackBackground
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.player.languageLabelForCode
import com.nuvio.app.features.streams.MovieAudioChoice
import com.nuvio.app.features.streams.StreamLaunch
import com.nuvio.app.features.streams.StreamsRepository
import com.nuvio.app.features.streams.StreamsUiState
import com.nuvio.app.features.streams.movieAudioChoices
import com.nuvio.app.features.streams.resolveStreamResumeState
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.shouldTreatAsInProgressForContinueWatching
import com.nuvio.app.features.watchprogress.toContinueWatchingItem
import com.nuvio.app.features.watching.domain.isSeriesLikeWatchingContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.home_movie_audio
import nuvio.composeapp.generated.resources.home_movie_no_audio
import nuvio.composeapp.generated.resources.home_movie_streams
import nuvio.composeapp.generated.resources.home_view_details
import nuvio.composeapp.generated.resources.player_loading_preparing
import nuvio.composeapp.generated.resources.streams_finding_streams
import org.jetbrains.compose.resources.stringResource

internal fun MetaPreview.startedItem(): ContinueWatchingItem? {
    val progress = when {
        type == "movie" -> WatchProgressRepository.progressForVideo(id, id)
        type.isSeriesLikeWatchingContentType() -> WatchProgressRepository.resumeEntryForSeries(id)
        else -> null
    }
    return progress?.takeIf { it.shouldTreatAsInProgressForContinueWatching() }?.toContinueWatchingItem()
}

internal val ContinueWatchingItem.hasPlaybackToResume: Boolean
    get() = !isNextUp && !isWatched && !isReleaseAlert &&
        (resumePositionMs > 0L || (resumeProgressFraction ?: 0f) > 0f)

// Use a representative country where the language and country codes differ.
internal fun movieLanguageFlag(language: String): String {
    val country = when (val code = language.lowercase()) {
        "en", "cy" -> "gb"
        "es-419" -> "mx"
        "pt-br" -> "br"
        "zh", "zh-cn" -> "cn"
        "zh-tw" -> "tw"
        "af", "zu" -> "za"
        "sq" -> "al"
        "am" -> "et"
        "ar" -> "sa"
        "hy" -> "am"
        "eu", "ca", "gl" -> "es"
        "be" -> "by"
        "bn" -> "bd"
        "ba", "bs" -> "ba"
        "my" -> "mm"
        "cs" -> "cz"
        "da" -> "dk"
        "et" -> "ee"
        "tl" -> "ph"
        "ka" -> "ge"
        "el" -> "gr"
        "gu", "hi", "kn", "ml", "mr", "pa", "ta", "te" -> "in"
        "he" -> "il"
        "ga" -> "ie"
        "ja" -> "jp"
        "kk" -> "kz"
        "km" -> "kh"
        "ko" -> "kr"
        "lo" -> "la"
        "ms" -> "my"
        "ne" -> "np"
        "fa" -> "ir"
        "sr" -> "rs"
        "si" -> "lk"
        "sl" -> "si"
        "sw" -> "ke"
        "sv" -> "se"
        "uk" -> "ua"
        "ur" -> "pk"
        "vi" -> "vn"
        else -> code
    }
    return buildString {
        for (letter in country) {
            append('\uD83C')
            append('\uDDE6' + (letter - 'a'))
        }
    }
}

internal fun MetaPreview.movieLaunch(profileId: Int): StreamLaunch {
    val resume = resolveStreamResumeState(
        WatchProgressRepository.progressForVideo(id, id), null, null, startFromBeginning = false,
    )
    return StreamLaunch(
        profileId = profileId, type = type, videoId = id, parentMetaId = id, parentMetaType = type,
        title = name, logo = logo, poster = poster, background = banner ?: landscapePoster,
        pauseDescription = description, resumePositionMs = resume.positionMs,
        resumeProgressFraction = resume.progressFraction, manualSelection = true,
    )
}

internal fun ContinueWatchingItem.movieLaunch(profileId: Int) = StreamLaunch(
    profileId = profileId, type = parentMetaType, videoId = videoId,
    parentMetaId = parentMetaId, parentMetaType = parentMetaType,
    title = title, logo = logo, poster = poster, background = playbackBackground(),
    pauseDescription = pauseDescription, resumePositionMs = resumePositionMs,
    resumeProgressFraction = resumeProgressFraction, manualSelection = true,
)

@Composable
internal fun MovieAudioPicker(
    movie: StreamLaunch,
    p2pEnabled: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onPlay: (StreamLaunch) -> Unit,
) {
    val token = StreamsRepository.requestToken(movie.type, movie.videoId, manualSelection = true)
    var loading by remember(movie) { mutableStateOf(true) }
    var choices by remember(movie) { mutableStateOf(emptyList<MovieAudioChoice>()) }
    var selected by remember(movie) { mutableStateOf<MovieAudioChoice?>(null) }
    var handedOff by remember(movie) { mutableStateOf(false) }
    val settings = remember(movie) { DebridSettingsRepository.snapshot() }
    suspend fun options(state: StreamsUiState) = withContext(Dispatchers.Default) {
        movieAudioChoices(state.groups.flatMap { it.streams }, settings, p2pEnabled, movie.title)
    }

    DisposableEffect(movie) {
        StreamsRepository.reload(movie.type, movie.videoId, movie.parentMetaId, manualSelection = true)
        onDispose {
            if (!handedOff && StreamsRepository.uiState.value.requestToken == token) StreamsRepository.clear()
        }
    }
    LaunchedEffect(movie, p2pEnabled) {
        StreamsRepository.uiState.collectLatest { state ->
            if (state.requestToken != token) return@collectLatest
            choices = options(state)
            loading = state.isAnyLoading
        }
    }
    LaunchedEffect(selected) {
        val pick = selected ?: return@LaunchedEffect
        // A measured choice is ready now. Only wait for slower add-ons on an estimate.
        val result = if (pick.media?.measured == true) StreamsRepository.uiState.value else withTimeoutOrNull(1500) {
            StreamsRepository.uiState.first { it.requestToken != token || !it.isAnyLoading }
        } ?: StreamsRepository.uiState.value
        if (result.requestToken != token) return@LaunchedEffect onDismiss()
        val latest = if (pick.media?.measured == true) pick else options(result).firstOrNull { it.language == pick.language }
        if (latest != null && StreamsRepository.playRankedSources(token, latest.streams)) {
            handedOff = true
            onPlay(movie.copy(quickPlayLanguage = pick.language))
        } else {
            selected = null
        }
    }
    MovieAudioDialog(
        title = movie.title, choices = choices, loading = loading, preparing = selected != null,
        onSelect = { selected = it }, onDismiss = onDismiss, onDetails = onDetails,
        onManual = { handedOff = true; onPlay(movie) },
    )
}

@Composable
internal fun MovieAudioDialog(
    title: String,
    choices: List<MovieAudioChoice>,
    loading: Boolean,
    preparing: Boolean,
    onSelect: (MovieAudioChoice) -> Unit,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onManual: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    DialogSurface(onDismissRequest = onDismiss, title = title, message = stringResource(Res.string.home_movie_audio)) {
        if (loading || preparing) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tokens.spacing.listGap)) {
                NuvioLoadingIndicator(size = tokens.icons.md)
                Text(stringResource(if (preparing) Res.string.player_loading_preparing else Res.string.streams_finding_streams))
            }
        }
        if (!preparing && choices.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp).weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.listGap),
            ) {
                items(choices, key = { it.language }) { choice ->
                    val media = choice.media
                    val flag = movieLanguageFlag(choice.language)
                    val name = if (choice.language == "es" && media?.castilian == true) "Castellano"
                        else languageLabelForCode(choice.language)
                    DialogOption(
                        text = name,
                        description = choice.qualityLabel,
                        selected = false, role = Role.Button, onClick = { onSelect(choice) },
                        leading = { Text(flag, style = MaterialTheme.typography.titleLarge) },
                    )
                }
            }
        } else if (!loading && !preparing) {
            Text(stringResource(Res.string.home_movie_no_audio))
            DialogButton(text = stringResource(Res.string.home_movie_streams), onClick = onManual)
        }
        DialogButtons {
            if (!preparing) DialogButton(text = stringResource(Res.string.home_view_details), onClick = onDetails)
            DialogButton(text = stringResource(Res.string.action_close), onClick = onDismiss)
        }
    }
}
