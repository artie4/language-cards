package cards.offline

internal const val MIN_EXAM_CARDS = 20

internal fun availableScopes(cards: List<Card>): List<TestScope> =
    if (cards.count(TestScope.Exam::includes) >= MIN_EXAM_CARDS) TestScope.entries
    else listOf(TestScope.All, TestScope.Mistakes)

internal enum class TestScope(val label: String) {
    All("All cards"), Mistakes("Most mistaken"), Exam("Rank exam");

    fun includes(card: Card): Boolean = !card.archived && when (this) {
        All -> true
        Mistakes -> card.incorrectSeries >= 2
        Exam -> card.correctSeries >= 3 && card.score < 30
    }
}

private fun Int.incrementSeries() = if (this == Int.MAX_VALUE) this else this + 1

internal fun Card.graded(hit: Boolean, exam: Boolean = false): Card {
    if (!hit) return copy(score = (score - 1).coerceAtLeast(0),
        incorrectSeries = incorrectSeries.incrementSeries(), correctSeries = 0)
    if (exam) {
        require(TestScope.Exam.includes(this))
        return copy(score = (score / 10 + 1) * 10, correctSeries = 0, incorrectSeries = 0)
    }
    return copy(score = (score + 1).coerceAtMost(30),
        correctSeries = correctSeries.incrementSeries(), incorrectSeries = 0)
}

internal fun Practice.retryCards(active: List<Card>): List<Item> {
    val missed = missedCards.mapTo(mutableSetOf(), Item::id)
    return active.filter { !it.archived && it.id in missed && it.incorrectSeries > 0 }.map(Card::item)
}

internal fun Practice.recap(active: List<Card>): Practice {
    val questions = retryCards(active).shuffled()
    require(questions.isNotEmpty())
    // Keep the original pool even when a later recap has only one question.
    val choices = recapChoices ?: (cards.map(Item::translation) + recallOptions.flatten()).distinct()
    val workspace = active.filterNot { it.archived }.map(Card::item)
    val main = RecallChoicePool(workspace, recapChoices = choices)
    // A three-pair Match can have fewer than three valid wrong answers.
    val fallback by lazy { RecallChoicePool(workspace, recapChoices = workspace.map(Item::translation)) }
    val primary = main.questions(questions.filter(main::canAsk)).iterator()
    val options = questions.map { card ->
        when {
            main.canAsk(card) -> primary.next()
            fallback.canAsk(card) -> fallback.questions(listOf(card)).single()
            else -> emptyList()
        }
    }
    return Practice(questions, Kind.Recall, recallOptions = options, recapChoices = choices)
}
