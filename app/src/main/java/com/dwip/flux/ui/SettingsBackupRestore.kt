// DEPRECATION suppressions in this file: legacy Slider(value,...) overload and
// PasswordVisualTransformation. Their replacements (SliderState-based Slider,
// BasicSecureTextField) change drag/masking behavior and need a dedicated
// migration + device pass; the deprecated APIs remain functional in this BOM.
@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import com.dwip.flux.data.DownloadService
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

/**
 * Backup & Restore hub section. Self-contained: reads [LocalContext] and owns
 * its status/confirmation state. Restore is two-step: picking a valid backup
 * file arms [confirmRestore]; only a second tap on the restore button imports
 * it (overwriting all prefs) and restarts.
 */
@Composable
internal fun BackupRestoreSection(backdrop: Backdrop) {
    val context = LocalContext.current
    val palette = LocalFluxPalette.current

    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<BackupRestore.BackupData?>(null) }
    val backupScope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            // A new export pick supersedes any armed restore confirmation.
            confirmRestore = false
            pendingRestore = null
            backupScope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val entries = Prefs(context).exportAllEntries()
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException("Could not open the selected file for writing")
                        stream.use { out ->
                            val written = BackupRestore.writeBackupJsonTo(
                                entries,
                                out.bufferedWriter(Charsets.UTF_8),
                                System.currentTimeMillis(),
                            )
                            if (written < 0) throw IllegalStateException("Could not write backup file")
                            written
                        }
                    }
                }
                result.fold(
                    onSuccess = { count ->
                        statusText = "Backup saved ($count entries)"
                        statusIsError = false
                    },
                    onFailure = { e ->
                        statusText = "Backup failed: ${e.message ?: "unknown error"}"
                        statusIsError = true
                    },
                )
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            confirmRestore = false
            pendingRestore = null
            statusText = null
            statusIsError = false
        } else {
            backupScope.launch {
                val data = withContext(Dispatchers.IO) {
                    val text = runCatching {
                        context.contentResolver.openInputStream(uri)?.use { ins ->
                            val cap = BackupRestore.MAX_BACKUP_JSON_CHARS + 1
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (total < cap) {
                                val n = ins.read(buf, 0, minOf(buf.size, cap - total))
                                if (n < 0) break
                                out.write(buf, 0, n)
                                total += n
                            }
                            if (total > BackupRestore.MAX_BACKUP_JSON_CHARS) null
                            else String(out.toByteArray(), Charsets.UTF_8)
                        }
                    }.getOrNull()
                    BackupRestore.parseBackupJson(text)
                }
            if (data == null) {
                confirmRestore = false
                pendingRestore = null
                statusText = "Not a valid Flux backup file."
                statusIsError = true
            } else {
                pendingRestore = data
                confirmRestore = true
                statusIsError = false
                statusText = "Tap Restore again to overwrite ALL current settings " +
                    "(${BackupRestore.entryCount(data)} entries, ${BackupRestore.sensitiveKeys(data).size} sensitive keys). " +
                    "This cannot be undone."
                }
            }
        }
    }

    SettingsGroupSection(title = "Backup & Restore", backdrop = backdrop) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Exports ALL settings, accounts, add-ons, plugins, watchlist & history to one JSON file. Contains tokens — keep it private.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
            )
            LiquidGlassButton(
                onClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    exportLauncher.launch("flux-backup-$stamp.json")
                },
                backdrop = backdrop,
                primaryWhite = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Export backup",
                    color = Color.Black,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            LiquidGlassButton(
                onClick = {
                    val pending = pendingRestore
                    if (confirmRestore && pending != null) {
                        backupScope.launch {
                        val importResult = runCatching {
                            withContext(Dispatchers.IO) { Prefs(context).importAllEntries(pending.entries) }
                        }
                        importResult.fold(
                            onSuccess = {
                                confirmRestore = false
                                pendingRestore = null
                                runCatching { DownloadService.reloadFromPrefs(context.applicationContext) }
                                statusIsError = false
                                statusText = "Restored — restarting…"
                                runCatching {
                                    val intent = context.packageManager
                                        .getLaunchIntentForPackage(context.packageName)
                                        ?.apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                        }
                                    if (intent != null) {
                                        context.startActivity(intent)
                                        Runtime.getRuntime().exit(0)
                                    }
                                }
                                // Reached only when the restart above did not terminate the process.
                                statusText = "Restored — please restart Flux manually."
                            },
                            onFailure = { e ->
                                confirmRestore = false
                                pendingRestore = null
                                statusIsError = true
                                statusText = "Restore failed: ${e.message ?: "unknown error"}"
                            },
                        )
                        }
                    } else {
                        confirmRestore = false
                        pendingRestore = null
                        restoreLauncher.launch(arrayOf("*/*"))
                    }
                },
                backdrop = backdrop,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (confirmRestore) "Tap again to overwrite & restore" else "Restore from backup",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            statusText?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        confirmRestore -> Color(0xFFFFB86C)
                        statusIsError -> Color(0xFFFF7A7A)
                        else -> Color(0xFF6EE7B7)
                    },
                )
            }
        }
    }
}
