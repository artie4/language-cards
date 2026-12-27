package cards.offline

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONObject

@Entity
data class Workspace(
    @PrimaryKey(autoGenerate=true)
    val id: Long=0,
    val source: String,
    val target: String
)
@Entity
data class Folder(
    @PrimaryKey(autoGenerate=true)
    val id: Long=0,
    val workspaceId: Long,
    val name: String,
    val parentId: Long? = null
)

@Entity
data class TestResult(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long,
    val mode: String,
    val correct: Int,
    val total: Int,
    val best: Int,
    val finished: Long
)
@Entity
data class Card(
    @PrimaryKey(autoGenerate=true)
    val id: Long=0,
    val folderId: Long,
    val original: String,
    val translation: String,
    val transcription: String="",
    val score: Int=0,
    val date: String?=null,
    val created: Long=0,
    val position: Long=0,
    @ColumnInfo(defaultValue = "0")
    val archived: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val correctSeries: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val incorrectSeries: Int = 0
) {
    fun item() = Item(id,original,translation,transcription,score,date,created,folderId,correctSeries,incorrectSeries)
}
@Entity
data class Settings(
    @PrimaryKey
    val id: Int=1,
    val workspace: Long?
)
@Dao
interface Store {
    @Insert
    suspend fun record(result: TestResult): Long
    @Query("SELECT * FROM TestResult WHERE workspaceId=:id ORDER BY id DESC")
    suspend fun results(id: Long): List<TestResult>
    @Query("DELETE FROM TestResult WHERE workspaceId=:id")
    suspend fun clearResults(id: Long)
    @Insert
    suspend fun add(w: Workspace): Long
    @Insert
    suspend fun add(f: Folder): Long
    @Insert
    suspend fun add(c: Card): Long
    @Update
    suspend fun updateProgress(cards: List<Card>)
    @Update
    suspend fun edit(c: Card)
    @Delete
    suspend fun delete(c: Card)
    @Update
    suspend fun rename(folder: Folder)
    @Update
    suspend fun rename(workspace: Workspace)
    @Query("DELETE FROM Card WHERE folderId = :id")
    suspend fun clearFolder(id: Long)
    @Query("DELETE FROM Card WHERE folderId IN (SELECT id FROM Folder WHERE workspaceId = :id)")
    suspend fun clearWorkspaceCards(id: Long)
    @Query("DELETE FROM Folder WHERE workspaceId = :id")
    suspend fun clearWorkspaceFolders(id: Long)
    @Delete
    suspend fun delete(folder: Folder)
    @Delete
    suspend fun delete(workspace: Workspace)
    @Insert(onConflict=OnConflictStrategy.REPLACE)
    suspend fun select(s: Settings)
    @Query("SELECT * FROM Settings LIMIT 1")
    suspend fun settings(): Settings?
    @Query("SELECT * FROM Workspace ORDER BY id")
    suspend fun spaces(): List<Workspace>
    @Query("SELECT * FROM Folder WHERE workspaceId=:id ORDER BY id")
    suspend fun folders(id: Long): List<Folder>
    @Query("SELECT * FROM Card WHERE folderId IN (SELECT id FROM Folder WHERE workspaceId=:id) ORDER BY folderId,position,id")
    suspend fun cards(id: Long): List<Card>
    @Query("SELECT COALESCE(MAX(position),0)+1 FROM Card WHERE folderId=:id")
    suspend fun next(id: Long): Long
    @Query("UPDATE Card SET score=MAX(0,MIN(30,score+:delta)) WHERE id IN (:ids)")
    suspend fun adjustScores(ids: List<Long>, delta: Int)
}
@Database(entities=[Workspace::class,Folder::class,Card::class,Settings::class,TestResult::class],version=5,exportSchema=false)
abstract class CardsDb: RoomDatabase() { abstract fun store(): Store }

val seriesMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Card ADD COLUMN correctSeries INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE Card ADD COLUMN incorrectSeries INTEGER NOT NULL DEFAULT 0")
    }
}

val archiveMigration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Card ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
    }
}

val folderMigration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Folder ADD COLUMN parentId INTEGER")
        db.execSQL("""CREATE TABLE TestResult (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, workspaceId INTEGER NOT NULL,
            mode TEXT NOT NULL, correct INTEGER NOT NULL, total INTEGER NOT NULL,
            best INTEGER NOT NULL, finished INTEGER NOT NULL)""")
    }
}

val scoreScaleMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE Card SET score=(MAX(0,MIN(100,score))*30+50)/100")
    }
}

suspend fun CardsDb.importLegacy(raw: String?) = withTransaction {
    val dao=store()
    if (dao.settings()!=null) return@withTransaction
    var active: Long?=null
    if(raw!=null) {
        val root=JSONObject(raw)
        val spaces=root.getJSONArray("spaces")
        for(i in 0 until spaces.length()) {
            val w=spaces.getJSONObject(i)
            val wid=dao.add(Workspace(source=w.getString("from"),target=w.getString("to")))
            if(i==0 || i==root.optInt("current",0)) active=wid
            val folders=w.getJSONArray("folders")
            for(j in 0 until folders.length()) {
                val f=folders.getJSONObject(j)
                val fid=dao.add(Folder(workspaceId=wid,name=f.getString("name")))
                val cards=f.getJSONArray("cards")
                for(k in 0 until cards.length()) {
                    val c=cards.getJSONObject(k)
                    dao.add(Card(folderId=fid,original=c.getString("original"),translation=c.getString("translation"),
                        transcription=c.optString("transcription",""),score=(c.getInt("score").coerceIn(0,100)*30+50)/100,
                        date=c.optString("addedDate","").ifEmpty { null },created=c.optLong("createdAt",0),position=k.toLong()))
                }
            }
        }
    }
    dao.select(Settings(workspace=active))
}
