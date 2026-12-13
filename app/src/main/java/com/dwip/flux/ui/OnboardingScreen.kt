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
 * First-time onboarding screen shown once on first launch right after the FLUX F-zoom intro,
 * letting users personalize their initial account/profile and connect Trakt in one tap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirstLaunchOnboardingScreen(
    backdrop: Backdrop,
    onConnectTraktOneTap: () -> Unit,
    traktStatusMessage: String? = null,
    traktConnected: Boolean,
    traktUsername: String,
    onComplete: (name: String, avatarId: String, customUrl: String) -> Unit,
) {
    val palette = LocalFluxPalette.current
    var name by remember { mutableStateOf("Dwip") }
    var selectedAvatarId by remember { mutableStateOf("bram") }
    var customUrl by remember { mutableStateOf("") }
    val debouncedCustomUrl = rememberDebouncedAvatarUrl(customUrl)

    val selectedPreset = FLUX_AVATAR_PRESETS.firstOrNull { it.id == selectedAvatarId } ?: FLUX_AVATAR_PRESETS.first()
    var avatarsExpanded by remember { mutableStateOf(false) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Color.White,
        unfocusedBorderColor = palette.border,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFFE50914).copy(alpha = 0.22f), Color.Transparent),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("FLUX", color = Color(0xFFE50914), fontSize = 26.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            Text(
                text = "Create Your Profile",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Choose your profile name, avatar, and optional 1-tap Trakt sync.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                textAlign = TextAlign.Center,
            )

            ProfileAvatarView(
                avatarId = selectedAvatarId,
                customAvatarUrl = debouncedCustomUrl,
                fallbackColorHex = selectedPreset.bgColor,
                size = 96.dp,
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text("Profile Name") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )

            // Folded Choose an avatar row by default
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 18.dp,
                lightweight = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { avatarsExpanded = !avatarsExpanded },
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Choose an avatar (${selectedPreset.label})", style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Icon(if (avatarsExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                    }
                    AnimatedVisibility(visible = avatarsExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                FLUX_AVATAR_PRESETS.take(12).forEach { preset ->
                                    val chosen = selectedAvatarId == preset.id
                                    ProfileAvatarView(
                                        avatarId = preset.id,
                                        size = 54.dp,
                                        borderColor = if (chosen) Color.White else Color.White.copy(alpha = 0.16f),
                                        borderWidth = if (chosen) 2.5.dp else 1.dp,
                                        modifier = Modifier.clickable {
                                            selectedAvatarId = preset.id
                                            customUrl = ""
                                        },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = customUrl,
                                onValueChange = { customUrl = it.take(2048) },
                                label = { Text("Custom Avatar Image URL (optional)") },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            LiquidGlassButton(
                onClick = onConnectTraktOneTap,
                backdrop = backdrop,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Sync, contentDescription = null, tint = if (traktConnected) Color(0xFF6EE7B7) else Color(0xFFFF4F6D), modifier = Modifier.size(18.dp))
                Text(
                    text = if (traktConnected) "Trakt Connected (@${traktUsername.ifBlank { "user" }})" else "Sign in with Trakt (1-Tap, No API Needed)",
                    color = if (traktConnected) Color(0xFF6EE7B7) else Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            traktStatusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFF8FA3),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            LiquidGlassButton(
                onClick = {
                    onComplete(
                        name.trim().ifBlank { "Main" },
                        selectedAvatarId,
                        customUrl.trim(),
                    )
                },
                backdrop = backdrop,
                primaryWhite = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Start Watching Flux", color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}
