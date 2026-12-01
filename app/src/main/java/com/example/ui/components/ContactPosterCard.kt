package com.example.ui.components

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.model.ContactCard
import com.example.model.GlowThemeStyle
import com.example.model.PosterFontStyle
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.IosBlue
import java.io.File

/**
 * Flagship Contact Poster Card with beveled metallic rim, radial portrait spotlight,
 * full-bleed background profile artwork, frosted glass phone/info pill, and Glow Up accents.
 */
@Composable
fun ContactPosterCard(
    contact: ContactCard,
    headerLabel: String,
    photoBytes: ByteArray? = null,
    backgroundPhotoBytes: ByteArray? = null,
    previewPortraitUri: Uri? = null,
    previewBackgroundUri: Uri? = null,
    isIncomingReceived: Boolean = false,
    hasRedEdgeGlowUp: Boolean = false,
    glowTheme: GlowThemeStyle = GlowThemeStyle.NONE,
    onPortraitClick: (() -> Unit)? = null,
    onReceiveOnly: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onSaveContact: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showMoreInfo by remember { mutableStateOf(false) }

    val resolvedGlow = when {
        glowTheme != GlowThemeStyle.NONE -> glowTheme
        hasRedEdgeGlowUp -> GlowThemeStyle.RED_EDGE
        else -> contact.glowAccent
    }
    val glowColor = when (resolvedGlow) {
        GlowThemeStyle.WHITE_PINK_BLUE -> Color(0xFFFF6EC7)
        GlowThemeStyle.RED_EDGE -> Color(0xFFFF453A)
        GlowThemeStyle.GREEN_GLOW -> Color(0xFF30D158)
        GlowThemeStyle.PURPLE_SURROUNDED -> Color(0xFFA855F7)
        GlowThemeStyle.NONE -> Color.Transparent
    }
    val whitePinkBlueBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFFFFFFFF),
                Color(0xFFFF6EC7),
                Color(0xFF2E90FA),
                Color(0xFFFFFFFF)
            )
        )
    }

    val baseBg = Color(contact.backgroundColorHex)
    val nameTint = Color(contact.nameColorHex)
    val fontFamily = when (contact.fontStyle) {
        PosterFontStyle.ROUNDED -> DisplayFontFamily
        PosterFontStyle.CLASSIC -> FontFamily.Serif
        PosterFontStyle.MONO -> FontFamily.Monospace
        PosterFontStyle.BOLD -> DisplayFontFamily
    }
    val nameWeight = when (contact.fontStyle) {
        PosterFontStyle.BOLD -> FontWeight.ExtraBold
        PosterFontStyle.CLASSIC -> FontWeight.SemiBold
        else -> FontWeight.Bold
    }

    val decodedBitmap = remember(photoBytes) {
        photoBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                .getOrNull()
        }
    }
    val decodedBgBitmap = remember(backgroundPhotoBytes) {
        backgroundPhotoBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                .getOrNull()
        }
    }

    val shape = RoundedCornerShape(32.dp)
    val outerModifier = modifier
        .fillMaxWidth()
        .shadow(
            elevation = 24.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.55f),
            spotColor = if (resolvedGlow != GlowThemeStyle.NONE) glowColor.copy(alpha = 0.45f) else baseBg.copy(alpha = 0.5f)
        )
        .then(
            when (resolvedGlow) {
                GlowThemeStyle.WHITE_PINK_BLUE -> Modifier
                    .border(
                        width = 4.dp,
                        brush = whitePinkBlueBrush,
                        shape = shape
                    )
                    .padding(1.dp)

                GlowThemeStyle.NONE -> Modifier.border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.28f),
                            Color.White.copy(alpha = 0.06f)
                        )
                    ),
                    shape = shape
                )

                else -> Modifier
                    .border(
                        width = if (resolvedGlow == GlowThemeStyle.PURPLE_SURROUNDED) 5.dp else 3.5.dp,
                        color = glowColor,
                        shape = shape
                    )
                    .padding(1.dp)
            }
        )
        .clip(shape)
        .background(
            Brush.verticalGradient(
                colors = listOf(
                    baseBg,
                    baseBg.copy(alpha = 0.88f),
                    Color(0xFF070A12)
                )
            )
        )

    Box(modifier = outerModifier) {
        // Studio radial spotlight + delicate diagonal crystal sheen behind card content
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.16f),
                                Color(0xFFFF6EC7).copy(alpha = 0.05f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.34f),
                            radius = size.maxDimension * 0.58f
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.34f),
                        radius = size.maxDimension * 0.58f
                    )
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.08f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.24f)
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height)
                        )
                    )
                }
        )

        // Full-Screen Background Profile Photo covering the entire card cleanly
        if (contact.fullScreenBackgroundEnabled) {
            when {
                previewBackgroundUri != null -> {
                    AsyncImage(
                        model = previewBackgroundUri,
                        contentDescription = "Full-Screen Background Profile",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                }

                decodedBgBitmap != null -> {
                    Image(
                        bitmap = decodedBgBitmap,
                        contentDescription = "Full-Screen Background Profile",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                }

                !contact.backgroundPhotoPath.isNullOrBlank() -> {
                    AsyncImage(
                        model = File(contact.backgroundPhotoPath),
                        contentDescription = "Full-Screen Background Profile",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }

            if (previewBackgroundUri != null || decodedBgBitmap != null || !contact.backgroundPhotoPath.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.34f),
                                    Color.Black.copy(alpha = 0.16f),
                                    Color.Black.copy(alpha = 0.62f)
                                )
                            )
                        )
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 26.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (resolvedGlow != GlowThemeStyle.NONE) {
                Surface(
                    shape = CircleShape,
                    color = glowColor.copy(alpha = 0.24f),
                    modifier = Modifier
                        .padding(bottom = 12.dp)
                        .border(0.75.dp, glowColor.copy(alpha = 0.55f), CircleShape)
                ) {
                    Text(
                        text = "Glow Up • ${resolvedGlow.label}",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.26f),
                modifier = Modifier.border(0.6.dp, Color.White.copy(alpha = 0.18f), CircleShape)
            ) {
                Text(
                    text = headerLabel.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.88f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            // Dual-ring glass frame around portrait
            Box(
                modifier = Modifier
                    .size(178.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.20f),
                        shape = CircleShape
                    )
                    .padding(5.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .then(
                            when (resolvedGlow) {
                                GlowThemeStyle.WHITE_PINK_BLUE -> Modifier.border(
                                    width = 3.dp,
                                    brush = whitePinkBlueBrush,
                                    shape = CircleShape
                                )

                                GlowThemeStyle.NONE -> Modifier.border(
                                    width = 2.5.dp,
                                    color = Color.White.copy(alpha = 0.55f),
                                    shape = CircleShape
                                )

                                else -> Modifier.border(
                                    width = 2.5.dp,
                                    color = glowColor,
                                    shape = CircleShape
                                )
                            }
                        )
                        .then(
                            if (onPortraitClick != null) {
                                Modifier.clickable { onPortraitClick() }
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        previewPortraitUri != null -> {
                            AsyncImage(
                                model = previewPortraitUri,
                                contentDescription = "Contact Poster Portrait",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        decodedBitmap != null -> {
                            Image(
                                bitmap = decodedBitmap,
                                contentDescription = "Contact Poster Portrait",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        !contact.photoPath.isNullOrBlank() -> {
                            AsyncImage(
                                model = File(contact.photoPath),
                                contentDescription = "Contact Poster Portrait",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        else -> {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = "Default Portrait",
                                tint = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.size(72.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(26.dp))

            Text(
                text = contact.displayName.ifBlank { "Your Name" },
                fontFamily = fontFamily,
                fontWeight = nameWeight,
                fontSize = 33.sp,
                lineHeight = 37.sp,
                letterSpacing = (-0.5).sp,
                color = nameTint,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.28f))
                    .border(0.7.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .clickable { showMoreInfo = !showMoreInfo }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = contact.phoneNumber.ifBlank { "Add phone number" },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.94f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = "Show extra contact details",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(17.dp)
                )
            }

            AnimatedVisibility(visible = showMoreInfo) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .border(0.7.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp)),
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Black.copy(alpha = 0.44f)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (contact.email.isNotBlank()) {
                            Text("Email: ${contact.email}", color = Color.White, fontSize = 13.sp)
                        }
                        if (contact.company.isNotBlank()) {
                            Text("Company: ${contact.company}", color = Color.White, fontSize = 13.sp)
                        }
                        if (contact.handle.isNotBlank()) {
                            Text("Handle: ${contact.handle}", color = Color.White, fontSize = 13.sp)
                        }
                        if (contact.notes.isNotBlank()) {
                            Text("Notes: ${contact.notes}", color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp)
                        }
                        if (contact.email.isBlank() && contact.company.isBlank() &&
                            contact.handle.isBlank() && contact.notes.isBlank()
                        ) {
                            Text(
                                "No additional contact fields provided.",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            if (isIncomingReceived || (onReceiveOnly != null && onShare != null)) {
                Spacer(modifier = Modifier.height(26.dp))
            }

            if (isIncomingReceived) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = { onSaveContact?.invoke() },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("save_contact_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White.copy(alpha = 0.96f),
                            contentColor = Color(0xFF0A0D14)
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Contact", fontWeight = FontWeight.SemiBold)
                    }

                    Button(
                        onClick = { onDone?.invoke() },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("done_contact_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = IosBlue,
                            contentColor = Color.White
                        )
                    ) {
                        Text("Done", fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (onReceiveOnly != null && onShare != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onReceiveOnly,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("receive_only_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.Black.copy(alpha = 0.42f),
                            contentColor = Color.White
                        )
                    ) {
                        Text("Receive Only", fontWeight = FontWeight.SemiBold)
                    }

                    Button(
                        onClick = onShare,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("share_contact_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White.copy(alpha = 0.96f),
                            contentColor = Color(0xFF0A0D14)
                        )
                    ) {
                        Text("Share", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
