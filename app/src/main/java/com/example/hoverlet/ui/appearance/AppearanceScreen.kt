package com.example.hoverlet.ui.appearance

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

import com.example.hoverlet.R
import com.example.hoverlet.settings.AppearanceLimits
import com.example.hoverlet.settings.BubbleAppearance
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.ui.theme.UiTokens
import kotlin.math.roundToInt

/**
 * Appearance screen: global theme, size and opacity, plus a live preview.
 * Theme selection responds immediately and resyncs to persisted settings; preview uses resolved theme.
 */
@Composable
fun AppearanceScreen(
    settings: AppSettings,
    onBack: () -> Unit,
    onThemeChange: (String) -> Unit,
    isDarkTheme: Boolean,
    onButtonSizeChange: (Int) -> Unit,
    onButtonOpacityChange: (Float) -> Unit,
    onResetToDefault: () -> Unit,
) {
    var theme by remember(settings.theme) { mutableStateOf(settings.theme) }
    var size by remember(settings.buttonSizeDp) {
        mutableIntStateOf(AppearanceLimits.clampSize(settings.buttonSizeDp))
    }
    var opacity by remember(settings.buttonOpacity) {
        mutableFloatStateOf(AppearanceLimits.clampOpacity(settings.buttonOpacity))
    }
    Column(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(UiTokens.PageGutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.appearance_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Live preview reflects resolved theme, size and opacity as they change.
            Card(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(size.dp)
                            .graphicsLayer(alpha = opacity)
                            .shadow(4.dp, CircleShape)
                            .background(
                                androidx.compose.ui.graphics.Color(BubbleAppearance.withOpacity(
                                    BubbleAppearance.palette(isDarkTheme).surface,
                                    BubbleAppearance.SURFACE_ALPHA,
                                )),
                                CircleShape,
                            )
                            .border(1.dp, androidx.compose.ui.graphics.Color(BubbleAppearance.palette(isDarkTheme).edge), CircleShape),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.brand_h_logo),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier.align(Alignment.Center).size((size * BubbleAppearance.LOGO_VIEW_FRACTION).dp),
                        )
                    }
                }
            }

            ThemeSection(
                selected = theme,
                onSelect = { value ->
                    theme = value
                    onThemeChange(value)
                },
            )

            SizeSection(size = size, onValueChange = { value ->
                size = value
                onButtonSizeChange(value)
            })

            OpacitySection(opacity = opacity, onValueChange = { value ->
                opacity = value
                onButtonOpacityChange(value)
            })

            OutlinedButton(
                onClick = {
                    theme = "System"
                    size = AppearanceLimits.DEFAULT_SIZE_DP
                    opacity = AppearanceLimits.DEFAULT_OPACITY
                    onResetToDefault()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.appearance_reset))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeSection(selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.appearance_theme), style = MaterialTheme.typography.titleMedium)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                "System" to R.string.theme_system,
                "Light" to R.string.theme_light,
                "Dark" to R.string.theme_dark,
            ).forEach { (value, label) ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    label = { Text(stringResource(label)) },
                    modifier = Modifier,
                )
            }
        }
    }
}

@Composable
private fun SizeSection(size: Int, onValueChange: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.appearance_button_size) + ": ${size}dp",
            style = MaterialTheme.typography.titleMedium,
        )
        Slider(
            value = size.toFloat(),
            onValueChange = { value ->
                // Snap to 4dp steps so writes stay clean while dragging.
                onValueChange((value / 4f).roundToInt() * 4)
            },
            valueRange = AppearanceLimits.MIN_SIZE_DP.toFloat()..AppearanceLimits.MAX_SIZE_DP.toFloat(),
            steps = ((AppearanceLimits.MAX_SIZE_DP - AppearanceLimits.MIN_SIZE_DP) / 4) - 1,
        )
    }
}

@Composable
private fun OpacitySection(opacity: Float, onValueChange: (Float) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.appearance_opacity) + ": ${(opacity * 100).toInt()}%",
            style = MaterialTheme.typography.titleMedium,
        )
        Slider(
            value = opacity,
            onValueChange = onValueChange,
            valueRange = AppearanceLimits.MIN_OPACITY..AppearanceLimits.MAX_OPACITY,
        )
    }
}
