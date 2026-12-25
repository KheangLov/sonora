@file:OptIn(ExperimentalFoundationApi::class)

package com.sonora.music.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One set of sizes for every card, tile and row, so lists line up and nothing jumps when
 * titles are long, short or missing.
 */
object CardSize {
    /** Width (and artwork height) of a card in a horizontal row on Home. */
    val Width: Dp = 148.dp
    /** Corner of a card's artwork. */
    val Corner: Dp = 12.dp
    /** Gap between a card's artwork and its text. */
    val TextGap: Dp = 8.dp
    /** Space between cards in a row. */
    val Spacing: Dp = 14.dp

    /** Artwork or icon tile at the start of a list row. */
    val ListArt: Dp = 56.dp
    /** Corner of list-row artwork. */
    val ListCorner: Dp = 8.dp
    /** Height of a list row with artwork (songs, playlists, library tiles). */
    val ListRow: Dp = 72.dp

    /** Icon box at the start of a settings row. */
    val SettingIcon: Dp = 40.dp
    /** Smallest height of a settings row. */
    val SettingRow: Dp = 64.dp
    /** Smallest height of a plain one-line row (search history, suggestions). */
    val PlainRow: Dp = 56.dp

    /** Corner of filled tiles and banners (genre tiles, recent tiles, offline banner). */
    val Tile: Dp = 14.dp
}

/**
 * Title and subtitle under a card. The title always takes one line and the subtitle always takes
 * two, so every card in a row is the same height whatever its text.
 */
@Composable
fun CardCaption(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    centered: Boolean = false,
) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    Column(modifier.fillMaxWidth()) {
        Text(
            title.ifBlank { "Untitled" },
            style = MaterialTheme.typography.titleSmall,
            color = titleColor,
            textAlign = align,
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = align,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A card for a horizontal row: square artwork (round for artists) with [CardCaption] under it.
 * [overlay] draws on top of the artwork (playing bars, badges).
 */
@Composable
fun MediaCard(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    circle: Boolean = false,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    placeholder: ImageVector = Icons.Rounded.MusicNote,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val corner = if (circle) CardSize.Width / 2 else CardSize.Corner
    Column(
        modifier
            .width(CardSize.Width)
            .pressScale(interaction)
            .clip(RoundedCornerShape(CardSize.Corner))
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(Modifier.size(CardSize.Width).clip(if (circle) CircleShape else RoundedCornerShape(corner))) {
            Artwork(artworkUrl, Modifier.fillMaxSize(), corner, 420, placeholder)
            overlay()
        }
        Spacer(Modifier.height(CardSize.TextGap))
        CardCaption(title, subtitle, titleColor = titleColor, centered = circle)
    }
}

/** Placeholder with the same size as a [MediaCard], for loading rows. */
@Composable
fun SkeletonCard() {
    Column(Modifier.width(CardSize.Width)) {
        Box(Modifier.size(CardSize.Width).shimmer(CardSize.Corner))
        Spacer(Modifier.height(CardSize.TextGap + 3.dp))
        Box(Modifier.fillMaxWidth(0.8f).height(14.dp).shimmer(4.dp))
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(0.55f).height(12.dp).shimmer(4.dp))
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * A list row with artwork or an icon tile at the start: the same height as a song row, with a
 * one-line title and a one-line subtitle.
 */
@Composable
fun MediaListRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
    leading: @Composable BoxScope.() -> Unit,
    subtitleLeading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = CardSize.ListRow)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(CardSize.ListArt), contentAlignment = Alignment.Center, content = leading)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title.ifBlank { "Untitled" },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                subtitleLeading?.invoke()
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

/**
 * A settings row: icon box, one-line title, subtitle of up to two lines, optional trailing control
 * (a switch). Used in Library, Offline & storage and Appearance so they all look the same.
 */
@Composable
fun SettingsRow(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = CardSize.SettingRow)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(CardSize.SettingIcon).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(14.dp))
        } else {
            Spacer(Modifier.width(4.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}
