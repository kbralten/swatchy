package ca.bralten.swatchy.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SwatchEntity::class],
    version = 1,
    exportSchema = true
)
abstract class SwatchDatabase : RoomDatabase() {
    abstract fun swatchDao(): SwatchDao

    companion object {
        @Volatile
        private var instance: SwatchDatabase? = null

        fun getInstance(context: Context): SwatchDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SwatchDatabase::class.java,
                    "swatchy.db"
                ).build().also { instance = it }
            }
        }
    }
}
