package com.termsguardian.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** 백엔드(backend/app/main.py)와 주고받는 데이터. 필드 이름은 서버의 snake_case 를 따른다. */

val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

@Serializable
data class TextBlock(
    val text: String,
    val bbox: List<Int>? = null,
    val frame: Int? = null,
    @SerialName("node_index") val nodeIndex: Int? = null,
    @SerialName("view_id") val viewId: String? = null,
    @SerialName("screen_width") val screenWidth: Int? = null,
    @SerialName("screen_height") val screenHeight: Int? = null,
)

@Serializable
data class AnalyzeRequest(
    val url: String? = null,
    val text: String? = null,
    val blocks: List<TextBlock>? = null,
    @SerialName("source_type") val sourceType: String = "text", // text | share | accessibility | ocr
    val title: String? = null,
    @SerialName("package_name") val packageName: String? = null,
)

/** /api/analyze/stream 이 한 줄씩 보내는 진행 이벤트 */
@Serializable
data class AgentEvent(
    val type: String, // step | result
    val stage: String, // collecting | analyzing | verifying | completed | needs_screen_capture | failed
    val message: String,
    val method: String? = null,
    @SerialName("char_count") val charCount: Int? = null,
    val result: AnalysisResult? = null,
)

@Serializable
data class AnalysisResult(
    val status: String, // completed | needs_screen_capture | failed
    val message: String = "",
    val summary: String? = null,
    val document: DocumentInfo? = null,
    val findings: List<Finding> = emptyList(),
    val stats: Stats? = null,
    @SerialName("collected_by") val collectedBy: List<String> = emptyList(),
    val disclaimer: String = "",
)

@Serializable
data class DocumentInfo(
    val title: String? = null,
    @SerialName("source_url") val sourceUrl: String? = null,
    @SerialName("source_type") val sourceType: String = "text",
    @SerialName("char_count") val charCount: Int = 0,
    val text: String = "",
)

@Serializable
data class Stats(val total: Int = 0, val verified: Int = 0, val high: Int = 0)

@Serializable
data class Finding(
    val id: String,
    val category: String,
    @SerialName("category_label") val categoryLabel: String,
    @SerialName("risk_level") val riskLevel: String,
    val title: String,
    val explanation: String,
    val quote: String,
    val verified: Boolean,
    @SerialName("match_score") val matchScore: Double? = null,
    val location: Location? = null,
)

@Serializable
data class Location(val start: Int, val end: Int, val locator: JsonObject? = null) {
    private fun str(key: String) = locator?.get(key)?.jsonPrimitive?.content
    val type: String? get() = str("type")
    val textFragmentUrl: String? get() = str("text_fragment_url")
    val pdfPage: Int? get() = locator?.get("page")?.jsonPrimitive?.intOrNull
    val frame: Int? get() = locator?.get("frame")?.jsonPrimitive?.intOrNull

    /** OCR 좌표 [x, y, width, height] (캡처 이미지 픽셀 기준) */
    val bbox: List<Int>? get() = runCatching {
        locator?.get("bbox")?.jsonArray?.map { it.jsonPrimitive.content.toInt() }
    }.getOrNull()
}

@Serializable
data class CollectResponse(val document: DocumentInfo)

@Serializable
data class CompareRequest(@SerialName("old_text") val oldText: String, @SerialName("new_text") val newText: String)

@Serializable
data class CompareResponse(
    val changed: Boolean,
    @SerialName("important_changed") val importantChanged: Boolean,
    val counts: Map<String, Int> = emptyMap(),
    val changes: List<ClauseChange> = emptyList(),
)

@Serializable
data class ClauseChange(
    val type: String, // added | removed | modified
    val key: String,
    val title: String = "",
    val old: String? = null,
    val new: String? = null,
    val important: Boolean = false,
)
