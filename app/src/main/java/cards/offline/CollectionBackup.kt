package cards.offline

import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal data class BackupFolder(val name: String, val cards: List<Card>)
internal data class BackupWorkspace(val source: String, val target: String, val folders: List<BackupFolder>)
internal data class CollectionBackup(val workspaces: List<BackupWorkspace>, val activeWorkspace: Int?) {
    fun encode(): String = JSONObject().apply {
        put("format", FORMAT)
        put("version", VERSION)
        put("activeWorkspace", activeWorkspace ?: JSONObject.NULL)
        put("workspaces", JSONArray(workspaces.map { workspace ->
            JSONObject().apply {
                put("source", workspace.source)
                put("target", workspace.target)
                put("folders", JSONArray(workspace.folders.map { folder ->
                    JSONObject().apply {
                        put("name", folder.name)
                        put("cards", JSONArray(folder.cards.map { card ->
                            JSONObject().apply {
                                put("original", card.original)
                                put("translation", card.translation)
                                put("transcription", card.transcription)
                                put("score", card.score)
                                put("date", card.date ?: JSONObject.NULL)
                                put("created", card.created)
                            }
                        }))
                    }
                }))
            }
        }))
    }.toString(2)

    companion object {
        private const val FORMAT = "language-cards-backup"
        private const val VERSION = 1

        fun decode(raw: String): CollectionBackup {
            val input = JSONTokener(raw.removePrefix("\uFEFF"))
            val root = input.nextValue() as? JSONObject ?: error("Choose a Language Cards JSON backup.")
            require(input.nextClean() == '\u0000') { "Unexpected data after the backup." }
            require(root.text("format") == FORMAT) { "Choose a Language Cards JSON backup." }
            require(root.integer("version") == VERSION.toLong()) { "Unsupported backup version." }
            val workspaces = root.objects("workspaces") { workspace ->
                BackupWorkspace(workspace.text("source"), workspace.text("target"), workspace.objects("folders") { folder ->
                    BackupFolder(folder.text("name"), folder.objects("cards") { card ->
                        val score = card.integer("score")
                        require(score in 0L..30L) { "A backup contains an invalid score." }
                        val date = card.optionalText("date")
                        require(date == null || Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(date)) { "A backup contains an invalid date." }
                        Card(folderId = 0, original = card.text("original"), translation = card.text("translation"),
                            transcription = card.text("transcription"), score = score.toInt(), date = date,
                            created = card.integer("created"))
                    })
                })
            }
            val active = if (root.get("activeWorkspace") == JSONObject.NULL) null else root.integer("activeWorkspace")
            require(active == null || active >= 0 && active < workspaces.size.toLong()) { "Invalid active workspace." }
            return CollectionBackup(workspaces, active?.toInt())
        }
    }
}

private fun JSONObject.text(key: String) = get(key) as? String ?: error("Expected text for ${key}.")
private fun JSONObject.optionalText(key: String) = if (get(key) == JSONObject.NULL) null else text(key)
private fun JSONObject.integer(key: String): Long = when (val value = get(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> error("Expected an integer for ${key}.")
}
private fun <T> JSONObject.objects(key: String, read: (JSONObject) -> T): List<T> {
    val array = getJSONArray(key)
    return List(array.length()) { read(array.getJSONObject(it)) }
}

internal suspend fun CardsDb.readBackup(): CollectionBackup = withTransaction {
    val dao = store()
    val workspaces = dao.spaces()
    val activeId = dao.settings()?.workspace
    val active = workspaces.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
    CollectionBackup(workspaces.map { workspace ->
        val cards = dao.cards(workspace.id).groupBy(Card::folderId)
        BackupWorkspace(workspace.source, workspace.target, dao.folders(workspace.id).map { folder ->
            BackupFolder(folder.name, cards[folder.id].orEmpty())
        })
    }, active)
}

internal suspend fun CardsDb.importBackup(backup: CollectionBackup) = withTransaction {
    val dao = store()
    val ids = backup.workspaces.map { workspace ->
        val workspaceId = dao.add(Workspace(source = workspace.source, target = workspace.target))
        for (folder in workspace.folders) {
            val folderId = dao.add(Folder(workspaceId = workspaceId, name = folder.name))
            folder.cards.forEachIndexed { index, card ->
                dao.add(card.copy(folderId = folderId, position = index.toLong()))
            }
        }
        workspaceId
    }
    if (ids.isNotEmpty()) dao.select(Settings(workspace = ids[backup.activeWorkspace ?: 0]))
}
