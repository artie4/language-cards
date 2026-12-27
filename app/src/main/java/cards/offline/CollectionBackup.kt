package cards.offline

import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class BackupCard(
    val original: String,
    val translation: String,
    val transcription: String?,
    val score: Int,
    val date: String?,
    val created: Long?,
    val archived: Boolean = false,
    val correctSeries: Int = 0,
    val incorrectSeries: Int = 0
) {
    fun mergeInto(existing: Card): Card = existing.copy(
        translation = translation,
        transcription = transcription ?: existing.transcription,
        score = if (existing.translation == translation) existing.score else 0,
        correctSeries = if (existing.translation == translation) existing.correctSeries else 0,
        incorrectSeries = if (existing.translation == translation) existing.incorrectSeries else 0
    )
}
internal data class BackupFolder(val name: String, val cards: List<BackupCard>, val parents: List<String> = emptyList())
internal data class BackupWorkspace(val source: String, val target: String, val folders: List<BackupFolder>)
internal data class CollectionBackup(val workspaces: List<BackupWorkspace>, val activeWorkspace: Int?) {
    fun encode(): String = JSONObject().apply {
        put("format", FORMAT)
        put("version", when {
            workspaces.any { w -> w.folders.any { f -> f.cards.any { it.correctSeries > 0 || it.incorrectSeries > 0 } } } -> 4
            workspaces.any { w -> w.folders.any { f -> f.cards.any { it.archived } } } -> 3
            workspaces.any { w -> w.folders.any { it.parents.isNotEmpty() } } -> 2
            else -> 1
        })
        put("activeWorkspace", activeWorkspace ?: JSONObject.NULL)
        put("workspaces", JSONArray(workspaces.map { workspace ->
            JSONObject().apply {
                put("source", workspace.source)
                put("target", workspace.target)
                put("folders", JSONArray(workspace.folders.map { folder ->
                    JSONObject().apply {
                        put("name", folder.name)
                        if (folder.parents.isNotEmpty()) put("parents", JSONArray(folder.parents))
                        put("cards", JSONArray(folder.cards.map { card ->
                            JSONObject().apply {
                                put("original", card.original)
                                put("translation", card.translation)
                                put("transcription", card.transcription ?: JSONObject.NULL)
                                put("score", card.score)
                                if (card.correctSeries > 0) put("correctSeries", card.correctSeries)
                                if (card.incorrectSeries > 0) put("incorrectSeries", card.incorrectSeries)
                                if (card.archived) put("archived", true)
                                put("date", card.date ?: JSONObject.NULL)
                                put("created", card.created ?: JSONObject.NULL)
                            }
                        }))
                    }
                }))
            }
        }))
    }.toString(2)

    companion object {
        private const val FORMAT = "language-cards-backup"

        fun decode(raw: String): CollectionBackup {
            val input = JSONTokener(raw.removePrefix("\uFEFF"))
            val root = input.nextValue() as? JSONObject ?: error("Choose a Language Cards JSON backup.")
            require(input.nextClean() == '\u0000') { "Unexpected data after the backup." }
            require(root.text("format") == FORMAT) { "Choose a Language Cards JSON backup." }
            require(root.integer("version") in 1L..4L) { "Unsupported backup version." }
            val workspaces = root.objects("workspaces") { workspace ->
                BackupWorkspace(workspace.nonBlankText("source"), workspace.nonBlankText("target"), workspace.objects("folders") { folder ->
                    BackupFolder(folder.nonBlankText("name"), folder.objects("cards") { card ->
                        val score = card.optionalInteger("score") ?: 0L
                        require(score in 0L..30L) { "A backup contains an invalid score." }
                        val date = card.optionalText("date")
                        if (date != null) parseBackupDate(date)
                        val created = card.optionalInteger("created")
                        require(created == null || created >= 0L) { "A backup contains an invalid creation timestamp." }
                        val correct = card.optionalInteger("correctSeries") ?: 0L
                        val incorrect = card.optionalInteger("incorrectSeries") ?: 0L
                        require(correct in 0L..Int.MAX_VALUE.toLong() && incorrect in 0L..Int.MAX_VALUE.toLong()
                            && (correct == 0L || incorrect == 0L)) { "Invalid card streak." }
                        BackupCard(
                            correctSeries = correct.toInt(), incorrectSeries = incorrect.toInt(),
                            original = card.nonBlankText("original"),
                            translation = card.nonBlankText("translation"),
                            transcription = card.optionalText("transcription"),
                            score = score.toInt(),
                            date = date,
                            created = created,
                            archived = card.has("archived") && card.getBoolean("archived")
                        )
                    }, if (!folder.has("parents")) emptyList() else {
                        val path = folder.getJSONArray("parents")
                        require(path.length() <= 2) { "Folders support three levels." }
                        List(path.length()) { (path.get(it) as String).also { name -> require(name.isNotBlank()) } }
                    })
                })
            }
            val active = root.optionalInteger("activeWorkspace")
            require(active == null || active >= 0 && active < workspaces.size.toLong()) { "Invalid active workspace." }
            return CollectionBackup(workspaces, active?.toInt())
        }
    }
}

private fun JSONObject.text(key: String) = get(key) as? String ?: error("Expected text for ${key}.")
private fun JSONObject.nonBlankText(key: String) = text(key).also {
    require(it.isNotBlank()) { "Expected non-empty text for ${key}." }
}
private fun JSONObject.optionalText(key: String) = if (isNull(key)) null else text(key)
private fun JSONObject.optionalInteger(key: String): Long? = if (isNull(key)) null else integer(key)
private val dateShape = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
private fun backupDateFormat() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
private fun parseBackupDate(date: String): Date {
    require(dateShape.matches(date)) { "A backup contains an invalid date." }
    return backupDateFormat().parse(date) ?: error("A backup contains an invalid date.")
}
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
        val tree = FolderTree(dao.folders(workspace.id))
        BackupWorkspace(workspace.source, workspace.target, tree.ordered.map { folder ->
            BackupFolder(folder.name, cards[folder.id].orEmpty().map { card ->
                BackupCard(card.original, card.translation, card.transcription, card.score, card.date, card.created, card.archived, card.correctSeries, card.incorrectSeries)
            }, tree.paths.getValue(folder.id).dropLast(1))
        })
    }, active)
}

internal data class ImportResult(val workspaces: Int, val added: Int, val updated: Int)

private fun workspaceKey(source: String, target: String) = source.lowercase(Locale.ROOT) to target.lowercase(Locale.ROOT)

internal suspend fun CardsDb.importBackup(backup: CollectionBackup): ImportResult = withTransaction {
    val dao = store()
    val activeId = dao.settings()?.workspace
    val existingWorkspaces = dao.spaces().sortedByDescending { it.id == activeId }
    val incomingWorkspaces = backup.workspaces.groupBy { workspaceKey(it.source, it.target) }
    val importedIds = mutableMapOf<Pair<String, String>, Long>()
    val now = Date()
    val today = backupDateFormat().format(now)
    var added = 0
    var updated = 0

    for ((key, group) in incomingWorkspaces) {
        val first = group.first()
        val workspaceId = existingWorkspaces.firstOrNull { workspaceKey(it.source, it.target) == key }?.id
            ?: dao.add(Workspace(source = first.source, target = first.target))
        importedIds[key] = workspaceId
        val ids = mutableMapOf<Pair<Long?, String>, Long>()
        for (folder in dao.folders(workspaceId)) {
            ids.putIfAbsent(folder.parentId to folder.name.lowercase(Locale.ROOT), folder.id)
        }
        val existingCards = dao.cards(workspaceId).groupBy(Card::folderId)
        val incomingFolders = group.flatMap { it.folders }.groupBy { f -> (f.parents + f.name).map { it.lowercase(Locale.ROOT) } }

        for (folders in incomingFolders.values) {
            val firstFolder = folders.first()
            require(firstFolder.parents.size <= 2)
            var parent: Long? = null
            for (name in firstFolder.parents + firstFolder.name) {
                parent = ids.getOrPut(parent to name.lowercase(Locale.ROOT)) {
                    dao.add(Folder(workspaceId = workspaceId, name = name, parentId = parent))
                }
            }
            val folderId = requireNotNull(parent)
            val cardsByOriginal = existingCards[folderId].orEmpty().groupBy { it.original.lowercase(Locale.ROOT) }
            val incomingCards = folders.flatMap { it.cards }.associateBy { it.original.lowercase(Locale.ROOT) }
            var position = dao.next(folderId)
            for ((original, incoming) in incomingCards) {
                val current = cardsByOriginal[original]?.firstOrNull()
                if (current == null) {
                    dao.add(Card(
                        folderId = folderId, original = incoming.original, translation = incoming.translation,
                        transcription = incoming.transcription.orEmpty(), score = incoming.score, archived = incoming.archived,
                        correctSeries = incoming.correctSeries, incorrectSeries = incoming.incorrectSeries,
                        date = incoming.date ?: today,
                        created = incoming.created?.takeIf { it > 0L }
                            ?: incoming.date?.let { parseBackupDate(it).time } ?: now.time,
                        position = position++
                    ))
                    added++
                } else {
                    val merged = incoming.mergeInto(current)
                    if (merged != current) {
                        dao.edit(merged)
                        updated++
                    }
                }
            }
        }
    }

    if (activeId == null && importedIds.isNotEmpty()) {
        val selected = backup.workspaces.getOrNull(backup.activeWorkspace ?: 0)
        val selectedId = selected?.let { importedIds[workspaceKey(it.source, it.target)] }
        dao.select(Settings(workspace = selectedId ?: importedIds.values.first()))
    }
    ImportResult(importedIds.size, added, updated)
}
