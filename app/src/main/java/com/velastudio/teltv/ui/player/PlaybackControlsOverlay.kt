package com.velastudio.teltv.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.velastudio.teltv.ui.theme.TelTvYellow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Button
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.velastudio.teltv.util.MediaTitleCleaner
import java.util.concurrent.TimeUnit

@Composable
fun PlaybackControlsOverlay(
    title: String,
    isPlaying: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    skipIncrementMs: Long,
    visible: Boolean,
    onPlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPlayPrevious: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    shuffleEnabled: Boolean = false,
    onToggleShuffle: (() -> Unit)? = null,
    onOpenTracks: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onOpenExternal: (() -> Unit)?,
    autoPlayNext: Boolean,
    onToggleAutoPlay: () -> Unit,
    onOpenSkipChooser: (() -> Unit)? = null,
    playbackSpeed: Float = PlaybackSpeedPolicy.DEFAULT,
    onOpenPlaybackSpeed: () -> Unit = {},
    isFavorite: Boolean = false,
    favoriteEnabled: Boolean = true,
    onToggleFavorite: (() -> Unit)? = null,
    playPauseModifier: Modifier = Modifier
) {
    val cleanTitle = remember(title) { MediaTitleCleaner.clean(title) }
    // Leave room for two matching toggle pills on phones and smaller landscape emulators.
    val screenWidth = LocalConfiguration.current.screenWidthDp
    val compactTransport = onToggleShuffle != null && screenWidth < 800
    val tightTransport = compactTransport && screenWidth < 600
    val sidePadding = when {
        tightTransport -> 10.dp
        compactTransport -> 20.dp
        else -> 48.dp
    }
    val transportGap = when {
        onToggleShuffle == null -> 32.dp
        tightTransport -> 4.dp
        compactTransport -> ((screenWidth - 610) / 6).coerceIn(4, 26).dp
        else -> ((screenWidth - 680) / 6).coerceIn(6, 32).dp
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                        startY = 0.35f
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = sidePadding, vertical = 28.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(cleanTitle, modifier = Modifier.weight(1f).padding(end = 16.dp)
                            .basicMarquee(iterations = Int.MAX_VALUE),
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
                        style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (onOpenSkipChooser != null) PlayerPillButton(
                            text = "Skip: ${com.velastudio.teltv.player.SeekSteps.badge(skipIncrementMs)}",
                            onClick = onOpenSkipChooser
                        )
                        PlayerPillButton(
                            text = "Playback: ${PlaybackSpeedPolicy.label(playbackSpeed)}",
                            onClick = onOpenPlaybackSpeed
                        )
                        ControlButton(
                            icon = Icons.Filled.AspectRatio,
                            contentDescription = "Aspect Ratio",
                            onClick = onCycleAspectRatio
                        )
                        ControlButton(
                            icon = Icons.Filled.Subtitles,
                            contentDescription = "Audio & Subtitles",
                            onClick = onOpenTracks
                        )
                        if (onToggleFavorite != null) PlayerFavoriteButton(
                            isFavorite = isFavorite,
                            enabled = favoriteEnabled,
                            onClick = onToggleFavorite
                        )
                        if (onOpenExternal != null) ControlButton(
                            icon = Icons.Filled.OpenInNew,
                            contentDescription = "Open in External Player",
                            onClick = onOpenExternal
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))

                val progress = if (durationMs > 0) currentPositionMs.toFloat() / durationMs else 0f
                androidx.compose.material3.LinearProgressIndicator(
                    progress = progress,
                    modifier = Modifier.fillMaxWidth().height(4.dp)
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatMs(currentPositionMs), color = Color.White)
                    Text(formatMs(durationMs), color = Color.White)
                }

                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onPlayPrevious != null) {
                        ControlButton(
                            icon = Icons.Filled.SkipPrevious,
                            contentDescription = "Previous Episode",
                            compact = tightTransport,
                            onClick = onPlayPrevious
                        )
                        Spacer(Modifier.width(transportGap))
                    }
                    ControlButton(
                        icon = when {
                            skipIncrementMs >= 60_000 -> Icons.Filled.FastRewind
                            skipIncrementMs >= 30_000 -> Icons.Filled.Replay30
                            skipIncrementMs >= 10_000 -> Icons.Filled.Replay10
                            else -> Icons.Filled.Replay5
                        },
                        contentDescription = "Skip back ${com.velastudio.teltv.player.SeekSteps.label(skipIncrementMs)}",
                        compact = tightTransport,
                        onClick = onSkipBack
                    )
                    Spacer(Modifier.width(transportGap))
                    ControlButton(
                        icon = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        onClick = onPlayPause,
                        large = true,
                        compact = tightTransport,
                        modifier = playPauseModifier
                    )
                    Spacer(Modifier.width(transportGap))
                    ControlButton(
                        icon = when {
                            skipIncrementMs >= 60_000 -> Icons.Filled.FastForward
                            skipIncrementMs >= 30_000 -> Icons.Filled.Forward30
                            skipIncrementMs >= 10_000 -> Icons.Filled.Forward10
                            else -> Icons.Filled.Forward5
                        },
                        contentDescription = "Skip forward ${com.velastudio.teltv.player.SeekSteps.label(skipIncrementMs)}",
                        compact = tightTransport,
                        onClick = onSkipForward
                    )
                    if (onPlayNext != null) {
                        Spacer(Modifier.width(transportGap))
                        ControlButton(
                            icon = Icons.Filled.SkipNext,
                            contentDescription = "Next Episode",
                            compact = tightTransport,
                            onClick = onPlayNext
                        )
                    }
                    if (onToggleShuffle != null) {
                        Spacer(Modifier.width(transportGap))
                        TransportTogglePill(
                            name = "Shuffle", icon = Icons.Filled.Shuffle,
                            active = shuffleEnabled, compact = compactTransport, onClick = onToggleShuffle,
                        )
                    }
                    Spacer(Modifier.width(transportGap))
                    TransportTogglePill(
                        name = "Autoplay", icon = Icons.Filled.PlaylistPlay,
                        active = autoPlayNext, compact = compactTransport, onClick = onToggleAutoPlay,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransportTogglePill(
    name: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = if (compact) Modifier.widthIn(min = 124.dp) else Modifier,
        colors = ButtonDefaults.colors(
            containerColor = if (active) TelTvYellow else Color.White.copy(alpha = 0.15f),
            focusedContainerColor = if (active) Color(0xFFFFD54F) else Color.White,
            contentColor = if (active) Color.Black else Color.White,
            focusedContentColor = Color.Black,
        ),
        contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 6.dp) else ButtonDefaults.ContentPadding,
    ) {
        Icon(icon, contentDescription = null, modifier = if (compact) Modifier.size(18.dp) else Modifier)
        Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
        Text(
            text = "$name: ${if (active) "ON" else "OFF"}",
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** Compact text pill for the player overlay; the default TV button is sized for settings screens. */
@Composable
private fun PlayerPillButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun PlayerFavoriteButton(isFavorite: Boolean, enabled: Boolean, onClick: () -> Unit) {
    ControlButton(
        icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
        contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
        onClick = onClick,
        enabled = enabled,
        iconTint = if (isFavorite) Color(0xFFFF5252) else null,
        modifier = Modifier.semantics { stateDescription = if (isFavorite) "Favorite" else "Not favorite" }
    )
}

@Composable
private fun ControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    large: Boolean = false,
    compact: Boolean = false,
    active: Boolean = false,
    enabled: Boolean = true,
    iconTint: Color? = null,
    modifier: Modifier = Modifier
) {
    val size = when {
        compact && large -> 60.dp
        compact -> 46.dp
        large -> 72.dp
        else -> 52.dp
    }
    var isFocused by remember { mutableStateOf(false) }

    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .size(size)
            .onFocusChanged { isFocused = it.isFocused }
            .background(
                color = when {
                    isFocused && active -> TelTvYellow
                    isFocused -> Color.White
                    active -> TelTvYellow.copy(alpha = 0.85f)
                    else -> Color.White.copy(alpha = 0.15f)
                },
                shape = CircleShape
            ),
        colors = IconButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (active && !isFocused) Color.Black else Color.White,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = Color.Black
        )
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = iconTint ?: if (isFocused || (active && !isFocused)) Color.Black else Color.White
        )
    }
}

private fun formatMs(ms: Long): String {
    val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(ms.coerceAtLeast(0))
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
