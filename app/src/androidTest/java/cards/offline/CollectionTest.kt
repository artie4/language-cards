package cards.offline

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CollectionTest {
    private lateinit var db: CardsDb

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CardsDb::class.java).build()
    }

    @After
    fun close() = db.close()

    private val card = BackupCard("Read", "Читать", "riːd", 17, "2026-01-01", 123L)
    private fun backup(vararg cards: BackupCard, name: String = "Verbs", source: String = "English") =
        CollectionBackup(listOf(BackupWorkspace(source, "Russian", listOf(BackupFolder(name, cards.toList())))), 0)

    @Test
    fun importIsIdempotentAndRoundTripsUnicode() = runBlocking {
        val data = backup(card)
        assertEquals(ImportResult(1, 1, 0), db.importBackup(data))
        val restored = CollectionBackup.decode(db.readBackup().encode())
        assertEquals(data, restored)
        assertEquals(ImportResult(1, 0, 0), db.importBackup(restored))
    }

    @Test
    fun mergeRequiresFullCaseInsensitiveMatchAndResetsOnlyChangedTranslations() = runBlocking {
        db.importBackup(backup(card))
        val incoming = card.copy(original = "READ", transcription = null, score = 0, date = null, created = null)
        val longer = incoming.copy(original = "Read aloud", translation = "Читать вслух")
        assertEquals(ImportResult(1, 1, 0), db.importBackup(backup(incoming, longer, name = "verbs", source = "ENGLISH")))
        assertEquals(ImportResult(1, 0, 1), db.importBackup(backup(incoming.copy(translation = "Прочитать"))))
        val cards = db.readBackup().workspaces.single().folders.single().cards
        assertEquals(card.copy(translation = "Прочитать", score = 0), cards.first())
        assertNotNull(cards.last().date)
        assertEquals(2, cards.size)
    }

    @Test
    fun scoresStayBetweenZeroAndThirty() = runBlocking {
        db.importBackup(backup(card))
        val dao = db.store()
        val workspace = dao.spaces().single().id
        val ids = dao.cards(workspace).map(Card::id)
        for ((delta, expected) in listOf(1 to 18, -1 to 17, 20 to 30, -35 to 0)) {
            dao.adjustScores(ids, delta)
            assertEquals(expected, dao.cards(workspace).single().score)
        }
    }

    @Test
    fun migrationRescalesLegacyScoresAndPreservesOtherFields() = runBlocking {
        db.importBackup(backup(card))
        val sql = db.openHelper.writableDatabase
        for ((old, expected) in listOf(-1 to 0, 5 to 2, 50 to 15, 100 to 30, 105 to 30)) {
            sql.execSQL("UPDATE Card SET score = ?", arrayOf<Any>(old))
            scoreScaleMigration.migrate(sql)
            assertEquals(backup(card.copy(score = expected)), db.readBackup())
        }
    }

    @Test
    fun folderDeletionPreservesSiblingAndItsCards() = runBlocking {
        db.importBackup(backup(card))
        db.importBackup(backup(card, name = "Other"))
        val dao = db.store()
        val id = dao.spaces().single().id
        val (remove, keep) = dao.folders(id)
        db.removeFolder(remove)
        assertEquals(listOf(keep), dao.folders(id))
        assertEquals(keep.id, dao.cards(id).single().folderId)
        assertEquals(id, dao.settings()?.workspace)
    }

    @Test
    fun wrongConfirmationCannotDeleteAnyData() = runBlocking {
        db.importBackup(backup(card))
        val target = db.store().spaces().single()
        for (typed in listOf("", "English", "english -> Russian", "Russian -> English")) {
            val result = runCatching { db.removeWorkspace(target, typed) }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            assertEquals(backup(card), db.readBackup())
        }
    }

    @Test
    fun workspaceDeletionSwitchesThenLeavesEmptySettings() = runBlocking {
        db.importBackup(backup(card))
        db.importBackup(backup(card, source = "Uzbek"))
        val dao = db.store()
        val (first, second) = dao.spaces()
        db.removeWorkspace(first, "English -> Russian")
        assertEquals(listOf(second), dao.spaces())
        assertEquals(second.id, dao.settings()?.workspace)
        assertTrue(dao.folders(first.id).isEmpty())
        assertEquals(backup(card, source = "Uzbek"), db.readBackup())
        db.removeWorkspace(second, second.displayName)
        assertTrue(dao.spaces().isEmpty())
        assertEquals(Settings(workspace = null), dao.settings())
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM Card").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    @Test fun nestedFoldersMergeByPathAndDeleteAsABranch() = runBlocking {
        val data = CollectionBackup(listOf(BackupWorkspace("English", "Spanish",
            listOf("Past", "Present").map { tense ->
                BackupFolder("Singular", listOf(card.copy(translation = "Leer")), listOf("Verbs", tense))
            })), 0)
        assertEquals(2, db.importBackup(data).added)
        val restored = CollectionBackup.decode(db.readBackup().encode())
        assertEquals(0, db.importBackup(restored).added)
        val id = db.store().spaces().single().id
        db.removeFolder(db.store().folders(id).single { it.name == "Past" })
        assertEquals(1, db.store().cards(id).size)
        assertEquals(listOf("Verbs", "Present"), db.readBackup().workspaces.single().folders.last().parents)
    }

    @Test fun historyBelongsToWorkspaceAndIsRemovedWithIt() = runBlocking {
        val dao = db.store()
        val first = dao.add(Workspace(source = "English", target = "Spanish"))
        val second = dao.add(Workspace(source = "French", target = "Spanish"))
        val result = TestResult(workspaceId = first, mode = "Recall", correct = 3, total = 4, best = 2, finished = 123L)
        dao.record(result)
        dao.record(result.copy(workspaceId = second, mode = "Match"))
        assertEquals("Recall", dao.results(first).single().mode)
        db.removeWorkspace(dao.spaces().first(), "English -> Spanish")
        assertTrue(dao.results(first).isEmpty())
        assertEquals("Match", dao.results(second).single().mode)
    }

    @Test
    fun archiveSurvivesExportAndRestoresInPlace() = runBlocking {
        db.importBackup(backup(card))
        val dao = db.store()
        val workspace = dao.spaces().single().id
        val original = dao.cards(workspace).single()
        dao.edit(original.copy(archived = true))
        val saved = CollectionBackup.decode(db.readBackup().encode())
        dao.delete(original)
        db.importBackup(saved)
        val restored = dao.cards(workspace).single()
        assertTrue(restored.archived)
        dao.edit(restored.copy(archived = false))
        assertEquals(original.copy(id = restored.id), dao.cards(workspace).single())
    }

    @Test
    fun cardSeriesSurviveStorageAndBackup() = runBlocking {
        db.importBackup(backup(card, card.copy(original = "Write", translation = "Escribir")))
        val dao = db.store()
        val id = dao.spaces().single().id
        val rows = dao.cards(id)
        dao.updateProgress(listOf(rows.first().graded(true), rows.last().graded(false)))
        val data = CollectionBackup.decode(db.readBackup().encode())
        val saved = data.workspaces.single().folders.single().cards
        assertEquals(1, saved.first().correctSeries)
        assertEquals(1, saved.last().incorrectSeries)
        dao.clearWorkspaceCards(id)
        db.importBackup(data)
        assertEquals(data, db.readBackup())
    }
}
