package cards.offline

internal class FolderTree(folders: List<Folder>) {
    private val children = folders.groupBy { it.parentId }
    val paths = mutableMapOf<Long, List<String>>()
    val ordered = mutableListOf<Folder>()

    init {
        visit(null, emptyList())
        require(ordered.size == folders.size) { "Invalid folder hierarchy." }
    }

    private fun visit(parent: Long?, prefix: List<String>) {
        for (folder in children[parent].orEmpty()) {
            require(prefix.size < 3) { "Folders support three levels." }
            val path = prefix + folder.name
            paths[folder.id] = path
            ordered.add(folder)
            visit(folder.id, path)
        }
    }

    fun label(id: Long) = paths[id].orEmpty().joinToString(" › ")
    fun branch(id: Long): Set<Long> = buildSet {
        add(id)
        for (child in children[id].orEmpty()) addAll(branch(child.id))
    }

    fun visibleExpanded(expanded: Set<Long>): List<Folder> =
        visible(ordered.mapTo(mutableSetOf()) { it.id } - expanded)

    fun visible(collapsed: Set<Long>): List<Folder> = buildList {
        fun appendChildren(parent: Long?) {
            for (folder in children[parent].orEmpty()) {
                add(folder)
                if (folder.id !in collapsed) appendChildren(folder.id)
            }
        }
        appendChildren(null)
    }

    fun group(id: Long, counts: Map<Long, Int>): PracticeGroup {
        val ids = branch(id)
        // Empty containers inherit their state from their children.
        val selectable = ids.filter { it in counts || children[it].isNullOrEmpty() }
        return PracticeGroup(ids, selectable, ids.sumOf { counts[it] ?: 0 })
    }
}

internal class PracticeGroup(
    private val ids: Set<Long>,
    private val selectable: List<Long>,
    val total: Int
) {
    val hasChildren = ids.size > 1
    fun checked(selected: Set<Long>): Boolean? = when (selectable.count { it in selected }) {
        0 -> false
        selectable.size -> true
        else -> null
    }

    fun toggle(selected: Set<Long>) = if (checked(selected) == true) selected - ids else selected + ids
}
