// PasswordVisualTransformation is deprecated in favor of BasicSecureTextField;
// migrating the PIN fields changes masking/UX and needs a device pass — the
// deprecated transformation remains functional in this BOM.
@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.HouseholdProfile
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SimklPinCode
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.TraktDeviceCode
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop
import kotlinx.coroutines.delay

@Composable
internal fun ProfileStatTile(
    icon: ImageVector,
    value: String,
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    Column(
        modifier = Modifier
            .width(96.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF16161A))
            .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.ExtraBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.textMuted, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditProfileFullOverlay(
    profile: HouseholdProfile,
    addons: List<StremioAddonConfig>,
    backdrop: Backdrop,
    onSave: (HouseholdProfile) -> Unit,
    onDismiss: () -> Unit,
    // Profile PIN management (defaults keep the overlay inert until wired):
    hasPin: Boolean = false,
    lockSettingsWithPin: Boolean = false,
    requirePinOnLaunch: Boolean = false,
    onSetPin: (String) -> Unit = {},
    onClearPin: () -> Unit = {},
    onUpdateRequirePinOnLaunch: (Boolean) -> Unit = {},
    onUpdateLockSettingsWithPin: (Boolean) -> Unit = {},
    onLockNow: () -> Unit = {},
) {
    BackHandler { onDismiss() }
    val palette = LocalFluxPalette.current
    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var usePrimaryAddons by remember(profile.id) { mutableStateOf(profile.usePrimaryAddons) }
    var customUrl by remember(profile.id) { mutableStateOf(profile.customAvatarUrl) }
    var avatarId by remember(profile.id) { mutableStateOf(profile.avatarId) }
    var urlExpanded by remember { mutableStateOf(false) }
    var avatarGridExpanded by remember { mutableStateOf(false) }
    var pinInput by remember(profile.id) { mutableStateOf("") }
    var pinMessage by remember(profile.id) { mutableStateOf<String?>(null) }
    val debouncedCustomUrl = rememberDebouncedAvatarUrl(customUrl, profile.id)

    val selectedPreset = FLUX_AVATAR_PRESETS.firstOrNull { it.id == avatarId } ?: FLUX_AVATAR_PRESETS.first()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Color.White,
        unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LiquidGlassOrb(onClick = onDismiss, backdrop = backdrop, size = 40.dp) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(19.dp))
                    }
                    Text("Edit Profile", style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Black)
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable {
                                onSave(
                                    profile.copy(
                                        name = name.trim().ifBlank { profile.name },
                                        avatarId = avatarId,
                                        avatarColorHex = selectedPreset.bgColor,
                                        customAvatarUrl = customUrl.trim(),
                                        usePrimaryAddons = usePrimaryAddons,
                                    ),
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = "Save Profile", tint = Color.Black, modifier = Modifier.size(20.dp))
                    }
                }
            }

            // Card 1: Preview + Name + Primary Addons
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF141417))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ProfileAvatarView(avatarId = avatarId, customAvatarUrl = debouncedCustomUrl, fallbackColorHex = selectedPreset.bgColor, size = 68.dp)
                        Column {
                            Text(name.ifBlank { profile.name }, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Avatar: ${selectedPreset.label}", style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                        }
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it.take(64) }, label = { Text("Profile Name") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Use Primary Addons", style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("Share main profile's addon setup cleanly", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        }
                        LiquidGlassToggle(checked = usePrimaryAddons, onCheckedChange = { usePrimaryAddons = it }, backdrop = backdrop)
                    }
                }
            }

            // Card 2: Custom Avatar URL (folded by default)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF141417))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                        .clickable { urlExpanded = !urlExpanded }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Custom avatar URL", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                        Icon(if (urlExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                    }
                    AnimatedVisibility(visible = urlExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Paste an image link, or leave blank to use built-in avatars.", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            OutlinedTextField(value = customUrl, onValueChange = { customUrl = it.take(2048) }, placeholder = { Text("https://example.com/avatar.png") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            // Card 3: 4-Column Built-in Avatar Grid (folded by default to keep Edit UI uncluttered)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF141417))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                        .clickable { avatarGridExpanded = !avatarGridExpanded }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Choose an avatar (${selectedPreset.label})", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                        Icon(if (avatarGridExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                    }
                    AnimatedVisibility(visible = avatarGridExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FLUX_AVATAR_PRESETS.chunked(4).forEach { rowPresets ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                    rowPresets.forEach { preset ->
                                        val active = avatarId == preset.id
                                        ProfileAvatarView(
                                            avatarId = preset.id,
                                            size = 64.dp,
                                            borderColor = if (active) Color.White else Color.White.copy(alpha = 0.18f),
                                            borderWidth = if (active) 2.5.dp else 1.dp,
                                            modifier = Modifier.clickable {
                                                avatarId = preset.id
                                                customUrl = ""
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Card 4: Profile PIN (optional gate when switching to / launching this profile)
            item {
                val pinFieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.White,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF141417))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Profile PIN", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(
                                text = if (hasPin) "PIN set · required when switching to this profile" else "No PIN · anyone can open this profile",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                    }
                    OutlinedTextField(
                        value = pinInput,
                        // ASCII digits only: Char::isDigit also accepts e.g.
                        // Arabic-Indic/Devanagari digits via IME/paste, which
                        // the NumberPassword keyboard can never re-type —
                        // a PIN set that way could never be entered again.
                        onValueChange = { pinInput = it.filter { ch -> ch in '0'..'9' }.take(8) },
                        label = { Text(if (hasPin) "New PIN (4–8 digits)" else "Set a PIN (4–8 digits)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        colors = pinFieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiquidGlassButton(
                            onClick = {
                                if (pinInput.length in 4..8) {
                                    onSetPin(pinInput)
                                    pinInput = ""
                                    pinMessage = "PIN saved"
                                } else {
                                    pinMessage = "PIN must be 4–8 digits"
                                }
                            },
                            backdrop = backdrop,
                            isInteractive = pinInput.length in 4..8,
                        ) {
                            Text(if (hasPin) "Change PIN" else "Set PIN", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        if (hasPin) {
                            LiquidGlassButton(
                                onClick = {
                                    onClearPin()
                                    pinInput = ""
                                    pinMessage = "PIN removed"
                                },
                                backdrop = backdrop,
                            ) {
                                Text("Remove PIN", color = Color(0xFFFF8FA3), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    pinMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Require PIN on launch", style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("Ask for this profile's PIN when the app opens", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        }
                        LiquidGlassToggle(checked = requirePinOnLaunch, onCheckedChange = onUpdateRequirePinOnLaunch, backdrop = backdrop)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Lock Settings with PIN", style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (hasPin) "Settings reuses this profile's PIN" else "Set a PIN first",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                        LiquidGlassToggle(
                            checked = hasPin && lockSettingsWithPin,
                            onCheckedChange = { enabled ->
                                if (enabled && !hasPin) {
                                    pinMessage = "Set a profile PIN first"
                                } else {
                                    onUpdateLockSettingsWithPin(enabled)
                                }
                            },
                            backdrop = backdrop,
                        )
                    }
                    if (hasPin) {
                        LiquidGlassButton(
                            onClick = onLockNow,
                            backdrop = backdrop,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Lock profile now", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
