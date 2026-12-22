package dev.companion.app.ui.talk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.companion.domain.model.HomeButton

/** What a home button shows: a symbol from the system font (no icon library) and a short label. */
internal val HomeButton.symbol: String
    get() = when (this) {
        HomeButton.LOOK -> "◉"
        HomeButton.NOTE -> "✎"
        HomeButton.DUET -> "⇄"
        HomeButton.DEV -> "</>"
        HomeButton.DOCK -> "▭"
        HomeButton.SETTINGS -> "⚙"
    }

internal val HomeButton.label: String
    get() = when (this) {
        HomeButton.LOOK -> "Look"
        HomeButton.NOTE -> "Note"
        HomeButton.DUET -> "Duet"
        HomeButton.DEV -> "Dev"
        HomeButton.DOCK -> "Dock"
        HomeButton.SETTINGS -> "Settings"
    }

/**
 * The home screen's buttons as a grid. Tiles grow with the text size instead
 * of clipping, and the grid scrolls when they no longer fit, so no button is
 * ever pushed off the screen.
 */
@Composable
internal fun HomeGrid(
    buttons: List<HomeButton>,
    columns: Int,
    onOpen: (HomeButton) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(buttons, key = { it.id }) { button ->
            FilledTonalButton(
                onClick = { onOpen(button) },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(button.symbol, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    Text(
                        button.label,
                        style = MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The same buttons folded into a ☰ menu while messages fill the screen. The
 * first item clears the screen, which brings the grid back.
 */
@Composable
internal fun HomeMenu(
    buttons: List<HomeButton>,
    onOpen: (HomeButton) -> Unit,
    canClear: Boolean,
    onClear: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.semantics { contentDescription = "Menu" },
        ) { Text("☰", style = MaterialTheme.typography.titleLarge) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Clear screen") },
                enabled = canClear,
                onClick = {
                    open = false
                    onClear()
                },
            )
            buttons.forEach { button ->
                DropdownMenuItem(
                    text = { Text("${button.symbol}  ${button.label}") },
                    onClick = {
                        open = false
                        onOpen(button)
                    },
                )
            }
        }
    }
}
