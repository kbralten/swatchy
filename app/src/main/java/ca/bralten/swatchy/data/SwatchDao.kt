package ca.bralten.swatchy.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SwatchDao {
    @Query("SELECT * FROM swatches ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<SwatchEntity>>

    @Query("SELECT * FROM swatches WHERE id = :id")
    suspend fun getById(id: Long): SwatchEntity?

    @Insert
    suspend fun insert(entity: SwatchEntity): Long

    @Update
    suspend fun update(entity: SwatchEntity)

    @Query("UPDATE swatches SET label = :label, note = :note WHERE id = :id")
    suspend fun updateLabelAndNote(id: Long, label: String, note: String)

    @Query("DELETE FROM swatches WHERE id = :id")
    suspend fun deleteById(id: Long)
}
