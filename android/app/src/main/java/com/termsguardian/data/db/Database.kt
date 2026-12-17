package com.termsguardian.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * 분석 기록. 같은 serviceKey(도메인 또는 앱 패키지)의 기록끼리 버전 비교를 한다.
 * resultJson 에 서버 결과 전체(원문 포함)를 저장해 오프라인에서도 결과·원문 검색이 된다.
 */
@Entity(tableName = "analyses")
data class AnalysisEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val serviceKey: String,
    val title: String,
    val sourceUrl: String?,
    val sourceType: String,
    val totalCount: Int,
    val highCount: Int,
    val resultJson: String,
    /** 화면 공유로 수집한 경우 캡처 이미지 경로들 (줄바꿈 구분, frame 순서) */
    val screenshotPaths: String? = null,
)

@Dao
interface AnalysisDao {
    @Insert
    suspend fun insert(e: AnalysisEntity): Long

    @Query("SELECT * FROM analyses ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AnalysisEntity>>

    @Query("SELECT * FROM analyses WHERE id = :id")
    suspend fun get(id: Long): AnalysisEntity?

    @Query("SELECT * FROM analyses WHERE serviceKey = :key AND id != :exceptId ORDER BY createdAt DESC LIMIT 1")
    suspend fun previousOf(key: String, exceptId: Long): AnalysisEntity?

    /** 서비스별 최신 기록 중 URL 이 있는 것 (주기적 변경 확인 대상) */
    @Query(
        "SELECT * FROM analyses WHERE sourceUrl LIKE 'http%' AND id IN " +
            "(SELECT MAX(id) FROM analyses GROUP BY serviceKey)"
    )
    suspend fun latestWithUrl(): List<AnalysisEntity>

    @Query("DELETE FROM analyses WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [AnalysisEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun analysisDao(): AnalysisDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "termsguardian.db").build()
    }
}
