package com.termsguardian.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.termsguardian.TermsGuardianApp
import com.termsguardian.capture.CaptureState
import com.termsguardian.capture.CaptureStore
import com.termsguardian.data.AgentEvent
import com.termsguardian.data.AnalyzeRequest
import com.termsguardian.data.CompareResponse
import com.termsguardian.data.LoadedRecord
import com.termsguardian.data.TextSearch
import com.termsguardian.detect.DetectionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface AnalysisUi {
    data object Idle : AnalysisUi
    data class Running(val steps: List<AgentEvent>, val sourceLabel: String) : AnalysisUi
    data class NeedsCapture(val message: String) : AnalysisUi
    data class Capturing(val frames: Int, val chars: Int) : AnalysisUi
    data class Done(val recordId: Long) : AnalysisUi
    data class Failed(val message: String) : AnalysisUi
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val tg = app as TermsGuardianApp
    private val repo = tg.repository

    private val _ui = MutableStateFlow<AnalysisUi>(AnalysisUi.Idle)
    val ui: StateFlow<AnalysisUi> = _ui.asStateFlow()

    /** 화면 이동 요청 (알림·공유하기로 앱이 열렸을 때) */
    // Channel: 화면이 아직 구독하기 전(앱 첫 실행 직후)에 보낸 요청도 잃지 않는다
    private val _nav = Channel<String>(Channel.BUFFERED)
    val nav = _nav.receiveAsFlow()

    /** 스낵바 안내 문구 */
    private val _toast = Channel<String>(Channel.BUFFERED)
    val toast = _toast.receiveAsFlow()

    val history = repo.history.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _record = MutableStateFlow<LoadedRecord?>(null)
    val record: StateFlow<LoadedRecord?> = _record.asStateFlow()

    private val _compare = MutableStateFlow<CompareResponse?>(null)
    val compare: StateFlow<CompareResponse?> = _compare.asStateFlow()
    private val _hasPrevious = MutableStateFlow(false)
    val hasPrevious: StateFlow<Boolean> = _hasPrevious.asStateFlow()

    private var job: Job? = null
    private var lastRequest: AnalyzeRequest? = null

    init {
        // 화면 공유 수집 상태 → 분석 시작
        viewModelScope.launch {
            CaptureStore.state.collect { s ->
                when (s) {
                    is CaptureState.Running -> _ui.value = AnalysisUi.Capturing(s.frames, s.chars)
                    is CaptureState.Done -> {
                        CaptureStore.consume()
                        _toast.trySend(s.reason)
                        val prev = lastRequest
                        start(
                            AnalyzeRequest(
                                url = prev?.url, blocks = s.blocks, sourceType = "ocr",
                                title = prev?.title, packageName = prev?.packageName,
                            ),
                            screenshots = s.screenshots,
                        )
                        _nav.trySend(ROUTE_PROGRESS)
                    }
                    is CaptureState.Failed -> {
                        CaptureStore.consume()
                        _ui.value = AnalysisUi.Failed(s.message)
                    }
                    CaptureState.Idle -> Unit
                }
            }
        }
        viewModelScope.launch {
            DetectionStore.left.collect {
                if (_ui.value is AnalysisUi.Capturing) _toast.trySend("약관 페이지를 벗어났습니다.")
            }
        }
    }

    // ------------------------------------------------------------ 분석 시작 경로
    /** 홈 화면 직접 입력: URL 이면 URL, 아니면 텍스트 */
    fun analyzeInput(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        val (url, text) = TextSearch.splitShared(trimmed)
        if (url == null && trimmed.length < 50) {
            _toast.trySend("URL 이나 약관 본문을 입력해 주세요.")
            return
        }
        start(AnalyzeRequest(url = url, text = if (url == null) trimmed else text, sourceType = "text"))
        _nav.trySend(ROUTE_PROGRESS)
    }

    /** 다른 앱의 공유하기 */
    fun analyzeShared(shared: String, subject: String?) {
        val (url, text) = TextSearch.splitShared(shared)
        if (url == null && text == null) {
            _toast.trySend("공유된 내용에서 약관을 찾지 못했습니다.")
            return
        }
        start(AnalyzeRequest(url = url, text = text, sourceType = "share", title = subject))
        _nav.trySend(ROUTE_PROGRESS)
    }

    /** 감지 알림의 [분석하기]: 기기에 모아 둔 접근성 텍스트를 이때 처음 서버로 보낸다. */
    fun analyzeDetected(key: String?) {
        val page = DetectionStore.current.value?.takeIf { key == null || it.key == key }
            ?: DetectionStore.pendingForAnalysis
        if (page == null) {
            _ui.value = AnalysisUi.Failed("감지한 약관 정보가 없습니다. 약관 화면에서 다시 시도해 주세요.")
            _nav.trySend(ROUTE_PROGRESS)
            return
        }
        DetectionStore.pendingForAnalysis = null
        start(
            AnalyzeRequest(
                url = page.url, blocks = page.blocks, sourceType = "accessibility",
                title = page.title, packageName = page.packageName,
            )
        )
        _nav.trySend(ROUTE_PROGRESS)
    }

    /** 원문만 저장된 기록(변경 확인 결과)을 다시 분석 */
    fun reanalyze(record: LoadedRecord) {
        val doc = record.result.document ?: return
        start(AnalyzeRequest(url = null, text = doc.text, title = record.entity.title, sourceType = "text"))
        _nav.trySend(ROUTE_PROGRESS)
    }

    private fun start(req: AnalyzeRequest, screenshots: List<String> = emptyList()) {
        job?.cancel()
        lastRequest = req
        val label = when (req.sourceType) {
            "accessibility" -> "화면 텍스트(접근성)"
            "ocr" -> "화면 공유 OCR"
            "share" -> "공유하기"
            else -> if (req.url != null) "웹 주소" else "직접 입력"
        }
        _ui.value = AnalysisUi.Running(emptyList(), label)
        job = viewModelScope.launch {
            try {
                repo.analyze(req).collect { ev ->
                    if (ev.type == "step") {
                        val cur = _ui.value as? AnalysisUi.Running ?: return@collect
                        _ui.value = cur.copy(steps = cur.steps + ev)
                        return@collect
                    }
                    val r = ev.result ?: return@collect
                    when (r.status) {
                        "completed" -> _ui.value = AnalysisUi.Done(repo.save(r, req, screenshots))
                        "needs_screen_capture" -> _ui.value = AnalysisUi.NeedsCapture(ev.message)
                        else -> _ui.value = AnalysisUi.Failed(r.message.ifBlank { ev.message })
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_ui.value is AnalysisUi.Running) {
                    _ui.value = AnalysisUi.Failed("서버에 연결할 수 없습니다. 설정에서 서버 주소를 확인해 주세요.\n(${e.message})")
                }
            }
        }
    }

    /** 진행 화면의 [중지] */
    fun stop() {
        job?.cancel()
        _ui.value = AnalysisUi.Idle
        _toast.trySend("분석을 중지했습니다.")
    }

    fun onCaptureStarted() {
        _ui.value = AnalysisUi.Capturing(0, 0)
    }

    fun dismiss() {
        _ui.value = AnalysisUi.Idle
    }

    // ------------------------------------------------------------ 결과·기록
    fun loadRecord(id: Long) {
        if (_record.value?.entity?.id == id) return
        viewModelScope.launch {
            val r = repo.load(id)
            _record.value = r
            _compare.value = null
            _hasPrevious.value = r != null && repo.previousOf(r) != null
        }
    }

    fun loadCompare(id: Long) {
        viewModelScope.launch {
            val cur = repo.load(id) ?: return@launch
            val prev = repo.previousOf(cur) ?: return@launch
            val oldText = prev.result.document?.text ?: return@launch
            val newText = cur.result.document?.text ?: return@launch
            _compare.value = try {
                repo.compare(oldText, newText)
            } catch (e: Exception) {
                _toast.trySend("비교하지 못했습니다: ${e.message}")
                null
            }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch { repo.delete(id) }
    }

    fun notify(msg: String) {
        _toast.trySend(msg)
    }

    companion object {
        const val ROUTE_PROGRESS = "progress"
    }
}
