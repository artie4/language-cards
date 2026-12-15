package cards.offline

import androidx.room.withTransaction

internal val Workspace.displayName get() = "$source → $target"

internal fun Workspace.confirmedBy(typed: String) =
    typed == displayName || typed == "$source -> $target"

internal suspend fun CardsDb.removeFolder(folder: Folder) = withTransaction {
    val dao = store()
    val folders = dao.folders(folder.workspaceId)
    require(folder in folders) { "Folder changed. Please try again." }
    val tree = FolderTree(folders)
    val ids = tree.branch(folder.id)
    for (child in tree.ordered.asReversed()) if (child.id in ids) {
        dao.clearFolder(child.id)
        dao.delete(child)
    }
}

internal suspend fun CardsDb.removeWorkspace(workspace: Workspace, typed: String) = withTransaction {
    require(workspace.confirmedBy(typed)) { "Workspace name does not match." }
    val dao = store()
    val spaces = dao.spaces()
    require(workspace in spaces) { "Workspace changed. Please try again." }
    dao.clearWorkspaceCards(workspace.id)
    dao.clearWorkspaceFolders(workspace.id)
    dao.clearResults(workspace.id)
    dao.delete(workspace)
    if (dao.settings()?.workspace == workspace.id) {
        // Keep the settings row even when empty so startup won't reimport legacy data.
        dao.select(Settings(workspace = spaces.firstOrNull { it.id != workspace.id }?.id))
    }
}
