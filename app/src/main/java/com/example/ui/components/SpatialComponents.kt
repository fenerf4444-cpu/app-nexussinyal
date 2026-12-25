package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

@Composable
fun SpatialBackdrop(
    accentColor: Color = SpatialColors.SpatialCyan,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SpatialColors.VoidObsidian)
    ) {
        // Subtle directional ambient tint — preserves OLED black contrast
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = 0.055f), Color.Transparent),
                    center = Offset(size.width * 0.5f, 0f),
                    radius = size.width * 0.85f
                ),
                center = Offset(size.width * 0.5f, 0f),
                radius = size.width * 0.85f
            )
        }
        content()
    }
}

enum class GlassDepth {
    BACK,
    MID,
    FOREGROUND
}

@Composable
fun SpatialGlassPanel(
    modifier: Modifier = Modifier,
    depth: GlassDepth = GlassDepth.MID,
    accentGlow: Color? = null,
    cornerRadius: Dp = 12.dp,
    contentPadding: PaddingValues = PaddingValues(10.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape: Shape = RoundedCornerShape(cornerRadius)
    val bgColor = when (depth) {
        GlassDepth.BACK -> Color(0xFF090E17)
        GlassDepth.MID -> Color(0xFF0D1421)
        GlassDepth.FOREGROUND -> Color(0xFF101929)
    }
    val borderBrush = if (accentGlow != null && accentGlow != SpatialColors.RimMid) {
        Brush.verticalGradient(
            listOf(accentGlow.copy(alpha = 0.45f), SpatialColors.RimMid, SpatialColors.RimMid)
        )
    } else {
        Brush.verticalGradient(
            listOf(SpatialColors.RimHighlight.copy(alpha = 0.55f), SpatialColors.RimMid)
        )
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(width = 0.85.dp, brush = borderBrush, shape = shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun SpatialGlassChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = SpatialColors.SpatialCyan,
    leadingDotColor: Color? = null
) {
    val shape = RoundedCornerShape(8.dp)
    val bgColor = if (selected) accentColor.copy(alpha = 0.16f) else Color(0xFF0C1320)
    val borderColor = if (selected) accentColor.copy(alpha = 0.72f) else SpatialColors.RimMid
    val textColor = if (selected) accentColor else SpatialColors.TextSecondary

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(shape)
                .background(bgColor)
                .border(0.8.dp, borderColor, shape)
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor)
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = text,
                color = textColor,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 10.5.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SpatialMetricBadge(
    label: String,
    value: String,
    valueColor: Color = SpatialColors.TextPrimary,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF080D16))
            .border(0.75.dp, SpatialColors.RimMid, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 8.5.sp,
            color = SpatialColors.TextMuted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.5.sp,
            color = valueColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
