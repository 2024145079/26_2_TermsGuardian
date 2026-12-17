package com.termsguardian.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Blue = Color(0xFF1E4FD8)

private val Light = lightColorScheme(
    primary = Blue,
    secondary = Color(0xFF4B5C92),
    surfaceVariant = Color(0xFFEEF1F8),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFB4C5FF),
    secondary = Color(0xFFB8C4FF),
)

/** 위험도 색상: 높음 빨강, 보통 주황, 낮음 회색 */
object RiskColors {
    val high = Color(0xFFD93025)
    val medium = Color(0xFFE37400)
    val low = Color(0xFF5F6368)
    val highlight = Color(0x66FFD54F) // 원문 강조 배경

    fun of(level: String) = when (level) {
        "high" -> high
        "medium" -> medium
        else -> low
    }

    fun label(level: String) = when (level) {
        "high" -> "위험 높음"
        "medium" -> "주의"
        else -> "참고"
    }
}

@Composable
fun TermsGuardianTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
