// DEPRECATION suppressions in this file: legacy Slider(value,...) overload and
// PasswordVisualTransformation. Their replacements (SliderState-based Slider,
// BasicSecureTextField) change drag/masking behavior and need a dedicated
// migration + device pass; the deprecated APIs remain functional in this BOM.
@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dwip.flux.data.BackupRestore
import com.dwip.flux.data.CloudStreamPluginConfig
import com.dwip.flux.data.CustomListConfig
import com.dwip.flux.data.CustomListProvider
import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.data.DownloadConfig
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.HouseholdProfile
import com.dwip.flux.data.Http
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.NuvioPluginConfig
import com.dwip.flux.data.PlaybackEngineMode
import com.dwip.flux.data.Prefs
import com.dwip.flux.data.SimklAndListsClient
import com.dwip.flux.data.SimklPinCode
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.SubtitleEdgeStyle
import com.dwip.flux.data.SubtitleFontStyle
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.TraktClient
import com.dwip.flux.data.TraktDeviceCode
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.dwip.flux.ui.glass.LiquidGlassSearchField
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitlesPanel(
    style: SubtitleStyleConfig,
    preferredSubtitleLanguage: String = "en",
    subdlApiKey: String = "",
    backdrop: Backdrop,
    onBack: () -> Unit,
    onUpdate: (SubtitleStyleConfig) -> Unit,
    onReset: () -> Unit,
    onPreferredLanguageChange: (String) -> Unit = {},
    defaultLanguage: String = "",
    onDefaultLanguageChange: (String) -> Unit = {},
    onSaveSubdlApiKey: (String) -> Unit = {},
) {
    var subdlText by remember(subdlApiKey) { mutableStateOf(subdlApiKey) }
    var subdlSaved by remember { mutableStateOf(false) }
    var subdlVisible by remember { mutableStateOf(false) }
    val palette = LocalFluxPalette.current
    val swatches = listOf(
        "White" to 0xFFFFFFFFL,
        "Yellow" to 0xFFFFE066L,
        "Cyan" to 0xFF7CE7FFL,
        "Green" to 0xFF6EE7B7L,
    )
    // ISO 639-1 codes understood by SubtitleLanguagePreference.canonical().
    val preferredSubtitleLanguages = listOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
        "hi" to "Hindi", "ar" to "Arabic", "pt" to "Portuguese", "ja" to "Japanese",
        "ko" to "Korean", "ru" to "Russian", "it" to "Italian", "zh" to "Chinese",
        "bn" to "Bengali", "bg" to "Bulgarian", "tr" to "Turkish", "nl" to "Dutch",
        "pl" to "Polish", "sv" to "Swedish", "da" to "Danish", "fi" to "Finnish",
        "no" to "Norwegian", "cs" to "Czech", "hu" to "Hungarian", "el" to "Greek",
        "he" to "Hebrew", "id" to "Indonesian", "ms" to "Malay", "ml" to "Malayalam",
        "th" to "Thai", "vi" to "Vietnamese", "uk" to "Ukrainian", "fa" to "Persian",
        "ur" to "Urdu", "ta" to "Tamil", "te" to "Telugu", "mr" to "Marathi",
        "pa" to "Punjabi",
    )
    // A stored language outside the list above still gets its own chip.
    val currentLanguageCode = SubtitleLanguagePreference.canonical(preferredSubtitleLanguage)
    val subtitleLanguageOptions = if (
        currentLanguageCode.isNotBlank() &&
        preferredSubtitleLanguages.none { SubtitleLanguagePreference.canonical(it.first) == currentLanguageCode }
    ) {
        preferredSubtitleLanguages + (currentLanguageCode to currentLanguageCode.uppercase())
    } else {
        preferredSubtitleLanguages
    }
    // Global Default language reuses the SAME list above (no second list);
    // a stored code outside it still gets its own chip, mirroring Preferred.
    val currentDefaultLanguageCode = SubtitleLanguagePreference.canonical(defaultLanguage)
    val defaultLanguageOptions = if (
        currentDefaultLanguageCode.isNotBlank() &&
        preferredSubtitleLanguages.none { SubtitleLanguagePreference.canonical(it.first) == currentDefaultLanguageCode }
    ) {
        preferredSubtitleLanguages + (currentDefaultLanguageCode to currentDefaultLanguageCode.uppercase())
    } else {
        preferredSubtitleLanguages
    }

    // Slider drag state: labels/preview read these live, but persist (onUpdate -> prefs)
    // only once in onValueChangeFinished instead of on every drag tick.
    var fontSizeDragValue by remember { mutableStateOf<Float?>(null) }
    var backgroundOpacityDragValue by remember { mutableStateOf<Float?>(null) }
    var bottomPaddingDragValue by remember { mutableStateOf<Float?>(null) }
    val displayedFontSizeSp = fontSizeDragValue ?: style.fontSizeSp
    val displayedBackgroundOpacity = backgroundOpacityDragValue ?: style.backgroundOpacity
    val displayedBottomPaddingDp = bottomPaddingDragValue ?: style.bottomPaddingDp

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Subtitles", backdrop = backdrop, onBack = onBack)
        }

        // Interactive live preview stage
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(176.dp)
                        .background(Color(0xFF0A0D16)),
                ) {
                    Text(
                        text = "PREVIEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp),
                    )
                    val bottomPad = (displayedBottomPaddingDp * 0.45f).dp.coerceIn(6.dp, 36.dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = bottomPad)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = displayedBackgroundOpacity))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "This is how your subtitles will appear\nduring playback.",
                            color = Color(style.textColorHex.toInt()),
                            fontSize = (displayedFontSizeSp * 0.86f).sp,
                            fontWeight = if (style.bold || style.fontStyle == SubtitleFontStyle.SANS_BOLD) FontWeight.Bold else FontWeight.Medium,
                            fontFamily = when (style.fontStyle) {
                                SubtitleFontStyle.SERIF -> androidx.compose.ui.text.font.FontFamily.Serif
                                SubtitleFontStyle.MONOSPACE -> androidx.compose.ui.text.font.FontFamily.Monospace
                                else -> androidx.compose.ui.text.font.FontFamily.SansSerif
                            },
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                shadow = if (style.edgeStyle != SubtitleEdgeStyle.NONE) {
                                    Shadow(
                                        color = Color.Black.copy(alpha = 0.9f),
                                        blurRadius = if (style.edgeStyle == SubtitleEdgeStyle.OUTLINE) 4f else 8f,
                                    )
                                } else null,
                            ),
                        )
                    }
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Default language", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Text(
                            "Global default: sets the top-priority language for both audio and embedded subtitles in playback " +
                                "and browser casting, instead of a stream's own default language. This is separate from the " +
                                "subtitle-track preference below (Preferred Language), which only orders subtitle tracks.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassChip(
                                label = "Auto",
                                selected = defaultLanguage.isBlank(),
                                onClick = { onDefaultLanguageChange("") },
                                backdrop = backdrop,
                            )
                            defaultLanguageOptions.forEach { (code, name) ->
                                LiquidGlassChip(
                                    label = name,
                                    selected = SubtitleLanguagePreference.canonical(code) ==
                                        SubtitleLanguagePreference.canonical(defaultLanguage),
                                    onClick = { onDefaultLanguageChange(code) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Preferred Language", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Text(
                            "Applies to subtitle tracks only: subtitles in this language are ordered first when picking a track. " +
                                "The global Default language above also guides audio track choice and browser casting.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            subtitleLanguageOptions.forEach { (code, name) ->
                                LiquidGlassChip(
                                    label = name,
                                    selected = SubtitleLanguagePreference.canonical(code) ==
                                        SubtitleLanguagePreference.canonical(preferredSubtitleLanguage),
                                    onClick = { onPreferredLanguageChange(code) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Subdl API Key", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Text(
                            "Optional free key from subdl.com/panel/api — adds Subdl as another subtitle source alongside OpenSubtitles.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = subdlText,
                                onValueChange = { subdlText = it; subdlSaved = false },
                                label = { Text("Subdl API Key") },
                                placeholder = { Text("Optional") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color.White,
                                    unfocusedBorderColor = palette.border,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                ),
                                visualTransformation = if (subdlVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { subdlVisible = !subdlVisible }) {
                                        Icon(
                                            imageVector = if (subdlVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = if (subdlVisible) "Hide Subdl API key" else "Show Subdl API key",
                                            tint = palette.textMuted,
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                onSaveSubdlApiKey(subdlText)
                                subdlSaved = true
                            }) {
                                Text(if (subdlSaved) "Saved" else "Save")
                            }
                        }
                    }

                    SettingsHairline()

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Font Size", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("${displayedFontSizeSp.toInt()} sp", style = MaterialTheme.typography.labelLarge, color = palette.accent)
                        }
                        Slider(
                            value = displayedFontSizeSp,
                            onValueChange = { fontSizeDragValue = it },
                            onValueChangeFinished = {
                                fontSizeDragValue?.let { onUpdate(style.copy(fontSizeSp = it)) }
                                fontSizeDragValue = null
                            },
                            valueRange = 14f..34f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                            ),
                        )
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Font", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubtitleFontStyle.entries.forEach { font ->
                                LiquidGlassChip(
                                    label = font.label,
                                    selected = style.fontStyle == font,
                                    onClick = { onUpdate(style.copy(fontStyle = font)) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Text Color", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            swatches.forEach { (name, hex) ->
                                val selected = style.textColorHex == hex
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(100.dp))
                                        .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f))
                                        .border(
                                            width = if (selected) 1.2.dp else 0.7.dp,
                                            color = if (selected) Color.White else Color.White.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(100.dp),
                                        )
                                        .clickable { onUpdate(style.copy(textColorHex = hex)) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(RoundedCornerShape(100.dp))
                                            .background(Color(hex.toInt())),
                                    )
                                    Text(name, style = MaterialTheme.typography.labelMedium, color = Color.White)
                                }
                            }
                        }
                    }

                    SettingsHairline()

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Background Opacity", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("${(displayedBackgroundOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = palette.accent)
                        }
                        Slider(
                            value = displayedBackgroundOpacity,
                            onValueChange = { backgroundOpacityDragValue = it },
                            onValueChangeFinished = {
                                backgroundOpacityDragValue?.let { onUpdate(style.copy(backgroundOpacity = it)) }
                                backgroundOpacityDragValue = null
                            },
                            valueRange = 0f..0.85f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                            ),
                        )
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Edge Style", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubtitleEdgeStyle.entries.forEach { edge ->
                                LiquidGlassChip(
                                    label = edge.label,
                                    selected = style.edgeStyle == edge,
                                    onClick = { onUpdate(style.copy(edgeStyle = edge)) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    SettingsHairline()

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Bottom Position", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("${displayedBottomPaddingDp.toInt()} dp", style = MaterialTheme.typography.labelLarge, color = palette.accent)
                        }
                        Slider(
                            value = displayedBottomPaddingDp,
                            onValueChange = { bottomPaddingDragValue = it },
                            onValueChangeFinished = {
                                bottomPaddingDragValue?.let { onUpdate(style.copy(bottomPaddingDp = it)) }
                                bottomPaddingDragValue = null
                            },
                            valueRange = 12f..76f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                            ),
                        )
                    }

                    SettingsHairline()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Bold Text", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Improves readability on bright HDR scenes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = style.bold,
                            onCheckedChange = { onUpdate(style.copy(bold = it)) },
                            backdrop = backdrop,
                        )
                    }

                    LiquidGlassButton(
                        onClick = onReset,
                        backdrop = backdrop,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Reset Subtitle Defaults", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
