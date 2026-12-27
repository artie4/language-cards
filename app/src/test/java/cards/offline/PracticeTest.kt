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
        assertNull(pool.unavailableReason(names.keys, names))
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
            assertTrue(pool.unavailableReason(names.keys, names).orEmpty().contains("Verbs"))
            assertNull(pool.unavailableReason(setOf(2L), names))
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

    @Test fun siblingPoolIncludesOnlyFoldersWithSameParent() {
        val selected = verbs.take(1)
        val pool = RecallChoicePool(selected + nouns + folder(3), mapOf(1L to 8L, 2L to 8L, 3L to 9L))
        assertNull(pool.unavailableReason(setOf(1L), names))
        // The first noun has the same original and must also be excluded.
        assertEquals(setOf("1-1", "2-2", "2-3", "2-4"), pool.questions(selected).single().toSet())
    }

    @Test fun streakResetsAndKeepsPeak() {
        val options = verbs.map { listOf(it.translation, "wrong") }
        var p = Practice(verbs, Kind.Recall, recallOptions = options)
        for ((index, answer) in listOf(0, 0, 1, 0).withIndex()) {
            p = p.copy(index = index).recordRecallAnswer(answer)
        }
        assertEquals(1, p.streak)
        assertEquals(2, p.best)
        assertEquals(3, p.correct)
    }

    @Test
    fun mixedRoundResetsStreakEvenWhenLastPairIsCorrect() {
        val p = Practice(verbs, Kind.Match, streak = 1, best = 1,
            links = linkedMapOf(3 to 3, 1 to 2, 2 to 1, 0 to 0)).gradedRound()
        assertEquals(0, p.streak)
        assertEquals(1, p.best)
        assertEquals(2, p.correct)
        assertEquals(listOf(verbs[1], verbs[2]), p.missedCards)
    }

    @Test
    fun perfectRoundAddsOneToStreakAndCountsEveryPair() {
        val p = Practice(verbs, Kind.Match, streak = 1, best = 1, correct = 4,
            links = verbs.indices.associateWith { it }).gradedRound()
        assertEquals(2, p.streak)
        assertEquals(2, p.best)
        assertEquals(8, p.correct)
    }

    @Test fun folderBranchesStopAtThreeLevels() {
        val rows = listOf(Folder(1, 1, "Verbs"), Folder(2, 1, "Past", 1),
            Folder(3, 1, "Present", 1), Folder(4, 1, "Singular", 2))
        val tree = FolderTree(rows)
        assertEquals(listOf(1L, 2L, 4L, 3L), tree.ordered.map { it.id })
        assertEquals(setOf(2L, 4L), tree.branch(2))
        assertThrows(IllegalArgumentException::class.java) { FolderTree(rows + Folder(5, 1, "Extra", 4)) }
    }

    private val tree = FolderTree(listOf(
        Folder(1, 1, "Verbs"), Folder(2, 1, "Base", 1), Folder(3, 1, "Simple", 2),
        Folder(4, 1, "Compound", 2), Folder(5, 1, "Past", 1), Folder(6, 1, "Nouns")
    ))

    @Test
    fun collapsingRetainsNestedExpansionStateAndOtherRoots() {
        assertEquals(listOf(1L, 6L), tree.visible(setOf(1L, 2L)).map { it.id })
        assertEquals(listOf(1L, 2L, 5L, 6L), tree.visible(setOf(2L)).map { it.id })
        assertEquals(tree.ordered, tree.visible(emptySet()))
    }

    @Test
    fun branchTotalsAndSelectionIncludeDirectCardsAndAllDescendants() {
        val counts = mapOf(1L to 2, 3L to 54, 4L to 22, 5L to 21, 6L to 5)
        val root = tree.group(1, counts)
        val base = tree.group(2, counts)
        assertEquals(76, base.total)
        assertEquals(99, root.total)
        assertEquals(true, base.checked(setOf(3L, 4L)))
        assertEquals(false, base.checked(setOf(2L)))
        assertNull(base.checked(setOf(3L)))
        val all = root.toggle(setOf(3L, 6L))
        assertEquals((1L..6L).toSet(), all)
        assertNull(root.checked(all - 1L))
        assertEquals(setOf(1L, 5L, 6L), base.toggle(all))
        assertEquals(setOf(6L), root.toggle(all))
    }

    @Test
    fun reviewMovesBothWaysAndResetsTheFaceOnlyWhenMoving() {
        val first = Practice(verbs.take(2), Kind.Review, revealed = true)
        assertSame(first, first.moveReview(false))
        val last = first.moveReview(true)
        assertEquals(1, last.index)
        assertFalse(last.revealed)
        assertEquals(first.copy(revealed = false), last.copy(revealed = true).moveReview(false))
        val done = last.moveReview(true)
        assertEquals(0, done.remaining)
        assertSame(done, done.moveReview(true))
    }

    @Test
    fun collapseAllHidesEveryNestedLevelWithoutChangingCounts() {
        val parents = tree.ordered.mapNotNull { it.parentId }.toSet()
        assertEquals(listOf(1L, 6L), tree.visible(parents).map { it.id })
        assertEquals(listOf(1L, 2L, 5L, 6L), tree.visible(parents - 1L).map { it.id })
        val cards = verbs + folder(3) + folder(6)
        val rows = cards.filter { it.folderId in tree.branch(1) }
        assertEquals(8, rows.size)
        assertEquals(rows.size, tree.group(1, cards.groupingBy(Item::folderId).eachCount()).total)
    }

    @Test
    fun collectionStartsAtRootsAndHidesEntireCollapsedBranches() {
        fun shown(vararg ids: Long) = tree.visibleExpanded(ids.toSet()).map { it.id }
        assertEquals(listOf(1L, 6L), shown())
        assertEquals(listOf(1L, 2L, 5L, 6L), shown(1))
        assertEquals(tree.ordered.map { it.id }, shown(1, 2))
        assertEquals(shown(), shown(2))
    }

    @Test
    fun preparesTwoHundredRecallQuestionsWithinBudget() {
        val cards = folder(1, 200).mapIndexed { index, card ->
            card.copy(translation = "word$index " + "extra ".repeat(index % 4))
        }
        val started = System.nanoTime()
        val pool = RecallChoicePool(cards)
        assertNull(pool.unavailableReason(setOf(1L), names))
        val questions = pool.questions(cards)
        val elapsed = (System.nanoTime() - started) / 1_000_000
        println("200-card Recall preparation: $elapsed ms")
        assertTrue(elapsed < 2000, "Preparation took $elapsed ms")
        assertEquals(200, questions.size)
        cards.zip(questions).forEach { (card, options) ->
            assertEquals(4, options.toSet().size)
            assertTrue(card.translation in options)
            assertTrue(options.all { it.count { c -> c == ' ' } == card.translation.count { c -> c == ' ' } })
        }
    }

    @Test
    fun nearestLengthsFillSparseBucketsWithoutDuplicateOrAmbiguousAnswers() {
        val cards = listOf("two words", "one", "three short words", "other pair",
            "OTHER PAIR", "also valid", "four very short words").mapIndexed { i, text ->
            verbs.first().copy(id = i.toLong(), original = if (i == 5) "word0" else "word$i", translation = text)
        }
        val answers = RecallChoicePool(cards).questions(cards.take(1)).single()
        assertEquals(setOf("two words", "one", "three short words", "other pair"), answers.map { it.lowercase() }.toSet())
    }

    @Test
    fun sampleUsesWholeSelectionWithoutReplacementAndRespectsLimits() {
        val cards = folder(1, 30) + folder(2, 30)
        for (limit in listOf(20, 37, 50)) {
            val sample = sessionItems(cards, Order.Shuffle, limit)
            assertEquals(limit, sample.distinctBy { it.id }.size)
            assertTrue(cards.containsAll(sample))
            if (limit > 30) assertEquals(setOf(1L, 2L), sample.map { it.folderId }.toSet())
        }
        assertEquals(verbs, sessionItems(verbs, Order.Added, 20))
        assertEquals(60, sessionItems(cards, Order.Shuffle, null).size)
    }

    @Test
    fun sampleKeepsFullDistractorPool() {
        val pool = RecallChoicePool(verbs)
        assertEquals(verbs.map { it.translation }.toSet(), pool.questions(verbs.take(1)).single().toSet())
    }

    private fun progress(score: Int = 0) = Card(id = 1, folderId = 1, original = "one",
        translation = "uno", score = score)

    @Test
    fun cardSeriesResetIndependentlyOfScoreBounds() {
        val twice = progress().graded(false).graded(false)
        assertEquals(0, twice.score)
        assertFalse(TestScope.Mistakes.includes(progress().graded(false)))
        assertTrue(TestScope.Mistakes.includes(twice))
        val ready = twice.graded(true).graded(true).graded(true)
        assertEquals(0, ready.incorrectSeries)
        assertEquals(3, ready.correctSeries)
        assertTrue(TestScope.Exam.includes(ready))
        assertFalse(TestScope.Exam.includes(ready.copy(archived = true)))
        assertEquals(0, ready.graded(false).correctSeries)
        assertFalse(TestScope.Exam.includes(ready.copy(score = 30)))
    }

    @Test
    fun examPromotesExactlyOneRankAndRequiresANewStreak() {
        for ((score, target) in listOf(3 to 10, 9 to 10, 10 to 20, 19 to 20, 20 to 30, 29 to 30)) {
            val card = progress(score).copy(correctSeries = 3)
            val passed = card.graded(true, exam = true)
            assertEquals(target, passed.score)
            assertFalse(TestScope.Exam.includes(passed))
            assertEquals(score - 1, card.graded(false, exam = true).score)
        }
    }

    @Test
    fun examRequiresBothAnswersAndCountsEachMistakeOnce() {
        val recall = Practice(verbs, Kind.Recall, index = verbs.size, exam = true,
            missedCards = listOf(verbs.first()))
        val match = recall.examMatch()
        val first = match.cards.indexOf(verbs.first())
        val second = match.cards.indexOf(verbs[1])
        val links = match.cards.indices.associateWith { when (it) {
            first -> second
            second -> first
            else -> it
        } }
        val graded = match.copy(links = links).gradedRound()
        assertEquals(2, graded.correct)
        assertEquals(2, graded.missedCards.size)
        assertEquals(3, match.copy(links = match.cards.indices.associateWith { it }).gradedRound().correct)
    }

    @Test
    fun retryIncludesOnlyActiveMissesFromThisSession() {
        val missed = progress().graded(false)
        val other = missed.copy(id = 2)
        val test = Practice(listOf(missed.item()), Kind.Match, missedCards = listOf(missed.item()))
        assertEquals(listOf(missed.item()), test.retryCards(listOf(missed, other)))
        assertTrue(test.retryCards(listOf(missed.graded(true))).isEmpty())
        assertTrue(test.retryCards(listOf(missed.copy(archived = true))).isEmpty())
    }

    @Test
    fun recapUsesMainMatchChoicesAndShrinksOnlyTheQuestions() {
        val active = (1L..6L).map { id ->
            progress().copy(id = id, folderId = id, original = "word$id", translation = "answer$id",
                incorrectSeries = if (id <= 3) 1 else 0)
        }
        val main = active.take(4).map(Card::item)
        val recap = Practice(main, Kind.Match, missedCards = main.take(3)).recap(active)
        assertEquals(Kind.Recall, recap.kind)
        assertEquals(3, recap.remaining)
        assertEquals(setOf(1L, 2L, 3L), recap.cards.map(Item::id).toSet())
        val again = recap.copy(missedCards = listOf(recap.cards.first())).recap(active)
        assertEquals(1, again.remaining)
        for (options in recap.recallOptions + again.recallOptions) {
            assertEquals(main.map(Item::translation).toSet(), options.toSet())
        }
    }

    @Test
    fun singleMissCanReuseDisplayedDistractorsOutsideTheQuestionSample() {
        val card = progress().graded(false)
        val one = listOf(card.item())
        val shown = listOf("uno", "dos", "tres", "cuatro")
        val recap = Practice(one, Kind.Recall, recallOptions = listOf(shown), missedCards = one)
            .recap(listOf(card))
        assertEquals(1, recap.remaining)
        assertEquals(shown.toSet(), recap.recallOptions.single().toSet())
    }

    @Test
    fun recapCanUseUnselectedFoldersWithoutAddingQuestionsOrArchivedChoices() {
        val active = (1L..5L).map { id ->
            progress().copy(id = id, folderId = id, original = "word$id", translation = "answer$id",
                incorrectSeries = if (id == 1L) 1 else 0, archived = id == 5L)
        }
        val main = active.take(3).map(Card::item)
        val recap = Practice(main, Kind.Match, missedCards = main.take(1)).recap(active)
        assertEquals(main.take(1), recap.cards)
        assertEquals(active.take(4).map(Card::translation).toSet(), recap.recallOptions.single().toSet())
    }

    @Test
    fun examAppearsAtTwentyEligibleCardsOnly() {
        val ready = (1L..21L).map { progress().copy(id = it, correctSeries = 3) }
        val excluded = listOf(progress().copy(id = 22, correctSeries = 2),
            progress(30).copy(id = 23, correctSeries = 4),
            progress().copy(id = 24, correctSeries = 3, archived = true))
        assertFalse(TestScope.Exam in availableScopes(ready.take(19) + excluded))
        assertTrue(TestScope.Exam in availableScopes(ready.take(20)))
        assertTrue(TestScope.Exam in availableScopes(ready))
    }
}
