package com.example.hoverlet.ui.help

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.hoverlet.R
import com.example.hoverlet.ui.theme.UiTokens
import kotlinx.coroutines.delay

/** Two lightweight looping gesture illustrations drawn with Canvas; no video or extra dependency. */
enum class TutorialKind { REPLY_DRAG, TRANSLATE_DRAG }

@Composable
fun GestureTutorialCanvas(kind: TutorialKind, modifier: Modifier = Modifier) {
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(kind) {
        while (true) {
            // ~2.4s loop.
            repeat(120) { step ->
                progress = step / 119f
                delay(20)
            }
            progress = 0f
        }
    }
    val primary = MaterialTheme.colorScheme.primary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        // Chat bubbles sketch.
        val bubbleW = w * 0.62f
        val bubbleH = h * 0.18f
        val left = w * 0.10f
        drawRoundRect(
            color = surfaceVariant,
            topLeft = Offset(left, h * 0.12f),
            size = Size(bubbleW, bubbleH),
            cornerRadius = CornerRadius(bubbleH / 2f),
        )
        drawRoundRect(
            color = surfaceVariant,
            topLeft = Offset(w * 0.28f, h * 0.40f),
            size = Size(bubbleW, bubbleH),
            cornerRadius = CornerRadius(bubbleH / 2f),
        )
        drawRoundRect(
            color = surfaceVariant,
            topLeft = Offset(left, h * 0.68f),
            size = Size(bubbleW, bubbleH),
            cornerRadius = CornerRadius(bubbleH / 2f),
        )
        if (kind == TutorialKind.REPLY_DRAG || kind == TutorialKind.TRANSLATE_DRAG) {
            // Finger dot travels from the ball side toward the middle bubble.
            val start = Offset(w * 0.88f, h * 0.86f)
            val end = Offset(w * 0.58f, h * 0.49f)
            val t = (progress * 1.25f).coerceAtMost(1f)
            val eased = t * t * (3f - 2f * t)
            val pointer = Offset(start.x + (end.x - start.x) * eased, start.y + (end.y - start.y) * eased)
            drawCircle(color = primary.copy(alpha = 0.25f), radius = h * 0.10f, center = pointer)
            drawCircle(color = primary, radius = h * 0.055f, center = pointer)
            if (progress > 0.75f) {
                val alpha = ((progress - 0.75f) / 0.25f).coerceIn(0f, 1f)
                drawRoundRect(
                    color = primary.copy(alpha = alpha),
                    topLeft = Offset(w * 0.28f - 6f, h * 0.40f - 6f),
                    size = Size(bubbleW + 12f, bubbleH + 12f),
                    cornerRadius = CornerRadius(bubbleH / 2f + 6f),
                    style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), progress * 60f)),
                )
            }
        } else {
            // Dashed selection box grows over the second and third bubbles.
            val grow = (progress * 1.4f).coerceAtMost(1f)
            val top = h * 0.34f
            val boxH = (h * 0.58f) * grow
            drawRoundRect(
                color = primary,
                topLeft = Offset(w * 0.20f, top),
                size = Size(w * 0.72f, boxH),
                cornerRadius = CornerRadius(14f),
                style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), progress * 60f)),
            )
        }
        // Horizon/ball hint.
        drawCircle(color = onSurface.copy(alpha = 0.12f), radius = h * 0.07f, center = Offset(w * 0.88f, h * 0.86f))
    }
}

@Composable
fun HowToUseScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(UiTokens.PageGutter),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
            }
            Text(
                stringResource(R.string.how_to_use_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TutorialCard(
                kind = TutorialKind.REPLY_DRAG,
                title = stringResource(R.string.tutorial_reply_title),
                body = stringResource(R.string.tutorial_reply_body),
                caption = stringResource(R.string.tutorial_reply_caption),
            )
            TutorialCard(
                kind = TutorialKind.TRANSLATE_DRAG,
                title = stringResource(R.string.tutorial_translate_title),
                body = stringResource(R.string.tutorial_translate_body),
                caption = stringResource(R.string.tutorial_translate_caption),
            )
        }
    }
}

@Composable
private fun TutorialCard(kind: TutorialKind, title: String, body: String, caption: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(UiTokens.CardPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            GestureTutorialCanvas(kind, Modifier.fillMaxWidth().height(150.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium)
            Text(
                caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
