package com.example.hoverlet.i18n

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Stable display contract used by every language picker surface. */
data class LanguageRowDisplay(
    val nativeName: String,
    val helperName: String,
    val isRtl: Boolean,
)

@Composable
fun LanguageDisplayRow(
    display: LanguageRowDisplay,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val direction = if (display.isRtl) TextDirection.Rtl else TextDirection.Ltr
            Text(
                display.nativeName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium.merge(TextStyle(textDirection = direction)),
                textAlign = TextAlign.Left,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                display.helperName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall.merge(TextStyle(textDirection = TextDirection.Ltr)),
                textAlign = TextAlign.Right,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selected) Text("✓", color = MaterialTheme.colorScheme.primary)
        }
    }
}
