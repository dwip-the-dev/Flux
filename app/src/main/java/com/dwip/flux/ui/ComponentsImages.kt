package com.dwip.flux.ui

import android.content.Context
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInExpo
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.ui.glass.LiquidBottomTab
import com.dwip.flux.ui.glass.LiquidBottomTabs
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.kashif_e.backdrop.Backdrop
import java.util.Locale

// Explicit Coil decode buckets. Posters are shown at ~110-130dp wide, so
// 512x768 covers up to ~4x density without decoding the source at full
// resolution; backdrops/hero art use one shared 1080x1620 bucket (hero is
// ~366x540dp at 3x). The explicit memoryCacheKey makes every backdrop
// consumer for a URL (ambient wallpaper, home/detail heroes, row thumbs)
// share a single decode instead of decoding the same URL per size.
internal const val POSTER_REQUEST_WIDTH = 512

internal const val POSTER_REQUEST_HEIGHT = 768

internal const val BACKDROP_REQUEST_WIDTH = 1080

internal const val BACKDROP_REQUEST_HEIGHT = 1620

// Small landscape-row thumbnails (episode stills, history/download rows,
// calendar thumbs) display at <=126dp wide (~504px at 4x). Decoding those
// through the 1080-wide backdrop bucket wasted ~4x the pixels per bitmap
// (and carried the heroes-only crossfade into every scrolling row); a
// 512x512 FIT bucket covers 4x density for those sizes at ~1/4 the memory.
internal const val THUMB_REQUEST_SIZE = 512

/** Poster-bucket request for [url] (no crossfade; rows must not animate on fling). */
fun posterRequest(context: Context, url: String?): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .size(POSTER_REQUEST_WIDTH, POSTER_REQUEST_HEIGHT)
        .memoryCacheKey(url?.let { "poster:$it" })
        .build()

/**
 * Backdrop-bucket request for [url], shared across wallpaper/hero/thumb
 * consumers via one memoryCacheKey+size. Carries the per-request crossfade
 * that used to be global on the ImageLoader (heroes only now).
 */
fun backdropRequest(context: Context, url: String?): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .size(BACKDROP_REQUEST_WIDTH, BACKDROP_REQUEST_HEIGHT)
        .memoryCacheKey(url?.let { "backdrop:$it" })
        .crossfade(160)
        .build()

/** Thumb-bucket request for [url] (no crossfade; rows must not animate on fling). */
fun thumbRequest(context: Context, url: String?): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .size(THUMB_REQUEST_SIZE, THUMB_REQUEST_SIZE)
        .memoryCacheKey(url?.let { "thumb:$it" })
        .build()
