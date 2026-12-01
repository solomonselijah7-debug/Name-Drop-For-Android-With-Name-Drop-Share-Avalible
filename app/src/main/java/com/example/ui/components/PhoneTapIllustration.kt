package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.example.ui.theme.IosBlue
import com.example.ui.theme.IosTeal

@Composable
fun PhoneTapIllustration(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(width = 116.dp, height = 82.dp)) {
        val phoneW = 29.dp.toPx()
        val phoneH = 50.dp.toPx()
        val r = CornerRadius(6.5.dp.toPx(), 6.5.dp.toPx())

        // Ambient sapphire proximity glow
        val arcCenter = Offset(size.width / 2f, size.height * 0.24f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(IosBlue.copy(alpha = 0.28f), Color.Transparent),
                center = arcCenter,
                radius = 34.dp.toPx()
            ),
            radius = 34.dp.toPx(),
            center = arcCenter
        )

        // Left titanium phone
        rotate(degrees = -15f, pivot = Offset(size.width * 0.37f, size.height * 0.64f)) {
            val tl = Offset(size.width * 0.24f, size.height * 0.30f)
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF1D355E), Color(0xFF0E1728)),
                    startY = tl.y,
                    endY = tl.y + phoneH
                ),
                topLeft = tl,
                size = Size(phoneW, phoneH),
                cornerRadius = r
            )
            drawRoundRect(
                color = IosBlue.copy(alpha = 0.85f),
                topLeft = tl,
                size = Size(phoneW, phoneH),
                cornerRadius = r,
                style = Stroke(width = 1.6.dp.toPx())
            )
            drawRoundRect(
                color = Color(0xFF050811),
                topLeft = Offset(tl.x + phoneW * 0.34f, tl.y + 3.5.dp.toPx()),
                size = Size(phoneW * 0.32f, 2.8.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }

        // Right titanium phone
        rotate(degrees = 15f, pivot = Offset(size.width * 0.63f, size.height * 0.64f)) {
            val tl = Offset(size.width * 0.51f, size.height * 0.30f)
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF283044), Color(0xFF121622)),
                    startY = tl.y,
                    endY = tl.y + phoneH
                ),
                topLeft = tl,
                size = Size(phoneW, phoneH),
                cornerRadius = r
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.36f),
                topLeft = tl,
                size = Size(phoneW, phoneH),
                cornerRadius = r,
                style = Stroke(width = 1.6.dp.toPx())
            )
            drawRoundRect(
                color = Color(0xFF050811),
                topLeft = Offset(tl.x + phoneW * 0.34f, tl.y + 3.5.dp.toPx()),
                size = Size(phoneW * 0.32f, 2.8.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }

        // Precision electromagnetic proximity arcs above top edges
        for (i in 1..3) {
            val radius = (7 * i).dp.toPx()
            drawArc(
                brush = Brush.horizontalGradient(listOf(IosBlue, IosTeal)),
                startAngle = 215f,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = Offset(arcCenter.x - radius, arcCenter.y - radius),
                size = Size(radius * 2f, radius * 2f),
                alpha = 1f - i * 0.22f,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}
