package com.techpoint.opentv.ui.player

import com.techpoint.opentv.ui.components.stableFocusRequester
import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.draw.clipToBounds
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.util.Log
import com.techpoint.opentv.core.addons.SubtitleOrder
import com.techpoint.opentv.core.addons.StremioClient
import com.techpoint.opentv.core.jsplugins.JsPluginHost
import com.techpoint.opentv.core.model.SourcePrefs
import com.techpoint.opentv.core.ranking.SourceIntelligence
import com.techpoint.opentv.core.ranking.SourceRanker
import com.techpoint.opentv.service.DeviceMediaCaps
import com.techpoint.opentv.ui.components.OpenTvImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.techpoint.opentv.core.model.Episode
import androidx.compose.ui.text.font.FontStyle
import com.techpoint.opentv.core.model.hasOverview
import com.techpoint.opentv.core.model.displayOverview
import com.techpoint.opentv.core.model.displayTitle
import com.techpoint.opentv.core.model.ExternalSubtitle
import com.techpoint.opentv.core.model.InstalledPlugin
import com.techpoint.opentv.core.model.MediaItem
import com.techpoint.opentv.core.model.PlaybackPrefs
import com.techpoint.opentv.core.model.StreamSource
import com.techpoint.opentv.core.model.WatchProgress
import com.techpoint.opentv.core.local.LocalMediaScanner
import com.techpoint.opentv.player.OpenTvPlayer
import com.techpoint.opentv.service.RustServiceBridge
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.techpoint.opentv.ui.components.EpisodeThumb
import com.techpoint.opentv.ui.components.OpenTvChip
import com.techpoint.opentv.ui.components.OpenTvGlassButton
import com.techpoint.opentv.ui.components.OpenTvPrimaryButton
import com.techpoint.opentv.ui.components.OpenTvRoundIconButton
import com.techpoint.opentv.ui.detail.TvSeasonSelect
import com.techpoint.opentv.ui.components.SourcePickerDialog
import com.techpoint.opentv.ui.theme.LocalOpenTvUi
import com.techpoint.opentv.ui.theme.OpenTvColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun VodPlayerScreen(
    player: OpenTvPlayer,
    stremio: StremioClient,
    jsPlugins: JsPluginHost,
    plugins: List<InstalledPlugin>,
    playbackPrefs: PlaybackPrefs,
    sourcePrefs: SourcePrefs,
    mediaCaps: DeviceMediaCaps,
    isLowMemory: Boolean,
    item: MediaItem,
    episode: Episode?,
    allEpisodes: List<Episode>,
    knownSeasons: List<Int> = emptyList(),
    nextEpisode: Episode?,
    initialSource: StreamSource?,
    offlineUrl: String?,
    rankedSources: List<StreamSource>,
    initialResumeMs: Long,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onSaveProgress: (WatchProgress) -> Unit,
    onPlayEpisode: (Episode) -> Unit,
    onPreloadEpisode: (Episode) -> Unit = {},
    onSubtitleSize: (Float) -> Unit = {},
    onSubtitlePreset: (String) -> Unit = {},
    onSubtitleDelay: (Long) -> Unit = {},
    onToggleNightMode: () -> Unit = {},
    onShowToast: (String) -> Unit = {},
    onBack: () -> Unit,
) {
    val ui = LocalOpenTvUi.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Position ticks every 500 ms: the screen observes a copy without it so only the HUD
    // (which reads [positionMs] itself) recomposes twice a second on the 1 GB Fire TV.
    val state by remember(player) {
        player.state.map { it.copy(positionMs = 0L, bufferedMs = 0L) }.distinctUntilChanged()
    }.collectAsState(initial = player.state.value.copy(positionMs = 0L, bufferedMs = 0L))
    val positionMs by remember(player) {
        player.state.map { it.positionMs }.distinctUntilChanged()
    }.collectAsState(initial = player.state.value.positionMs)
    // Episodes of lazily-loaded seasons cached for this series across drawer opens and episode switches.
    var extraEpisodes by remember(item.id) { mutableStateOf<List<Episode>>(emptyList()) }
    val effectiveNext = remember(nextEpisode, extraEpisodes, episode, allEpisodes) {
        nextEpisode ?: EpisodeFlow.nextEpisodeAfter(allEpisodes + extraEpisodes, episode)
    }
    // Real intro/recap/credits timestamps (AniSkip / IntroDB / TheIntroDB through the core).
    var skipData by remember(item.id, episode?.id) { mutableStateOf<EpisodeFlow.SkipData?>(null) }
    var skippedKinds by remember(episode?.id) { mutableStateOf(emptySet<String>()) }
    val endPhase by remember(player, episode, skipData) {
        player.state.map { s ->
            if (episode == null || !s.firstFrameReady) {
                EpisodeFlow.Phase.PLAYING
            } else {
                val d = s.durationMs / 1000.0
                EpisodeFlow.phaseAt(s.positionMs / 1000.0, d, EpisodeFlow.creditsStartSec(d, skipData), s.ended)
            }
        }.distinctUntilChanged()
    }.collectAsState(initial = EpisodeFlow.Phase.PLAYING)
    val skipPrompt by remember(player, episode, skipData, skippedKinds) {
        player.state.map { s ->
            if (episode == null || !s.firstFrameReady) null
            else EpisodeFlow.skipPromptAt(s.positionMs / 1000.0, s.durationMs / 1000.0, skipData, skippedKinds)
        }.distinctUntilChanged()
    }.collectAsState(initial = null)
    val preloadNextFlag by remember(player, effectiveNext) {
        player.state.map { s ->
            val pct = if (s.durationMs > 180_000L) s.positionMs.toDouble() / s.durationMs.toDouble() else 0.0
            effectiveNext != null &&
                s.durationMs > 180_000L &&
                s.isPlaying &&
                !s.isBuffering &&
                (pct >= 0.85 || (s.durationMs - s.positionMs) in 1_000L..120_000L)
        }.distinctUntilChanged()
    }.collectAsState(initial = false)

    LaunchedEffect(playbackPrefs.nightMode) {
        player.setNightMode(playbackPrefs.nightMode)
    }
    LaunchedEffect(playbackPrefs.subtitleStyle.delayMs) {
        player.setSubtitleDelayMs(playbackPrefs.subtitleStyle.delayMs)
    }

    var controlsVisible by remember { mutableStateOf(true) }
    // "+15 s" / "-10 s" feedback; quick repeated presses add up.
    var seekBubble by remember { mutableStateOf<SeekBubble?>(null) }
    fun seekWithBubble(deltaMs: Long) {
        player.seekBy(deltaMs)
        val dir = if (deltaMs >= 0) 1 else -1
        val sec = (kotlin.math.abs(deltaMs) / 1000L).toInt()
        val cur = seekBubble
        seekBubble = SeekBubble(dir, if (cur != null && cur.dir == dir) cur.totalSec + sec else sec, (cur?.id ?: 0) + 1)
    }
    LaunchedEffect(seekBubble?.id) {
        if (seekBubble != null) {
            delay(750L)
            seekBubble = null
        }
    }
    var controlsLocked by remember { mutableStateOf(false) }
    var lastInteractionAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showTracksSheet by remember { mutableStateOf(false) }
    /** Video screen fit mode: "fit" = Original (default, no stretching), "zoom" = Llenar, "fill" = Estirar. */
    var aspectMode by remember { mutableStateOf("fit") }
    var showSourcesSheet by remember { mutableStateOf(false) }
    var showEpisodesSheet by remember { mutableStateOf(false) }
    var epDrawerSeason by remember(episode?.season) { mutableIntStateOf(episode?.season ?: 1) }
    var externalSubs by remember { mutableStateOf<List<ExternalSubtitle>>(emptyList()) }
    var searchingMoreSubs by remember { mutableStateOf(false) }
    var translatingSub by remember { mutableStateOf(false) }
    // External subtitle currently attached (so the panel can mark it as the current choice).
    var activeExternalSubId by remember(episode?.id, initialSource?.id) { mutableStateOf<String?>(null) }
    // Embedded tracks are the absolute priority until the viewer chooses something by hand.
    var subtitlesManuallyChosen by remember(item.id, episode?.id) { mutableStateOf(false) }
    // Track set for which the embedded Spanish/English track was already auto-enabled.
    var autoTextSignature by remember(item.id, episode?.id) { mutableStateOf("") }
    var autoTextDone by remember(item.id, episode?.id, initialSource?.id) { mutableStateOf(false) }
    // Phone "Audio y subtítulos" button: focus returns to it when the panel was opened by keyboard/D-pad.
    val tracksButtonFocus = remember { FocusRequester() }
    var tracksButtonFocused by remember { mutableStateOf(false) }
    var tracksOpenedFromButton by remember { mutableStateOf(false) }


    val localSubLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = LocalMediaScanner.resolveDisplayName(ctx, uri)
        val id = "local_sub_${System.currentTimeMillis()}"
        val entry = ExternalSubtitle(id = id, url = uri.toString(), lang = "es", label = name, source = SubtitleOrder.SOURCE_LOCAL)
        externalSubs = listOf(entry) + externalSubs
        activeExternalSubId = id
        player.attachExternalSubtitle(uri.toString(), "es", name)
    }

    fun searchMoreSubtitles() {
        if (searchingMoreSubs) return
        searchingMoreSubs = true
        scope.launch {
            try {
                val rawId = item.id.removePrefix("stremio:")
                val imdbId = rawId.substringBefore(':').takeIf { it.startsWith("tt") }.orEmpty()
                val res = RustServiceBridge.callRpc(
                    "subtitleCat",
                    buildJsonObject {
                        put("imdbId", imdbId)
                        put("kind", if (item.type == "movie") "movie" else "series")
                        put("title", item.title)
                        put("year", item.year)
                        put("season", episode?.season ?: 0)
                        put("episode", episode?.number ?: 0)
                    },
                )
                val found = (res["subtitles"] as? JsonArray).orEmpty().mapIndexedNotNull { idx, el ->
                    val o = el as? JsonObject ?: return@mapIndexedNotNull null
                    val u = (o["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                    val lang = (o["lang"] as? JsonPrimitive)?.contentOrNull ?: "es"
                    val label = when {
                        lang.startsWith("es", ignoreCase = true) -> "Español"
                        lang.startsWith("en", ignoreCase = true) -> "Inglés"
                        else -> lang.uppercase()
                    }
                    ExternalSubtitle(
                        id = "scat_${idx}_$u",
                        url = u,
                        lang = lang,
                        label = "$label #${idx + 1}",
                        source = SubtitleOrder.SOURCE_SUBTITLECAT,
                    )
                }
                // SubtitleCat is always listed last (after OpenSubtitles and SubDL).
                externalSubs = SubtitleOrder.merge(externalSubs, found)
            } finally {
                searchingMoreSubs = false
            }
        }
    }

    fun translateSubtitleToSpanish() {
        if (translatingSub) return
        val translatable = externalSubs.filterNot { it.id.startsWith("tr_") }
        val active = translatable.firstOrNull { it.id == activeExternalSubId }
        fun isSpanish(s: ExternalSubtitle): Boolean {
            val l = s.lang.lowercase()
            return l.startsWith("es") || l.startsWith("spa") || l == "spl" || l == "ea" ||
                s.label.contains("español", ignoreCase = true) || s.label.contains("latino", ignoreCase = true)
        }
        fun isEnglish(s: ExternalSubtitle): Boolean {
            val l = s.lang.lowercase()
            return l.startsWith("en") || l.startsWith("eng") ||
                s.label.contains("inglés", ignoreCase = true) || s.label.contains("english", ignoreCase = true)
        }
        val candidate = (if (active != null && !isSpanish(active)) active else null)
            ?: translatable.firstOrNull(::isEnglish)
            ?: translatable.firstOrNull { !isSpanish(it) }
            ?: active
            ?: translatable.firstOrNull()
            ?: return

        val trId = "tr_${candidate.id}"
        externalSubs.firstOrNull { it.id == trId }?.let { existing ->
            activeExternalSubId = existing.id
            player.attachExternalSubtitle(existing.url, existing.lang, existing.label)
            return
        }

        translatingSub = true
        scope.launch {
            try {
                val payload = if (candidate.url.startsWith("content://", ignoreCase = true)) {
                    val localText = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openInputStream(android.net.Uri.parse(candidate.url))
                                ?.bufferedReader()
                                ?.use { it.readText() }
                        }.getOrNull().orEmpty()
                    }
                    buildJsonObject {
                        put("text", localText)
                        put("target", "es")
                    }
                } else {
                    buildJsonObject {
                        put("url", candidate.url)
                        put("target", "es")
                    }
                }
                val res = RustServiceBridge.callRpc("translateSubtitle", payload)
                val trUrl = (res["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                if (trUrl != null) {
                    val entry = ExternalSubtitle(
                        id = trId,
                        url = trUrl,
                        lang = "es",
                        label = "Español (Traducido)",
                        source = "Traductor · ${candidate.label}",
                    )
                    externalSubs = listOf(entry) + externalSubs.filterNot { it.id == trId }
                    activeExternalSubId = trId
                    player.attachExternalSubtitle(trUrl, "es", entry.label)
                }
            } finally {
                translatingSub = false
            }
        }
    }

    var activePlayedSource by remember(episode?.id, initialSource?.id) { mutableStateOf(initialSource) }
    val titleCategory = remember(item.id, item.type, item.year) { SourceIntelligence.classifyTitle(item) }

    LaunchedEffect(preloadNextFlag, effectiveNext?.id) {
        val next = effectiveNext ?: return@LaunchedEffect
        if (!preloadNextFlag || item.id.startsWith("local:")) return@LaunchedEffect
        onPreloadEpisode(next)
        // Silent E+1 pre-resolution using ONLY the winning provider so Auto-Next starts in <1 s
        // without disturbing playback or RAM on 1 GB Fire TV.
        val nextKey = SourceIntelligence.cacheKey(item.id, next.season, next.number)
        if (!SourceIntelligence.getCachedSources(nextKey).isNullOrEmpty()) return@LaunchedEffect
        val winnerId = activePlayedSource?.addonId.orEmpty()
        val winnerPlugin = plugins.firstOrNull { !it.disabled && it.id == winnerId }
        val found = runCatching {
            when {
                winnerPlugin != null && winnerPlugin.kind == "kino-js" ->
                    withTimeoutOrNull(18_000L) {
                        jsPlugins.fetchStreamsForSubset(item, next.season, next.number, listOf(winnerPlugin), plugins)
                    }.orEmpty()
                winnerPlugin != null && winnerPlugin.hasStream ->
                    withTimeoutOrNull(12_000L) {
                        stremio.fetchStreams(item, next, listOf(winnerPlugin))
                    }.orEmpty()
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
        if (found.isNotEmpty()) {
            val rankedNext = withContext(Dispatchers.Default) {
                SourceRanker.rank(
                    found,
                    SourceRanker.forTitle(sourcePrefs, item),
                    mediaCaps,
                    isEpisode = true,
                    isLowMemory = isLowMemory,
                    runtimeMin = SourceRanker.runtimeMinutesOf(item, next),
                    category = titleCategory,
                )
            }
            if (rankedNext.isNotEmpty()) {
                SourceIntelligence.putCachedSources(nextKey, rankedNext)
                Log.i(PLAY_TAG, "E+1 pre-resolved (${winnerPlugin?.name}): ${rankedNext.size} fuentes listas")
            }
        }
    }

    LaunchedEffect(item.id, episode?.id, nextEpisode?.id) {
        val cur = episode ?: return@LaunchedEffect
        if (nextEpisode != null || item.id.startsWith("local:")) return@LaunchedEffect
        val same = stremio.loadSeasonEpisodes(item, cur.season)
        val following = if (EpisodeFlow.nextEpisodeAfter(allEpisodes + same, cur) == null) {
            stremio.loadSeasonEpisodes(item, cur.season + 1)
        } else emptyList()
        extraEpisodes = same + following
    }

    // Online timestamps once the duration is known (AniSkip filters by episode length).
    val durationKnown = state.durationMs > 0L
    LaunchedEffect(item.id, episode?.id, durationKnown) {
        val cur = episode ?: return@LaunchedEffect
        if (!durationKnown || item.id.startsWith("local:")) return@LaunchedEffect
        skipData = EpisodeFlow.fetch(item.id, cur, player.state.value.durationMs / 1000.0, item.isAnime || item.type == "anime")
    }

    fun skipCurrentSegment(prompt: EpisodeFlow.SkipPrompt) {
        skippedKinds = skippedKinds + prompt.kind
        val target = prompt.target
        if (target != null) player.seekTo((target * 1000).toLong()) else player.seekBy(EpisodeFlow.HEURISTIC_INTRO_JUMP_MS)
    }

    // Mobile vertical swipe gesture HUD (brightness left / volume right)
    var gestureHudLabel by remember { mutableStateOf<String?>(null) }
    var gestureIsBrightness by remember { mutableStateOf(false) }
    var currentBrightness by remember { mutableFloatStateOf(-1f) }

    // Auto-next countdown on the "Siguiente episodio" card; Back ("seguir viendo") cancels it.
    var nextCountdownSec by remember(episode?.id) { mutableIntStateOf(0) }
    var nextCancelled by remember(episode?.id) { mutableStateOf(false) }

    val rootFocus = remember { FocusRequester() }
    val endFocus = remember { FocusRequester() }
    val episodesFocus = remember { FocusRequester() }
    val errorFocus = remember { FocusRequester() }
    // Sources found by the in-player search (or handed over by Detail / the picker).
    var sessionRanked by remember(episode?.id, initialSource?.id) { mutableStateOf(rankedSources) }
    var hasMoreWaves by remember(episode?.id, initialSource?.id) { mutableStateOf(true) }
    var pickerSearching by remember(episode?.id, initialSource?.id) { mutableStateOf(false) }
    var pickerSearchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var playSuccessRecordedFor by remember(episode?.id, initialSource?.id) { mutableStateOf("") }
    val activeProviders = remember(plugins) {
        plugins.filter { !it.disabled && (it.hasStream || it.kind == "kino-js") }
            .map { it.id to it.name }
    }
    val reached30s = state.positionMs >= 30_000L
    LaunchedEffect(activePlayedSource?.id, reached30s) {
        val src = activePlayedSource ?: return@LaunchedEffect
        if (reached30s && playSuccessRecordedFor != src.id) {
            playSuccessRecordedFor = src.id
            SourceIntelligence.recordPlayOutcome(src.addonId, titleCategory, true)
        }
    }
    // In-player source search: neutral status line and the "nothing found" error.
    var searchStatus by remember(episode?.id, initialSource?.id) { mutableStateOf<String?>(null) }
    var searchError by remember(episode?.id, initialSource?.id) { mutableStateOf("") }
    val errorText = searchError.ifBlank { state.errorMessage }
    val hasError = errorText.isNotBlank()
    // Black loading screen until the first frame of the chosen source (BACK cancels it).
    val loadingScreen = !hasError && (searchStatus != null || !state.firstFrameReady)
    // While any overlay is open the root must let D-pad keys through so focus can move inside it.
    // Credits: next-episode card (never focused, OK = next). End: full-screen end screen.
    val showNextCard = endPhase == EpisodeFlow.Phase.CREDITS && effectiveNext != null && !nextCancelled &&
        !hasError && !loadingScreen && !isInPipMode
    val showEndScreen = endPhase == EpisodeFlow.Phase.ENDED && !hasError && !loadingScreen && !isInPipMode
    val overlayOpen = showTracksSheet || showSourcesSheet || showEpisodesSheet || hasError || showEndScreen
    // DisposableEffect(Unit) outlives auto-next route swaps: always read the latest item/episode.
    val currentItem by rememberUpdatedState(item)
    val currentEpisode by rememberUpdatedState(episode)
    // Saved with each progress entry so "Seguir viendo" can offer the next episode.
    val currentNext by rememberUpdatedState(effectiveNext)

    fun touchControls() {
        controlsVisible = true
        lastInteractionAt = System.currentTimeMillis()
    }

    fun startChosen(src: StreamSource, ranked: List<StreamSource>, resumeMs: Long) {
        activePlayedSource = src
        searchError = ""
        activeExternalSubId = null
        if (src.subtitles.isNotEmpty()) {
            val bundled = src.subtitles.mapIndexed { idx, s ->
                ExternalSubtitle(
                    id = "src_${src.addonId}_$idx",
                    url = s.url,
                    lang = s.lang.ifBlank { "es" },
                    label = s.label.ifBlank {
                        when {
                            s.lang.startsWith("es", ignoreCase = true) -> "Español"
                            s.lang.startsWith("en", ignoreCase = true) -> "Inglés"
                            else -> s.lang.ifBlank { "Subtítulo" }
                        }
                    },
                    source = src.addonName.ifBlank { "Fuente" },
                )
            }
            externalSubs = SubtitleOrder.merge(bundled, externalSubs)
        }
        player.playSource(
            source = src,
            rankedSources = ranked,
            resumeMs = resumeMs,
            season = episode?.season ?: 0,
            episode = episode?.number ?: 0,
            runtimeMin = episode?.runtimeMin ?: 0,
        )
    }

    // Start playback (offline download, chosen stream or in-player source search) + subtitles
    val subtitleRelease = initialSource?.filename?.trim().orEmpty()
        .ifBlank { initialSource?.title.orEmpty() }
        .takeIf { SubtitleOrder.looksLikeRelease(it) }
        .orEmpty()
    LaunchedEffect(initialSource?.id, offlineUrl, episode?.id) {
        if (!offlineUrl.isNullOrBlank()) {
            player.playOffline(offlineUrl, item.title, resumeMs = initialResumeMs)
            return@LaunchedEffect
        }
        // External subtitles, merged as each source answers. Embedded tracks stay first
        // (they come from `state.textTracks`); online files are ranked by release name.
        externalSubs = emptyList()
        launch {
            externalSubs = SubtitleOrder.merge(
                externalSubs,
                stremio.fetchSubtitles(item, episode, plugins),
                subtitleRelease,
                state.videoFrameRate,
            )
        }
        launch {
            externalSubs = SubtitleOrder.merge(
                externalSubs,
                stremio.fetchTsdb(item, episode, subtitleRelease),
                subtitleRelease,
                state.videoFrameRate,
            )
        }
        if (initialSource != null) {
            startChosen(initialSource, rankedSources, initialResumeMs)
            return@LaunchedEffect
        }
        // Detail already holds a complete, fresh list: pick right away.
        if (rankedSources.isNotEmpty()) {
            val best = rankedSources.first()
            Log.i(PLAY_TAG, "auto-pick (cached list): ${best.addonName} · ${best.title.take(80)} direct=${best.isDirect}")
            startChosen(best, rankedSources, initialResumeMs)
            return@LaunchedEffect
        }
        searchPlayerSources(
            item = item,
            episode = episode,
            stremio = stremio,
            jsPlugins = jsPlugins,
            plugins = plugins,
            sourcePrefs = sourcePrefs,
            mediaCaps = mediaCaps,
            isLowMemory = isLowMemory,
            onStatus = { status -> searchStatus = status },
            onRanked = { ranked, picked ->
                sessionRanked = ranked
                if (picked != null) {
                    searchStatus = null
                    startChosen(picked, ranked, initialResumeMs)
                } else {
                    player.extendFallbacks(ranked)
                }
            },
            onNothing = { why ->
                searchStatus = null
                searchError = why
            },
        )
    }

    // The track list may arrive after the subtitle search: re-rank with the real FPS.
    LaunchedEffect(state.videoFrameRate, subtitleRelease) {
        if (state.videoFrameRate <= 0.0 || externalSubs.isEmpty()) return@LaunchedEffect
        externalSubs = SubtitleOrder.order(
            externalSubs,
            subtitleRelease,
            videoFps = state.videoFrameRate,
        )
    }

    // Embedded tracks from the file are the absolute priority: turn on the Spanish one
    // (or English when there is no Spanish) as soon as Media3 reports the tracks. The
    // viewer can still choose "Desactivados" or another track; that manual choice wins.
    LaunchedEffect(state.textTracks, activeExternalSubId, subtitlesManuallyChosen) {
        if (autoTextDone || subtitlesManuallyChosen || activeExternalSubId != null || state.textTracks.isEmpty()) {
            return@LaunchedEffect
        }
        // Only auto-enable text when the file has no selected track yet. Files from
        // torrents often carry two tracks with the same language name: picking "the
        // first unselected Spanish track" would keep alternating between them (the
        // other one is always unselected), which made the subtitles flicker.
        if (state.textTracks.any { it.selected }) {
            autoTextDone = true
            return@LaunchedEffect
        }
        // One attempt per track set: if Media3 does not reflect the selection, do not
        // retry forever (that also made the cues blink).
        val signature = state.textTracks.joinToString("|") { "${it.groupIndex}:${it.trackIndex}" }
        if (autoTextSignature == signature) return@LaunchedEffect
        val chosen = state.textTracks.firstOrNull {
            SubtitleOrder.isSpanish(it.language, it.label)
        } ?: state.textTracks.firstOrNull {
            SubtitleOrder.isEnglish(it.language, it.label)
        }
        autoTextDone = true
        if (chosen != null) {
            autoTextSignature = signature
            player.selectTextTrack(chosen)
        }
    }

    // Bundled subtitles delivered by the source itself (Xuper's synced tracks) are the
    // next best thing after embedded ones: attach the Spanish one automatically.
    LaunchedEffect(externalSubs, state.textTracks, subtitlesManuallyChosen) {
        if (subtitlesManuallyChosen || activeExternalSubId != null || state.textTracks.isNotEmpty()) {
            return@LaunchedEffect
        }
        val bundled = externalSubs.firstOrNull {
            it.id.startsWith("src_") && (SubtitleOrder.isSpanish(it.lang, it.label) || SubtitleOrder.isEnglish(it.lang, it.label))
        } ?: return@LaunchedEffect
        activeExternalSubId = bundled.id
        player.attachExternalSubtitle(bundled.url, bundled.lang, bundled.label)
    }

    // Periodically persist watch progress
    LaunchedEffect(item.id, episode?.id) {
        while (true) {
            delay(8_000L)
            val s = player.state.value
            if (s.durationMs > 30_000L && s.positionMs > 5_000L) {
                onSaveProgress(
                    WatchProgress(
                        itemId = currentItem.id,
                        type = currentItem.type,
                        title = currentItem.title,
                        poster = currentItem.poster,
                        backdrop = currentItem.backdrop,
                        season = currentEpisode?.season ?: 0,
                        episode = currentEpisode?.number ?: 0,
                        episodeTitle = currentEpisode?.title.orEmpty(),
                        positionMs = s.positionMs,
                        durationMs = s.durationMs,
                        nextSeason = currentNext?.season ?: 0,
                        nextEpisode = currentNext?.number ?: 0,
                        nextEpisodeTitle = currentNext?.title.orEmpty(),
                    ),
                )
            }
        }
    }

    // Auto-next: short countdown while the button is up at REAL credits (paused = it waits). Without
    // real credits data there is no countdown, so the ending is never cut; auto-next then happens
    // at the real end of the video.
    LaunchedEffect(showNextCard, playbackPrefs.autoNextEpisode) {
        nextCountdownSec = 0
        val target = effectiveNext
        if (!showNextCard || !playbackPrefs.autoNextEpisode || target == null) return@LaunchedEffect
        val s0 = player.state.value
        if (!EpisodeFlow.hasRealCredits(s0.durationMs / 1000.0, skipData)) return@LaunchedEffect
        var left = EpisodeFlow.autoNextCountdown((s0.durationMs - s0.positionMs) / 1000.0)
        while (left > 0) {
            nextCountdownSec = left
            delay(1_000L)
            if (player.state.value.isPlaying) left--
        }
        nextCountdownSec = 0
        onPlayEpisode(target)
    }

    // Reaching the end with auto-next on (and not dismissed) goes straight to the next episode;
    // otherwise the end screen stays over the last frame (never a silent exit).
    LaunchedEffect(endPhase == EpisodeFlow.Phase.ENDED) {
        val target = effectiveNext
        if (endPhase == EpisodeFlow.Phase.ENDED && target != null && playbackPrefs.autoNextEpisode && !nextCancelled) {
            onPlayEpisode(target)
        }
    }

    // "Omitir intro automáticamente" (off by default): only with exact timestamps.
    LaunchedEffect(skipPrompt, playbackPrefs.autoSkipIntro) {
        val p = skipPrompt ?: return@LaunchedEffect
        if (playbackPrefs.autoSkipIntro && p.kind == "intro" && p.target != null) skipCurrentSegment(p)
    }

    // Clear mobile gesture HUD after 1s
    LaunchedEffect(gestureHudLabel) {
        if (gestureHudLabel != null) {
            delay(1_000L)
            gestureHudLabel = null
        }
    }

    // Auto-hide HUD after 4.5s
    LaunchedEffect(controlsVisible, lastInteractionAt, state.isPlaying, showTracksSheet, showSourcesSheet, showEpisodesSheet) {
        if (!controlsVisible || !state.isPlaying || showTracksSheet || showSourcesSheet || showEpisodesSheet) return@LaunchedEffect
        delay(4500L)
        if (System.currentTimeMillis() - lastInteractionAt >= 4300L) {
            controlsVisible = false
        }
    }

    LaunchedEffect(showTracksSheet, showEpisodesSheet, showSourcesSheet, hasError, showEndScreen) {
        delay(60L) // let the overlay compose before requesting focus
        runCatching {
            when {
                showEndScreen -> endFocus.requestFocus()
                showTracksSheet -> Unit // the panel focuses its current choice itself
                showEpisodesSheet -> episodesFocus.requestFocus()
                showSourcesSheet -> Unit // dialog window owns focus
                hasError -> errorFocus.requestFocus()
                tracksOpenedFromButton && controlsVisible && !ui.isTv -> {
                    tracksOpenedFromButton = false
                    tracksButtonFocus.requestFocus()
                }
                else -> rootFocus.requestFocus()
            }
        }
    }

    DisposableEffect(Unit) {
        runCatching { rootFocus.requestFocus() }
        onDispose {
            // Restore system brightness override if changed by gesture
            (ctx as? Activity)?.window?.let { w ->
                if (currentBrightness >= 0f) {
                    val lp = w.attributes
                    lp.screenBrightness = -1f
                    w.attributes = lp
                }
            }
            val s = player.state.value
            if (s.durationMs > 30_000L && s.positionMs > 5_000L) {
                onSaveProgress(
                    WatchProgress(
                        itemId = currentItem.id,
                        type = currentItem.type,
                        title = currentItem.title,
                        poster = currentItem.poster,
                        backdrop = currentItem.backdrop,
                        season = currentEpisode?.season ?: 0,
                        episode = currentEpisode?.number ?: 0,
                        episodeTitle = currentEpisode?.title.orEmpty(),
                        positionMs = s.positionMs,
                        durationMs = s.durationMs,
                        nextSeason = currentNext?.season ?: 0,
                        nextEpisode = currentNext?.number ?: 0,
                        nextEpisodeTitle = currentNext?.title.orEmpty(),
                    ),
                )
            }
            player.attachSurface(null)
            player.stop()
        }
    }

    // v1 TV: first Back hides the HUD and asks again; a second Back within 2.5 s leaves.
    var lastBackAt by remember { mutableLongStateOf(0L) }
    var exitHintVisible by remember { mutableStateOf(false) }
    LaunchedEffect(lastBackAt) {
        if (lastBackAt > 0L) {
            exitHintVisible = true
            delay(2_500L)
            exitHintVisible = false
        }
    }
    BackHandler {
        val now = System.currentTimeMillis()
        when {
            controlsLocked -> controlsLocked = false
            showTracksSheet -> showTracksSheet = false
            showSourcesSheet -> showSourcesSheet = false
            showEpisodesSheet -> showEpisodesSheet = false
            loadingScreen -> onBack()
            // End screen: Back = Salir. Credits card: Back hides it and keeps watching.
            showEndScreen -> onBack()
            showNextCard -> nextCancelled = true
            // Hiding the player HUD does NOT count toward the 2-press exit confirmation.
            controlsVisible && !hasError -> {
                controlsVisible = false
            }
            ui.isTv && now - lastBackAt > 2_500L && !hasError -> {
                lastBackAt = now
            }
            else -> onBack()
        }
    }

    val titleHeader = remember(item.title, episode) {
        if (episode != null) "${item.title} · T${episode.season} E${episode.number} · ${episode.title}"
        else item.title
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown || overlayOpen) return@onKeyEvent false
                if (loadingScreen) return@onKeyEvent ev.key != Key.Back
                when (ev.key) {
                    Key.MediaPlay -> { touchControls(); player.resume(); true }
                    Key.MediaPause -> { touchControls(); player.pause(); true }
                    Key.DirectionCenter, Key.Enter, Key.Spacebar, Key.MediaPlayPause -> {
                        val prompt = skipPrompt
                        val next = effectiveNext
                        if (ui.isTv && prompt != null && !controlsVisible && ev.key != Key.MediaPlayPause) {
                            skipCurrentSegment(prompt)
                        } else if (ui.isTv && showNextCard && next != null && ev.key != Key.MediaPlayPause) {
                            onPlayEpisode(next)
                        } else {
                            touchControls()
                            player.togglePlayPause()
                        }
                        true
                    }
                    Key.DirectionRight, Key.MediaFastForward -> {
                        touchControls()
                        seekWithBubble(15_000L)
                        true
                    }
                    Key.DirectionLeft, Key.MediaRewind -> {
                        touchControls()
                        seekWithBubble(-15_000L)
                        true
                    }
                    Key.DirectionDown -> {
                        if (!controlsVisible) touchControls() else showTracksSheet = true
                        true
                    }
                    Key.DirectionUp -> {
                        if (!controlsVisible) touchControls()
                        else if (allEpisodes.isNotEmpty()) showEpisodesSheet = true
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(controlsLocked) {
                detectTapGestures(
                    onTap = {
                        if (controlsLocked) {
                            touchControls()
                        } else if (controlsVisible) {
                            controlsVisible = false
                        } else {
                            touchControls()
                        }
                    },
                    onDoubleTap = { offset ->
                        if (controlsLocked) return@detectTapGestures
                        touchControls()
                        if (offset.x < size.width * 0.4f) seekWithBubble(-10_000L)
                        else if (offset.x > size.width * 0.6f) seekWithBubble(10_000L)
                        else player.togglePlayPause()
                    },
                )
            }
            .pointerInput(ui.isTv, controlsLocked) {
                if (ui.isTv || controlsLocked) return@pointerInput
                var startX = 0f
                detectVerticalDragGestures(
                    onDragStart = { pos -> startX = pos.x },
                    onVerticalDrag = { _, dragAmount ->
                        val deltaFrac = -dragAmount / (size.height.coerceAtLeast(1) * 0.7f)
                        if (startX < size.width * 0.5f) {
                            // Left half: screen brightness
                            val act = ctx as? Activity ?: return@detectVerticalDragGestures
                            val lp = act.window.attributes
                            val base = if (currentBrightness >= 0f) currentBrightness
                            else if (lp.screenBrightness >= 0f) lp.screenBrightness else 0.5f
                            val next = (base + deltaFrac).coerceIn(0.05f, 1.0f)
                            currentBrightness = next
                            lp.screenBrightness = next
                            act.window.attributes = lp
                            gestureIsBrightness = true
                            gestureHudLabel = "${(next * 100).roundToInt()}%"
                        } else {
                            // Right half: system media volume
                            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                                ?: return@detectVerticalDragGestures
                            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                            val step = when {
                                deltaFrac > 0.04f -> 1
                                deltaFrac < -0.04f -> -1
                                else -> 0
                            }
                            if (step != 0) {
                                val nextVol = (curVol + step).coerceIn(0, maxVol)
                                am.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                gestureIsBrightness = false
                                gestureHudLabel = "${((nextVol * 100f) / maxVol).roundToInt()}%"
                            }
                        }
                    },
                )
            },
    ) {
        // Hardware-composited SurfaceView sized with exact video aspect ratio:
        // preserves HDR10/Dolby Vision + zero GPU copy, and respects natural video aspect ratio
        // by default ("fit" = Original) instead of stretching to 16:9.
        val videoRatio = if (state.videoWidth > 0 && state.videoHeight > 0) {
            state.videoWidth.toFloat() / state.videoHeight.toFloat()
        } else {
            0f
        }
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().clipToBounds(),
        ) {
            val cw = maxWidth
            val ch = maxHeight
            val containerRatio = if (ch.value > 0f) cw.value / ch.value else (16f / 9f)
            val surfaceModifier = when {
                aspectMode == "fill" || videoRatio <= 0.01f -> Modifier.fillMaxSize()
                aspectMode == "zoom" -> {
                    if (videoRatio > containerRatio) {
                        Modifier.width(ch * videoRatio).height(ch)
                    } else {
                        Modifier.width(cw).height(cw / videoRatio)
                    }
                }
                else -> { // "fit" (Original)
                    if (videoRatio > containerRatio) {
                        Modifier.width(cw).height(cw / videoRatio)
                    } else {
                        Modifier.width(ch * videoRatio).height(ch)
                    }
                }
            }
            AndroidView(
                factory = { c ->
                    SurfaceView(c).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        keepScreenOn = true
                        player.attachSurface(this)
                    }
                },
                modifier = surfaceModifier,
            )
        }

        // Custom styled OpenTV subtitle overlay
        if (state.subtitleCues.isNotEmpty() && !isInPipMode) {
            val style = playbackPrefs.subtitleStyle
            Box(
                contentAlignment = Alignment.BottomCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp, vertical = if (controlsVisible) 118.dp else 36.dp),
            ) {
                SubtitleText(text = state.subtitleCues.joinToString("\n"), style = style)
            }
        }

        seekBubble?.let { b ->
            Box(
                contentAlignment = if (b.dir > 0) Alignment.CenterEnd else Alignment.CenterStart,
                modifier = Modifier.fillMaxSize().padding(horizontal = 72.dp),
            ) {
                Text(
                    text = if (b.dir > 0) "+${b.totalSec} s  »" else "«  −${b.totalSec} s",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x8C000000))
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }

        // Bitmap subtitles (PGS / VobSub): drawn at the cue's fractional position.
        if (state.subtitleBitmaps.isNotEmpty() && !isInPipMode) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                state.subtitleBitmaps.forEach { cue ->
                    val img = remember(cue.bitmap) { cue.bitmap.asImageBitmap() }
                    Image(
                        bitmap = img,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .offset(x = maxWidth * cue.x.coerceIn(0f, 1f), y = maxHeight * cue.y.coerceIn(0f, 1f))
                            .size(width = maxWidth * cue.width.coerceIn(0.05f, 1f), height = maxHeight * cue.height.coerceIn(0.02f, 1f)),
                    )
                }
            }
        }

        // Mobile gesture brightness/volume indicator pill
        if (gestureHudLabel != null && !isInPipMode) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 64.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xCC0E0E11))
                    .border(1.dp, OpenTvColors.GlassBorderStrong, RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = if (gestureIsBrightness) Icons.Rounded.Brightness6 else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = ui.accent.color,
                    modifier = Modifier.size(18.dp),
                )
                Text(gestureHudLabel.orEmpty(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }

        // Buffering / Torrent status pill
        if (loadingScreen && !isInPipMode) {
            PlayerLoadingScreen(
                item = item,
                episode = episode,
                status = searchStatus ?: state.statusBanner.ifBlank { "Cargando video…" },
                onBack = onBack,
            )
        } else if (state.isBuffering && !isInPipMode) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.align(Alignment.Center),
            ) {
                CircularProgressIndicator(color = ui.accent.color, strokeWidth = 3.dp)
                if (state.statusBanner.isNotBlank()) {
                    Text(
                        text = state.statusBanner,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xC00E0E11))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Error overlay with quick "Elegir otra fuente" CTA
        if (hasError && !isInPipMode) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xE60E0E11))
                    .border(1.dp, OpenTvColors.GlassBorderStrong, RoundedCornerShape(16.dp))
                    .padding(22.dp),
            ) {
                Text(errorText, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (sessionRanked.isNotEmpty()) {
                        OpenTvPrimaryButton(
                            text = "Elegir otra fuente",
                            icon = Icons.Rounded.SwapHoriz,
                            onClick = { showSourcesSheet = true },
                            modifier = Modifier.focusRequester(errorFocus),
                        )
                        OpenTvGlassButton(text = "Volver", onClick = onBack)
                    } else {
                        OpenTvGlassButton(text = "Volver", onClick = onBack, modifier = Modifier.focusRequester(errorFocus))
                    }
                }
            }
        }

        // "Omitir intro" / "Omitir resumen": only with real timestamps
        val prompt = skipPrompt
        if (prompt != null && !isInPipMode && !showNextCard && !showEndScreen && !loadingScreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 24.dp, bottom = if (controlsVisible) 128.dp else 32.dp),
            ) {
                OpenTvPrimaryButton(
                    text = prompt.label,
                    icon = Icons.Rounded.SkipNext,
                    onClick = { skipCurrentSegment(prompt) },
                )
            }
        }

        // "Siguiente episodio" during the credits: one button like "Omitir intro" (OK plays it,
        // Back hides it and keeps watching; auto-next still counts down in the background).
        val nextForCard = effectiveNext
        if (showNextCard && nextForCard != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 24.dp, bottom = if (controlsVisible) 128.dp else 32.dp),
            ) {
                OpenTvPrimaryButton(
                    text = "Siguiente episodio",
                    icon = Icons.Rounded.SkipNext,
                    onClick = { onPlayEpisode(nextForCard) },
                )
            }
        }

        // End screen over the last frame (next / exit / watch again)
        if (showEndScreen) {
            EndOfEpisodeOverlay(
                title = item.title,
                current = episode,
                next = effectiveNext,
                actions = EpisodeFlow.endActions(effectiveNext != null),
                firstFocus = endFocus,
                fallbackThumb = item.backdrop.ifBlank { item.poster },
                onAction = { a ->
                    when (a) {
                        EpisodeFlow.EndAction.NEXT -> effectiveNext?.let(onPlayEpisode)
                        EpisodeFlow.EndAction.EXIT -> onBack()
                        EpisodeFlow.EndAction.REPLAY -> {
                            nextCancelled = false
                            skippedKinds = emptySet()
                            player.seekTo(0L)
                            player.resume()
                            runCatching { rootFocus.requestFocus() }
                        }
                    }
                },
            )
        }

        // Locked touchscreen unlock pill
        if (controlsLocked && controlsVisible && !isInPipMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 32.dp),
            ) {
                OpenTvPrimaryButton(
                    text = "Desbloquear controles",
                    icon = Icons.Rounded.LockOpen,
                    onClick = { controlsLocked = false; touchControls() },
                )
            }
        }

        // Netflix-style OpenTV Desktop HUD overlay
        AnimatedVisibility(
            visible = controlsVisible && !controlsLocked && !isInPipMode && !loadingScreen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
          if (ui.isTv) {
            val tvTitle = if (episode != null) "${currentItem.title} · T${episode.season} E${episode.number}" else currentItem.title
            TvPlayerHud(
                title = tvTitle,
                subtitle = episode?.title.orEmpty(),
                positionMs = positionMs,
                durationMs = state.durationMs,
                isPlaying = state.isPlaying,
                hasEpisodes = allEpisodes.isNotEmpty(),
                modifier = Modifier.fillMaxSize(),
            )
          } else {
            Box(Modifier.fillMaxSize()) {
                // Top gradient bar
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    if (!ui.isTv) {
                        OpenTvRoundIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Volver",
                            size = 40.dp,
                            onClick = onBack,
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = titleHeader,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!ui.isTv) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OpenTvRoundIconButton(
                                icon = Icons.Rounded.Lock,
                                contentDescription = "Bloquear controles",
                                size = 40.dp,
                                onClick = { controlsLocked = true },
                            )
                            OpenTvRoundIconButton(
                                icon = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = "Ventana flotante",
                                size = 40.dp,
                                onClick = onEnterPip,
                            )
                        }
                    }
                }

                // Bottom seekbar & controls
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                        .padding(horizontal = 22.dp, vertical = 16.dp),
                ) {
                    val duration = state.durationMs.coerceAtLeast(1L)
                    val sliderVal = (positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(formatTime(positionMs), fontSize = 12.sp, color = Color.White)
                        Slider(
                            value = sliderVal,
                            onValueChange = { frac ->
                                touchControls()
                                player.seekTo((frac * duration).toLong())
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = ui.accent.color,
                                activeTrackColor = ui.accent.color,
                                inactiveTrackColor = Color(0x4DFFFFFF),
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(formatTime(state.durationMs), fontSize = 12.sp, color = OpenTvColors.TextSecondary)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OpenTvRoundIconButton(
                                icon = Icons.Rounded.Replay10,
                                contentDescription = "-10s",
                                size = 40.dp,
                                onClick = { touchControls(); seekWithBubble(-10_000L) },
                            )
                            OpenTvRoundIconButton(
                                icon = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
                                size = 46.dp,
                                selected = true,
                                onClick = { touchControls(); player.togglePlayPause() },
                            )
                            OpenTvRoundIconButton(
                                icon = Icons.Rounded.Forward10,
                                contentDescription = "+10s",
                                size = 40.dp,
                                onClick = { touchControls(); seekWithBubble(10_000L) },
                            )
                        }

                        if (ui.isTv) {
                            Text(
                                text = "←/→ Saltar  ·  ↓ Audio y Subs" +
                                    (if (allEpisodes.isNotEmpty()) "  ·  ↑ Episodios" else "") +
                                    "  ·  Atrás Salir",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (allEpisodes.isNotEmpty()) {
                                PlayerActionPill(
                                    text = "Episodios",
                                    icon = Icons.AutoMirrored.Rounded.List,
                                    onClick = { touchControls(); showEpisodesSheet = true },
                                )
                            }
                            PlayerActionPill(
                                text = "Audio y subtítulos",
                                icon = Icons.Rounded.Subtitles,
                                onClick = {
                                    touchControls()
                                    tracksOpenedFromButton = tracksButtonFocused
                                    showTracksSheet = true
                                },
                                modifier = Modifier
                                    .focusRequester(tracksButtonFocus)
                                    .onFocusChanged { tracksButtonFocused = it.isFocused },
                            )
                            if (sessionRanked.isNotEmpty()) {
                                PlayerActionPill(
                                    text = "Fuentes",
                                    icon = Icons.Rounded.SwapHoriz,
                                    onClick = { touchControls(); showSourcesSheet = true },
                                )
                            }
                        }
                    }
                }
            }
          }
        }

        // "Press Back again" hint (TV)
        if (exitHintVisible && !isInPipMode) {
            Text(
                text = "Pulsa Atrás otra vez para salir",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE60E0E11))
                    .border(1.dp, OpenTvColors.GlassBorderStrong, RoundedCornerShape(999.dp))
                    .padding(horizontal = 18.dp, vertical = 9.dp),
            )
        }

        // In-player Episodes Quick-Switch Drawer
        if (showEpisodesSheet && (allEpisodes.isNotEmpty() || knownSeasons.isNotEmpty())) {
            var loadingDrawerSeason by remember { mutableStateOf(false) }
            val mergedEpisodes = remember(allEpisodes, extraEpisodes) {
                (allEpisodes + extraEpisodes).distinctBy { it.id }.sortedWith(compareBy({ it.season }, { it.number }))
            }
            val seasons = remember(mergedEpisodes, knownSeasons) {
                val fromEpisodes = mergedEpisodes.map { it.season }
                (knownSeasons + fromEpisodes).distinct().sorted()
            }
            val seasonEps = remember(mergedEpisodes, epDrawerSeason) {
                mergedEpisodes.filter { it.season == epDrawerSeason }
            }
            LaunchedEffect(showEpisodesSheet, epDrawerSeason, mergedEpisodes) {
                if (!showEpisodesSheet) return@LaunchedEffect
                if (mergedEpisodes.any { it.season == epDrawerSeason }) {
                    loadingDrawerSeason = false
                    return@LaunchedEffect
                }
                loadingDrawerSeason = true
                val loaded = runCatching { stremio.loadSeasonEpisodes(item, epDrawerSeason) }.getOrDefault(emptyList())
                if (loaded.isNotEmpty()) extraEpisodes = (extraEpisodes + loaded).distinctBy { it.id }
                loadingDrawerSeason = false
            }
            val focusIdx = remember(seasonEps, episode) {
                seasonEps.indexOfFirst { episode?.season == it.season && episode.number == it.number }
            }
            val epListState = rememberLazyListState(initialFirstVisibleItemIndex = focusIdx.coerceAtLeast(0))
            LaunchedEffect(epDrawerSeason) {
                epListState.scrollToItem(focusIdx.coerceAtLeast(0))
            }
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .pointerInput(Unit) { detectTapGestures { showEpisodesSheet = false } },
            ) {
                // Side menu anchored to the right edge (like PC), with TV-safe top/right padding.
                val panelShape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
                val sideStart = if (ui.isTv) 24.dp else 20.dp
                val sideEnd = if (ui.isTv) 36.dp else 16.dp
                Column(
                    modifier = Modifier
                        .fillMaxWidth(if (ui.isTv) 0.45f else 0.90f)
                        .fillMaxHeight()
                        .clip(panelShape)
                        .background(Color(0xFF101012))
                        .border(1.dp, Color(0x1CFFFFFF), panelShape)
                        .pointerInput(Unit) { detectTapGestures { } },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = sideStart,
                                end = sideEnd,
                                top = if (ui.isTv) 32.dp else 18.dp,
                                bottom = 6.dp,
                            ),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Episodios",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = OpenTvColors.Content,
                            )
                            Text(
                                text = if (loadingDrawerSeason && seasonEps.isEmpty()) "Cargando episodios…" else "${seasonEps.size} episodios",
                                fontSize = 12.sp,
                                color = OpenTvColors.TextMuted,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                        OpenTvRoundIconButton(Icons.Rounded.Close, "Cerrar", { showEpisodesSheet = false }, size = 36.dp)
                    }

                    // Season select (normal Android TV selector, same component used in detail).
                    if (seasons.size > 1) {
                        val seasonButtonFocus = remember { FocusRequester() }
                        Box(Modifier.padding(start = sideStart, end = sideEnd, top = 10.dp, bottom = 12.dp)) {
                            TvSeasonSelect(
                                seasons = seasons,
                                selectedSeason = epDrawerSeason,
                                buttonFocus = seasonButtonFocus,
                                onSelect = { epDrawerSeason = it },
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .padding(start = sideStart, end = sideEnd)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(OpenTvColors.fg(0.07f)),
                    )

                    if (loadingDrawerSeason && seasonEps.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            CircularProgressIndicator(
                                color = ui.accent.color,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    } else LazyColumn(
                        state = epListState,
                        contentPadding = PaddingValues(
                            start = if (ui.isTv) 16.dp else 12.dp,
                            end = sideEnd,
                            top = 12.dp,
                            bottom = if (ui.isTv) 32.dp else 20.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(seasonEps, key = { _, e -> e.id }) { idx, ep ->
                            val isCur = episode?.season == ep.season && episode.number == ep.number
                            PlaylistEpisodeRow(
                                episode = ep,
                                isCurrent = isCur,
                                fallbackThumb = currentItem.backdrop.ifBlank { currentItem.poster },
                                onClick = {
                                    showEpisodesSheet = false
                                    if (!isCur) onPlayEpisode(ep)
                                },
                                modifier = Modifier.stableFocusRequester(idx == focusIdx && focusIdx >= 0, episodesFocus),
                            )
                        }
                    }
                }
            }
        }

        // Audio / subtitles panel (simple columns, D-pad friendly)
        if (showTracksSheet) {
            PlayerTracksPanel(
                audioTracks = state.audioTracks,
                textTracks = state.textTracks,
                externalSubs = externalSubs,
                activeExternalId = activeExternalSubId,
                subtitleSizeSp = playbackPrefs.subtitleStyle.sizeSp,
                subtitlePreset = SubtitleLook.presetOf(playbackPrefs.subtitleStyle),
                subtitleDelayMs = playbackPrefs.subtitleStyle.delayMs,
                canSyncSubtitles = activeExternalSubId != null && player.hasSyncableExternalSubtitles(),
                nightMode = playbackPrefs.nightMode,
                aspectMode = aspectMode,
                speed = state.speed,
                searchingMoreSubs = searchingMoreSubs,
                translatingSub = translatingSub,
                canTranslateSub = externalSubs.any { !it.id.startsWith("tr_") },
                canPickLocalFile = !ui.isTv,
                onSelectAudio = { player.selectAudioTrack(it) },
                onSelectText = { track ->
                    autoTextDone = true
                    subtitlesManuallyChosen = true
                    activeExternalSubId = null
                    player.selectTextTrack(track)
                },
                onSelectExternal = { sub ->
                    autoTextDone = true
                    subtitlesManuallyChosen = true
                    activeExternalSubId = sub.id
                    player.attachExternalSubtitle(sub.url, sub.lang, sub.label)
                },
                onSearchMore = { searchMoreSubtitles() },
                onTranslateToSpanish = { translateSubtitleToSpanish() },
                onPickLocalFile = { runCatching { localSubLauncher.launch(arrayOf("*/*")) } },
                onSubtitleSize = onSubtitleSize,
                onSubtitlePreset = onSubtitlePreset,
                onSubtitleDelay = { ms ->
                    val clamped = ms.coerceIn(-60_000L, 60_000L)
                    onSubtitleDelay(clamped)
                    player.setSubtitleDelayMs(clamped)
                },
                onToggleNightMode = onToggleNightMode,
                onAspectMode = { aspectMode = it },
                onSpeed = { player.setPlaybackSpeed(it) },
                onDismiss = { showTracksSheet = false },
            )
        }

        if (showSourcesSheet) {
            fun runDirectedSearch(mode: String, providerId: String?) {
                pickerSearchJob?.cancel()
                pickerSearchJob = scope.launch {
                    pickerSearching = true
                    try {
                        val merged = java.util.Collections.synchronizedList(sessionRanked.toMutableList())
                        fun publish() {
                            val snap = synchronized(merged) {
                                merged.distinctBy { it.url.ifBlank { it.infoHash }.ifBlank { it.id } }
                            }
                            val ranked = SourceRanker.rank(
                                snap,
                                SourceRanker.forTitle(sourcePrefs, item),
                                mediaCaps,
                                isEpisode = episode != null,
                                isLowMemory = isLowMemory,
                                runtimeMin = SourceRanker.runtimeMinutesOf(item, episode),
                                category = titleCategory,
                            )
                            sessionRanked = ranked
                            player.extendFallbacks(ranked)
                            if (ranked.isNotEmpty()) {
                                SourceIntelligence.putCachedSources(
                                    SourceIntelligence.cacheKey(item.id, episode?.season ?: 0, episode?.number ?: 0),
                                    ranked,
                                )
                            }
                        }
                        when (mode) {
                            "torrents" -> {
                                val stremioOnly = plugins.filter { !it.disabled && it.hasStream && it.kind != "kino-js" }
                                runCatching {
                                    stremio.fetchStreams(item, episode, stremioOnly) { found ->
                                        if (found.isNotEmpty()) {
                                            merged.addAll(found)
                                            publish()
                                        }
                                    }
                                }
                            }
                            "direct" -> {
                                val jsAll = jsPlugins.activePlugins(plugins)
                                withTimeoutOrNull(35_000L) {
                                    jsPlugins.fetchStreamsForSubset(item, episode?.season ?: 0, episode?.number ?: 0, jsAll, plugins) { _, found, _ ->
                                        if (found.isNotEmpty()) {
                                            merged.addAll(found)
                                            publish()
                                        }
                                    }
                                }
                            }
                            "provider" -> {
                                val target = plugins.firstOrNull { !it.disabled && it.id == providerId }
                                if (target != null) {
                                    if (target.kind == "kino-js") {
                                        withTimeoutOrNull(30_000L) {
                                            jsPlugins.fetchStreamsForSubset(item, episode?.season ?: 0, episode?.number ?: 0, listOf(target), plugins) { _, found, _ ->
                                                if (found.isNotEmpty()) {
                                                    merged.addAll(found)
                                                    publish()
                                                }
                                            }
                                        }
                                    } else if (target.hasStream) {
                                        runCatching {
                                            stremio.fetchStreams(item, episode, listOf(target)) { found ->
                                                if (found.isNotEmpty()) {
                                                    merged.addAll(found)
                                                    publish()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            else -> {
                                coroutineScope {
                                    val sJob = launch {
                                        runCatching {
                                            stremio.fetchStreams(item, episode, plugins) { found ->
                                                if (found.isNotEmpty()) {
                                                    merged.addAll(found)
                                                    publish()
                                                }
                                            }
                                        }
                                    }
                                    val jJob = launch {
                                        val jsAll = jsPlugins.activePlugins(plugins)
                                        val waves = SourceIntelligence.planPluginWaves(jsAll, titleCategory, ignoreCooldown = true)
                                        for (wave in listOf(waves.wave1, waves.wave2, waves.wave3)) {
                                            if (wave.isEmpty()) continue
                                            withTimeoutOrNull(25_000L) {
                                                jsPlugins.fetchStreamsForSubset(item, episode?.season ?: 0, episode?.number ?: 0, wave, plugins) { _, found, _ ->
                                                    if (found.isNotEmpty()) {
                                                        merged.addAll(found)
                                                        publish()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    sJob.join()
                                    jJob.join()
                                }
                                hasMoreWaves = false
                            }
                        }
                    } finally {
                        pickerSearching = false
                    }
                }
            }
            val activeIds = remember(activeProviders) { activeProviders.map { it.first }.toSet() }
            SourcePickerDialog(
                title = titleHeader,
                sources = sessionRanked.filter { it.addonId.isBlank() || it.addonId in activeIds },
                loading = searchStatus != null || pickerSearching,
                isEpisode = episode != null,
                providers = activeProviders,
                hasMoreWaves = hasMoreWaves,
                onSearchDirective = { mode, providerId -> runDirectedSearch(mode, providerId) },
                onSelect = { src ->
                    showSourcesSheet = false
                    pickerSearchJob?.cancel()
                    jsPlugins.releaseForPlayback()
                    val prev = activePlayedSource
                    val pos = player.state.value.positionMs
                    if (prev != null && prev.id != src.id && pos < 30_000L && playSuccessRecordedFor != prev.id) {
                        SourceIntelligence.recordPlayOutcome(prev.addonId, titleCategory, false)
                    }
                    startChosen(src, sessionRanked, if (pos > 5_000L) pos else initialResumeMs)
                },
                onDismiss = {
                    showSourcesSheet = false
                    pickerSearchJob?.cancel()
                    jsPlugins.releaseForPlayback()
                },
            )
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private const val PLAY_TAG = "OpenTV-Play"

/**
 * In-player source search (owner rule: loading happens inside the player).
 * Stremio plugins and kino JS plugins run in parallel and are ranked as they arrive.
 * Auto-pick waits for direct streams (see [SourceRanker.autoPickReady]): on the 1 GB Fire TV
 * a direct HLS in the viewer's language beats any torrent, and slow sites get a grace window
 * once torrents are in. Sources arriving after the pick are reported through [onRanked]
 * with `picked = null` (picker list + player fallbacks).
 */
private suspend fun searchPlayerSources(
    item: MediaItem,
    episode: Episode?,
    stremio: StremioClient,
    jsPlugins: JsPluginHost,
    plugins: List<InstalledPlugin>,
    sourcePrefs: SourcePrefs,
    mediaCaps: DeviceMediaCaps,
    isLowMemory: Boolean,
    /** Neutral loading line: never names the plugin/server or the quality. */
    onStatus: (status: String) -> Unit,
    onRanked: (ranked: List<StreamSource>, picked: StreamSource?) -> Unit,
    onNothing: (String) -> Unit,
) = coroutineScope {
    val startedAt = System.currentTimeMillis()
    val category = SourceIntelligence.classifyTitle(item)
    val cacheKey = SourceIntelligence.cacheKey(item.id, episode?.season ?: 0, episode?.number ?: 0)

    // Fast path: reuse valid cached sources (25 min for directs, 12 h for torrents).
    val cached = SourceIntelligence.getCachedSources(cacheKey)
    if (!cached.isNullOrEmpty()) {
        val rankedCached = withContext(Dispatchers.Default) {
            SourceRanker.rank(
                cached,
                SourceRanker.forTitle(sourcePrefs, item),
                mediaCaps,
                isEpisode = episode != null,
                isLowMemory = isLowMemory,
                runtimeMin = SourceRanker.runtimeMinutesOf(item, episode),
                category = category,
            )
        }
        val bestCached = rankedCached.firstOrNull()
        if (bestCached != null) {
            Log.i(PLAY_TAG, "auto-pick (TTL cache): ${bestCached.addonName} · ${bestCached.title.take(80)}")
            onStatus("Cargando…")
            onRanked(rankedCached, bestCached)
            return@coroutineScope
        }
    }

    val jsActive = jsPlugins.activePlugins(plugins)
    val waves = SourceIntelligence.planPluginWaves(
        jsActive,
        category,
        ignoreCooldown = false,
        wave1Size = 2,
        wave2Size = 2,
    )
    val orderedWaves = listOf(waves.wave1, waves.wave2, waves.wave3).filter { it.isNotEmpty() }
    val pendingJs = java.util.Collections.synchronizedSet(LinkedHashSet(orderedWaves.flatten().map { it.name }))
    val stremioList = java.util.Collections.synchronizedList(mutableListOf<StreamSource>())
    var stremioDone = false
    val jsList = java.util.Collections.synchronizedList(mutableListOf<StreamSource>())
    var jsDone = orderedWaves.isEmpty()
    var firstResultAt = 0L

    onStatus("Preparando el video…")
    val stremioJob = launch {
        runCatching {
            // Lightweight HTTP/JSON Stremio sources (torrents & direct) never open WebViews.
            stremio.fetchStreams(item, episode, plugins) { found -> stremioList.addAll(found) }
        }
        stremioDone = true
    }
    val jsJob = launch {
        val maxJsMs = if (isLowMemory) 28_000L else 45_000L
        withTimeoutOrNull(maxJsMs) {
            for ((idx, wave) in orderedWaves.withIndex()) {
                jsPlugins.fetchStreamsForSubset(
                    item = item,
                    season = episode?.season ?: 0,
                    episode = episode?.number ?: 0,
                    targets = wave,
                    allInstalled = plugins,
                ) { plugin, found, _ ->
                    jsList.addAll(found)
                    pendingJs.remove(plugin.name)
                }
                // Stop launching heavier waves once Wave 1/2 already delivered good direct streams.
                if (jsList.size >= 2 && idx < orderedWaves.lastIndex) break
            }
        }
        pendingJs.clear()
        jsDone = true
    }

    suspend fun rankAll(): List<StreamSource> {
        val all = synchronized(stremioList) { stremioList.toList() } + synchronized(jsList) { jsList.toList() }
        return withContext(Dispatchers.Default) {
            SourceRanker.rank(
                all, SourceRanker.forTitle(sourcePrefs, item), mediaCaps, isEpisode = episode != null, isLowMemory = isLowMemory,
                runtimeMin = SourceRanker.runtimeMinutesOf(item, episode),
                category = category,
            )
        }
    }

    var ranked = emptyList<StreamSource>()
    var rankedCount = -1
    var picked: StreamSource? = null
    while (true) {
        delay(250L)
        val count = stremioList.size + jsList.size
        if (count != rankedCount) {
            ranked = rankAll()
            rankedCount = count
        }
        val now = System.currentTimeMillis()
        if (count > 0 && firstResultAt == 0L) firstResultAt = now
        val allDone = stremioDone && jsDone
        val waitForXuper = !jsDone && pendingJs.any { it.contains("xuper", ignoreCase = true) }
        val ready = SourceRanker.autoPickReady(
            ranked = ranked,
            allDone = allDone,
            prefs = SourceRanker.forTitle(sourcePrefs, item),
            msSinceFirstResult = if (firstResultAt > 0L && stremioDone) now - firstResultAt else 0L,
            msTotal = now - startedAt,
            isLowMemory = isLowMemory,
            waitForXuper = waitForXuper,
        )
        if (ready) {
            picked = ranked.firstOrNull()
            break
        }
    }

    val waitedMs = System.currentTimeMillis() - startedAt
    // Kill on Play: cancel every pending search coroutine and release Chromium WebViews immediately
    // so ExoPlayer gets full RAM and CPU on 1 GB Fire TV instead of fighting background scrapers.
    stremioJob.cancel()
    jsJob.cancel()
    jsPlugins.releaseForPlayback()

    if (picked == null) {
        val why = jsPlugins.lastFailures.take(2).joinToString(" · ")
        Log.w(PLAY_TAG, "no sources after $waitedMs ms ($why)")
        onNothing(why.ifEmpty { "No se encontraron fuentes para este título" })
        return@coroutineScope
    }
    SourceIntelligence.putCachedSources(cacheKey, ranked)
    Log.i(
        PLAY_TAG,
        "auto-pick after $waitedMs ms (Kill on Play): ${picked.addonName} · ${picked.title.take(80)} direct=${picked.isDirect} " +
            "(${ranked.count { it.isDirect }} directas, ${ranked.count { it.isTorrent }} torrents)",
    )
    onStatus("Cargando…")
    onRanked(ranked, picked)
}
 

/** Black loading screen inside the player: dimmed backdrop, title and the current step. */
@Composable
private fun PlayerLoadingScreen(
    item: MediaItem,
    episode: Episode?,
    status: String,
    onBack: (() -> Unit)? = null,
) {
    val ui = LocalOpenTvUi.current
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val rawArt = item.backdrop.ifBlank { item.poster }
        val art = rawArt.replace(Regex("^(https://image\\.tmdb\\.org/t/p/)w\\d+/", RegexOption.IGNORE_CASE), "$1w1280/")
        if (art.isNotBlank()) {
            OpenTvImage(
                url = art,
                contentDescription = null,
                targetWidthPx = if (ui.isLowSpec) 1600 else 1920,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0x99000000),
                            0.55f to Color(0xCC000000),
                            1f to Color(0xF2000000),
                        ),
                    ),
            )
        }
        if (onBack != null && !ui.isTv) {
            Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp)) {
                OpenTvRoundIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Volver",
                    onClick = onBack,
                    size = 40.dp,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 48.dp),
        ) {
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode != null) {
                Text(
                    text = "T${episode.season}·E${episode.number}" + if (episode.title.isNotBlank()) " · ${episode.title}" else "",
                    color = Color(0xB3FFFFFF),
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(14.dp))
            CircularProgressIndicator(color = ui.accent.color, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(6.dp))
            Text(status, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
        if (ui.isTv) {
            Text(
                text = "Pulsa Atrás para cancelar",
                color = Color(0x66FFFFFF),
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
            )
        }
    }
}

/** Player loading screen shown while the title's detail/episode is still being resolved. */
@Composable
fun PlayerPreparingScreen(item: MediaItem, onBack: (() -> Unit)? = null) {
    PlayerLoadingScreen(item = item, episode = null, status = "Preparando el video…", onBack = onBack)
}

/** Pill action button matching the `-10s` / `+10s` round transport buttons in the dark player HUD. */
@Composable
private fun PlayerActionPill(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(20.dp)
    val bg = if (focused) ui.accent.color else Color(0x80141418)
    val fg = if (focused) ui.accent.onAccent else Color.White

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = modifier
            .height(40.dp)
            .clip(shape)
            .background(bg)
            .border(
                width = if (focused) 2.5.dp else 1.dp,
                color = if (focused) Color.White else Color.White.copy(alpha = 0.4f),
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 15.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Text(text = text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1)
    }
}

/** Seek feedback bubble: direction, accumulated seconds and an id that restarts its timer. */
private data class SeekBubble(val dir: Int, val totalSec: Int, val id: Int)

/**
 * Flat episode row for the in-player drawer: 16:9 thumb, number/title/duration and a subtle
 * focus frame. Visually aligned with the PC player list.
 */
@Composable
private fun PlaylistEpisodeRow(
    episode: Episode,
    isCurrent: Boolean,
    fallbackThumb: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = LocalOpenTvUi.current
    val interaction = remember(episode.id) { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                when {
                    focused -> Color(0x14FFFFFF)
                    isCurrent -> Color(0x0FFFFFFF)
                    else -> Color.Transparent
                },
            )
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(132.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(OpenTvColors.Ink800)
                .border(1.dp, OpenTvColors.fg(0.06f), RoundedCornerShape(8.dp)),
        ) {
            EpisodeThumb(
                url = episode.thumbnail,
                fallbackUrl = fallbackThumb,
                label = "E${episode.number}",
                targetWidthPx = 320,
                modifier = Modifier.fillMaxSize(),
            )
            if (isCurrent) {
                Box(Modifier.fillMaxSize().background(Color(0x59000000)))
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = buildString {
                    append("E${episode.number.toString().padStart(2, '0')}")
                    if (episode.runtimeMin > 0) append(" - ${episode.runtimeMin} min")
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.1.sp,
                color = if (isCurrent) ui.accent.color else OpenTvColors.TextMuted,
                maxLines = 1,
            )
            Text(
                text = episode.displayTitle,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isCurrent || focused) OpenTvColors.Content else OpenTvColors.fg(0.88f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.width(16.dp).padding(start = 4.dp),
        ) {
            if (isCurrent) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(ui.accent.color),
                )
            }
        }
    }
}
