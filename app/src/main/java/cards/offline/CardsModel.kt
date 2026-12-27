package cards.offline

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Page { Cards, Review, Test, Scoreboard, Archive, Backup }
class CardsModel(app: Application): AndroidViewModel(app) {
    private val db=Room.databaseBuilder(app,CardsDb::class.java,"cards.sqlite")
        .addMigrations(scoreScaleMigration, folderMigration, archiveMigration, seriesMigration)
        .build()
    private val dao=db.store()
    var ready by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var backupStatus by mutableStateOf("")
    var page by mutableStateOf(Page.Cards)
    var spaces by mutableStateOf(emptyList<Workspace>())
    var workspace by mutableStateOf<Workspace?>(null)
    var folders by mutableStateOf(emptyList<Folder>())
    var cards by mutableStateOf(emptyList<Card>())
    var folder by mutableLongStateOf(0)
    var archived by mutableStateOf(emptyList<Card>())
        private set
    var collectionOrder by mutableStateOf(Order.Added)
    var practiceOrder by mutableStateOf(Order.Shuffle)
    var reverse by mutableStateOf(false)
    var recallSound by mutableStateOf(true)
    var siblings by mutableStateOf(false)
    var results by mutableStateOf(emptyList<TestResult>())
    internal var tree by mutableStateOf(FolderTree(emptyList()))
        private set

    var preparing by mutableStateOf(false)
        private set

    var session by mutableStateOf<Practice?>(null)

    fun run(action: suspend ()->Unit) {
        if(busy) return
        busy=true
        viewModelScope.launch {
            try { action() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { error=e.localizedMessage ?: "Operation failed" }
            finally { busy=false }
        }
    }
    fun initialize(readLegacy: suspend ()->String?) = run {
        if(dao.settings()==null) db.importLegacy(readLegacy())
        refresh(true)
        ready=true
    }
    private suspend fun refresh(reset: Boolean=false) {
        val nextSpaces=dao.spaces()
        val active=dao.settings()?.workspace
        val nextWorkspace=nextSpaces.find { it.id==active } ?: nextSpaces.firstOrNull()
        val id=nextWorkspace?.id ?: 0
        val nextFolders=dao.folders(id)
        val nextCards=dao.cards(id)
        val nextResults = if (reset) dao.results(id) else results
        spaces=nextSpaces
        workspace=nextWorkspace
        tree = FolderTree(nextFolders)
        folders = tree.ordered
        results = nextResults
        archived = nextCards.filter { it.archived }
        cards = nextCards.filterNot { it.archived }
        if(reset) { folder=folders.firstOrNull()?.id ?: 0 }
    }
    fun newSpace(a:String,b:String)=run {
        db.withTransaction { dao.select(Settings(workspace=dao.add(Workspace(source=a.trim(),target=b.trim())))) }
        refresh(true)
    }
    fun chooseSpace(id: Long) = run {
        dao.select(Settings(workspace = id))
        refresh(true)
        session = null
    }
    private fun validateFolder(name: String, parent: Long?, except: Long? = null) {
        require(name.isNotBlank())
        require(parent == null || tree.paths.getValue(parent).size < 3)
        require(folders.none { it.id != except && it.parentId == parent && it.name.equals(name.trim(), true) }) {
            "This folder already exists here."
        }
    }
    fun newFolder(name:String, parent: Long?)=run {
        validateFolder(name, parent)
        folder=dao.add(Folder(workspaceId=requireNotNull(workspace).id,name=name.trim(),parentId=parent))
        refresh()
    }
    fun saveCard(old:Card?, dest:Long, a:String,b:String,t:String, done:()->Unit)=run {
        val (x,y,z)=listOf(a,b,t).map(String::trim)
        require(x.isNotEmpty() && y.isNotEmpty()) { "Enter both sides." }
        listOf(x to old?.original,y to old?.translation,z to old?.transcription).forEach { (v,previous)->
            require(v==previous || v.codePointCount(0,v.length)<=64) { "Each field allows 64 characters." }
        }
        db.withTransaction {
            if(old==null) {
                val now=Date()
                dao.add(Card(folderId=dest,original=x,translation=y,transcription=z,position=dao.next(dest),
                    date=SimpleDateFormat("yyyy-MM-dd",Locale.US).format(now),created=now.time))
            } else {
                val changed = old.original != x || old.translation != y
                dao.edit(old.copy(folderId = dest, original = x, translation = y, transcription = z,
                    correctSeries = if (changed) 0 else old.correctSeries,
                    incorrectSeries = if (changed) 0 else old.incorrectSeries,
                    position = if (old.folderId == dest) old.position else dao.next(dest)))
            }
        }
        folder=dest; refresh(); done()
    }
    fun setArchived(card: Card, value: Boolean) = run {
        require(card in (if (value) cards else archived))
        dao.edit(card.copy(archived = value))
        refresh()
    }

    fun deletePermanently(card: Card) = run {
        require(card in archived)
        dao.delete(card)
        refresh()
    }
    fun renameFolder(target: Folder, name: String) = run {
        require(name.isNotBlank() && target in folders)
        validateFolder(name, target.parentId, target.id)
        dao.rename(target.copy(name = name.trim()))
        refresh()
    }

    fun renameWorkspace(target: Workspace, source: String, destination: String) = run {
        require(target == workspace && source.isNotBlank() && destination.isNotBlank())
        dao.rename(target.copy(source = source.trim(), target = destination.trim()))
        refresh()
    }

    fun deleteFolder(target: Folder) = run {
        require(target in folders)
        db.removeFolder(target)
        session = null
        refresh()
        if (folders.none { it.id == folder }) folder = folders.firstOrNull()?.id ?: 0
    }

    fun deleteWorkspace(target: Workspace, typed: String) = run {
        require(target == workspace)
        db.removeWorkspace(target, typed)
        session = null
        refresh(true)
    }

    fun exportBackup(uri: Uri) = run {
        backupStatus = ""
        val backup = db.readBackup()
        withContext(Dispatchers.IO) {
            val output = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
            checkNotNull(output) { "Could not open the backup file for writing." }
            output.bufferedWriter(Charsets.UTF_8).use { it.write(backup.encode()) }
        }
        backupStatus = "Backup exported."
    }
    fun importBackup(uri: Uri) = run {
        backupStatus = ""
        val backup = withContext(Dispatchers.IO) {
            val input = getApplication<Application>().contentResolver.openInputStream(uri)
            checkNotNull(input) { "Could not open the backup file." }
            val raw = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
            CollectionBackup.decode(raw)
        }
        val result = db.importBackup(backup)
        refresh(true)
        backupStatus = "Workspaces processed: ${result.workspaces}. Cards added: ${result.added}. Cards updated: ${result.updated}."
    }
    internal fun start(kind: Kind, selection: Set<Long>, limit: Int?, pool: RecallChoicePool? = null, scope: TestScope = TestScope.All) = run {
        val source = cards
        val order = practiceOrder
        preparing = true
        try {
            session = withContext(Dispatchers.Default) {
                val items = sessionItems(source.filter { it.folderId in selection && scope.includes(it) }.map(Card::item), order, limit)
                val minimum = when {
                    scope == TestScope.Exam -> MIN_EXAM_CARDS
                    kind == Kind.Match -> 3
                    else -> 1
                }
                require(items.size >= minimum) { "Select folders with at least $minimum cards." }
                when (kind) {
                    Kind.Recall -> Practice(items, kind, recallOptions = requireNotNull(pool).questions(items), exam = scope == TestScope.Exam)
                    Kind.Match -> Practice(items, kind).startRound()
                    Kind.Review -> Practice(items, kind)
                }
            }
        } finally {
            preparing = false
        }
    }

    fun retryMissed(expected: Practice) = run {
        if (session !== expected || expected.remaining != 0) return@run
        val source = cards
        preparing = true
        try {
            session = withContext(Dispatchers.Default) {
                expected.recap(source)
            }
        } finally {
            preparing = false
        }
    }

    fun moveReview(expected: Practice, forward: Boolean) {
        if (busy || session !== expected || expected.kind != Kind.Review || expected.remaining == 0) return
        session = expected.moveReview(forward)
    }
    private suspend fun applyScores(p: Practice, hits: List<Long>, misses: List<Long>, finished: Boolean) {
        if (p.exam && (p.kind != Kind.Match || !finished)) return
        val wrong = if (p.exam) p.missedCards.mapTo(mutableSetOf(), Item::id) else misses.toSet()
        val tested = if (p.exam) p.cards.mapTo(mutableSetOf(), Item::id) else wrong + hits
        val source = cards
        val updates = withContext(Dispatchers.Default) {
            source.filter { it.id in tested }.associate { it.id to it.graded(it.id !in wrong, p.exam) }
        }
        val result = if (finished && !p.exam && !p.retry) TestResult(workspaceId = requireNotNull(workspace).id,
            mode = p.kind.name, correct = p.correct, total = p.cards.size, best = p.best,
            finished = System.currentTimeMillis()) else null
        val saved = db.withTransaction {
            dao.updateProgress(updates.values.toList())
            result?.let { it.copy(id = dao.record(it)) }
        }
        if (saved != null) results = listOf(saved) + results
        cards = source.map { updates[it.id] ?: it }
    }

    fun answerRecall(expected: Practice, option: Int) = run {
        if (session !== expected || expected.kind != Kind.Recall || expected.remaining == 0 || expected.recallFeedback != null) return@run
        val options = expected.recallOptions[expected.index]
        if (options.isEmpty()) {
            if (!expected.retry || !expected.revealed || option !in 0..1) return@run
        } else if (option !in options.indices) return@run
        val answered = expected.recordRecallAnswer(option)
        val id = listOf(expected.cards[expected.index].id)
        val hit = answered.recallFeedback == true
        applyScores(answered, if (hit) id else emptyList(), if (hit) emptyList() else id, expected.remaining == 1)
        session = answered
        delay(520)
        val next = answered.copy(index = answered.index + 1, revealed = false, recallSelection = null, recallFeedback = null)
        session = if (next.exam && next.remaining == 0) next.examMatch() else next
    }
    fun check(expected:Practice)=run {
        if(session!==expected || expected.checked || expected.links.size!=expected.roundSize) return@run
        val ids=expected.correctIds()
        val mistakes = expected.missedPairs()
        val graded = expected.gradedRound()
        applyScores(graded, ids, mistakes.map(Item::id), expected.remaining == expected.roundSize)
        session = graded
    }
    override fun onCleared() { db.close() }
}
