package cards.offline

import java.text.Collator
import java.util.Locale

data class Item(val id: Long, val original: String, val translation: String,
    val transcription: String, val score: Int, val date: String?, val created: Long, val folderId: Long)
enum class Order { Added, Original, Translation, Score, Shuffle }
enum class Kind { Review, Recall, Match }

private val wordPattern = Regex("""[\p{L}\p{N}][\p{L}\p{M}\p{N}]*(?:['’‘ʻʼ-][\p{L}\p{N}][\p{L}\p{M}\p{N}]*)*""")
private val whitespace = Regex("""\s+""")
private fun choiceKey(text: String) = text.trim().replace(whitespace, " ").lowercase(Locale.ROOT)

internal class RecallChoicePool(workspace: List<Item>, private val parents: Map<Long, Long?>? = null) {
    private fun group(id: Long) = if (parents == null) id else parents.getValue(id)
    private val choicesByFolder = workspace.groupBy { group(it.folderId) }.mapValues { (_, items) ->
        items.map(Item::translation).filter(String::isNotBlank).associateBy(::choiceKey)
    }
    private val answersByOriginal = workspace.groupBy { choiceKey(it.original) }.mapValues { (_, cards) ->
        cards.map { choiceKey(it.translation) }.filter(String::isNotEmpty).toSet()
    }
    private fun exclusions(card: Item) = answersByOriginal[choiceKey(card.original)].orEmpty() + choiceKey(card.translation)

    fun unavailableReason(selected: List<Item>, folderNames: Map<Long, String>): String? {
        if (selected.isEmpty()) return "Select a folder with at least four distinct translations."
        val blocked = selected.firstOrNull { card ->
            val choices = choicesByFolder.getValue(group(card.folderId))
            choices.size - exclusions(card).count { it in choices } < 3
        } ?: return null
        val name = folderNames[blocked.folderId] ?: "Selected folder"
        val scope = if (parents == null) "this folder" else "this folder and its siblings"
        return "$name needs at least four distinct translations. Each card needs three wrong answers from $scope."
    }

    fun questions(cards: List<Item>): List<List<String>> = cards.chunked(4).flatMap { group ->
        val positions = (0..3).shuffled()
        group.mapIndexed { index, card -> options(card, positions[index]) }
    }

    private fun options(card: Item, correctPosition: Int): List<String> {
        val excluded = exclusions(card)
        val length = wordPattern.findAll(card.translation).count()
        val distractors = choicesByFolder.getValue(group(card.folderId))
            .filterKeys { it !in excluded }.values.shuffled()
            .sortedBy { kotlin.math.abs(wordPattern.findAll(it).count() - length) }
            .take(3)
        return distractors.toMutableList().apply { add(correctPosition, card.translation) }
    }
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
    val recallOptions: List<List<String>> = emptyList(),
    val recallSelection: Int? = null, val recallFeedback: Boolean? = null,
    val missedCards: List<Item> = emptyList(),
    val streak: Int = 0, val best: Int = 0) {
    private fun scored(hit: Boolean): Practice {
        val next = if (hit) streak + 1 else 0
        return copy(streak = next, best = maxOf(best, next), correct = correct + if (hit) 1 else 0)
    }

    fun moveReview(forward: Boolean): Practice {
        if (kind != Kind.Review || remaining == 0 || (!forward && index == 0)) return this
        return copy(index = index + if (forward) 1 else -1, revealed = false)
    }

    fun gradedRound(): Practice {
        require(!checked && links.size == roundSize)
        val mistakes = missedPairs()
        val next = if (mistakes.isEmpty()) streak + 1 else 0
        return copy(
            checked = true,
            streak = next,
            best = maxOf(best, next),
            correct = correct + roundSize - mistakes.size,
            missedCards = missedCards + mistakes
        )
    }
    fun recordRecallAnswer(option: Int): Practice {
        val accepted = recallOptions[index][option] == cards[index].translation
        return scored(accepted).copy(recallSelection = option, recallFeedback = accepted,
            missedCards = if (accepted) missedCards else missedCards + cards[index])
    }
    val remaining get() = cards.size-index
    val roundSize get() = if (remaining <= 5) remaining else minOf(5, remaining-3)
    val rounds get() = (cards.size+4)/5
    fun startRound() = copy(right=(0 until roundSize).shuffled(), links=emptyMap(), picked=null, checked=false)
    fun connect(target: Int): Practice {
        val source = picked ?: return this
        if (checked) return this
        return copy(links=links.filterValues { it != target } - source + (source to target), picked=null)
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
