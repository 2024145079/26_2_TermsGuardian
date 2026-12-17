package com.termsguardian.capture

import com.termsguardian.data.TextBlock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface CaptureState {
    data object Idle : CaptureState
    data class Running(val frames: Int, val chars: Int) : CaptureState
    data class Done(val blocks: List<TextBlock>, val screenshots: List<String>, val reason: String) : CaptureState
    data class Failed(val message: String) : CaptureState
}

/** 화면 공유 서비스 → 앱 화면으로 수집 상태와 결과를 전달한다. */
object CaptureStore {
    private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val state: StateFlow<CaptureState> = _state.asStateFlow()
    var sessionId: Long = 0L
        private set

    fun newSession() {
        sessionId = System.currentTimeMillis()
        _state.value = CaptureState.Idle
    }

    fun set(s: CaptureState) {
        _state.value = s
    }

    fun consume() {
        _state.value = CaptureState.Idle
    }
}
