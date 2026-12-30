package com.dwip.flux.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dwip.flux.data.AutoSubSyncEngine
import com.dwip.flux.data.AiSyncApplyPolicy
import com.dwip.flux.data.AiSyncCompletionPolicy
import com.dwip.flux.data.AiSyncSubtitlePolicy
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.StreamOption
import com.dwip.flux.data.SubtitleTrack
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun AiSyncControls(
    vadSyncBusyState: MutableState<Boolean>,
    vadSyncMessageState: MutableState<String?>,
    aiHintDismissedState: MutableState<Boolean>,
    activeExternalSubState: MutableState<SubtitleTrack?>,
    allSubtitles: List<SubtitleTrack>,
    preferredSubtitleLanguage: String,
    currentOption: StreamOption,
    durationMs: Long,
    preferredAudioHintState: MutableState<String?>,
    activeEngineState: MutableState<ActiveEngine>,
    showControlsState: MutableState<Boolean>,
    controlsInteractionTickState: MutableState<Int>,
    subDelaySecState: MutableState<Double>,
    selectExternalSubFnState: MutableState<(SubtitleTrack) -> Unit>,
    aiSubtitleHintSeen: Boolean,
    onAiSubtitleHintSeen: () -> Unit,
    palette: FluxPalette,
) {
    var vadSyncBusy by vadSyncBusyState
    var vadSyncMessage by vadSyncMessageState
    var aiHintDismissed by aiHintDismissedState
    var activeExternalSub by activeExternalSubState
    var preferredAudioHint by preferredAudioHintState
    var activeEngine by activeEngineState
    var showControls by showControlsState
    var controlsInteractionTick by controlsInteractionTickState
    var subDelaySec by subDelaySecState
    var selectExternalSubFn by selectExternalSubFnState

    val playerScope = rememberCoroutineScope()
    val context = LocalContext.current
    val latestCurrentOption by rememberUpdatedState(currentOption)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = if (vadSyncBusy) 0.22f else 0.14f))
            .border(0.85.dp, Color.White.copy(alpha = 0.34f), RoundedCornerShape(14.dp))
            .clickable(enabled = !vadSyncBusy) {
                onAiSubtitleHintSeen()
                val candidates = AiSyncSubtitlePolicy.orderedCandidates(
                    activeExternal = activeExternalSub,
                    all = allSubtitles,
                    preferredLanguage = preferredSubtitleLanguage,
                )
                if (candidates.isEmpty()) {
                    vadSyncMessage = "Select an online subtitle track first for Auto-Sync."
                    return@clickable
                }
                vadSyncBusy = true
                vadSyncMessage = "Starting multi-chunk VAD sync…"
                val syncSourceUrl = currentOption.url
                playerScope.launch {
                    fun looksLikeSubtitles(body: String): Boolean {
                        val t = body.trimStart().removePrefix("\uFEFF")
                        return t.startsWith("WEBVTT") ||
                            body.contains("-->") ||
                            body.contains("Dialogue:") ||
                            t.contains("<tt xmlns") ||
                            (t.startsWith("<?xml") && body.contains("</tt>"))
                    }
                    var chosenSub = candidates.first()
                    var subBody = ""
                    var fallbackBody = ""
                    var fallbackSub: com.dwip.flux.data.SubtitleTrack? = null
                    var lastSubError: String? = null
                    val subReferer = currentOption.headers.entries
                        .firstOrNull { it.key.equals("Referer", true) }?.value
                    for (candidate in candidates) {
                        val (body, err) =
                            AutoSubSyncEngine.downloadSubtitleTextDiag(
                                url = candidate.url,
                                referer = subReferer,
                            )
                        if (!err.isNullOrBlank()) lastSubError = err
                        if (!body.isNullOrBlank() && looksLikeSubtitles(body)) {
                            chosenSub = candidate
                            subBody = body
                            break
                        }
                        if (fallbackBody.isBlank() && !body.isNullOrBlank()) {
                            fallbackBody = body
                            fallbackSub = candidate
                        }
                    }
                    if (subBody.isBlank() && fallbackBody.isNotBlank()) {
                        subBody = fallbackBody
                        fallbackSub?.let { chosenSub = it }
                    }
                    if (subBody.isBlank()) {
                        vadSyncBusy = false
                        vadSyncMessage = "Could not download subtitle text for AI sync" +
                            (lastSubError?.let { " ($it)" } ?: "") +
                            ". Try another subtitle track."
                        return@launch
                    }
                    val res = AutoSubSyncEngine.autoSyncFromMedia(
                        context = context,
                        mediaUrl = currentOption.url,
                        headers = currentOption.headers,
                        subtitleText = subBody,
                        durationHintMs = durationMs.takeIf { it > 0L } ?: 2_400_000L,
                        audioHint = preferredAudioHint,
                        isHlsHint = currentOption.isHls,
                        onProgress = { msg -> vadSyncMessage = msg },
                    )
                    if (!AiSyncCompletionPolicy.shouldApply(syncSourceUrl, latestCurrentOption.url)) {
                        vadSyncBusy = false
                        vadSyncMessage = "Source changed — sync not applied."
                        return@launch
                    }
                    vadSyncBusy = false
                    res.onSuccess { sync ->
                        val safeRatio = sync.speedRatio.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
                        val safeOffset = sync.offsetSec.takeIf { it.isFinite() }
                            ?.coerceIn(-60.0, 60.0) ?: 0.0
                        if (!AiSyncApplyPolicy.shouldApplyOffset(safeOffset, sync.confidence)) {
                            vadSyncBusy = false
                            vadSyncMessage = "Sync result looked unreliable (${String.format(java.util.Locale.US, "%+.1fs", safeOffset)}, conf ${sync.confidence}) - original track kept."
                            return@onSuccess
                        }
                        val rewritten = AutoSubSyncEngine.rewriteSrtWithTransform(
                            rawSrt = subBody,
                            offsetSec = safeOffset,
                            speedRatio = safeRatio,
                        )
                        val fileTag = "${currentOption.url.hashCode()}_${chosenSub.url.hashCode()}_${System.currentTimeMillis()}"
                        val tmpFile = File(
                            context.cacheDir,
                            "vad_synced_$fileTag." +
                                AutoSubSyncEngine.subtitleFileExtension(subBody),
                        )
                        val writeOk = runCatching {
                            withContext(kotlinx.coroutines.Dispatchers.IO) { tmpFile.writeText(rewritten) }
                        }.isSuccess && tmpFile.exists() && tmpFile.length() > 0L
                        if (!writeOk) {
                            vadSyncMessage = "Could not save synced subtitles — original track kept."
                            return@onSuccess
                        }
                        val syncedTrack = chosenSub.copy(
                            url = "file://${tmpFile.absolutePath}",
                            source = "${chosenSub.source} · VAD Synced",
                        )
                        subDelaySec = 0.0
                        activeExternalSub = syncedTrack
                        selectExternalSubFn(syncedTrack)
                        vadSyncMessage = sync.message
                    }.onFailure { err ->
                        vadSyncMessage = err.message ?: "VAD sync failed; use Sync by Ear."
                    }
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (vadSyncBusy) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        } else {
            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = Color(0xFF7CE7FF), modifier = Modifier.size(18.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = if (vadSyncBusy) "AI Syncing…" else "AI Auto-Sync",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!vadSyncBusy) {
                Text(
                    text = "20s speech analysis",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
