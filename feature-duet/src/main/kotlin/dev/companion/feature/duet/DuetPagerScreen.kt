package dev.companion.feature.duet

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.domain.duet.DuetPagerState
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.NotificationAccess
import kotlinx.coroutines.delay

private const val NOTICE_MS = 3_000L

/**
 * The Duet approval pager (F5): Duet notifications as cards, driven by the
 * wheel and PTT, with touch as a fallback. See docs/duet-pager.md.
 */
@Composable
fun DuetPagerScreen(onBack: () -> Unit, viewModel: DuetPagerViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Hardware input drives the pager only while this screen is composed.
    LaunchedEffect(viewModel) { viewModel.bindInput() }
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(NOTICE_MS)
            viewModel.clearNotice()
        }
    }
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Header(count = state.cards.size, onBack = onBack, onOpenDuet = viewModel::openDuet)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.access == NotificationAccess.NOT_GRANTED ->
                    Message(
                        title = stringResource(R.string.duet_no_access_title),
                        body = stringResource(R.string.duet_no_access_body),
                        action = stringResource(R.string.duet_grant_access),
                        onAction = viewModel::activate,
                    )
                state.access == NotificationAccess.DISCONNECTED && state.cards.isEmpty() ->
                    Message(title = stringResource(R.string.duet_connecting))
                state.cards.isEmpty() ->
                    Message(
                        title = stringResource(R.string.duet_empty_title),
                        body = stringResource(R.string.duet_empty_body),
                        action = stringResource(R.string.duet_open_duet),
                        onAction = viewModel::openDuet,
                    )
                else -> Cards(state = state, onFocus = viewModel::focus, onTap = viewModel::tap)
            }
        }
        state.notice?.let { Notice(it) }
        Text(
            stringResource(R.string.duet_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Header(count: Int, onBack: () -> Unit, onOpenDuet: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.duet_back)) }
        Text(
            text = stringResource(R.string.duet_title) + if (count > 0) " · $count" else "",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onOpenDuet) { Text(stringResource(R.string.duet_open_duet)) }
    }
}

@Composable
private fun Cards(state: DuetPagerState, onFocus: (key: String) -> Unit, onTap: (key: String, choice: Int) -> Unit) {
    val listState = rememberLazyListState()
    val selectedIndex = state.selectedIndex
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) listState.animateScrollToItem(selectedIndex)
    }
    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(state.cards, key = { it.key }) { card ->
            val selected = card.key == state.selectedKey
            DuetCard(
                card = card,
                selected = selected,
                selectedChoice = if (selected) state.choice else -1,
                onFocus = { onFocus(card.key) },
                onTap = { choice -> onTap(card.key, choice) },
            )
        }
    }
}

@Composable
private fun DuetCard(
    card: DuetNotification,
    selected: Boolean,
    selectedChoice: Int,
    onFocus: () -> Unit,
    onTap: (choice: Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outline),
        // Tapping the body only focuses the card; only the choice chips trigger anything.
        modifier = Modifier.fillMaxWidth().clickable(onClick = onFocus),
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                card.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.text.isNotEmpty()) {
                Text(
                    card.text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (selected) 6 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                listOfNotNull(card.source, relativeTime(card.postedAtMs)).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DuetPagerState.choicesFor(card).forEachIndexed { index, target ->
                    Choice(label = choiceLabel(card, target), highlighted = index == selectedChoice) { onTap(index) }
                }
            }
        }
    }
}

@Composable
private fun Choice(label: String, highlighted: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = if (highlighted) colors.onPrimary else colors.primary,
        modifier =
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (highlighted) colors.primary else colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun choiceLabel(card: DuetNotification, target: DuetTarget): String = when (target) {
    DuetTarget.Open ->
        stringResource(if (card.canOpen) R.string.duet_open else R.string.duet_open_duet)
    is DuetTarget.Action -> card.actions.firstOrNull { it.index == target.index }?.label.orEmpty()
}

@Composable
private fun Message(title: String, body: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        body?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        action?.let { OutlinedButton(onClick = onAction) { Text(it) } }
    }
}

@Composable
private fun Notice(result: DuetResult) {
    val text =
        when (result) {
            DuetResult.DONE -> return
            DuetResult.GONE -> stringResource(R.string.duet_notice_gone)
            DuetResult.NOT_ACTIONABLE -> stringResource(R.string.duet_notice_not_actionable)
            DuetResult.BROWSER_MISSING -> stringResource(R.string.duet_notice_browser_missing)
            DuetResult.NO_ACCESS -> stringResource(R.string.duet_notice_no_access)
            DuetResult.FAILED -> stringResource(R.string.duet_notice_failed)
        }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

private fun relativeTime(postedAtMs: Long): String? = postedAtMs.takeIf { it > 0 }?.let {
    DateUtils
        .getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        .toString()
}
