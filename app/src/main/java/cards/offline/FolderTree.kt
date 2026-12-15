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
}
