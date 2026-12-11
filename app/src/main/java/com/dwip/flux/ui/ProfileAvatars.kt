package com.dwip.flux.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage

data class FluxAvatarPreset(
    val id: String,
    val label: String,
    val bgColor: Long,
    val furColor: Long,
    val accentColor: Long,
    val earStyle: Int, // 0=round bear/cat, 1=tall bunny/fox, 2=horns/owl, 3=hoodie/human
)

val FLUX_AVATAR_PRESETS = listOf(
    FluxAvatarPreset("bram", "Bram", 0xFFE86A8DL, 0xFF9C6644L, 0xFF43384BL, 0),
    FluxAvatarPreset("cow", "Moo", 0xFF8B5CF6L, 0xFFF3F4F6L, 0xFF374151L, 1),
    FluxAvatarPreset("pig", "Pip", 0xFF7DD3FCL, 0xFFF9A8D4L, 0xFF5B9BA8L, 0),
    FluxAvatarPreset("owl", "Hoot", 0xFF0D9488L, 0xFF8B5E3CL, 0xFFFDE68AL, 2),
    FluxAvatarPreset("lion", "Leo", 0xFFA3E635L, 0xFFFBBF24L, 0xFFB45309L, 0),
    FluxAvatarPreset("cat", "Miso", 0xFFF97316L, 0xFFD1D5DBL, 0xFF374151L, 2),
    FluxAvatarPreset("ele", "Dumbo", 0xFFFACC15L, 0xFF9CA3AFL, 0xFFF472B6L, 1),
    FluxAvatarPreset("fox", "Kitsune", 0xFF6EE7B7L, 0xFFEA580CL, 0xFFFFF7EDL, 2),
    FluxAvatarPreset("bunny", "Clover", 0xFFFDA4AFL, 0xFFFFFFFFL, 0xFF38BDF8L, 1),
    FluxAvatarPreset("panda", "Bao", 0xFFF59E0BL, 0xFFF8FAACL, 0xFF1F2937L, 0),
    FluxAvatarPreset("nova", "Nova", 0xFF1E293BL, 0xFFFDE047L, 0xFF6366F1L, 3),
    FluxAvatarPreset("kai", "Kai", 0xFF38BDF8L, 0xFFFED7AAL, 0xFF312E81L, 3),
    FluxAvatarPreset("sora", "Sora", 0xFF34D399L, 0xFFFECDD3L, 0xFF0F766EL, 3),
    FluxAvatarPreset("luna", "Luna", 0xFFC084FCL, 0xFFFDF2F8L, 0xFF1E1B4BL, 3),
    FluxAvatarPreset("milo", "Milo", 0xFFF97316L, 0xFF475569L, 0xFFE2E8F0L, 3),
    FluxAvatarPreset("jade", "Jade", 0xFFEC4899L, 0xFF22D3EEL, 0xFF1E293BL, 3),
)

@Composable
fun ProfileAvatarView(
    avatarId: String,
    customAvatarUrl: String = "",
    fallbackColorHex: Long = 0xFFE86A8DL,
    size: Dp = 72.dp,
    borderColor: Color = Color.White.copy(alpha = 0.25f),
    borderWidth: Dp = 1.5.dp,
    modifier: Modifier = Modifier,
) {
    val preset = FLUX_AVATAR_PRESETS.firstOrNull { it.id == avatarId }
        ?: FLUX_AVATAR_PRESETS.first().copy(bgColor = fallbackColorHex)

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(preset.bgColor))
            .border(borderWidth, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (customAvatarUrl.startsWith("http", ignoreCase = true)) {
            SubcomposeAsyncImage(
                model = customAvatarUrl,
                contentDescription = preset.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = this.size.width
                val h = this.size.height
                val fur = Color(preset.furColor)
                val acc = Color(preset.accentColor)

                // Shoulders / shirt / suit
                drawRoundRect(
                    color = acc,
                    topLeft = Offset(w * 0.16f, h * 0.68f),
                    size = Size(w * 0.68f, h * 0.40f),
                    cornerRadius = CornerRadius(w * 0.24f, w * 0.24f),
                )
                // Collar shirt V-neck
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = w * 0.12f,
                    center = Offset(w * 0.5f, h * 0.77f),
                )

                // Ears
                when (preset.earStyle) {
                    0 -> {
                        drawCircle(fur, radius = w * 0.11f, center = Offset(w * 0.28f, h * 0.28f))
                        drawCircle(fur, radius = w * 0.11f, center = Offset(w * 0.72f, h * 0.28f))
                    }
                    1 -> {
                        drawRoundRect(fur, Offset(w * 0.24f, h * 0.11f), Size(w * 0.14f, h * 0.28f), CornerRadius(w * 0.08f))
                        drawRoundRect(fur, Offset(w * 0.62f, h * 0.11f), Size(w * 0.14f, h * 0.28f), CornerRadius(w * 0.08f))
                    }
                    2 -> {
                        drawCircle(acc, radius = w * 0.10f, center = Offset(w * 0.30f, h * 0.26f))
                        drawCircle(acc, radius = w * 0.10f, center = Offset(w * 0.70f, h * 0.26f))
                    }
                    else -> {
                        // Hair crown
                        drawCircle(acc, radius = w * 0.27f, center = Offset(w * 0.5f, h * 0.40f))
                    }
                }

                // Face
                drawCircle(
                    color = fur,
                    radius = w * 0.24f,
                    center = Offset(w * 0.5f, h * 0.46f),
                )

                // Snout / cheeks
                if (preset.earStyle != 3) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.68f),
                        radius = w * 0.10f,
                        center = Offset(w * 0.5f, h * 0.54f),
                    )
                }

                // Eyes
                drawCircle(Color(0xFF18181B), radius = w * 0.032f, center = Offset(w * 0.41f, h * 0.43f))
                drawCircle(Color(0xFF18181B), radius = w * 0.032f, center = Offset(w * 0.59f, h * 0.43f))
                drawCircle(Color.White, radius = w * 0.011f, center = Offset(w * 0.402f, h * 0.422f))
                drawCircle(Color.White, radius = w * 0.011f, center = Offset(w * 0.582f, h * 0.422f))

                // Smile / nose
                drawCircle(
                    color = if (preset.earStyle != 3) Color(0xFF27272A) else Color(0xFFE11D48).copy(alpha = 0.65f),
                    radius = w * 0.030f,
                    center = Offset(w * 0.5f, if (preset.earStyle != 3) h * 0.51f else h * 0.55f),
                )
            }
        }
    }
}
