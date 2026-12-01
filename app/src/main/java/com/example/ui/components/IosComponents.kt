package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.IosIndigo
import com.example.ui.theme.IosTeal
import com.example.ui.theme.LocalIosColors
import com.example.ui.theme.MonoFontFamily

/**
 * Deep obsidian spatial canvas backdrop with restrained top sapphire/indigo radial illumination.
 */
@Composable
fun LuxuryAmbientBackground(
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopCenter,
    content: @Composable BoxScope.() -> Unit
) {
    val ios = LocalIosColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ios.background)
            .drawBehind {
                if (ios.isDark) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF0C1324),
                                ios.background,
                                Color(0xFF04060B)
                            )
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF2563EB).copy(alpha = 0.16f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.18f, size.height * 0.05f),
                            radius = size.maxDimension * 0.85f
                        ),
                        radius = size.maxDimension * 0.85f,
                        center = Offset(size.width * 0.18f, size.height * 0.05f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFFF6EC7).copy(alpha = 0.065f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.88f, size.height * 0.14f),
                            radius = size.maxDimension * 0.68f
                        ),
                        radius = size.maxDimension * 0.68f,
                        center = Offset(size.width * 0.88f, size.height * 0.14f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF38BDF8).copy(alpha = 0.07f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.64f),
                            radius = size.maxDimension * 0.72f
                        ),
                        radius = size.maxDimension * 0.72f,
                        center = Offset(size.width * 0.5f, size.height * 0.64f)
                    )
                } else {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFFEDF1FA),
                                ios.background
                            )
                        )
                    )
                }
            },
        contentAlignment = contentAlignment,
        content = content
    )
}

@Composable
fun NameDropBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 50.dp,
    showHalo: Boolean = false
) {
    val shape = RoundedCornerShape(size * 0.28f)
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        if (showHalo) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFFFF6EC7).copy(alpha = 0.24f),
                                    Color(0xFF38BDF8).copy(alpha = 0.16f),
                                    Color.Transparent
                                )
                            ),
                            radius = this.size.maxDimension * 0.92f
                        )
                    }
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .shadow(
                    elevation = if (showHalo) 16.dp else 10.dp,
                    shape = shape,
                    ambientColor = Color(0xFF2563EB).copy(alpha = 0.45f),
                    spotColor = Color(0xFFFF6EC7).copy(alpha = 0.35f)
                )
                .clip(shape)
                .background(Color(0xFF090E14))
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_namedrop_logo),
                contentDescription = "Veylora Logo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Subtle sapphire-crystal glass sheen & precision platinum/pink/blue rim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.13f),
                                Color.Transparent,
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.18f)
                            )
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.56f),
                                Color(0xFFFF6EC7).copy(alpha = 0.36f),
                                Color(0xFF38BDF8).copy(alpha = 0.36f),
                                Color.White.copy(alpha = 0.10f)
                            )
                        ),
                        shape = shape
                    )
            )
        }
    }
}

@Composable
fun LuxuryScreenHeader(
    title: String,
    eyebrow: String? = null,
    trailingBadge: String? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val ios = LocalIosColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!eyebrow.isNullOrBlank() || !trailingBadge.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!eyebrow.isNullOrBlank()) {
                    Text(
                        text = eyebrow.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = ios.champagne.copy(alpha = 0.92f)
                    )
                }
                if (!trailingBadge.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ios.blue.copy(alpha = 0.14f))
                            .border(0.75.dp, ios.blue.copy(alpha = 0.35f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = trailingBadge,
                            fontFamily = MonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ios.blue
                        )
                    }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (leadingContent != null) {
                leadingContent()
            }
            Text(
                text = title,
                style = MaterialTheme.typography.displayLarge,
                color = ios.labelPrimary
            )
        }
    }
}

@Composable
fun LuxuryPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    accentStart: Color? = null,
    accentEnd: Color? = null,
    testTag: String? = null
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val startColor = accentStart ?: ios.blue
    val endColor = accentEnd ?: ios.blueDeep
    val shape = CircleShape

    val backgroundBrush = if (enabled) {
        Brush.horizontalGradient(colors = listOf(startColor, endColor))
    } else {
        Brush.horizontalGradient(colors = listOf(ios.secondaryFill, ios.secondaryFill))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .then(
                if (enabled) {
                    Modifier.shadow(
                        elevation = 14.dp,
                        shape = shape,
                        ambientColor = startColor.copy(alpha = 0.45f),
                        spotColor = startColor.copy(alpha = 0.55f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(backgroundBrush)
            .drawBehind {
                if (enabled) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.20f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.14f)
                            )
                        )
                    )
                }
            }
            .border(
                width = 0.95.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (enabled) 0.45f else 0.10f),
                        Color.White.copy(alpha = 0.06f)
                    )
                ),
                shape = shape
            )
            .clickable(enabled = enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) Color.White else ios.labelSecondary,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) Color.White else ios.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun LuxurySecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    textColor: Color? = null,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val shape = CircleShape
    val resolvedTextColor = textColor ?: ios.labelPrimary
    val resolvedIconTint = iconTint ?: ios.blue

    Box(
        modifier = modifier
            .heightIn(min = 54.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(ios.cardTop, ios.cardBottom)
                )
            )
            .border(
                width = 0.85.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(ios.specularTop, ios.specularBottom)
                ),
                shape = shape
            )
            .clickable(enabled = enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = resolvedIconTint,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) resolvedTextColor else ios.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun IosGroupedSection(
    header: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val ios = LocalIosColors.current
    val cardShape = RoundedCornerShape(26.dp)
    Column(modifier = modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.2.sp,
                color = ios.champagne.copy(alpha = 0.78f),
                modifier = Modifier.padding(start = 18.dp, bottom = 10.dp, end = 18.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (ios.isDark) 14.dp else 4.dp,
                    shape = cardShape,
                    ambientColor = Color.Black.copy(alpha = if (ios.isDark) 0.55f else 0.08f)
                )
                .clip(cardShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(ios.cardTop, ios.cardBottom)
                    )
                )
                .drawBehind {
                    if (ios.isDark) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.055f),
                                    Color.Transparent,
                                    Color.Transparent
                                )
                            )
                        )
                    }
                }
                .border(
                    width = 0.9.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(ios.specularTop, ios.specularBottom)
                    ),
                    shape = cardShape
                )
        ) {
            Column(content = content)
        }
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.labelMedium,
                color = ios.labelSecondary,
                modifier = Modifier.padding(start = 18.dp, top = 10.dp, end = 18.dp)
            )
        }
    }
}

@Composable
fun IosHairlineDivider() {
    val ios = LocalIosColors.current
    HorizontalDivider(
        modifier = Modifier.padding(start = 66.dp, end = 18.dp),
        thickness = 0.6.dp,
        color = ios.separator.copy(alpha = 0.55f)
    )
}

@Composable
fun IosIconBadge(
    icon: ImageVector,
    badgeColor: Color,
    contentDescription: String? = null
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        badgeColor,
                        badgeColor.copy(alpha = 0.78f)
                    )
                )
            )
            .border(
                width = 0.75.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.35f),
                        Color.Transparent
                    )
                ),
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun IosActionRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector,
    badgeColor: Color,
    trailingText: String? = null,
    trailingStatusColor: Color? = null,
    showChevron: Boolean = true,
    testTag: String? = null,
    onClick: () -> Unit
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IosIconBadge(icon = icon, badgeColor = badgeColor)
        Spacer(modifier = Modifier.width(14.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = ios.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ios.labelSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelLarge,
                color = trailingStatusColor ?: ios.labelSecondary,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
        if (showChevron) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ios.labelSecondary.copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun IosCapsuleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String = "ios_switch"
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val trackColor by animateColorAsState(
        targetValue = if (checked) ios.green else ios.secondaryFill,
        label = "switchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "switchThumb"
    )

    Box(
        modifier = Modifier
            .testTag(testTag)
            .size(width = 54.dp, height = 32.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(
                width = 0.75.dp,
                color = if (checked) Color.White.copy(alpha = 0.28f) else ios.separator.copy(alpha = 0.6f),
                shape = CircleShape
            )
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(28.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.White, Color(0xFFEAEFF8))
                    )
                )
        )
    }
}

@Composable
fun DynamicIslandStatusPill(
    isBluetoothEnabled: Boolean,
    isActive: Boolean,
    nearestRssi: Int?,
    threshold: Int,
    onTapFix: () -> Unit
) {
    val ios = LocalIosColors.current
    val isInRange = isActive && isBluetoothEnabled && nearestRssi != null && nearestRssi >= threshold
    val pulseTransition = rememberInfiniteTransition(label = "islandPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(950),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val bgColor = when {
        !isBluetoothEnabled -> ios.red.copy(alpha = 0.92f)
        isInRange -> Color(0xFF0E3A24)
        isActive -> Color(0xFF0A0E17)
        else -> ios.secondaryFill
    }
    val borderBrush = when {
        !isBluetoothEnabled -> Brush.horizontalGradient(listOf(ios.red.copy(alpha = 0.65f), ios.red.copy(alpha = 0.45f)))
        isInRange -> Brush.horizontalGradient(listOf(ios.green.copy(alpha = 0.8f), Color(0xFF86EFAC).copy(alpha = 0.7f)))
        isActive -> Brush.horizontalGradient(
            listOf(
                Color.White.copy(alpha = 0.48f),
                Color(0xFFFF6EC7).copy(alpha = 0.42f),
                Color(0xFF38BDF8).copy(alpha = 0.48f)
            )
        )
        else -> Brush.horizontalGradient(listOf(ios.separator.copy(alpha = 0.6f), ios.separator.copy(alpha = 0.4f)))
    }
    val textColor = when {
        !isBluetoothEnabled || isActive -> Color.White
        else -> ios.labelPrimary
    }
    val label = when {
        !isBluetoothEnabled -> "Bluetooth Off — Tap to Enable"
        isActive && nearestRssi != null -> "Nearby ${nearestRssi} dBm • Target $threshold"
        isActive -> "Veylora Armed • $threshold dBm"
        else -> "Veylora Standby"
    }

    Surface(
        shape = CircleShape,
        color = bgColor,
        modifier = Modifier
            .testTag("dynamic_island_pill")
            .heightIn(min = 38.dp)
            .shadow(
                elevation = if (isActive) 14.dp else 4.dp,
                shape = CircleShape,
                ambientColor = if (isInRange) ios.green.copy(0.4f) else Color(0xFFFF6EC7).copy(0.28f),
                spotColor = if (isInRange) ios.green.copy(0.4f) else ios.blue.copy(0.35f)
            )
            .border(0.95.dp, borderBrush, CircleShape)
            .clickable(enabled = !isBluetoothEnabled) { onTapFix() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isBluetoothEnabled && isActive) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background((if (isInRange) ios.green else IosTeal).copy(alpha = pulseAlpha))
                )
            }
            Icon(
                imageVector = if (!isBluetoothEnabled) {
                    Icons.Rounded.BluetoothDisabled
                } else {
                    Icons.Rounded.Bluetooth
                },
                contentDescription = null,
                tint = when {
                    !isBluetoothEnabled -> Color.White
                    isInRange -> ios.green
                    isActive -> ios.blue
                    else -> textColor
                },
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                fontFamily = if (isBluetoothEnabled && isActive) MonoFontFamily else MaterialTheme.typography.labelMedium.fontFamily,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun LiveRssiSignalMeter(
    nearestDeviceName: String?,
    nearestRssi: Int?,
    smoothedRssi: Int?,
    threshold: Int,
    isBluetoothEnabled: Boolean,
    isNameDropEnabled: Boolean = true,
    isScanning: Boolean = false,
    isAdvertising: Boolean = false,
    bondedDeviceCount: Int = 0,
    nearbySignalCount: Int = 0,
    lastScanError: String? = null
) {
    val ios = LocalIosColors.current
    val effectiveRssi = smoothedRssi ?: nearestRssi
    val normalized = if (effectiveRssi != null && isBluetoothEnabled) {
        ((effectiveRssi + 90).coerceIn(0, 65)) / 65f
    } else {
        0f
    }
    val thresholdNormalized = ((threshold + 90).coerceIn(0, 65)) / 65f
    val animatedFill by animateFloatAsState(
        targetValue = normalized,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "rssiBar"
    )
    val isInRange = effectiveRssi != null && effectiveRssi >= threshold
    val activeBars = when {
        !isBluetoothEnabled || !isNameDropEnabled || effectiveRssi == null -> 0
        normalized >= 0.80f -> 5
        normalized >= 0.62f -> 4
        normalized >= 0.44f -> 3
        normalized >= 0.25f -> 2
        else -> 1
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 5-bar RF signal telemetry glyph
                Canvas(modifier = Modifier.size(width = 22.dp, height = 16.dp)) {
                    val barWidth = size.width / 8f
                    val gap = barWidth * 0.7f
                    for (i in 0 until 5) {
                        val barH = size.height * (0.28f + 0.18f * i)
                        val left = i * (barWidth + gap)
                        val lit = i < activeBars
                        val barColor = when {
                            !lit -> ios.secondaryFill
                            isInRange -> ios.green
                            else -> ios.blue
                        }
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(left, size.height - barH),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                    }
                }
                Text(
                    text = "Live Proximity Signal",
                    style = MaterialTheme.typography.titleMedium,
                    color = ios.labelPrimary
                )
            }

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        when {
                            !isBluetoothEnabled -> ios.red.copy(alpha = 0.14f)
                            isInRange -> ios.green.copy(alpha = 0.16f)
                            isNameDropEnabled -> ios.blue.copy(alpha = 0.14f)
                            else -> ios.secondaryFill
                        }
                    )
                    .border(
                        width = 0.6.dp,
                        color = when {
                            !isBluetoothEnabled -> ios.red.copy(alpha = 0.35f)
                            isInRange -> ios.green.copy(alpha = 0.40f)
                            isNameDropEnabled -> ios.blue.copy(alpha = 0.32f)
                            else -> ios.separator
                        },
                        shape = CircleShape
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = if (isInRange) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = when {
                        !isBluetoothEnabled -> ios.red
                        !isNameDropEnabled -> ios.labelSecondary
                        isInRange -> ios.green
                        else -> ios.blue
                    },
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = when {
                        !isBluetoothEnabled -> "BT OFF"
                        !isNameDropEnabled -> "OFF"
                        effectiveRssi != null -> "$effectiveRssi dBm"
                        isScanning -> "SCANNING"
                        else -> "STANDBY"
                    },
                    fontFamily = MonoFontFamily,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        !isBluetoothEnabled -> ios.red
                        !isNameDropEnabled -> ios.labelSecondary
                        isInRange -> ios.green
                        else -> ios.blue
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))

        // Segmented gradient signal bar with trigger threshold tick
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(CircleShape)
                .background(ios.secondaryFill)
                .border(0.5.dp, ios.separator.copy(alpha = 0.5f), CircleShape)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (animatedFill > 0.01f) {
                    val fillW = (size.width * animatedFill).coerceAtLeast(size.height)
                    val brush = if (isInRange) {
                        Brush.horizontalGradient(listOf(ios.blue, ios.green))
                    } else {
                        Brush.horizontalGradient(listOf(IosIndigo, ios.blue, IosTeal))
                    }
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset.Zero,
                        size = Size(fillW, size.height),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                    )
                }
                val tickX = size.width * thresholdNormalized
                drawLine(
                    color = Color.White.copy(alpha = 0.65f),
                    start = Offset(tickX, 0f),
                    end = Offset(tickX, size.height),
                    strokeWidth = 1.5.dp.toPx()
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = when {
                !isBluetoothEnabled -> "Turn on Bluetooth to detect nearby phones."
                !isNameDropEnabled -> "Turn on Veylora Pulse above to scan & broadcast."
                lastScanError != null -> "Scan issue: $lastScanError"
                nearestDeviceName != null && effectiveRssi != null ->
                    "$nearestDeviceName at $effectiveRssi dBm • Triggers at $threshold dBm ($nearbySignalCount nearby)"
                else -> {
                    val advLabel = if (isAdvertising) "Broadcasting ON" else "Scan-only mode"
                    val pairedLabel = if (bondedDeviceCount > 0) "$bondedDeviceCount paired" else "0 paired"
                    "$advLabel • $pairedLabel • Hold phone tops together ($threshold dBm)"
                }
            },
            style = MaterialTheme.typography.labelMedium,
            fontSize = 12.sp,
            color = if (lastScanError != null) ios.red else ios.labelSecondary
        )
    }
}

@Composable
fun IosStatusPillBadge(
    isOk: Boolean,
    okText: String = "Enabled",
    missingText: String = "Required"
) {
    val ios = LocalIosColors.current
    val tint = if (isOk) ios.green else ios.red
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.14f))
            .border(0.65.dp, tint.copy(alpha = 0.42f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = if (isOk) okText else missingText,
            style = MaterialTheme.typography.labelSmall,
            color = tint
        )
    }
}
