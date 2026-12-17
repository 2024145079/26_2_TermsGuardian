package com.termsguardian.data

import android.net.Uri
import com.termsguardian.data.db.AnalysisDao
import com.termsguardian.data.db.AnalysisEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString

data class LoadedRecord(
    val entity: AnalysisEntity,
    val result: AnalysisResult,
) {
    val screenshots: List<String> get() = entity.screenshotPaths?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
}

class Repository(private val api: ApiClient, private val dao: AnalysisDao) {

    fun analyze(req: AnalyzeRequest): Flow<AgentEvent> = api.analyzeStream(req)

    val history: Flow<List<AnalysisEntity>> = dao.observeAll()

    suspend fun save(
        result: AnalysisResult,
        request: AnalyzeRequest,
        screenshots: List<String> = emptyList(),
    ): Long {
        val doc = result.document
        val url = doc?.sourceUrl ?: request.url
        return dao.insert(
            AnalysisEntity(
                createdAt = System.currentTimeMillis(),
                serviceKey = serviceKey(url, request.packageName, doc?.title ?: request.title),
                title = doc?.title ?: request.title ?: url ?: "직접 입력한 약관",
                sourceUrl = url,
                sourceType = doc?.sourceType ?: request.sourceType,
                totalCount = result.findings.size,
                highCount = result.findings.count { it.riskLevel == "high" },
                resultJson = AppJson.encodeToString(result),
                screenshotPaths = screenshots.joinToString("\n").ifBlank { null },
            )
        )
    }

    suspend fun load(id: Long): LoadedRecord? = dao.get(id)?.let {
        LoadedRecord(it, AppJson.decodeFromString(AnalysisResult.serializer(), it.resultJson))
    }

    suspend fun previousOf(record: LoadedRecord): LoadedRecord? =
        dao.previousOf(record.entity.serviceKey, record.entity.id)?.let { load(it.id) }

    suspend fun compare(oldText: String, newText: String): CompareResponse = api.compare(oldText, newText)

    suspend fun delete(id: Long) = dao.delete(id)

    companion object {
        /** 같은 서비스의 약관끼리 묶는 키: URL 도메인+경로 > 앱 패키지 > 제목 */
        fun serviceKey(url: String?, packageName: String?, title: String?): String {
            if (!url.isNullOrBlank()) {
                val u = runCatching { Uri.parse(url) }.getOrNull()
                if (u?.host != null) return "${u.host}${u.path ?: ""}"
            }
            if (!packageName.isNullOrBlank()) return "app:$packageName"
            return "title:${title ?: "unknown"}"
        }
    }
}
