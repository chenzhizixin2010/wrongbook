package com.chenzixin.wrongbook.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.chenzixin.wrongbook.data.local.entity.OcrTaskEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface OcrTaskDao {

    @Insert
    suspend fun insert(task: OcrTaskEntity): Long

    @Update
    suspend fun update(task: OcrTaskEntity)

    @Query("SELECT * FROM ocr_tasks WHERE id = :id")
    suspend fun findById(id: Long): OcrTaskEntity?

    @Query("SELECT * FROM ocr_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<OcrTaskEntity>>

    @Query("SELECT * FROM ocr_tasks ORDER BY createdAt DESC")
    suspend fun getAllOnce(): List<OcrTaskEntity>

    @Query("DELETE FROM ocr_tasks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM ocr_tasks WHERE status IN ('DONE','FAILED')")
    suspend fun deleteFinished(): Int

    @Query("SELECT COUNT(*) FROM ocr_tasks WHERE status IN ('PENDING','RUNNING')")
    fun observeActiveCount(): Flow<Int>
}
