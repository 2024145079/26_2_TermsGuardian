package com.termsguardian.detect

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.termsguardian.MainActivity
import com.termsguardian.R
import com.termsguardian.TermsGuardianApp

object DetectionNotifier {
    const val NOTIF_DETECT = 1001
    const val NOTIF_CHANGE = 1003
    const val ACTION_ANALYZE_DETECTED = "com.termsguardian.ANALYZE_DETECTED"
    const val ACTION_SKIP = "com.termsguardian.SKIP"
    const val EXTRA_KEY = "page_key"

    private fun canNotify(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33

    /** "약관이 감지되었습니다." 알림 1회 → [분석하기] / [건너뛰기] */
    fun showDetected(context: Context, page: DetectedPage) {
        if (!canNotify(context)) return
        val analyze = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_ANALYZE_DETECTED)
                .putExtra(EXTRA_KEY, page.key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val skip = PendingIntent.getBroadcast(
            context, 2,
            Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_SKIP).putExtra(EXTRA_KEY, page.key),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, TermsGuardianApp.CH_DETECT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("약관이 감지되었습니다.")
            .setContentText(page.title ?: "분석하면 주의할 조항과 원문 위치를 알려 드려요.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(0, "분석하기", analyze)
            .addAction(0, "건너뛰기", skip)
            .setContentIntent(analyze)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIF_DETECT, n)
        } catch (_: SecurityException) {
        }
    }

    fun cancelDetected(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIF_DETECT)

    fun showSimple(context: Context, id: Int, title: String, text: String, channel: String = TermsGuardianApp.CH_CHANGE) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context, id, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (_: SecurityException) {
        }
    }
}

/** [건너뛰기]: 이 페이지는 다시 알리지 않는다. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DetectionNotifier.ACTION_SKIP) {
            intent.getStringExtra(DetectionNotifier.EXTRA_KEY)?.let { DetectionStore.skip(it) }
            DetectionNotifier.cancelDetected(context)
        }
    }
}
