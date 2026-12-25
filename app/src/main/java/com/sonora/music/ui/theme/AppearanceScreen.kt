package com.sonora.music.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.music.AppGraph
import com.sonora.music.ui.components.Artwork
import com.sonora.music.ui.components.SettingsRow
import com.sonora.music.ui.components.pressScale
import com.sonora.music.ui.components.rememberEntranceTracker
import com.sonora.music.ui.components.riseIn
import com.sonora.music.ui.player.AuroraBackdrop
import com.sonora.music.ui.player.PlayPauseGlyph
import com.sonora.music.ui.player.rememberPlayerPulse
import kotlinx.coroutines.delay

/**
 * Appearance: pick a color theme, how dark the background is, the player style and how much
 * the app moves. Everything previews live at the top and applies at once (no save button).
 */
@Composable
fun AppearanceScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val settings by ThemeStore.settings.collectAsStateWithLifecycle()
    val motion = LocalMotion.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val entrance = rememberEntranceTracker()
    val systemOff = remember { systemAnimationsOff(context) }
    fun pick(block: (ThemeSettings) -> ThemeSettings) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        ThemeStore.update(block)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding + 24.dp)) {
        item(key = "header") {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("Appearance", style = MaterialTheme.typography.headlineMedium)
            }
        }
        item(key = "preview") { LivePreview(settings, Modifier.riseIn(entrance, "preview", 0)) }

        item(key = "color_title") { SectionTitle("Color", "Tints buttons, the playing song, the glow and the nav bar") }
        val palettes = PaletteId.entries
        palettes.chunked(2).forEachIndexed { row, pair ->
            item(key = "palette_$row") {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 5.dp).riseIn(entrance, "palette_$row", row + 1),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { p ->
                        val available = p != PaletteId.SYSTEM || Build.VERSION.SDK_INT >= 31
                        PaletteCard(
                            palette = p,
                            selected = settings.palette == p,
                            available = available,
                            modifier = Modifier.weight(1f),
                        ) { if (available) pick { it.copy(palette = p) } }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        item(key = "surface_title") { SectionTitle("Background", "How dark the app is behind everything") }
        item(key = "surface") {
            val colors = resolveThemeColors(settings.palette)
            Row(Modifier.padding(horizontal = 16.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SurfaceStyle.entries.forEach { style ->
                    SurfaceCard(style, colors, settings.surface == style, Modifier.weight(1f).fillMaxHeight()) {
                        pick { it.copy(surface = style) }
                    }
                }
            }
        }

        item(key = "player_title") { SectionTitle("Now Playing", "The look of the full-screen player") }
        item(key = "player") {
            Row(Modifier.padding(horizontal = 16.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlayerStyle.entries.forEach { style ->
                    OptionCard(
                        title = style.label,
                        subtitle = style.blurb,
                        selected = settings.player == style,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        art = { PlayerStyleArt(style) },
                    ) { pick { it.copy(player = style) } }
                }
            }
        }
        item(key = "reactive") {
            SwitchRow(
                title = "Glow moves with the music",
                subtitle = if (motion.decorative) "The player's light pulses with the beat and bass"
                else "Needs Motion set to Full",
                checked = settings.reactive,
                enabled = motion.decorative,
            ) { checked -> pick { it.copy(reactive = checked) } }
        }

        item(key = "motion_title") { SectionTitle("Motion", "Animations, transitions and effects") }
        item(key = "motion") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MotionLevel.entries.forEach { level ->
                    MotionRow(level, settings.motion == level) { pick { it.copy(motion = level) } }
                }
                if (systemOff) {
                    Text(
                        "Android's \"Remove animations\" setting is on, so Sonora stays still whatever you pick here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A tiny Now Playing that wears the current settings, so you see a theme before you leave. */
@Composable
private fun LivePreview(settings: ThemeSettings, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val motion = LocalMotion.current
    val pulse = rememberPlayerPulse(running = true, reactive = false)
    // The demo play button toggles by itself, to show off the morph.
    var playing by remember { mutableStateOf(true) }
    LaunchedEffect(motion.enabled) {
        while (motion.enabled) {
            delay(1_800)
            playing = !playing
        }
    }
    val current = AppGraph.player.state.value.current
    Box(
        modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(236.dp)
            .clip(RoundedCornerShape(28.dp))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp)),
    ) {
        AuroraBackdrop(
            accent = scheme.primary,
            secondary = scheme.secondary,
            tertiary = scheme.tertiary,
            background = scheme.background,
            pulse = pulse,
        )
        Column(Modifier.fillMaxSize().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shape = if (settings.player == PlayerStyle.VINYL) CircleShape else RoundedCornerShape(14.dp)
                Box(
                    Modifier.size(92.dp).clip(shape)
                        .background(Brush.linearGradient(listOf(scheme.primary, scheme.secondary, scheme.tertiary))),
                    contentAlignment = Alignment.Center,
                ) {
                    if (current != null) {
                        Artwork(current.thumbnail, Modifier.fillMaxSize(), 0.dp, 300)
                    } else {
                        Icon(Icons.Rounded.MusicNote, null, tint = onColor(scheme.primary), modifier = Modifier.size(40.dp))
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        current?.title ?: "Midnight Drive",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        current?.artist ?: "Sonora",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.7f),
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        settings.palette.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            // progress
            Box(
                Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f))
            ) {
                Box(Modifier.fillMaxWidth(0.42f).fillMaxHeight().clip(CircleShape).background(scheme.primary))
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.SkipPrevious, null, Modifier.size(30.dp))
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(scheme.primary),
                    contentAlignment = Alignment.Center,
                ) { PlayPauseGlyph(playing, scheme.onPrimary, Modifier.size(28.dp)) }
                Icon(Icons.Rounded.SkipNext, null, Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun PaletteCard(
    palette: PaletteId,
    selected: Boolean,
    available: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val motion = LocalMotion.current
    val colors = resolveThemeColors(palette)
    val interaction = remember { MutableInteractionSource() }
    val border by animateColorAsState(
        if (selected) colors.accent else Color.White.copy(alpha = 0.06f),
        motion.tween(250), label = "paletteBorder",
    )
    val borderWidth by animateDpAsState(if (selected) 2.dp else 1.dp, motion.tween(250), label = "paletteBorderW")
    Row(
        modifier
            .pressScale(interaction)
            .height(84.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        lerp(MaterialTheme.colorScheme.surfaceContainerHigh, colors.accent, if (selected) 0.16f else 0.05f),
                        MaterialTheme.colorScheme.surfaceContainer,
                    )
                )
            )
            .border(borderWidth, border, RoundedCornerShape(22.dp))
            .clickable(interactionSource = interaction, indication = LocalIndication.current, enabled = available, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (palette == PaletteId.ARTWORK) {
                val current = AppGraph.player.state.value.current
                Box(Modifier.size(44.dp).clip(CircleShape).border(2.dp, colors.accent, CircleShape)) {
                    if (current != null) Artwork(current.thumbnail, Modifier.fillMaxSize(), 22.dp, 120)
                    else Icon(Icons.Rounded.Image, null, tint = colors.accent, modifier = Modifier.align(Alignment.Center))
                }
            } else {
                PaletteOrb(colors, Modifier.size(46.dp))
            }
            // Check badge pops in on the selected theme.
            val badge by animateFloatAsState(
                if (selected) 1f else 0f,
                motion.spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                label = "checkBadge",
            )
            if (selected || badge > 0.01f) {
                Box(
                    Modifier.align(Alignment.BottomEnd)
                        .graphicsLayer {
                            scaleX = badge
                            scaleY = badge
                            alpha = badge.coerceIn(0f, 1f)
                        }
                        .size(20.dp).clip(CircleShape).background(colors.accent)
                        .border(2.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Check, null, tint = onColor(colors.accent), modifier = Modifier.size(13.dp)) }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                palette.label,
                style = MaterialTheme.typography.titleSmall,
                color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                if (available) palette.tagline else "Needs Android 12 or newer",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Three overlapping discs of a theme's colors. */
@Composable
private fun PaletteOrb(colors: ThemeColors, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val r = size.minDimension * 0.3f
        drawCircle(colors.tertiary, r, Offset(size.width * 0.66f, size.height * 0.68f))
        drawCircle(colors.secondary, r, Offset(size.width * 0.34f, size.height * 0.68f))
        drawCircle(
            Brush.radialGradient(listOf(lerp(colors.accent, Color.White, 0.35f), colors.accent), Offset(size.width * 0.45f, size.height * 0.25f), r * 1.4f),
            r * 1.12f,
            Offset(size.width * 0.5f, size.height * 0.38f),
        )
    }
}

@Composable
private fun SurfaceCard(style: SurfaceStyle, colors: ThemeColors, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val preview = remember(colors, style) { sonoraScheme(colors, style) }
    OptionCard(
        title = style.label,
        subtitle = style.blurb,
        selected = selected,
        modifier = modifier,
        art = {
            Box(
                Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(12.dp)).background(preview.background)
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                    .padding(8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.fillMaxWidth(0.8f).height(10.dp).clip(CircleShape).background(preview.surfaceContainerHigh))
                    Box(Modifier.fillMaxWidth(0.55f).height(10.dp).clip(CircleShape).background(preview.surfaceContainerHigh))
                }
                Box(Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(preview.primary))
            }
        },
        onClick = onClick,
    )
}

@Composable
private fun PlayerStyleArt(style: PlayerStyle) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(12.dp))
            .background(Brush.verticalGradient(listOf(lerp(scheme.primary, Color.Black, 0.45f), scheme.background))),
        contentAlignment = Alignment.Center,
    ) {
        if (style == PlayerStyle.VINYL) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Color(0xFF0B0B0D))
                    .drawBehind {
                        drawCircle(Color.White.copy(alpha = 0.06f), size.minDimension * 0.42f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
                        drawCircle(Color.White.copy(alpha = 0.06f), size.minDimension * 0.34f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
                        drawCircle(scheme.primary, size.minDimension * 0.18f)
                    },
            )
        } else {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(scheme.primary, scheme.secondary))),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Album, null, tint = onColor(scheme.primary), modifier = Modifier.size(22.dp)) }
        }
    }
}

@Composable
private fun OptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    art: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val motion = LocalMotion.current
    val primary = MaterialTheme.colorScheme.primary
    val interaction = remember { MutableInteractionSource() }
    val border by animateColorAsState(
        if (selected) primary else Color.White.copy(alpha = 0.06f),
        motion.tween(250), label = "optionBorder",
    )
    Column(
        modifier
            .pressScale(interaction)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) lerp(MaterialTheme.colorScheme.surfaceContainerHigh, primary, 0.1f) else MaterialTheme.colorScheme.surfaceContainer)
            .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(20.dp))
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(10.dp),
    ) {
        art()
        Spacer(Modifier.height(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            minLines = 2,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MotionRow(level: MotionLevel, selected: Boolean, onClick: () -> Unit) {
    val motion = LocalMotion.current
    val primary = MaterialTheme.colorScheme.primary
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (selected) lerp(MaterialTheme.colorScheme.surfaceContainerHigh, primary, 0.14f) else MaterialTheme.colorScheme.surfaceContainer,
        motion.tween(250), label = "motionBg",
    )
    Row(
        Modifier
            .pressScale(interaction, 0.97f)
            .fillMaxWidth()
            .heightIn(min = com.sonora.music.ui.components.CardSize.SettingRow)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(level.label, style = MaterialTheme.typography.titleSmall, color = if (selected) primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Text(level.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .border(2.dp, if (selected) primary else MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val dot by animateFloatAsState(
                if (selected) 1f else 0f,
                motion.spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
                label = "radioDot",
            )
            Box(
                Modifier.size(11.dp)
                    .graphicsLayer {
                        scaleX = dot
                        scaleY = dot
                    }
                    .clip(CircleShape)
                    .background(primary)
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    SettingsRow(title, subtitle, enabled = enabled, onClick = { onChange(!checked) }) {
        Switch(
            checked = checked && enabled,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}
