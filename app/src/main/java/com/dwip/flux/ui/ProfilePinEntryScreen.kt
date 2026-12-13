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

/**
 * PIN entry gate shown while a profile is locked (switching to a
 * PIN-protected profile, or launching with Require PIN on launch). The
 * integrator renders this over the app while `lockedProfileKey != null`
 * and wires [onVerifyPin] to the ViewModel's profile-PIN verification;
 * [errorMessage] should carry the ViewModel's lockout/wrong-PIN feedback
 * when available. On success the ViewModel clears the lock and this
 * screen simply leaves composition.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilePinEntryScreen(
    profile: HouseholdProfile,
    backdrop: Backdrop,
    onVerifyPin: (String) -> Boolean,
    errorMessage: String? = null,
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = onCancel != null) { onCancel?.invoke() }
    val palette = LocalFluxPalette.current
    var pinInput by remember(profile.id) { mutableStateOf("") }
    var localError by remember(profile.id) { mutableStateOf<String?>(null) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Color.White,
        unfocusedBorderColor = palette.border,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (onCancel != null) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    LiquidGlassOrb(onClick = onCancel, backdrop = backdrop, size = 40.dp) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(19.dp))
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(40.dp))
            }
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = Color(0xFFE50914), modifier = Modifier.size(34.dp))
            ProfileAvatarView(
                avatarId = profile.avatarId,
                customAvatarUrl = profile.customAvatarUrl,
                fallbackColorHex = profile.avatarColorHex,
                size = 84.dp,
            )
            Text(
                text = "Enter PIN for ${profile.name}",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "This profile is PIN protected",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                textAlign = TextAlign.Center,
            )
            OutlinedTextField(
                value = pinInput,
                onValueChange = {
                    // ASCII digits only (see the set-PIN field): non-ASCII
                    // digits from IME/paste could never be typed back on
                    // this keyboard and would permanently lock the profile.
                    pinInput = it.filter { ch -> ch in '0'..'9' }.take(8)
                    localError = null
                },
                label = { Text("PIN") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            val shownError = errorMessage ?: localError
            if (shownError != null) {
                Text(shownError, style = MaterialTheme.typography.labelMedium, color = Color(0xFFFF8FA3))
            }
            LiquidGlassButton(
                onClick = {
                    if (pinInput.length < 4) {
                        localError = "PIN must be 4–8 digits"
                    } else if (onVerifyPin(pinInput)) {
                        pinInput = ""
                        localError = null
                    } else {
                        pinInput = ""
                        localError = "Incorrect PIN"
                    }
                },
                backdrop = backdrop,
                primaryWhite = true,
                isInteractive = pinInput.length >= 4,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Unlock", color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
            if (onCancel != null) {
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textMuted,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}
