package com.termsguardian.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(message: String) : IOException(message)

/**
 * 백엔드 호출. LLM API 키는 앱에 넣지 않고 서버에만 둔다.
 */
class ApiClient(private val settings: AppSettings) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS) // 긴 약관은 분석에 시간이 걸린다
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun request(path: String, body: String): Request =
        Request.Builder()
            .url(settings.serverUrl + path)
            .post(body.toRequestBody(jsonType))
            .apply { if (settings.appToken.isNotBlank()) header("X-App-Token", settings.appToken) }
            .build()

    /**
     * 에이전트 진행 이벤트를 실시간으로 받는다.
     * Flow 수집을 취소하면(중지 버튼, 페이지 이탈) HTTP 연결도 끊겨 서버 작업이 멈춘다.
     */
    fun analyzeStream(req: AnalyzeRequest): Flow<AgentEvent> = callbackFlow {
        val call = http.newCall(request("/api/analyze/stream", AppJson.encodeToString(req)))
        val job = launch(Dispatchers.IO) {
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) throw ApiException("서버 오류 (${resp.code})")
                    val source = resp.body!!.source()
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (line.isBlank()) continue
                        send(AppJson.decodeFromString<AgentEvent>(line))
                    }
                }
                close()
            } catch (e: Exception) {
                close(if (call.isCanceled()) null else e)
            }
        }
        awaitClose {
            call.cancel()
            job.cancel()
        }
    }

    /** 설정 화면의 '연결 확인' */
    suspend fun health(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(settings.serverUrl + "/health").build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /** 약관 원문만 수집 (주기적 변경 확인용) */
    suspend fun collect(url: String): DocumentInfo = withContext(Dispatchers.IO) {
        val body = AppJson.encodeToString(mapOf("url" to url))
        http.newCall(request("/api/collect", body)).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("수집 실패 (${resp.code})")
            AppJson.decodeFromString<CollectResponse>(resp.body!!.string()).document
        }
    }

    suspend fun compare(oldText: String, newText: String): CompareResponse = withContext(Dispatchers.IO) {
        val body = AppJson.encodeToString(CompareRequest(oldText, newText))
        http.newCall(request("/api/compare", body)).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("비교 실패 (${resp.code})")
            AppJson.decodeFromString<CompareResponse>(resp.body!!.string())
        }
    }
}
