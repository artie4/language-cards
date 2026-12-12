package cards.offline

private val word = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M}]*(?:['’‘ʻʼ][\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M}]*)*")

internal fun matchesWordStart(value: String, query: String): Boolean =
    word.findAll(value).any { match ->
        value.startsWith(query, match.range.first, ignoreCase = true)
    }
