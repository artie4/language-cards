@file:OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)

package cards.offline

import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val CARD_ANIMATION_MS = 600

@Composable
fun SetupPractice(m:CardsModel) {
    var selected by remember(m.workspace?.id, m.page) { mutableStateOf(emptySet<Long>()) }
    var randomSubset by remember { mutableStateOf(false) }
    var amount by remember { mutableIntStateOf(20) }
    val limit = amount.takeIf { randomSubset }
    if (m.preparing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Preparing session…")
        return
    }
    val scopes = remember(m.cards) { availableScopes(m.cards) }
    var scope by remember(scopes) { mutableStateOf(TestScope.All) }
    val eligible = remember(m.cards, scope) { m.cards.filter(scope::includes) }
    val counts = remember(eligible) { eligible.groupingBy(Card::folderId).eachCount() }
    if (m.page == Page.Test) {
        Picker("Test", scopes, scope, { it.label }) { scope = it }
        when (scope) {
            TestScope.All -> Unit
            TestScope.Mistakes -> Text("Only cards with at least two mistakes in a row.")
            TestScope.Exam -> Text("Select at least $MIN_EXAM_CARDS cards with three or more correct answers in a row and a score below 30. Pass both Recall and Match to advance each card to 10, 20 or 30 and restart its streak.")
        }
    }
    val size = selected.sumOf { counts[it] ?: 0 }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Random subset", Modifier.weight(1f))
        Switch(checked = randomSubset, onCheckedChange = { randomSubset = it })
    }
    if (randomSubset) {
        Text("Up to $amount cards", style = MaterialTheme.typography.titleMedium)
        Slider(value = amount.toFloat(), onValueChange = { amount = it.roundToInt() },
            valueRange = 20f..50f, steps = 29,
            modifier = Modifier.semantics { contentDescription = "Maximum cards per session" })
    }
    Picker("Session order",Order.entries,m.practiceOrder,{if(it==Order.Shuffle)"Shuffle before session" else it.name}){m.practiceOrder=it}
    if(m.page==Page.Review) {
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Checkbox(m.reverse,{m.reverse=it});Text("Translation first")}
        Action("Start review", size > 0 && !m.busy){m.start(Kind.Review, selected, limit)}
    } else {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(m.recallSound, { m.recallSound = it })
            Text("Recall feedback sounds")
        }
        Picker("Recall answers", listOf(false, true), m.siblings,
            { if (it) "Folder + siblings" else "Current folder" }) { m.siblings = it }
        Text(if (m.siblings) "Wrong answers can also come from folders with the same parent, even if unchecked. Only selected cards are tested."
            else "Wrong answers come only from the question’s folder.", style = MaterialTheme.typography.bodySmall)
        val cards = m.cards
        val tree = m.tree
        val siblings = m.siblings
        val selection = selected.intersect(counts.keys)
        val pool = key(cards, tree, siblings) {
            produceState<RecallChoicePool?>(null) {
                value = withContext(Dispatchers.Default) {
                    val parents = if (siblings) tree.ordered.associate { it.id to it.parentId } else null
                    RecallChoicePool(cards.map(Card::item), parents)
                }
            }.value
        }
        val names = remember(tree) { tree.ordered.associate { it.id to tree.label(it.id) } }
        val reason = remember(pool, selection, scope, eligible) {
            when {
                scope == TestScope.Exam && size < MIN_EXAM_CARDS -> "Select at least $MIN_EXAM_CARDS eligible exam cards."
                size == 0 -> "Select folders with eligible cards."
                scope == TestScope.All -> pool?.unavailableReason(selection, names)
                else -> eligible.firstOrNull { it.folderId in selection && pool?.canAsk(it.item()) == false }
                    ?.let { "${names[it.folderId]} needs three distinct wrong answers for each question." }
            }
        }
        if (pool == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        var showTip by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(if (scope == TestScope.Exam) "Start exam" else "Recall check", enabled = pool != null && reason == null && !m.busy) { m.start(Kind.Recall, selected, limit, pool, scope) }
            if (reason != null) OutlinedIconButton(
                onClick = { showTip = true },
                modifier = Modifier.semantics { contentDescription = "Recall check requirements" }
            ) { Text("?") }
        }
        if (showTip && reason != null) AlertDialog(
            onDismissRequest = { showTip = false },
            title = { Text("Recall check requirements") },
            text = { Text(reason) },
            confirmButton = { OutlinedButton(onClick = { showTip = false }) { Text("Close") } }
        )
        if (scope != TestScope.Exam) Action("Match pairs", size >= 3 && !m.busy) {
            m.start(Kind.Match, selected, limit, scope = scope)
        }
    }
    Text("Practice folders",style=MaterialTheme.typography.titleLarge)
    val parents = remember(m.folders) { m.folders.mapNotNull { it.parentId }.toSet() }
    var collapsed by remember(parents) { mutableStateOf(parents) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (limit == null) "$size cards selected" else "${minOf(size, limit)} of $size cards", style = MaterialTheme.typography.labelLarge)
        if (parents.isNotEmpty()) {
            val allClosed = collapsed.containsAll(parents)
            TextButton(onClick = { collapsed = if (allClosed) emptySet() else parents }) {
                Text(if (allClosed) "Expand all" else "Collapse all")
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ selected = m.folders.map { it.id }.toSet() }, enabled = selected.size < m.folders.size) { Text("Select all") }
        TextButton({ selected = emptySet() }, enabled = selected.isNotEmpty()) { Text("Deselect all") }
    }
    val visible = remember(m.tree, collapsed) { m.tree.visible(collapsed) }
    for (f in visible) key(f.id) {
        val depth = m.tree.paths.getValue(f.id).size - 1
        val group = remember(m.tree, counts) { m.tree.group(f.id, counts) }
        val expanded = f.id !in collapsed
        val state = when (group.checked(selected)) {
            true -> ToggleableState.On
            false -> ToggleableState.Off
            null -> ToggleableState.Indeterminate
        }
        Row(Modifier.fillMaxWidth().padding(start = (depth * 16).dp)
            .clickable(onClickLabel = when {
                !group.hasChildren -> "Toggle folder selection"
                expanded -> "Collapse folder"
                else -> "Expand folder"
            }) {
                if (group.hasChildren) collapsed = if (expanded) collapsed + f.id else collapsed - f.id
                else selected = group.toggle(selected)
            }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            TriStateCheckbox(state, onClick = { selected = group.toggle(selected) },
                modifier = Modifier.semantics { contentDescription = f.name })
            Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_folder), null,
                tint = MaterialTheme.colorScheme.primary)
            Text(f.name, Modifier.weight(1f).padding(horizontal = 8.dp))
            Text(group.total.toString(), style = MaterialTheme.typography.labelLarge)
            if (group.hasChildren) Text(if (expanded) "▾" else "▸", Modifier.padding(horizontal = 8.dp),
                fontSize = 20.sp, color = MaterialTheme.colorScheme.primary)
        }
        if (expanded && group.hasChildren && f.id in counts) {
            Row(Modifier.padding(start = ((depth + 1) * 20).dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(f.id in selected, { selected = if (it) selected + f.id else selected - f.id })
                Text("Direct cards (${counts[f.id]})")
            }
        }
    }
}
@Composable
fun PracticeScreen(m:CardsModel,p:Practice, exitSession: () -> Unit) {
    if (p.remaining == 0) {
        PracticeSummary(m, p, enabled = !m.busy, done = exitSession)
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = exitSession, enabled = !m.busy) { Text("‹ Back") }
        if (p.kind != Kind.Review) Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Text("🔥 ${p.streak} streak  ·  Best ${p.best}", Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge)
        }
    }
    val isMatch = p.kind == Kind.Match
    val title = when (p.kind) {
        Kind.Review -> "Review"
        Kind.Recall -> "Recall check"
        Kind.Match -> "Match pairs"
    }
    val step = if (isMatch) p.roundNumber else p.index + 1
    val total = if (isMatch) p.rounds else p.cards.size
    val unit = if (isMatch) "Round" else "Card"
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val heading = when {
            p.exam -> "Exam ${if (isMatch) 2 else 1}/2 · $title"
            p.retry -> "Retry · $title"
            else -> title
        }
        Text(heading, style = MaterialTheme.typography.headlineSmall)
        Text("$unit $step of $total", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        LinearProgressIndicator(progress = { step.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    }
    if(p.kind==Kind.Match){ MatchBoard(m,p);return }
    val reversed=m.reverse && p.kind==Kind.Review
    val recall = p.kind == Kind.Recall
    if (recall) {
        if (m.recallSound) RecallTone(p.index, p.recallFeedback)
        if (p.recallOptions[p.index].isNotEmpty()) RecallPrompt(p.recallFeedback)
        else Text("Try to recall the translation before showing it.")
    }
    AnimatedContent(p.index,transitionSpec={
        val direction = if (targetState > initialState) 1 else -1
        slideInHorizontally(tween(CARD_ANIMATION_MS)) { direction * it / 2 } togetherWith
            slideOutHorizontally(tween(CARD_ANIMATION_MS)) { -direction * it / 2 }
    },label="Next card") { index ->
        val c=p.cards[index]
        val gestures = if (!recall && index == p.index && !m.busy) reviewGestures(m, p) else Modifier
        Column(gestures, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AnimatedContent(p.revealed,transitionSpec={
                val half = CARD_ANIMATION_MS / 2
                fadeIn(tween(half, half)) togetherWith fadeOut(tween(half))
            },label="Reveal card") { revealed ->
                val turn by transition.animateFloatForFlip()
                Box(Modifier.graphicsLayer { rotationY=turn;cameraDistance=12*density }) {
                    Face(c, if (reversed) c.translation else c.original,
                        if (revealed && !recall) (if (reversed) c.original else c.translation) else null,
                        if (revealed || (p.kind == Kind.Review && !reversed)) c.transcription else "",
                        practice = true)
                }
            }
            if (recall) {
                val current = index == p.index
                if (p.recallOptions[index].isEmpty()) {
                    if (!p.revealed) Action("Show answer", current && !m.busy) {
                        m.session = p.copy(revealed = true)
                    } else {
                        Text(c.translation, style = MaterialTheme.typography.titleLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Action("Missed", current && !m.busy) { m.answerRecall(p, 0) }
                            Action("Remembered", current && !m.busy) { m.answerRecall(p, 1) }
                        }
                    }
                } else RecallOptions(
                    p.recallOptions[index],
                    selection = p.recallSelection.takeIf { current },
                    feedback = p.recallFeedback.takeIf { current },
                    enabled = current && !m.busy
                ) { option -> m.answerRecall(p, option) }
            }
        }
    }
    if (!recall) {
        val left = if (p.remaining == 1) "finish" else "go forward"
        val right = if (p.index > 0) " or right to go back" else ""
        Text("Tap to flip. Swipe left to $left$right.", style = MaterialTheme.typography.bodyMedium)
    }
}

private fun reviewGestures(m: CardsModel, p: Practice): Modifier = Modifier
    .pointerInput(p) {
        val threshold = 48.dp.toPx()
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = {
                if (kotlin.math.abs(distance) >= threshold) m.moveReview(p, forward = distance < 0)
            },
            onHorizontalDrag = { _, delta -> distance += delta }
        )
    }
    .clickable(onClickLabel = "Flip card") {
        if (!m.busy && m.session === p) m.session = p.copy(revealed = !p.revealed)
    }
    .semantics {
        customActions = buildList {
            add(CustomAccessibilityAction(if (p.remaining == 1) "Finish review" else "Next card") {
                m.moveReview(p, true)
                true
            })
            if (p.index > 0) add(CustomAccessibilityAction("Previous card") {
                m.moveReview(p, false)
                true
            })
        }
    }

@Composable
private fun PracticeSummary(m: CardsModel, session: Practice, enabled: Boolean, done: () -> Unit) {
    val review = session.kind == Kind.Review
    val title = when (session.kind) {
        Kind.Review -> "Review complete"
        Kind.Recall -> "Recall complete"
        Kind.Match -> if (session.exam) "Exam complete" else "Match complete"
    }
    val total = session.cards.size
    val result = when {
        session.exam -> "Cards promoted"
        review -> "Cards reviewed"
        session.kind == Kind.Match -> "Correct pairs"
        else -> "Correct answers"
    }
    val shape = RoundedCornerShape(20.dp)
    Surface(Modifier.fillMaxWidth(), shape = shape, color = Color(0xff51318b)) {
        Column(
            Modifier.background(Brush.horizontalGradient(listOf(Color(0xff5c329a), Color(0xff304fb4))))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White)
            Text(if (review) "$total" else "${session.correct} of $total",
                style = MaterialTheme.typography.displaySmall, color = Color.White)
            if (!review && !session.exam) Text("Best streak · ${session.best}", color = Color.White)
            Text(result, style = MaterialTheme.typography.bodyMedium, color = Color(0xffeee9fa))
        }
    }
    if (session.exam) {
        val promoted = session.cards.filter { it !in session.missedCards }
        for ((rank, group) in promoted.groupBy { (it.score / 10 + 1) * 10 }.toSortedMap()) {
            Text("Rank $rank · ${group.size} promoted")
        }
    }
    if (!review && session.missedCards.isNotEmpty()) {
        Action("Retry missed cards (${session.missedCards.size})", enabled) { m.retryMissed(session) }
        Text("One question per missed card. Other answers from this session can appear as choices. Retries update card scores and streaks only.", style = MaterialTheme.typography.bodySmall)
        if (m.preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    Action("Done", enabled, done)
    if (session.missedCards.isNotEmpty()) {
        Text("Missed cards · ${session.missedCards.size}",
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleLarge)
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Color.White) {
            Column {
                session.missedCards.forEachIndexed { index, card ->
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(card.original, style = MaterialTheme.typography.titleMedium)
                        Text(card.translation, style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecallPrompt(feedback: Boolean?) {
    val background = when (feedback) {
        true -> Color(0xffe5f4ea)
        false -> Color(0xffffe8ec)
        null -> Color(0xfff0eafb)
    }
    val ink = when (feedback) {
        true -> Color(0xff1e633b)
        false -> Color(0xff8c2337)
        null -> Color(0xff36205e)
    }
    val message = when (feedback) {
        true -> "Correct"
        false -> "Incorrect"
        null -> "Choose the correct translation"
    }
    Surface(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(12.dp),
        color = background
    ) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (feedback != null) {
                Text(if (feedback) "✓" else "✕", color = ink,
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
            }
            Text(message, color = ink, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun RecallOptions(
    options: List<String>,
    selection: Int?,
    feedback: Boolean?,
    enabled: Boolean,
    answer: (Int) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 300.dp || options.any { it.codePointCount(0, it.length) > 24 }) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in options.indices.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (index in row) {
                        val option = options[index]
                        val length = option.codePointCount(0, option.length)
                        val fontSize = when {
                            length > 48 -> 13.sp
                            length > 24 -> 14.sp
                            else -> 16.sp
                        }
                        val result = feedback.takeIf { selection == index }
                        val ink = when (result) {
                            true -> Color(0xff1e633b)
                            false -> Color(0xff8c2337)
                            null -> MaterialTheme.colorScheme.onSurface
                        }
                        val fill = when (result) {
                            true -> Color(0xffe5f4ea)
                            false -> Color(0xffffe8ec)
                            null -> Color.White
                        }
                        val resultDescription = if (result == null) Modifier else Modifier.semantics {
                            stateDescription = if (result) "Correct answer" else "Incorrect answer"
                        }
                        OutlinedButton(
                            onClick = { answer(index) },
                            enabled = enabled,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp).then(resultDescription),
                            border = BorderStroke(1.dp, if (result == null) MaterialTheme.colorScheme.outline else ink),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = fill, contentColor = ink,
                                disabledContainerColor = fill, disabledContentColor = ink
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Text(option, fontSize = fontSize, lineHeight = fontSize * 1.25f,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecallTone(index: Int, feedback: Boolean?) {
    if (feedback == null) return
    DisposableEffect(index, feedback) {
        val generator = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 35) }.getOrNull()
        val tone = if (feedback) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK
        runCatching { generator?.startTone(tone) }
        onDispose { generator?.release() }
    }
}
@Composable
private fun androidx.compose.animation.core.Transition<EnterExitState>.animateFloatForFlip(): State<Float> =
    animateFloat(transitionSpec={tween(CARD_ANIMATION_MS)},label="Flip angle"){state ->
        when(state){ EnterExitState.PreEnter -> -90f; EnterExitState.Visible -> 0f; EnterExitState.PostExit -> 90f }
    }

@Composable
private fun MatchBoard(m:CardsModel,p:Practice) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tap a phrase, then its translation. Only perfect rounds extend your streak.", style = MaterialTheme.typography.bodyMedium)
            MatchTiles(m, p)
        }
    }
    Surface(shape = RoundedCornerShape(12.dp), color = Color(0xfff0eafb)) {
        val status = if (p.checked) "${p.correctIds().size} of ${p.roundSize} correct"
            else "${p.links.size} of ${p.roundSize} connected"
        Text(status, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    if(p.checked) {
        Action(if(p.remaining==p.roundSize)"Finish" else "Next round",!m.busy){
            m.session=p.copy(index=p.index+p.roundSize,roundNumber=p.roundNumber+1).startRound()
        }
    } else {
        Action("Check round",!m.busy && p.links.size==p.roundSize){m.check(p)}
    }
}

@Composable
private fun MatchTiles(m: CardsModel, p: Practice) {
    key(p.index) {
        val left=remember { mutableStateMapOf<Int,Rect>() }
        val right=remember { mutableStateMapOf<Int,Rect>() }
        var origin by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxWidth().onGloballyPositioned { origin=it.boundsInRoot().topLeft }) {
            Canvas(Modifier.matchParentSize()) {
                p.links.forEach { (l,r)->
                    val a=left[l]; val b=right[r]
                    if(a!=null && b!=null) {
                        val wrong=p.checked && !p.matches(l,r)
                        val color=if(wrong)Color(0xffbc344d) else if(p.checked)Color(0xff238449) else Color(0xff694bc5)
                        drawLine(color.copy(alpha=.55f),Offset(a.right,a.center.y)-origin,Offset(b.left,b.center.y)-origin,3.dp.toPx(),
                            pathEffect=if(wrong)PathEffect.dashPathEffect(floatArrayOf(8f,5f)) else null)
                    }
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(32.dp)) {
                for(isRight in listOf(false,true)) Column(Modifier.weight(1f)) {
                    for(i in if(isRight)p.right else (0 until p.roundSize).toList()) {
                        val c=p.cards[p.index+i]
                        val result = p.checkedPairResult(i, isRight)
                        val resultFill = if (result == true) Color(0xffe5f4ea) else Color(0xffffe8ec)
                        val resultInk = if (result == true) Color(0xff1e633b) else Color(0xff8c2337)
                        val status = if (result == null) Modifier else Modifier.semantics {
                            stateDescription = if (result) "Correct match" else "Incorrect match"
                        }
                        OutlinedButton(onClick={
                            if(!isRight)m.session=p.copy(picked=i)
                            else if(p.picked==null)m.error="Choose a phrase first." else m.session=p.connect(i)
                        },enabled=!p.checked && !m.busy,modifier=Modifier.fillMaxWidth().then(status).onGloballyPositioned {
                            (if(isRight)right else left)[i]=it.boundsInRoot()
                        },
                            border = if (result != null) BorderStroke(1.dp, resultInk)
                                else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = if (result == null) ButtonDefaults.outlinedButtonColors(
                                containerColor = if (!isRight && p.picked == i) Color(0xffe6dbff) else Color.White
                            ) else ButtonDefaults.outlinedButtonColors(
                                disabledContainerColor = resultFill,
                                disabledContentColor = resultInk
                            )
                        ) {
                            Text(if(isRight)c.translation else c.original)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Scoreboard(m: CardsModel) {
    var mode by remember { mutableStateOf(Kind.Recall) }
    val modes = listOf(Kind.Recall, Kind.Match)
    Text("Scoreboard", style = MaterialTheme.typography.headlineSmall)
    TabRow(selectedTabIndex = modes.indexOf(mode)) {
        for (kind in modes) Tab(selected = mode == kind, onClick = { mode = kind },
            text = { Text(if (kind == Kind.Recall) "Recall check" else "Match pairs") })
    }
    val runs = remember(mode, m.results) { m.results.filter { it.mode == mode.name } }
    if (runs.isEmpty()) {
        Text("Finish a test in this mode to set your first record.")
        Action("Go to tests") { m.page = Page.Test }
        return
    }
    val hits = runs.sumOf { it.correct.toLong() }
    val total = runs.sumOf { it.total.toLong() }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(
            listOf(Color(0xff5c329a), Color(0xff304fb4)))).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("🔥 Best streak", color = Color.White)
            Text("${runs.maxOf { it.best }} in a row", color = Color.White, style = MaterialTheme.typography.headlineMedium)
            Text("${runs.size} completed  ·  ${100 * hits / total}% accuracy", color = Color.White)
            Text("${runs.count { it.correct == it.total }} perfect sessions", color = Color.White)
        }
    }
    Text("Recent sessions", style = MaterialTheme.typography.titleMedium)
    val format = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    for (run in runs.take(10)) {
        Text(format.format(java.util.Date(run.finished)), style = MaterialTheme.typography.bodySmall)
        Text("${run.correct} / ${run.total} correct  ·  Best streak ${run.best}",
            style = MaterialTheme.typography.titleMedium)
        HorizontalDivider()
    }
}
