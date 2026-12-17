package com.termsguardian.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.termsguardian.data.Location
import com.termsguardian.data.TextSearch
import com.termsguardian.ui.MainViewModel
import com.termsguardian.ui.theme.RiskColors

/**
 * 원문 위치 확인.
 *  - 기본: 저장된 원문 텍스트에서 해당 구간(start~end)을 노란색으로 강조하고 그 위치로 스크롤
 *  - OCR 로 수집한 경우: '캡처 화면' 탭에서 캡처 당시 이미지 위에 좌표 상자로 강조
 *  - 웹 페이지: Text Fragment 링크로 브라우저에서 해당 문장 위치 열기
 *  - PDF: 페이지 번호 안내
 */
@Composable
fun SourceScreen(vm: MainViewModel, id: Long, start: Int, end: Int, findingId: String?, onBack: () -> Unit) {
    LaunchedEffect(id) { vm.loadRecord(id) }
    val record by vm.record.collectAsState()
    val context = LocalContext.current

    Scaffold(topBar = { AppBar("원문 위치", onBack = onBack) }) { pad ->
        val rec = record
        if (rec == null || rec.entity.id != id) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val text = rec.result.document?.text.orEmpty()
        val finding = rec.result.findings.firstOrNull { it.id == findingId }
        val loc: Location? = finding?.location
        val bbox = loc?.bbox
        val shot = loc?.frame?.let { rec.screenshots.getOrNull(it) }
        val hasImage = bbox != null && shot != null
        var tab by rememberSaveable { mutableIntStateOf(0) }

        Column(Modifier.padding(pad)) {
            finding?.let {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(it.title, fontWeight = FontWeight.Bold)
                    loc?.pdfPage?.let { p -> Text("PDF ${p}페이지", style = MaterialTheme.typography.bodySmall) }
                    loc?.textFragmentUrl?.let { url ->
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }) { Text("브라우저에서 원문 위치 열기") }
                    }
                }
            }
            if (hasImage) {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("원문 텍스트") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("캡처 화면") })
                }
            }
            if (hasImage && tab == 1) CapturedImage(shot!!, bbox!!)
            else HighlightedText(text, start, end)
        }
    }
}

@Composable
private fun HighlightedText(text: String, start: Int, end: Int) {
    val paragraphs = remember(text) { TextSearch.paragraphs(text) }
    val target = paragraphs.indexOfLast { it.first <= start }.coerceAtLeast(0)
    val listState = rememberLazyListState()
    LaunchedEffect(start) { if (start >= 0) listState.scrollToItem(maxOf(0, target - 1)) }

    LazyColumn(state = listState, modifier = Modifier.padding(horizontal = 16.dp)) {
        itemsIndexed(paragraphs) { _, (offset, line) ->
            val s = (start - offset).coerceIn(0, line.length)
            val e = (end - offset).coerceIn(0, line.length)
            val annotated = buildAnnotatedString {
                if (start >= 0 && e > s) {
                    append(line.substring(0, s))
                    withStyle(SpanStyle(background = RiskColors.highlight, fontWeight = FontWeight.Bold)) {
                        append(line.substring(s, e))
                    }
                    append(line.substring(e))
                } else append(line)
            }
            Text(annotated, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp))
        }
    }
}

/** 캡처 당시 화면 이미지 위에 OCR 좌표 상자를 그린다. (실시간 화면이 아니므로 스크롤·회전에 영향받지 않음) */
@Composable
private fun CapturedImage(path: String, bbox: List<Int>) {
    val bmp = remember(path) { BitmapFactory.decodeFile(path) }
    if (bmp == null) {
        Text("캡처 이미지를 찾을 수 없습니다.", Modifier.padding(16.dp))
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "캡처 화면",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(bmp.width.toFloat() / bmp.height)
                .drawWithContent {
                    drawContent()
                    val k = size.width / bmp.width
                    drawRect(
                        color = RiskColors.high,
                        topLeft = Offset(bbox[0] * k, bbox[1] * k),
                        size = Size(bbox[2] * k, bbox[3] * k),
                        style = Stroke(width = 3.dp.toPx()),
                    )
                    drawRect(
                        color = RiskColors.highlight,
                        topLeft = Offset(bbox[0] * k, bbox[1] * k),
                        size = Size(bbox[2] * k, bbox[3] * k),
                    )
                },
        )
    }
}
