package com.termsguardian.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.termsguardian.TermsGuardianApp
import com.termsguardian.data.ClauseChange
import com.termsguardian.data.TextSearch
import com.termsguardian.ui.MainViewModel
import com.termsguardian.ui.theme.RiskColors
import com.termsguardian.work.RecheckWorker
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ 원문 검색
@Composable
fun SearchScreen(vm: MainViewModel, id: Long, onBack: () -> Unit, onOpen: (start: Int, end: Int) -> Unit) {
    LaunchedEffect(id) { vm.loadRecord(id) }
    val record by vm.record.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val text = record?.takeIf { it.entity.id == id }?.result?.document?.text.orEmpty()
    val hits = remember(text, query) { TextSearch.search(text, query) }

    Scaffold(topBar = { AppBar("원문 검색", onBack = onBack) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp)) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text("예: 환불, 자동, 제3자") }, modifier = Modifier.fillMaxWidth(),
            )
            Text(
                if (query.isBlank()) "키워드를 입력하세요." else "일치 ${hits.size}건",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp),
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(hits, key = { it.start }) { h ->
                    Card(Modifier.fillMaxWidth().clickable { onOpen(h.start, h.end) }) {
                        Text(
                            buildAnnotatedString {
                                append("…${h.before}")
                                withStyle(SpanStyle(background = RiskColors.highlight, fontWeight = FontWeight.Bold)) { append(h.match) }
                                append("${h.after}…")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 기록
@Composable
fun HistoryScreen(vm: MainViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val history by vm.history.collectAsState()
    Scaffold(topBar = { AppBar("분석 기록", onBack = onBack) }) { pad ->
        if (history.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text("아직 기록이 없습니다.") }
            return@Scaffold
        }
        // 서비스별로 묶어서 보여 준다
        val groups = history.groupBy { it.serviceKey }
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { (_, recs) ->
                item(key = "h_${recs.first().serviceKey}") {
                    Text(
                        "${recs.first().title} (${recs.size}개 버전)",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(recs, key = { it.id }) { rec ->
                    Card(Modifier.fillMaxWidth().clickable { onOpen(rec.id) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(formatDate(rec.createdAt), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${sourceLabel(rec.sourceType)} · 주의 ${rec.totalCount}건 (높음 ${rec.highCount})",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            IconButton(onClick = { vm.delete(rec.id) }) { Icon(Icons.Default.Delete, "삭제") }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 변경 비교
@Composable
fun CompareScreen(vm: MainViewModel, id: Long, onBack: () -> Unit) {
    LaunchedEffect(id) { vm.loadCompare(id) }
    val cmp by vm.compare.collectAsState()
    Scaffold(topBar = { AppBar("이전 버전과 비교", onBack = onBack) }) { pad ->
        val c = cmp
        if (c == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(
                    when {
                        !c.changed -> "이전 버전과 달라진 조항이 없습니다."
                        c.importantChanged -> "약관의 중요한 내용이 변경되었습니다."
                        else -> "약관이 일부 변경되었습니다."
                    },
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                )
                Text(
                    "추가 ${c.counts["added"] ?: 0} · 삭제 ${c.counts["removed"] ?: 0} · 수정 ${c.counts["modified"] ?: 0}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            items(c.changes) { ChangeCard(it) }
        }
    }
}

@Composable
private fun ChangeCard(ch: ClauseChange) {
    val (label, color) = when (ch.type) {
        "added" -> "추가" to MaterialTheme.colorScheme.primary
        "removed" -> "삭제" to RiskColors.high
        else -> "수정" to RiskColors.medium
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Badge(label, color)
                if (ch.important) Badge("중요", RiskColors.high)
                Text("${ch.key} ${ch.title}", fontWeight = FontWeight.Bold)
            }
            ch.old?.let {
                Text("이전", style = MaterialTheme.typography.labelSmall)
                Text(it, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)).padding(8.dp))
            }
            ch.new?.let {
                Text("현재", style = MaterialTheme.typography.labelSmall)
                Text(it, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)).padding(8.dp))
            }
        }
    }
}

// ------------------------------------------------------------------ 설정
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as TermsGuardianApp
    val s = app.settings
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf(s.serverUrl) }
    var token by rememberSaveable { mutableStateOf(s.appToken) }
    var detect by remember { mutableStateOf(s.detectionEnabled) }
    var recheck by remember { mutableStateOf(s.recheckEnabled) }

    Scaffold(topBar = { AppBar("설정", onBack = onBack) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("분석 서버", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = url, onValueChange = { url = it }, singleLine = true, label = { Text("서버 주소") },
                supportingText = { Text("에뮬레이터: http://10.0.2.2:8000 · 실기기: http://PC의IP:8000") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it }, singleLine = true,
                label = { Text("앱 토큰 (서버 TG_APP_TOKEN, 선택)") }, modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    s.serverUrl = url
                    s.appToken = token
                    vm.notify("저장했습니다.")
                }) { Text("저장") }
                Button(onClick = {
                    s.serverUrl = url
                    s.appToken = token
                    scope.launch { vm.notify(if (app.api.health()) "서버에 연결되었습니다." else "서버에 연결할 수 없습니다.") }
                }) { Text("연결 확인") }
            }
            HorizontalDivider()
            SettingSwitch("약관 페이지 감지 알림", "접근성 서비스가 켜져 있을 때 약관 페이지를 알려 줍니다.", detect) {
                detect = it
                s.detectionEnabled = it
            }
            SettingSwitch("약관 변경 확인 (하루 1회)", "URL 로 분석한 약관을 다시 수집해 중요한 변경이 있으면 알려 줍니다.", recheck) {
                recheck = it
                s.recheckEnabled = it
                RecheckWorker.schedule(app, it)
            }
            Spacer(Modifier.padding(4.dp))
            Text(
                "개인정보 안내: 약관 감지를 위해 읽은 화면 글자는 기기 안에서만 사용합니다. " +
                    "[분석하기]를 누른 경우에만 약관 원문이 분석 서버로 전송되며, 화면 공유는 매번 별도 허가를 받습니다.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun SettingSwitch(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(desc, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
