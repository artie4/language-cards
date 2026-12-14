package cards.offline

import androidx.room.withTransaction

internal val Workspace.displayName get() = "$source → $target"

internal fun Workspace.confirmedBy(typed: String) =
    typed == displayName || typed == "$source -> $target"

internal suspend fun CardsDb.removeFolder(folder: Folder) = withTransaction {
    val dao = store()
    require(folder in dao.folders(folder.workspaceId)) { "Folder changed. Please try again." }
    dao.clearFolder(folder.id)
    dao.delete(folder)
}

internal suspend fun CardsDb.removeWorkspace(workspace: Workspace, typed: String) = withTransaction {
    require(workspace.confirmedBy(typed)) { "Workspace name does not match." }
    val dao = store()
    val spaces = dao.spaces()
    require(workspace in spaces) { "Workspace changed. Please try again." }
    dao.clearWorkspaceCards(workspace.id)
    dao.clearWorkspaceFolders(workspace.id)
    dao.delete(workspace)
    if (dao.settings()?.workspace == workspace.id) {
        // Keep the settings row even when empty so startup won't reimport legacy data.
        dao.select(Settings(workspace = spaces.firstOrNull { it.id != workspace.id }?.id))
    }
}
