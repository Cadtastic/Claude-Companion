package dev.companion.feature.devpager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.domain.devpager.AskState
import dev.companion.domain.devpager.DevCard
import dev.companion.domain.devpager.DevNotice
import dev.companion.domain.devpager.DevPagerCommand
import dev.companion.domain.devpager.DevPagerState
import dev.companion.domain.model.CheckState
import java.time.Instant

/**
 * The dev pager (F8), laid out for the R1's 2.88" screen: one pull request
 * card at a time with its checks, and Claude's answer below it. Everything
 * works from PTT and the wheel; touch is a convenience.
 */
@Composable
fun DevPagerScreen(onExit: () -> Unit, onOpenSetup: () -> Unit, viewModel: DevPagerViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exit by rememberUpdatedState(onExit)

    // Refreshes and input run only while this screen is visible: bind to the lifecycle, not the composition.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.bind() }
    }
    LaunchedEffect(viewModel) {
        viewModel.commands.collect { command ->
            when (command) {
                DevPagerCommand.EXIT -> exit()
            }
        }
    }
    BackHandler {
        if (state.ask is AskState.Idle || state.ask is AskState.Listening) exit() else viewModel.dismissAnswer()
    }

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TopRow(state, onRefresh = viewModel::refresh, onExit = onExit, onMove = viewModel::moveFocus)
        state.failures.forEach {
            Text(
                DevPagerMessages.failure(it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
            )
        }
        when {
            state.repos.isEmpty() || state.needsToken -> SetupHint(onOpenSetup)
            state.cards.isEmpty() ->
                Text(
                    if (state.loading) "Loading…" else "No open pull requests.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            else -> {
                val card = state.focusedCard
                if (card != null) {
                    val askShowing = state.ask !is AskState.Idle && state.askCardKey == card.key
                    Card(card, compact = askShowing, onOpen = viewModel::openFocused)
                    if (askShowing) {
                        Answer(state.ask, viewModel, Modifier.weight(1f))
                    } else {
                        Box(Modifier.weight(1f))
                    }
                }
            }
        }
        if (state.notice == DevNotice.BROWSER_MISSING) {
            Text("The browser is not installed.", color = MaterialTheme.colorScheme.error)
        }
        if (state.cards.isNotEmpty()) {
            if (state.canAsk) HoldToAsk(onDown = viewModel::pressPtt, onUp = viewModel::releasePtt)
            Text(
                when {
                    state.ask !is AskState.Idle -> "Wheel: scroll · Press: close"
                    state.canAsk -> "Wheel: cards · Hold PTT: ask Claude · Press: exit"
                    else -> "Wheel: cards · Press: exit"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TopRow(state: DevPagerState, onRefresh: () -> Unit, onExit: () -> Unit, onMove: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val count = state.cards.size
            Text(
                if (count == 0) "Dev" else "Dev · ${state.focusedIndex + 1}/$count",
                style = MaterialTheme.typography.titleMedium,
            )
            val refreshedAt = state.refreshedAt
            val updated =
                when {
                    state.loading -> "Refreshing…"
                    refreshedAt != null -> "Updated " + DevPagerFormat.ago(refreshedAt, Instant.now())
                    else -> ""
                }
            if (updated.isNotEmpty()) {
                Text(
                    updated,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.cards.size > 1) {
            TextButton(onClick = { onMove(-1) }) { Text("‹") }
            TextButton(onClick = { onMove(1) }) { Text("›") }
        }
        TextButton(onClick = onRefresh, enabled = state.repos.isNotEmpty()) { Text("↻") }
        TextButton(onClick = onExit) { Text("Exit") }
    }
}

@Composable
private fun SetupHint(onOpenSetup: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Add a read-only GitHub token and the repositories to watch.",
            style = MaterialTheme.typography.bodyLarge,
        )
        OutlinedButton(onClick = onOpenSetup) { Text("Set up") }
    }
}

@Composable
private fun Card(card: DevCard, compact: Boolean, onOpen: () -> Unit) {
    val pr = card.pullRequest
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                DevPagerFormat.symbol(pr.overall),
                color = pr.overall.color(),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(end = 6.dp),
            )
            Text(
                "${pr.repo.name} #${pr.number}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.codingSession) Badge("Claude session")
            if (pr.draft) Badge("Draft")
        }
        Text(
            pr.title.ifBlank { "(untitled)" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (compact) 1 else 3,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${pr.headBranch} · ${pr.author} · ${DevPagerFormat.ago(pr.updatedAt, Instant.now())}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(DevPagerFormat.summary(pr.checks), style = MaterialTheme.typography.labelMedium)
        val shown = if (compact) COMPACT_CHECKS else FULL_CHECKS
        val ordered = DevPagerFormat.ordered(pr.checks)
        ordered.take(shown).forEach { check ->
            Text(
                "${DevPagerFormat.symbol(check.state)} ${check.name}" +
                    (check.conclusion?.let { " — $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = if (check.state == CheckState.FAILED) MaterialTheme.colorScheme.error else Color.Unspecified,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (ordered.size > shown) {
            Text(
                "+${ordered.size - shown} more",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Badge(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier =
        Modifier
            .padding(start = 4.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

@Composable
private fun Answer(ask: AskState, viewModel: DevPagerViewModel, modifier: Modifier) {
    val scroll = rememberScrollState()
    val stepPx = with(LocalDensity.current) { SCROLL_STEP.toPx() }
    LaunchedEffect(viewModel) { viewModel.scrollRequests.collect { scroll.animateScrollBy(it * stepPx) } }
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .padding(8.dp)
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val question =
            when (ask) {
                is AskState.Listening -> ask.transcript.ifEmpty { "Listening…" }
                is AskState.Gathering -> ask.question
                is AskState.Answering -> ask.question
                is AskState.Answered -> ask.question
                is AskState.Failed -> ask.question
                AskState.Idle -> null
            }
        question?.let {
            Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        when (ask) {
            is AskState.Gathering -> Text("Reading the check…", style = MaterialTheme.typography.bodyMedium)
            is AskState.Answering -> Text(ask.text, style = MaterialTheme.typography.bodyLarge)
            is AskState.Answered -> {
                Text(ask.text, style = MaterialTheme.typography.bodyLarge)
                if (ask.truncated) {
                    Text("(answer cut short)", style = MaterialTheme.typography.labelSmall)
                }
            }
            is AskState.Failed -> {
                ask.partial?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                Text(
                    DevPagerMessages.ask(ask.reason),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            is AskState.Listening, AskState.Idle -> Unit
        }
    }
}

@Composable
private fun HoldToAsk(onDown: () -> Unit, onUp: () -> Unit) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            // Grows with the text size setting, so a large size never clips the label.
            .heightIn(min = 44.dp)
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(22.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        onDown()
                        // Release even when the gesture is cancelled, so listening never outlives the press.
                        try {
                            tryAwaitRelease()
                        } finally {
                            onUp()
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("Hold to ask Claude", color = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun CheckState.color(): Color = when (this) {
    CheckState.FAILED -> MaterialTheme.colorScheme.error
    CheckState.PENDING -> MaterialTheme.colorScheme.tertiary
    CheckState.PASSED -> MaterialTheme.colorScheme.primary
    CheckState.NEUTRAL -> MaterialTheme.colorScheme.outline
}

private val SCROLL_STEP = 48.dp
private const val FULL_CHECKS = 6
private const val COMPACT_CHECKS = 2
