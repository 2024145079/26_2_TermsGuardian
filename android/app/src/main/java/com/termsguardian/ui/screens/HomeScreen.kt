package com.termsguardian.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.termsguardian.detect.DetectionStore
import com.termsguardian.detect.TermsAccessibilityService
import com.termsguardian.ui.MainViewModel
import com.termsguardian.ui.theme.RiskColors

@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpenRecord: (Long) -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val history by vm.history.collectAsState()
    val current by DetectionStore.current.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    var a11yOn by remember { mutableStateOf(false) }
    var notifOn by remember { mutableStateOf(true) }

    LifecycleResumeEffect(Unit) {
        a11yOn = TermsAccessibilityService.isEnabled(context)
        notifOn = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifOn = it }

    Scaffold(topBar = {
        AppBar("TermsGuardian", actions = {
            IconButton(onClick = onHistory) { Icon(Icons.Default.History, "기록") }
            IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "설정") }
        })
    }) { pad ->
        LazyColumn(
            modifier = Modifier.padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---------------- 감지 상태
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (a11yOn) Icons.Default.CheckCircle else Icons.Default.Warning, null,
                                tint = if (a11yOn) MaterialTheme.colorScheme.primary else RiskColors.medium,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (a11yOn) "약관 감지 켜짐" else "약관 감지 꺼짐",
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            if (a11yOn) "다른 앱에서 약관 페이지에 들어가면 알려 드려요. 화면은 녹화하지 않습니다."
                            else "접근성 설정에서 'TermsGuardian 약관 감지'를 켜면 약관 페이지를 자동으로 알려 드려요.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        current?.let {
                            Text(
                                "지금 보고 있는 약관: ${it.title ?: it.packageName} (${it.charCount}자 확보)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }) { Text(if (a11yOn) "접근성 설정" else "감지 켜기") }
                            if (!notifOn) OutlinedButton(onClick = {
                                if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }) { Text("알림 허용") }
                        }
                    }
                }
            }

            // ---------------- 직접 분석 (1단계)
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("약관 직접 분석", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "약관 URL 이나 본문을 붙여 넣으세요. 다른 앱에서 '공유하기 → TermsGuardian'으로 보내도 됩니다.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = input, onValueChange = { input = it },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 220.dp),
                            placeholder = { Text("https://... 또는 약관 본문") },
                        )
                        Button(
                            onClick = { vm.analyzeInput(input) },
                            enabled = input.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("분석하기") }
                    }
                }
            }

            // ---------------- 최근 기록
            if (history.isNotEmpty()) item {
                Text("최근 기록", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(history.take(5), key = { it.id }) { rec ->
                Card(Modifier.fillMaxWidth().clickable { onOpenRecord(rec.id) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(rec.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text(
                            "${formatDate(rec.createdAt)} · ${sourceLabel(rec.sourceType)} · 주의 ${rec.totalCount}건 (높음 ${rec.highCount})",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            item { Spacer(Modifier.padding(8.dp)) }
        }
    }
}
