package cards.offline

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PracticeTest {
    private fun folder(id: Long, size: Int = 4) = (1..size).map {
        Item(id * 100 + it, "word$it", "$id-$it", "", size - it, null, it.toLong(), id)
    }

    private val verbs = folder(1)
    private val nouns = folder(2)
    private val names = mapOf(1L to "Verbs", 2L to "Nouns")

    @Test
    fun mixedSessionUsesOnlyLocalChoicesAndBalancesPositions() {
        val pool = RecallChoicePool(verbs + nouns + folder(3))
        val cards = verbs.zip(nouns).flatMap { listOf(it.first, it.second) }
        assertNull(pool.unavailableReason(cards, names))
        val positions = cards.zip(pool.questions(cards)).map { (card, answers) ->
            assertEquals(4, answers.size)
            assertEquals(folder(card.folderId).map(Item::translation).toSet(), answers.toSet())
            answers.indexOf(card.translation)
        }
        assertEquals(8, positions.size)
        positions.chunked(4).forEach { assertEquals(listOf(0, 1, 2, 3), it.sorted()) }
    }

    @Test
    fun otherFoldersCannotRescueInsufficientOrAmbiguousChoices() {
        val first = verbs.take(3)
        for (group in listOf(first, first + verbs.last().copy(translation = " 1-1 "),
            first + verbs.last().copy(original = "WORD1"))) {
            val pool = RecallChoicePool(group + nouns)
            assertTrue(pool.unavailableReason(group + nouns, names).orEmpty().contains("Verbs"))
            assertNull(pool.unavailableReason(nouns, names))
        }
    }

    @Test
    fun prefersSimilarWordCounts() {
        val cards = (1..4).map { verbs[it - 1].copy(translation = "verb$it") }
        val pool = RecallChoicePool(cards + verbs.first().copy(id = 500, original = "other", translation = "two words"))
        assertEquals(cards.map(Item::translation).toSet(), pool.questions(cards).first().toSet())
    }

    @Test
    fun gradesOnlyChosenAnswerAndRecordsMisses() {
        val p = Practice(verbs, Kind.Recall, recallOptions = listOf(verbs.map(Item::translation)))
        assertEquals(1, p.recordRecallAnswer(0).correct)
        val wrong = p.recordRecallAnswer(2)
        assertEquals(false, wrong.recallFeedback)
        assertEquals(0, wrong.correct)
        assertEquals(listOf(verbs.first()), wrong.missedCards)
    }

    @Test
    fun matchRoundsAlwaysContainThreeToFiveCards() {
        for (size in 3..40) {
            var p = Practice(folder(1, size), Kind.Match)
            var count = 0
            while (p.remaining > 0) {
                assertTrue(p.roundSize in 3..5)
                p = p.copy(index = p.index + p.roundSize)
                count++
            }
            assertEquals(0, p.remaining)
            assertEquals(p.rounds, count)
        }
    }

    @Test
    fun matchReassignsTargetsAndLocksCheckedPairs() {
        val p = Practice(verbs, Kind.Match, picked = 0).connect(1).copy(picked = 1).connect(1)
        assertEquals(mapOf(1 to 1), p.links)
        assertNull(p.checkedPairResult(1, false))
        val result = p.copy(picked = 0).connect(2).copy(checked = true, picked = 3)
        assertEquals(result, result.connect(0))
        assertEquals(listOf(verbs[1].id), result.correctIds())
        assertEquals(listOf(verbs[0]), result.missedPairs())
        assertEquals(false, result.checkedPairResult(2, true))
    }

    @Test
    fun orderingPreservesCards() {
        assertEquals(verbs, ordered(verbs.reversed(), Order.Added))
        assertEquals(verbs.reversed(), ordered(verbs, Order.Score))
        assertEquals(verbs, ordered(verbs, Order.Shuffle).sortedBy(Item::id))
    }

    @Test
    fun searchMatchesWordPrefixesIgnoringCase() {
        assertTrue(matchesWordStart("a dark red shirt", "RED"))
        assertTrue(matchesWordStart("Hasta mañana", "MAÑ"))
        assertFalse(matchesWordStart("credit", "red"))
    }
}
