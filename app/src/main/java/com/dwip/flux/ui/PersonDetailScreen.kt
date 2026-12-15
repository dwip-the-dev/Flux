package com.dwip.flux.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.PersonCreditItem
import com.dwip.flux.data.PersonDetail
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.Backdrop

data class PersonUiState(
    val loading: Boolean = false,
    val queryName: String = "",
    val fallbackPhoto: String? = null,
    val person: PersonDetail? = null,
    val error: String? = null,
)

/**
 * TMDB & Addon Actor / Director profile page showing portrait photo, age/birthplace/known-for
 * details, expandable biography, and clickable Popular & Latest filmography carousels.
 */
@Composable
fun PersonDetailScreen(
    state: PersonUiState,
    watchedIds: Set<String> = emptySet(),
    backdrop: Backdrop,
    onBack: () -> Unit,
    onOpenItem: (MediaItem) -> Unit,
    // Optional so existing call sites compile unchanged; integrator wires
    // this to a re-fetch (see report) or the Retry button is a no-op.
    onRetry: () -> Unit = {},
) {
    BackHandler { onBack() }
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val person = state.person
    val displayName = person?.name ?: state.queryName
    val displayPhoto = person?.photo ?: state.fallbackPhoto
    var bioExpanded by remember(displayName) { mutableStateOf(false) }
    val initials = remember(displayName) {
        displayName.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
    }
    val topBarBrush = remember {
        Brush.verticalGradient(
            listOf(Color(0xFF0B0B0D).copy(alpha = 0.92f), Color.Transparent),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0D)),
    ) {
        if (state.loading && person == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(30.dp))
                    Text("Loading ${state.queryName}…", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(top = 64.dp, bottom = 48.dp),
            ) {
                // Header Portrait + Metadata (matches Screenshot)
                item(key = "person_header") {
                    val portraitModel = remember(context, displayPhoto) { posterRequest(context, displayPhoto) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(146.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!displayPhoto.isNullOrBlank()) {
                                AsyncImage(
                                    model = portraitModel,
                                    contentDescription = displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text(
                                    text = initials,
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(modifier = Modifier.height(6.dp))
                        person?.birthdayLine?.let { b ->
                            Text(b, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted, textAlign = TextAlign.Center)
                        }
                        person?.birthPlace?.let { p ->
                            Text(p, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted, textAlign = TextAlign.Center)
                        }
                        person?.knownFor?.let { kf ->
                            Text(kf, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted, textAlign = TextAlign.Center)
                        }

                        val biography = person?.biography
                        if (!biography.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = biography,
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                color = Color.White.copy(alpha = 0.86f),
                                maxLines = if (bioExpanded) Int.MAX_VALUE else 6,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (bioExpanded) "Show Less ▴" else "Show More ▾",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.textMuted,
                                modifier = Modifier
                                    .align(Alignment.Start)
                                    .clickable { bioExpanded = !bioExpanded }
                                    .padding(vertical = 4.dp),
                            )
                        }
                    }
                }

                // Popular Row
                val popular = person?.popularCredits.orEmpty()
                if (popular.isNotEmpty()) {
                    item(key = "person_popular") {
                        Spacer(modifier = Modifier.height(22.dp))
                        PersonCreditCarousel(
                            title = "Popular",
                            credits = popular,
                            watchedIds = watchedIds,
                            onClick = onOpenItem,
                        )
                    }
                }

                // Latest Row
                val latest = person?.latestCredits.orEmpty()
                if (latest.isNotEmpty()) {
                    item(key = "person_latest") {
                        Spacer(modifier = Modifier.height(22.dp))
                        PersonCreditCarousel(
                            title = "Latest",
                            credits = latest,
                            watchedIds = watchedIds,
                            onClick = onOpenItem,
                        )
                    }
                }

                if (popular.isEmpty() && latest.isEmpty() && !state.loading) {
                    item(key = "person_empty") {
                        Spacer(modifier = Modifier.height(28.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = state.error ?: "No credits found across installed addons for $displayName.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted,
                                textAlign = TextAlign.Center,
                            )
                            if (state.error != null) {
                                Spacer(modifier = Modifier.height(14.dp))
                                LiquidGlassChip(
                                    label = "Retry",
                                    selected = false,
                                    onClick = onRetry,
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Smooth top bar gradient & floating Back Orb
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(88.dp)
                .background(topBarBrush),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            LiquidGlassOrb(onClick = onBack, backdrop = backdrop, size = 42.dp) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun PersonCreditCarousel(
    title: String,
    credits: List<PersonCreditItem>,
    watchedIds: Set<String>,
    onClick: (MediaItem) -> Unit,
) {
    val palette = LocalFluxPalette.current
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        // Occurrence-suffixed keys: the same title can arrive twice when
        // addons/TMDB both credit it, and a duplicate LazyRow key throws.
        val keyedCredits = remember(credits) {
            occurrenceKeyed(credits) { "${it.mediaItem.id}_${it.characterOrJob.orEmpty()}" }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                keyedCredits,
                key = { it.first },
                contentType = { "person_credit" },
            ) { (_, credit) ->
                val mi = credit.mediaItem
                val key = mi.imdbId ?: mi.id
                val isWatched = mi.id in watchedIds || key in watchedIds
                Column(
                    modifier = Modifier
                        .animateItem(
                            placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                            fadeInSpec = tween(220),
                        )
                        .width(122.dp),
                ) {
                    NuvioPosterCard(
                        item = mi,
                        onClick = { onClick(mi) },
                        compact = true,
                        isWatched = isWatched,
                        modifier = Modifier.width(122.dp),
                    )
                    val subLine = remember(mi.year, credit.characterOrJob) {
                        listOfNotNull(mi.year, credit.characterOrJob).joinToString(" · ")
                    }
                    if (subLine.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
