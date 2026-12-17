package com.termsguardian.detect

/**
 * 화면 텍스트로 '약관 페이지인지' 판단하는 규칙 기반 점수 계산기. (안드로이드 의존성 없음 → 단위 테스트 가능)
 *
 * 점수 기준
 *  - 강한 키워드(이용약관, 개인정보 처리방침, Terms of Service …) 1개당 +3 (최대 +6)
 *  - 동의 관련 문구(전체 동의, 동의합니다 …) +2
 *  - '제N조' 형태의 조항 표시 1개당 +1 (최대 +4)
 *  - URL 에 terms/privacy/policy/agreement/약관 포함 +3
 *  - 텍스트 양이 매우 적으면(100자 미만) -3  → 버튼 하나에 '약관'이 적힌 화면 오탐 방지
 *  합계가 THRESHOLD 이상이면 약관 페이지로 본다.
 */
object TermsDetector {
    const val THRESHOLD = 5

    private val STRONG = listOf(
        "이용약관", "서비스 이용약관", "개인정보 처리방침", "개인정보처리방침", "개인정보 수집", "위치기반서비스",
        "terms of service", "terms of use", "terms and conditions", "privacy policy", "user agreement",
    )
    private val CONSENT = listOf("전체 동의", "모두 동의", "약관에 동의", "동의합니다", "i agree", "agree to")
    private val ARTICLE = Regex("""제\s*\d+\s*조""")
    private val URL_HINT = Regex("""(terms|privacy|policy|agreement|legal|tos|약관)""", RegexOption.IGNORE_CASE)

    data class Result(val isTerms: Boolean, val score: Int, val reasons: List<String>, val title: String?)

    fun evaluate(texts: List<String>, url: String? = null): Result {
        val joined = texts.joinToString("\n")
        val lower = joined.lowercase()
        var score = 0
        val reasons = mutableListOf<String>()

        val strongHits = STRONG.filter { lower.contains(it) }.distinct()
        if (strongHits.isNotEmpty()) {
            score += minOf(6, strongHits.size * 3)
            reasons += "키워드: ${strongHits.take(3).joinToString()}"
        }
        if (CONSENT.any { lower.contains(it) }) {
            score += 2
            reasons += "동의 문구"
        }
        val articles = ARTICLE.findAll(joined).count()
        if (articles > 0) {
            score += minOf(4, articles)
            reasons += "조항 표시 ${articles}개"
        }
        if (url != null && URL_HINT.containsMatchIn(url)) {
            score += 3
            reasons += "URL"
        }
        if (joined.length < 100) score -= 3

        val title = texts.firstOrNull { t -> STRONG.any { t.lowercase().contains(it) } && t.length <= 60 }
        return Result(score >= THRESHOLD, score, reasons, title?.trim())
    }

    /** 같은 약관 페이지에 알림을 반복하지 않기 위한 키 */
    fun pageKey(packageName: String, url: String?, title: String?): String =
        listOf(packageName, url?.substringBefore('#')?.substringBefore('?') ?: "", title ?: "").joinToString("|")
}
