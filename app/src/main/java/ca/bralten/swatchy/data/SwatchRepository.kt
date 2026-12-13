package ca.bralten.swatchy.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class SwatchRepository(
    private val context: Context,
    private val dao: SwatchDao
) {
    private val thumbDir: File by lazy {
        File(context.filesDir, "swatches").apply { mkdirs() }
    }

    fun observeSwatches(): Flow<List<SwatchEntity>> = dao.observeAll()

    suspend fun getSwatch(id: Long): SwatchEntity? = withContext(Dispatchers.IO) {
        dao.getById(id)
    }

    suspend fun saveSwatch(entity: SwatchEntity, thumbnailJpeg: ByteArray?): Long = withContext(Dispatchers.IO) {
        val fileName = "swatch_${entity.timestampMs}_${System.nanoTime()}.jpg"
        val path = if (thumbnailJpeg != null && thumbnailJpeg.isNotEmpty()) {
            val file = File(thumbDir, fileName)
            file.writeBytes(thumbnailJpeg)
            file.absolutePath
        } else {
            ""
        }
        dao.insert(entity.copy(thumbnailPath = path))
    }

    suspend fun updateLabelAndNote(id: Long, label: String, note: String) = withContext(Dispatchers.IO) {
        dao.updateLabelAndNote(id, label, note)
    }

    suspend fun deleteSwatch(entity: SwatchEntity) = withContext(Dispatchers.IO) {
        if (entity.thumbnailPath.isNotEmpty()) {
            runCatching { File(entity.thumbnailPath).delete() }
        }
        dao.deleteById(entity.id)
    }
}
