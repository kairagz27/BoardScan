package com.boardscan.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.boardscan.chess.ChessGame
import org.json.JSONArray
import org.json.JSONObject

internal data class Dispute(
    val index: Int,
    val timestampMs: Long,
    val alternatives: List<List<String>> = emptyList(),
)

internal data class SavedGame(
    val id: String,
    val startedAt: Long,
    val game: ChessGame,
    val disputes: List<Dispute> = emptyList(),
    val video: String? = null,
) {
    fun entity(): GameEntity {
        val moves = JSONArray()
        for (move in game.moves) moves.put(JSONObject().put("uci", move.uci).put("ms", move.timestampMs))
        val review = JSONArray()
        for (item in disputes) review.put(JSONObject().put("ply", item.index).put("ms", item.timestampMs)
            .put("lines", JSONArray(item.alternatives.map { JSONArray(it) })))
        return GameEntity(id, startedAt, game.initialFen, game.result, moves.toString(), review.toString(), video)
    }
}

@Entity(tableName = "games")
internal data class GameEntity(
    @PrimaryKey val id: String,
    val startedAt: Long,
    val initialFen: String,
    val result: String,
    val moves: String,
    val disputes: String,
    val video: String?,
) {
    val moveCount: Int get() = JSONArray(moves).length()

    fun saved(): SavedGame {
        val game = ChessGame(initialFen)
        val plies = JSONArray(moves)
        for (index in 0 until plies.length()) {
            val move = plies.getJSONObject(index)
            game.play(move.getString("uci"), move.getLong("ms"))
        }
        game.result = result
        val pending = JSONArray(disputes)
        val issues = List(pending.length()) { index ->
            val row = pending.getJSONObject(index)
            val options = row.getJSONArray("lines")
            Dispute(row.getInt("ply"), row.getLong("ms"), List(options.length()) { item ->
                val line = options.getJSONArray(item)
                List(line.length()) { line.getString(it) }
            })
        }
        return SavedGame(id, startedAt, game, issues, video)
    }
}

@Dao
internal interface GameDao {
    @Query("SELECT * FROM games ORDER BY startedAt DESC") fun observe(): kotlinx.coroutines.flow.Flow<List<GameEntity>>
    @Upsert suspend fun save(game: GameEntity)
}

@Database(entities = [GameEntity::class], version = 1, exportSchema = false)
internal abstract class BoardScanDatabase : RoomDatabase() {
    abstract fun games(): GameDao

    companion object {
        @Volatile private var instance: BoardScanDatabase? = null

        fun obtain(context: Context): BoardScanDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, BoardScanDatabase::class.java, "boardscan.db")
                .build().also { instance = it }
        }
    }
}
