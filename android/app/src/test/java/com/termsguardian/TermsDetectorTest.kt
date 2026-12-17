package com.termsguardian

import com.termsguardian.data.TextSearch
import com.termsguardian.detect.TermsDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TermsDetectorTest {

    @Test
    fun detectsTermsPage() {
        val texts = listOf(
            "서비스 이용약관",
            "제1조(목적) 이 약관은 회사가 제공하는 서비스의 이용 조건을 정합니다.",
            "제2조(정의) 이 약관에서 사용하는 용어의 뜻은 다음과 같습니다.",
            "위 약관에 동의합니다",
        )
        val r = TermsDetector.evaluate(texts)
        assertTrue(r.isTerms)
        assertEquals("서비스 이용약관", r.title)
    }

    @Test
    fun ignoresScreenWithOnlyTermsLink() {
        // 로그인 화면 하단의 '이용약관' 링크만 있는 경우
        val r = TermsDetector.evaluate(listOf("로그인", "비밀번호 찾기", "이용약관"))
        assertFalse(r.isTerms)
    }

    @Test
    fun urlHintHelps() {
        val texts = listOf("Privacy Policy", "We collect the following information when you use our service. ".repeat(3))
        assertTrue(TermsDetector.evaluate(texts, "https://example.com/legal/privacy").isTerms)
    }

    @Test
    fun searchIgnoresCase() {
        val hits = TextSearch.search("Refund policy. NO REFUND after 7 days.", "refund")
        assertEquals(2, hits.size)
    }

    @Test
    fun splitShared() {
        val (url, text) = TextSearch.splitShared("이 약관 보세요 https://example.com/terms?x=1")
        assertEquals("https://example.com/terms?x=1", url)
        assertNull(text)
    }
}
