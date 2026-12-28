package local.recorder.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import local.recorder.core.Names
import local.recorder.core.Period
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The recordings, with the button or the panel that makes new ones. [recordings] is null until they are known. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    recordings: List<Recording>?, state: State, playing: Playing, kept: List<Take>, shelf: Shelf,
    wanted: MainActivity.Wanted? = null, onWanted: () -> Unit = {}, onDeleted: () -> Unit = {}, onSettings: () -> Unit = {}, choose: Set<Long> = emptySet(),
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    var chosen by rememberSaveable { mutableStateOf(choose.toList()) }
    var query by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Recording?>(null) }
    val all = recordings.orEmpty()
    // What was deleted meanwhile is not chosen any more
    val picked = all.filter { it.id in chosen }
    val words = query.lowercase().split(' ').filter { it.isNotEmpty() }
    val found = if (words.isEmpty()) all else all.filter { r -> words.all { it in r.name.lowercase() } }
    val list = rememberLazyListState()

    LaunchedEffect(wanted, recordings) {
        val target = recordings?.find { it.id == wanted?.id } ?: return@LaunchedEffect
        query = ""
        if (wanted!!.play) Player.play(target.uri, target.name)
        list.scrollToItem((positionOf(all, target)).coerceAtLeast(0))
        onWanted()
    }
    BackHandler(picked.isNotEmpty()) { chosen = emptyList() }

    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection).imePadding(), containerColor = ScreenColor,
        topBar = {
            if (picked.isEmpty()) CenterAlignedTopAppBar({ Text(stringResource(R.string.title)) }, actions = { MainMenu(onDeleted, onSettings) }, colors = barColors(), scrollBehavior = scroll)
            else TopAppBar(
                { Text(pluralStringResource(R.plurals.chosen, picked.size, picked.size)) }, colors = barColors(), scrollBehavior = scroll,
                navigationIcon = { SymButton(R.drawable.sym_close, stringResource(R.string.cancel)) { chosen = emptyList() } },
                actions = {
                    SymButton(R.drawable.sym_share, stringResource(R.string.share)) { shelf.share(picked) }
                    SymButton(R.drawable.sym_delete, stringResource(R.string.delete)) {
                        shelf.trash(picked.map { it.uri })
                        chosen = emptyList()
                    }
                },
            )
        },
        floatingActionButton = {
            if (!state.busy && picked.isEmpty()) ExtendedFloatingActionButton(
                { Text(stringResource(R.string.record)) }, { Sym(R.drawable.sym_mic) }, shelf::record, shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        },
        bottomBar = { AnimatedVisibility(state.busy) { RecordingPanel(state) } },
        snackbarHost = { SnackbarHost(shelf.snack) },
    ) { padding ->
        if (recordings == null) return@Scaffold
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = 12.dp, end = 12.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 88.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Always these two, so that the places of the others are known
            item("kept") { if (kept.isNotEmpty()) Kept(kept) }
            item("search") { if (all.isNotEmpty()) Search(query, Modifier.padding(bottom = 4.dp)) { query = it } }
            if (found.isEmpty()) item("empty") {
                Box(Modifier.fillParentMaxHeight(0.7f), Alignment.Center) { Empty(if (all.isEmpty()) R.drawable.sym_mic else R.drawable.sym_search, stringResource(if (all.isEmpty()) R.string.none else R.string.nothing_found)) }
            }
            for ((period, some) in byPeriod(found)) {
                item("period-$period") { Text(title(period), Modifier.padding(16.dp, 14.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary) }
                itemsIndexed(some, { _, it -> it.id }) { i, recording ->
                    RecordingRow(
                        recording, groupShape(i, some.size), period is Period.Month, playing.takeIf { it.uri == recording.uri }, recording.id in chosen, picked.isNotEmpty(), !state.busy, Modifier.animateItem(),
                        onChoose = { chosen = if (recording.id in chosen) chosen - recording.id else chosen + recording.id },
                        onPlay = { if (playing.uri == recording.uri) Player.toggle() else Player.play(recording.uri, recording.name) },
                    ) { RowMenu(recording, shelf) { renaming = recording } }
                }
            }
        }
    }
    renaming?.let { recording -> Rename(recording.name, { renaming = null }) { shelf.rename(recording, it) } }
}

private fun byPeriod(all: List<Recording>): Map<Period, List<Recording>> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    return all.groupBy { Period.of(it.added, today, zone) }
}

/** Where [target] is in the list: after what always comes first, and the titles up to it. */
private fun positionOf(all: List<Recording>, target: Recording): Int {
    var at = 2
    for ((_, some) in byPeriod(all)) {
        at++
        val index = some.indexOf(target)
        if (index >= 0) return at + index - 1
        at += some.size
    }
    return 0
}

@Composable
private fun title(period: Period): String = when (period) {
    Period.Today -> stringResource(R.string.today)
    Period.Yesterday -> stringResource(R.string.yesterday)
    is Period.Month -> period.month.format(DateTimeFormatter.ofPattern(if (period.month.year == YearMonth.now().year) "LLLL" else "LLLL yyyy")).replaceFirstChar { it.uppercase() }
}

@Composable
private fun MainMenu(onDeleted: () -> Unit, onSettings: () -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    SymButton(R.drawable.sym_more_vert, stringResource(R.string.more)) { open = true }
    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
        MenuItem(R.drawable.sym_delete, R.string.deleted_title) { open = false; onDeleted() }
        MenuItem(R.drawable.sym_settings, R.string.settings) { open = false; onSettings() }
    }
}

@Composable
fun MenuItem(icon: Int, label: Int, onClick: () -> Unit) = DropdownMenuItem({ Text(stringResource(label)) }, onClick, leadingIcon = { Sym(icon) })

@Composable
private fun RowMenu(recording: Recording, shelf: Shelf, onRename: () -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    SymButton(R.drawable.sym_more_vert, stringResource(R.string.more)) { open = true }
    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
        MenuItem(R.drawable.sym_share, R.string.share) { open = false; shelf.share(listOf(recording)) }
        MenuItem(R.drawable.sym_edit, R.string.rename) { open = false; onRename() }
        MenuItem(R.drawable.sym_open_in_new, R.string.open_with) { open = false; shelf.openWith(recording) }
        MenuItem(R.drawable.sym_delete, R.string.delete) { open = false; shelf.trash(listOf(recording.uri)) }
    }
}

/** Escale's search field. */
@Composable
private fun Search(query: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) = Surface(modifier.fillMaxWidth().height(48.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surfaceContainerHigh) {
    val focus = LocalFocusManager.current
    val style = MaterialTheme.typography.bodyLarge
    val hint = stringResource(R.string.search)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Sym(R.drawable.sym_search, null, Modifier.padding(horizontal = 16.dp).size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(hint, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            BasicTextField(
                query, onChange, Modifier.fillMaxWidth().semantics { contentDescription = hint }, singleLine = true, textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            )
        }
        if (query.isNotEmpty()) SymButton(R.drawable.sym_close, stringResource(R.string.clear)) { onChange("") }
    }
}

/** Recordings that wait for room on the disk. */
@Composable
private fun Kept(takes: List<Take>) {
    var asking by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sym(R.drawable.sym_hard_drive)
                Text(pluralStringResource(R.plurals.waiting, takes.size, takes.size), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                Act(stringResource(R.string.delete), null, Modifier.weight(1f)) { asking = true }
                Act(stringResource(R.string.try_again), null, Modifier.weight(1f), main = true, onClick = Recorder::saveKept)
            }
        }
    }
    if (asking) Confirm(stringResource(R.string.discard_title), stringResource(R.string.erase_text), stringResource(R.string.delete), { asking = false }) { takes.forEach(Recorder::discardKept) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecordingRow(
    recording: Recording, shape: Shape, day: Boolean, playing: Playing?, chosen: Boolean, choosing: Boolean, canPlay: Boolean, modifier: Modifier = Modifier,
    onChoose: () -> Unit, onPlay: () -> Unit, menu: @Composable () -> Unit,
) = Surface(modifier.fillMaxWidth(), shape, if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceBright) {
    Column {
        Row(
            Modifier.fillMaxWidth().combinedClickable(
                enabled = canPlay || choosing, onClick = { if (choosing) onChoose() else onPlay() }, onLongClick = onChoose,
                onLongClickLabel = stringResource(R.string.choose), onClickLabel = stringResource(if (choosing) R.string.choose else if (playing?.runs == true) R.string.pause else R.string.play),
            ).heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Sym(if (chosen) R.drawable.sym_check else if (playing?.runs == true) R.drawable.sym_pause else R.drawable.sym_play_arrow, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp)) {
                Text(recording.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    joined(recording.length.takeIf { it > 0 }?.let(::clock), moment(recording.added, day), size(recording.size)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!choosing) menu()
        }
        if (playing != null && !choosing) PlayerControls(playing)
    }
}

@Composable
private fun PlayerControls(playing: Playing) = Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
    var at by remember(playing) { mutableLongStateOf(playing.at) }
    var dragged by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(playing) {
        while (playing.runs) {
            at = Player.position()
            delay(100)
        }
    }
    val length = playing.length.coerceAtLeast(1)
    val shown = dragged?.let { (it * length).toLong() } ?: at
    val spoken = stringResource(R.string.position, clock(shown), clock(playing.length))
    Slider(
        dragged ?: (at.toFloat() / length).coerceIn(0f, 1f), { dragged = it }, Modifier.fillMaxWidth().semantics { stateDescription = spoken },
        onValueChangeFinished = { dragged?.let { Player.seek((it * length).toLong()) }; dragged = null },
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${clock(shown)} / ${clock(playing.length)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ Player.speed(Player.SPEEDS[(Player.SPEEDS.indexOf(playing.speed) + 1) % Player.SPEEDS.size]) }, shape = MaterialTheme.shapes.small) { Text("${number(playing.speed)}×") }
        SymButton(R.drawable.sym_replay_10, stringResource(R.string.back_10)) { Player.jump(-Player.JUMP) }
        SymButton(R.drawable.sym_forward_10, stringResource(R.string.forward_10)) { Player.jump(Player.JUMP) }
        SymButton(R.drawable.sym_close, stringResource(R.string.close), onClick = Player::stop)
    }
}

private fun number(speed: Float): String = NumberFormat.getInstance().format(speed)

@Composable
private fun Rename(name: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val focus = remember { FocusRequester() }
    val new = Names.clean(text.text)
    val done = {
        onDismiss()
        if (new != null && new != name) onDone(new)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismiss,
        title = { Text(stringResource(R.string.rename)) },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.name)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { if (new != null) done() },
            )
        },
        confirmButton = { TextButton(done, enabled = new != null) { Text(stringResource(R.string.rename)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
