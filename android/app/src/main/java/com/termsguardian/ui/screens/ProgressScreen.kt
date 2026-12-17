package com.termsguardian.ui.screens

import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.termsguardian.capture.ScreenCaptureService
import com.termsguardian.ui.AnalysisUi
import com.termsguardian.ui.MainViewModel

private fun stageLabel(stage: String) = when (stage) {
    "collecting" -> "수집"
    "analyzing" -> "분석"
    "verifying" -> "근거 검증"
    else -> stage
}

@Composable
fun ProgressScreen(vm: MainViewModel, onDone: (Long) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()

    LaunchedEffect(ui) {
        (ui as? AnalysisUi.Done)?.let {
            vm.dismiss()
            onDone(it.recordId)
        }
    }

    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            ScreenCaptureService.start(context, res.resultCode, data)
            vm.onCaptureStarted()
            // 약관이 있던 앱 화면으로 돌아가 사용자가 스크롤할 수 있게 한다
            (context as? Activity)?.moveTaskToBack(true)
        } else {
            vm.notify("화면 공유가 허가되지 않았습니다.")
        }
    }

    Scaffold(topBar = { AppBar("약관 분석", onBack = onBack) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val s = ui) {
                is AnalysisUi.Running -> {
                    val last = s.steps.lastOrNull()
                    Text("수집 방식: ${s.sourceLabel}", style = MaterialTheme.typography.bodyMedium)
                    s.steps.lastOrNull { it.charCount != null }?.charCount?.let {
                        Text("원문 ${"%,d".format(it)}자", style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        last?.message ?: "분석을 준비하는 중입니다.",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    )
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(s.steps) { ev ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text("[${stageLabel(ev.stage)}] ${ev.message}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    OutlinedButton(onClick = { vm.stop() }, modifier = Modifier.fillMaxWidth()) { Text("중지") }
                }

                is AnalysisUi.Capturing -> {
                    Text("화면 공유로 약관을 읽는 중", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("약관 화면으로 돌아가 끝까지 천천히 스크롤한 뒤, 알림의 [수집 완료]를 눌러 주세요.")
                    Text("${s.frames}개 화면, ${s.chars}자 인식")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Button(onClick = { ScreenCaptureService.finishNow(context) }, modifier = Modifier.fillMaxWidth()) {
                        Text("수집 완료하고 분석")
                    }
                    OutlinedButton(onClick = {
                        ScreenCaptureService.cancel(context)
                        vm.dismiss()
                    }, modifier = Modifier.fillMaxWidth()) { Text("중지") }
                }

                is AnalysisUi.NeedsCapture -> AlertDialog(
                    onDismissRequest = { vm.dismiss(); onBack() },
                    title = { Text("자동으로 읽을 수 없습니다.") },
                    text = {
                        Text(
                            "화면 공유로 분석할까요?\n\n허가하면 약관 화면을 캡처해 글자를 읽습니다. " +
                                "수집은 [수집 완료]를 누르거나 약관 페이지를 벗어나면 자동으로 끝납니다."
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val mpm = context.getSystemService(MediaProjectionManager::class.java)
                            captureLauncher.launch(mpm.createScreenCaptureIntent())
                        }) { Text("화면 공유") }
                    },
                    dismissButton = { TextButton(onClick = { vm.dismiss(); onBack() }) { Text("취소") } },
                )

                is AnalysisUi.Failed -> {
                    Text("분석하지 못했습니다", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(s.message)
                    Button(onClick = { vm.dismiss(); onBack() }) { Text("돌아가기") }
                }

                AnalysisUi.Idle, is AnalysisUi.Done -> {
                    Text("진행 중인 분석이 없습니다.")
                    Button(onClick = onBack) { Text("홈으로") }
                }
            }
        }
    }
}
