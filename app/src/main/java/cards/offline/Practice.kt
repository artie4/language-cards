package cards.offline

import java.text.Collator
import kotlin.math.roundToInt

data class Item(val id: Long, val original: String, val translation: String,
    val transcription: String, val score: Int, val date: String?, val created: Long)
enum class Order { Added, Original, Translation, Score, Shuffle }
enum class Kind { Review, Recall, Match }

private val wordPattern = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*(?:['’‘ʻʼ-][\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*)*")

fun recallTranslations(cards: List<Item>): List<String> {
    if (cards.size < 10) return emptyList()
    val wordCounts = cards.map { wordPattern.findAll(it.translation).count() }
    val byWordCount = cards.indices.groupBy { wordCounts[it] }
    val choices = cards.indices.shuffled().asSequence().mapNotNull { index ->
        val card = cards[index]
        val alternatives = byWordCount.getValue(wordCounts[index]).filter { other ->
            other != index &&
                !cards[other].original.equals(card.original, ignoreCase = true) &&
                !cards[other].translation.equals(card.translation, ignoreCase = true)
        }
        alternatives.randomOrNull()?.let { index to cards[it].translation }
    }.take((cards.size * 0.55).roundToInt()).toMap()
    return cards.mapIndexed { index, card -> choices[index] ?: card.translation }
}
fun ordered(cards: List<Item>, order: Order): List<Item> {
    val collator = Collator.getInstance()
    return when (order) {
        Order.Added -> cards.sortedBy { it.created }
        Order.Score -> cards.sortedBy { it.score }
        Order.Original -> cards.sortedWith(compareBy(collator) { it.original })
        Order.Translation -> cards.sortedWith(compareBy(collator) { it.translation })
        Order.Shuffle -> cards.shuffled()
    }
}
data class Practice(val cards: List<Item>, val kind: Kind, val index: Int = 0,
    val revealed: Boolean = false, val correct: Int = 0, val roundNumber: Int = 1,
    val right: List<Int> = emptyList(), val links: Map<Int,Int> = emptyMap(),
    val picked: Int? = null, val checked: Boolean = false,
    val proposedTranslations: List<String> = emptyList(),
    val recallFeedback: Boolean? = null, val missedCards: List<Item> = emptyList()) {
    fun recallAnswerIsCorrect(yes: Boolean): Boolean {
        val proposed = proposedTranslations.getOrNull(index) ?: return yes
        return yes == (proposed == cards[index].translation)
    }
    fun recordRecallAnswer(yes: Boolean): Practice {
        val accepted = recallAnswerIsCorrect(yes)
        return if (accepted) copy(recallFeedback = true, correct = correct + 1)
        else copy(recallFeedback = false, missedCards = missedCards + cards[index])
    }
    val remaining get() = cards.size-index
    val roundSize get() = if (remaining <= 5) remaining else minOf(5, remaining-3)
    val rounds get() = (cards.size+4)/5
    fun startRound() = copy(right=(0 until roundSize).shuffled(), links=emptyMap(), picked=null, checked=false)
    fun connect(target: Int): Practice {
        val source = picked ?: return this
        if (checked) return this
        return copy(links=links.filterValues { it != target } + (source to target), picked=null)
    }
    fun matches(left: Int, right: Int) = cards[index+left].translation == cards[index+right].translation
    fun checkedPairResult(tile: Int, translationSide: Boolean): Boolean? {
        if (!checked) return null
        val left = if (translationSide) links.entries.firstOrNull { it.value == tile }?.key ?: return null
            else tile
        val right = links[left] ?: return null
        return matches(left, right)
    }
    fun correctIds() = links.filter { (left,right) -> matches(left,right) }.keys.map { cards[index+it].id }
    fun missedPairs(): List<Item> = (0 until roundSize).mapNotNull { left ->
        val right = links[left]
        if (right != null && !matches(left, right)) cards[index + left] else null
    }
}
