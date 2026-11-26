package androidx.room

import com.dspro.android.data.notes.JdbcNotesHarness
import kotlin.reflect.KClass

annotation class ForeignKey(
    val entity: KClass<*>,
    val parentColumns: Array<String>,
    val childColumns: Array<String>,
    val onDelete: Int = NO_ACTION,
    val onUpdate: Int = NO_ACTION,
) {
    companion object {
        const val NO_ACTION = 1
        const val CASCADE = 2
    }
}

annotation class Entity(
    val tableName: String = "",
    val indices: Array<Index> = [],
    val primaryKeys: Array<String> = [],
    val foreignKeys: Array<ForeignKey> = [],
)
annotation class Index(vararg val value:String)
annotation class ColumnInfo(val defaultValue:String = "", val index:Boolean = false)
annotation class PrimaryKey
annotation class Dao
annotation class Query(val value:String)
annotation class Insert(val onConflict:Int = 0)
object OnConflictStrategy { const val REPLACE = 1 }
suspend fun <T> JdbcNotesHarness.withTransaction(block: suspend () -> T): T {
 val connection=openHelper.jdbc.connection
 if (!connection.autoCommit) return block()
 connection.autoCommit=false
 try { val result=block();connection.commit();return result }
 catch(error:Throwable) { connection.rollback();throw error }
 finally { connection.autoCommit=true }
}
