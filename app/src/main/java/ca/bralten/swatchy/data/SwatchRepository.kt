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

    suspend fun saveSwatch(entity: SwatchEntity, thumbnailJpeg: ByteArray?): Long =
        saveSwatchEntity(entity, thumbnailJpeg).id

    suspend fun saveSwatchEntity(entity: SwatchEntity, thumbnailJpeg: ByteArray?): SwatchEntity = withContext(Dispatchers.IO) {
        val path = writeThumbnailFile(entity.timestampMs, thumbnailJpeg)
        val withPath = entity.copy(thumbnailPath = path)
        val id = dao.insert(withPath)
        withPath.copy(id = id)
    }

    suspend fun updateSwatchSample(
        entity: SwatchEntity,
        oldThumbnailPath: String,
        newThumbnailJpeg: ByteArray?
    ): SwatchEntity = withContext(Dispatchers.IO) {
        val newPath = writeThumbnailFile(entity.timestampMs, newThumbnailJpeg)
        val updated = entity.copy(thumbnailPath = newPath)
        dao.update(updated)
        if (oldThumbnailPath.isNotEmpty() && oldThumbnailPath != newPath) {
            runCatching { File(oldThumbnailPath).delete() }
        }
        updated
    }

    private fun writeThumbnailFile(timestampMs: Long, jpegBytes: ByteArray?): String {
        if (jpegBytes == null || jpegBytes.isEmpty()) return ""
        val fileName = "swatch_${timestampMs}_${System.nanoTime()}.jpg"
        val file = File(thumbDir, fileName)
        file.writeBytes(jpegBytes)
        return file.absolutePath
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
