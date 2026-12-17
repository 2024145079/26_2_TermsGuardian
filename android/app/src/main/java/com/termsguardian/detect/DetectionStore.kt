package com.termsguardian.detect

import com.termsguardian.data.TextBlock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** 감지한 약관 페이지. 이 데이터는 기기 메모리에만 있고, 사용자가 [분석하기]를 눌러야 서버로 간다. */
data class DetectedPage(
    val key: String,
    val packageName: String,
    val url: String?,
    val title: String?,
    val blocks: List<TextBlock>,
    val detectedAt: Long = System.currentTimeMillis(),
) {
    val charCount: Int get() = blocks.sumOf { it.text.length }
}

/**
 * 접근성 서비스 ↔ 앱 화면 ↔ 화면 공유 서비스가 공유하는 감지 상태.
 */
object DetectionStore {
    private val _current = MutableStateFlow<DetectedPage?>(null)
    /** 지금 사용자가 보고 있는 약관 페이지 (없으면 null) */
    val current: StateFlow<DetectedPage?> = _current.asStateFlow()

    private val _left = MutableSharedFlow<DetectedPage>(extraBufferCapacity = 4)
    /** 약관 페이지를 벗어났을 때 발생. 진행 중인 화면 공유 수집을 멈추는 데 쓴다. */
    val left: SharedFlow<DetectedPage> = _left.asSharedFlow()

    /** 사용자가 [분석하기]를 눌렀을 때 분석할 페이지 */
    @Volatile var pendingForAnalysis: DetectedPage? = null

    /** 지금 앞에 보이는 앱 패키지 (화면 공유 중 우리 앱 화면은 캡처하지 않기 위함) */
    @Volatile var foregroundPackage: String? = null

    private val skipped = LinkedHashSet<String>()
    private var lastNotifiedKey: String? = null

    @Synchronized
    fun shouldNotify(key: String): Boolean {
        if (key == lastNotifiedKey || key in skipped) return false
        lastNotifiedKey = key
        return true
    }

    @Synchronized
    fun skip(key: String) {
        skipped += key
        if (skipped.size > 50) skipped.remove(skipped.first())
        if (pendingForAnalysis?.key == key) pendingForAnalysis = null
    }

    fun update(page: DetectedPage) {
        _current.value = page
    }

    fun leave() {
        val prev = _current.value ?: return
        _current.value = null
        lastNotifiedKey = null
        _left.tryEmit(prev)
    }
}
