package com.termsguardian.detect

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.termsguardian.TermsGuardianApp
import com.termsguardian.data.TextBlock

/**
 * 약관 페이지 감지 서비스.
 *
 * - 화면을 녹화하지 않는다. 접근성 노드의 '글자'만 읽어 약관 여부를 판단한다.
 * - 읽은 글자는 기기 메모리(DetectionStore)에만 두고, 사용자가 [분석하기]를 눌렀을 때만 서버로 보낸다.
 * - 같은 약관 페이지에 머무르며 스크롤하면 새로 보이는 문장을 계속 모은다(연속 수집).
 * - 약관이 아닌 화면이 연속으로 확인되면 '이탈'로 처리한다.
 */
class TermsAccessibilityService : AccessibilityService() {

    private var lastEvalAt = 0L
    private var nonTermsStreak = 0
    private var accumulating: DetectedPage? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") {
            if (pkg == packageName) DetectionStore.foregroundPackage = pkg
            return
        }
        DetectionStore.foregroundPackage = pkg
        if (!TermsGuardianApp.instance.settings.detectionEnabled) return

        // 내용 변경 이벤트는 매우 잦으므로 0.8초에 한 번만 평가
        val now = System.currentTimeMillis()
        val isWindowChange = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (!isWindowChange && now - lastEvalAt < 800) return
        lastEvalAt = now

        val root = rootInActiveWindow ?: return
        val collected = collect(root)
        val result = TermsDetector.evaluate(collected.blocks.map { it.text }, collected.url)

        if (result.isTerms) {
            nonTermsStreak = 0
            val key = TermsDetector.pageKey(pkg, collected.url, result.title)
            val page = mergeIfSamePage(
                DetectedPage(key, pkg, collected.url, result.title, collected.blocks)
            )
            accumulating = page
            DetectionStore.update(page)
            if (DetectionStore.shouldNotify(key)) {
                DetectionNotifier.showDetected(this, page)
            }
        } else if (accumulating != null) {
            nonTermsStreak++
            if (nonTermsStreak >= 2) {
                accumulating = null
                nonTermsStreak = 0
                DetectionStore.leave()
                DetectionNotifier.cancelDetected(this)
            }
        }
    }

    /** 같은 페이지에서 스크롤하며 새로 보인 문장을 이어 붙인다. */
    private fun mergeIfSamePage(page: DetectedPage): DetectedPage {
        val prev = accumulating
        if (prev == null || prev.key != page.key) return page
        val seen = prev.blocks.map { it.text }.toHashSet()
        val added = page.blocks.filter { it.text !in seen }
        if (added.isEmpty()) return prev
        val merged = (prev.blocks + added).take(MAX_BLOCKS)
        return prev.copy(blocks = merged)
    }

    private data class Collected(val blocks: List<TextBlock>, val url: String?)

    private fun collect(root: AccessibilityNodeInfo): Collected {
        val blocks = ArrayList<TextBlock>()
        var url: String? = null
        var index = 0
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        while (stack.isNotEmpty() && index < MAX_NODES) {
            val node = stack.removeLast()
            index++
            val viewId = node.viewIdResourceName
            val text = (node.text ?: node.contentDescription)?.toString()?.trim()
            if (!text.isNullOrEmpty()) {
                if (viewId != null && URL_BAR_IDS.any { viewId.contains(it) }) {
                    url = if (text.startsWith("http")) text else "https://$text"
                } else if (text.length >= 2 && !node.isEditable) {
                    blocks += TextBlock(text = text, nodeIndex = index, viewId = viewId)
                }
            }
            // 자식은 화면 순서대로 꺼내지도록 역순으로 넣는다
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { stack.addLast(it) }
        }
        return Collected(blocks.distinctBy { it.text }, url)
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val MAX_NODES = 4000
        private const val MAX_BLOCKS = 3000
        private val URL_BAR_IDS = listOf("url_bar", "location_bar", "url_field", "address_bar")

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any {
                it.equals("${context.packageName}/${TermsAccessibilityService::class.java.name}", true) ||
                    it.equals("${context.packageName}/.detect.TermsAccessibilityService", true)
            }
        }
    }
}
