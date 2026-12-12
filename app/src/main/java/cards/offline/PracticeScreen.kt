@file:OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)

package cards.offline

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

private const val CARD_ANIMATION_MS = 600

@Composable fun SetupPractice(m:CardsModel) {
    Text("Practice folders",style=MaterialTheme.typography.titleLarge)
    m.folders.forEach { f -> Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(f.id in m.selected,{ on -> m.selected=if(on)m.selected+f.id else m.selected-f.id })
        Text(f.name+" ("+m.cards.count { it.folderId==f.id }+")")
    } }
    Picker("Session order",Order.entries,m.practiceOrder,{if(it==Order.Shuffle)"Shuffle before session" else it.name}){m.practiceOrder=it}
    if(m.page==Page.Review) {
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Checkbox(m.reverse,{m.reverse=it});Text("Translation first")}
        Action("Start review"){m.start(Kind.Review)}
    } else {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(m.recallSound, { m.recallSound = it })
            Text("Recall feedback sounds")
        }
        Action("Recall check"){m.start(Kind.Recall)}
        Action("Match pairs"){m.start(Kind.Match)}
    }
}
@Composable fun PracticeScreen(m:CardsModel,p:Practice, exitSession: () -> Unit) {
    if (p.remaining == 0) {
        PracticeSummary(p, enabled = !m.busy, done = exitSession)
        return
    }
    OutlinedButton(onClick = exitSession, enabled = !m.busy) { Text("‹ Back") }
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
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text("$unit $step of $total", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        LinearProgressIndicator(progress = { step.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    }
    if(p.kind==Kind.Match){ MatchBoard(m,p);return }
    val reversed=m.reverse && p.kind==Kind.Review
    val verifyTranslation = p.proposedTranslations.isNotEmpty()
    if (m.recallSound) RecallTone(p.index, p.recallFeedback)
    if (p.kind == Kind.Recall) RecallPrompt(verifyTranslation, p.recallFeedback)
    AnimatedContent(p.index,transitionSpec={
        slideInHorizontally(tween(CARD_ANIMATION_MS)) { it/2 } togetherWith
            slideOutHorizontally(tween(CARD_ANIMATION_MS)) { -it/2 }
    },label="Next card") { index ->
        val c=p.cards[index]
        val feedback = if (index == p.index) p.recallFeedback else null
        val outline by animateColorAsState(
            targetValue = when (feedback) {
                true -> Color(0xff238449)
                false -> Color(0xffbc344d)
                null -> Color.Transparent
            },
            animationSpec = tween(145),
            label = "Recall feedback outline"
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AnimatedContent(p.revealed,transitionSpec={
                val half = CARD_ANIMATION_MS / 2
                fadeIn(tween(half, half)) togetherWith fadeOut(tween(half))
            },label="Reveal card") { revealed ->
                val turn by transition.animateFloatForFlip()
                Box(Modifier.graphicsLayer { rotationY=turn;cameraDistance=12*density }) {
                    Face(c, if (reversed) c.translation else c.original,
                        if (revealed && !verifyTranslation) (if (reversed) c.original else c.translation) else null,
                        if (revealed || (p.kind == Kind.Review && !reversed)) c.transcription else "",
                        practice = true, outline = outline)
                }
            }
            p.proposedTranslations.getOrNull(index)?.let { proposal ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xfff0eafb)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Proposed translation", style = MaterialTheme.typography.labelMedium)
                        Text(proposal, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
    if(!verifyTranslation && !p.revealed)
        OutlinedButton(onClick={m.session=p.copy(revealed=true)},enabled=!m.busy){Text("Reveal")}
    if(p.kind==Kind.Recall) Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        RecallAnswerButton(false, verifyTranslation, !m.busy, Modifier.weight(1f)) { m.answer(p, false) }
        RecallAnswerButton(true, verifyTranslation, !m.busy, Modifier.weight(1f)) { m.answer(p, true) }
    } else Action("Next",!m.busy){m.answer(p,false)}
}

@Composable private fun PracticeSummary(session: Practice, enabled: Boolean, done: () -> Unit) {
    val review = session.kind == Kind.Review
    val selfCheck = session.kind == Kind.Recall && session.proposedTranslations.isEmpty()
    val title = when (session.kind) {
        Kind.Review -> "Review complete"
        Kind.Recall -> "Recall complete"
        Kind.Match -> "Match complete"
    }
    val total = session.cards.size
    val result = when {
        review -> "Cards reviewed"
        selfCheck -> "Marked known"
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
            Text(result, style = MaterialTheme.typography.bodyMedium, color = Color(0xffeee9fa))
        }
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

@Composable private fun RecallPrompt(verifyTranslation: Boolean, feedback: Boolean?) {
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
        null -> if (verifyTranslation) "Is this translation correct?" else "Do you know the translation?"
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

@Composable private fun RecallAnswerButton(
    approve: Boolean,
    verifyTranslation: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val label = when {
        verifyTranslation && approve -> "Accept translation"
        verifyTranslation -> "Reject translation"
        approve -> "I know this card"
        else -> "I do not know this card"
    }
    val color = if (approve) Color(0xff237242) else Color(0xffac2e45)
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 52.dp).semantics { contentDescription = label },
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White)
    ) {
        val ink = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            val stroke = 2.5.dp.toPx()
            if (approve) {
                val joint = Offset(size.width * .40f, size.height * .72f)
                drawLine(ink, Offset(size.width * .15f, size.height * .48f), joint, stroke, StrokeCap.Round)
                drawLine(ink, joint, Offset(size.width * .85f, size.height * .26f), stroke, StrokeCap.Round)
            } else {
                drawLine(ink, Offset(size.width * .23f, size.height * .23f),
                    Offset(size.width * .77f, size.height * .77f), stroke, StrokeCap.Round)
                drawLine(ink, Offset(size.width * .77f, size.height * .23f),
                    Offset(size.width * .23f, size.height * .77f), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable private fun RecallTone(index: Int, feedback: Boolean?) {
    if (feedback == null) return
    DisposableEffect(index, feedback) {
        val generator = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 35) }.getOrNull()
        val tone = if (feedback) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK
        runCatching { generator?.startTone(tone) }
        onDispose { generator?.release() }
    }
}
@Composable private fun androidx.compose.animation.core.Transition<EnterExitState>.animateFloatForFlip(): State<Float> =
    animateFloat(transitionSpec={tween(CARD_ANIMATION_MS)},label="Flip angle"){state ->
        when(state){ EnterExitState.PreEnter -> -90f; EnterExitState.Visible -> 0f; EnterExitState.PostExit -> 90f }
    }

@Composable private fun MatchBoard(m:CardsModel,p:Practice) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tap a phrase, then its translation.", style = MaterialTheme.typography.bodyMedium)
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

@Composable private fun MatchTiles(m: CardsModel, p: Practice) {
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
