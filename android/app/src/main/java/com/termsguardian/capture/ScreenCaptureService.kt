package com.termsguardian.capture

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.termsguardian.MainActivity
import com.termsguardian.R
import com.termsguardian.TermsGuardianApp
import com.termsguardian.data.TextBlock
import com.termsguardian.detect.DetectionNotifier
import com.termsguardian.detect.DetectionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 화면 공유 + OCR 수집 (자동 수집이 실패하고 사용자가 허가한 경우에만).
 *
 * 1. 사용자가 시스템 화면 공유 허가 창에서 '시작'을 누르면 이 서비스가 포그라운드로 실행된다.
 * 2. 사용자는 약관 화면으로 돌아가 천천히 스크롤한다. 1.5초마다 화면을 캡처해 ML Kit 로 글자를 읽고,
 *    새로 보인 줄만 모은다(연속 OCR). TermsGuardian 화면이 보일 때는 캡처하지 않는다.
 * 3. 알림의 [수집 완료]를 누르거나, 약관 페이지를 벗어나거나, 최대 프레임에 도달하면 끝난다.
 * 4. 결과(글자 + 좌표 + 캡처 이미지)는 CaptureStore 로 앱 화면에 전달되고, 앱이 분석을 시작한다.
 */
class ScreenCaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val recognizer by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    private val blocks = ArrayList<TextBlock>()
    private val seenLines = HashSet<String>()
    private val shots = ArrayList<String>()
    private var width = 0
    private var height = 0
    @Volatile private var finished = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_FINISH -> finish("수집을 마쳤습니다.")
            ACTION_CANCEL -> {
                CaptureStore.set(CaptureState.Idle)
                finish(null)
            }
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        // 안드로이드 14+: getMediaProjection 전에 mediaProjection 타입 포그라운드 서비스가 실행 중이어야 한다.
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification("약관 화면으로 돌아가 천천히 스크롤해 주세요."),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0,
        )
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) {
            CaptureStore.set(CaptureState.Failed("화면 공유가 허가되지 않았습니다."))
            stopSelf()
            return
        }

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(code, data)
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = finish("화면 공유가 종료되었습니다.")
        }, Handler(Looper.getMainLooper()))

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(metrics)
        width = metrics.widthPixels
        height = metrics.heightPixels
        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader = r
        display = mp.createVirtualDisplay(
            "TermsGuardianCapture", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null,
        )

        CaptureStore.set(CaptureState.Running(0, 0))
        scope.launch { DetectionStore.left.collect { finish("약관 페이지를 벗어났습니다.") } }
        scope.launch { captureLoop() }
    }

    private suspend fun captureLoop() {
        delay(2500) // 사용자가 약관 화면으로 돌아갈 시간
        var frame = 0
        while (scope.isActive && !finished && frame < MAX_FRAMES) {
            delay(1500)
            if (DetectionStore.foregroundPackage == packageName) continue // 우리 앱 화면은 건너뜀
            val bmp = grab() ?: continue
            val newLines = try {
                ocr(bmp, frame)
            } catch (e: Exception) {
                emptyList()
            }
            if (newLines.isNotEmpty()) {
                blocks += newLines
                shots += save(bmp, frame)
                frame++
                CaptureStore.set(CaptureState.Running(frame, blocks.sumOf { it.text.length }))
                updateNotification("${frame}개 화면, ${blocks.sumOf { it.text.length }}자 인식")
            }
            bmp.recycle()
        }
        if (frame >= MAX_FRAMES) finish("최대 수집량에 도달했습니다.")
    }

    private fun grab(): Bitmap? {
        val image = reader?.acquireLatestImage() ?: return null
        try {
            val plane = image.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * width
            val padded = Bitmap.createBitmap(width + rowPadding / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            if (rowPadding == 0) return padded
            val cropped = Bitmap.createBitmap(padded, 0, 0, width, height)
            padded.recycle()
            return cropped
        } finally {
            image.close()
        }
    }

    private suspend fun ocr(bmp: Bitmap, frame: Int): List<TextBlock> {
        val text = suspendCancellableCoroutine { cont ->
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
        val out = ArrayList<TextBlock>()
        for (block in text.textBlocks) for (line in block.lines) {
            val t = line.text.trim()
            val box = line.boundingBox ?: continue
            if (t.length < 2 || !seenLines.add(t)) continue
            out += TextBlock(
                text = t,
                bbox = listOf(box.left, box.top, box.width(), box.height()),
                frame = frame,
                screenWidth = width,
                screenHeight = height,
            )
        }
        return out
    }

    private fun save(bmp: Bitmap, frame: Int): String {
        val dir = File(cacheDir, "captures/${CaptureStore.sessionId}").apply { mkdirs() }
        val f = File(dir, "frame_$frame.jpg")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return f.absolutePath
    }

    @Synchronized
    private fun finish(reason: String?) {
        if (finished) return
        finished = true
        if (reason != null && CaptureStore.state.value is CaptureState.Running) {
            CaptureStore.set(
                if (blocks.isEmpty()) CaptureState.Failed("텍스트를 인식하지 못했습니다.")
                else CaptureState.Done(blocks.toList(), shots.toList(), reason)
            )
            DetectionNotifier.showSimple(
                this, NOTIF_DONE,
                if (blocks.isEmpty()) "텍스트를 인식하지 못했습니다." else reason,
                if (blocks.isEmpty()) "다시 시도하거나 URL·텍스트로 분석해 주세요." else "TermsGuardian 을 열면 분석을 시작합니다.",
                TermsGuardianApp.CH_CAPTURE,
            )
        }
        display?.release()
        reader?.close()
        projection?.stop()
        scope.cancel()
        recognizer.close()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(text: String) =
        NotificationCompat.Builder(this, TermsGuardianApp.CH_CAPTURE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("화면 공유로 약관을 읽는 중")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(this, 10, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .addAction(0, "수집 완료", servicePending(ACTION_FINISH, 11))
            .addAction(0, "중지", servicePending(ACTION_CANCEL, 12))
            .build()

    private fun updateNotification(text: String) {
        getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun servicePending(action: String, req: Int) = PendingIntent.getService(
        this, req, Intent(this, ScreenCaptureService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    override fun onDestroy() {
        if (!finished) finish(null)
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 2001
        private const val NOTIF_DONE = 2002
        private const val MAX_FRAMES = 30
        const val ACTION_START = "start"
        const val ACTION_FINISH = "finish"
        const val ACTION_CANCEL = "cancel"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            CaptureStore.newSession()
            val i = Intent(context, ScreenCaptureService::class.java)
                .setAction(ACTION_START).putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data)
            ContextCompat.startForegroundService(context, i)
        }

        fun finishNow(context: Context) {
            context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ACTION_FINISH))
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
