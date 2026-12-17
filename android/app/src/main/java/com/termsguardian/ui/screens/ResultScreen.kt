package com.termsguardian.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.termsguardian.data.Finding
import com.termsguardian.ui.MainViewModel
import com.termsguardian.ui.theme.RiskColors

@Composable
fun ResultScreen(
    vm: MainViewModel,
    id: Long,
    onBack: () -> Unit,
    onSource: (findingId: String) -> Unit,
    onSearch: () -> Unit,
    onCompare: () -> Unit,
) {
    LaunchedEffect(id) { vm.loadRecord(id) }
    val record by vm.record.collectAsState()
    val hasPrevious by vm.hasPrevious.collectAsState()
    var filter by rememberSaveable { mutableStateOf("all") }

    Scaffold(topBar = {
        AppBar("분석 결과", onBack = onBack, actions = {
            IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "원문 검색") }
            if (hasPrevious) IconButton(onClick = onCompare) { Icon(Icons.Default.SwapHoriz, "이전 버전과 비교") }
        })
    }) { pad ->
        val rec = record
        if (rec == null || rec.entity.id != id) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val result = rec.result
        val shown = result.findings.filter { filter == "all" || it.riskLevel == filter }

        LazyColumn(
            Modifier.padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(rec.entity.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "${formatDate(rec.entity.createdAt)} · ${sourceLabel(result.document?.sourceType)} · " +
                                "${"%,d".format(result.document?.charCount ?: 0)}자",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (result.status == "collected") {
                            Text(result.message, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { vm.reanalyze(rec) }) { Text("다시 분석") }
                        } else {
                            Text(result.message, fontWeight = FontWeight.Bold)
                            result.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            result.stats?.let {
                                Text(
                                    "주의 조항 ${it.total}건 · 위험 높음 ${it.high}건 · 근거 확인 ${it.verified}/${it.total}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        Text(result.disclaimer, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
            if (result.findings.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("all" to "전체", "high" to "위험 높음", "medium" to "주의", "low" to "참고").forEach { (k, label) ->
                        val count = if (k == "all") result.findings.size else result.findings.count { it.riskLevel == k }
                        FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text("$label $count") })
                    }
                }
            }
            items(shown, key = { it.id }) { f -> FindingCard(f, onSource = { onSource(f.id) }) }
            item { Box(Modifier.padding(8.dp)) }
        }
    }
}

@Composable
private fun FindingCard(f: Finding, onSource: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Badge(RiskColors.label(f.riskLevel), RiskColors.of(f.riskLevel))
                Text(f.categoryLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
            }
            Text(f.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(f.explanation, style = MaterialTheme.typography.bodyMedium)
            Text(
                "“${f.quote}”",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .padding(10.dp),
            )
            if (f.verified && f.location != null) {
                TextButton(onClick = onSource) { Text("원문 위치 보기") }
            } else {
                Text(
                    "근거 확인 불가: 이 인용문을 원문에서 찾지 못했습니다. 원문을 직접 확인해 주세요.",
                    style = MaterialTheme.typography.labelSmall, color = RiskColors.medium,
                )
            }
        }
    }
}
