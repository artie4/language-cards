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

enum class Page { Cards, Review, Test, Backup }
class CardsModel(app: Application): AndroidViewModel(app) {
    private val db=Room.databaseBuilder(app,CardsDb::class.java,"cards.sqlite")
        .addMigrations(scoreScaleMigration)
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
    var selected by mutableStateOf(emptySet<Long>())
    var collectionOrder by mutableStateOf(Order.Added)
    var practiceOrder by mutableStateOf(Order.Shuffle)
    var reverse by mutableStateOf(false)
    var recallSound by mutableStateOf(true)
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
        spaces=nextSpaces
        workspace=nextWorkspace
        folders=nextFolders
        cards=nextCards
        if(reset) { folder=folders.firstOrNull()?.id ?: 0; selected=folders.map { it.id }.toSet() }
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
    fun newFolder(name:String)=run {
        folder=dao.add(Folder(workspaceId=requireNotNull(workspace).id,name=name.trim()))
        selected=selected+folder; refresh()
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
            } else dao.edit(old.copy(folderId=dest,original=x,translation=y,transcription=z,
                position=if(old.folderId==dest) old.position else dao.next(dest)))
        }
        folder=dest; refresh(); done()
    }
    fun delete(c:Card)=run { dao.delete(c); refresh() }
    fun renameFolder(target: Folder, name: String) = run {
        require(name.isNotBlank() && target in folders)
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
        selected = selected - target.id
        session = null
        refresh()
        if (folder == target.id) folder = folders.firstOrNull()?.id ?: 0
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
    fun start(kind:Kind) {
        if(busy) return
        val items=ordered(cards.filter { it.folderId in selected }.map(Card::item),practiceOrder)
        if(items.size < if(kind==Kind.Match) 3 else 1) { error="Select folders with enough cards ("+(if(kind==Kind.Match) 3 else 1)+" minimum)."; return }
        val practice = if (kind == Kind.Recall) {
            val pool = RecallChoicePool(cards.map(Card::item))
            pool.unavailableReason(items, folders.associate { it.id to it.name })?.let { error = it; return }
            Practice(items, kind, recallOptions = pool.questions(items))
        } else Practice(items, kind)
        session = if (kind == Kind.Match) practice.startRound() else practice
    }
    fun advanceReview(expected: Practice) {
        if (busy || session !== expected || expected.kind != Kind.Review || expected.remaining == 0) return
        session = expected.copy(index = expected.index + 1, revealed = false)
    }
    fun answerRecall(expected: Practice, option: Int) = run {
        if (session !== expected || expected.kind != Kind.Recall || expected.remaining == 0 ||
            option !in expected.recallOptions[expected.index].indices) return@run
        val answered = expected.recordRecallAnswer(option)
        dao.adjustScores(listOf(expected.cards[expected.index].id), if (answered.recallFeedback == true) 1 else -1)
        session = answered
        delay(520)
        session = answered.copy(index = answered.index + 1, recallSelection = null, recallFeedback = null)
        refresh()
    }
    fun check(expected:Practice)=run {
        if(session!==expected || expected.checked || expected.links.size!=expected.roundSize) return@run
        val ids=expected.correctIds()
        val mistakes = expected.missedPairs()
        db.withTransaction {
            if(ids.isNotEmpty()) dao.adjustScores(ids, 1)
            if(mistakes.isNotEmpty()) dao.adjustScores(mistakes.map(Item::id), -1)
        }
        session = expected.copy(
            checked = true,
            correct = expected.correct + ids.size,
            missedCards = expected.missedCards + mistakes
        )
        refresh()
    }
    override fun onCleared() { db.close() }
}
