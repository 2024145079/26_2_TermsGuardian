package com.termsguardian.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.termsguardian.TermsGuardianApp
import com.termsguardian.data.AnalyzeRequest
import com.termsguardian.data.AnalysisResult
import com.termsguardian.detect.DetectionNotifier
import java.util.concurrent.TimeUnit

/**
 * 주기적 변경 확인: URL 로 분석했던 약관을 하루에 한 번 다시 수집해(LLM 사용 안 함) 이전 원문과 비교한다.
 * 중요한 조항이 바뀌면 "약관의 중요한 내용이 변경되었습니다." 알림을 띄운다.
 * 새 원문은 분석 결과 없이 기록으로 저장되며, 사용자가 기록 화면에서 다시 분석할 수 있다.
 */
class RecheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as TermsGuardianApp
        val api = app.api
        val dao = app.db.analysisDao()
        val changedTitles = mutableListOf<String>()

        for (rec in dao.latestWithUrl()) {
            try {
                val old = app.repository.load(rec.id)?.result?.document?.text ?: continue
                val fresh = api.collect(rec.sourceUrl!!)
                val diff = api.compare(old, fresh.text)
                if (diff.changed) {
                    app.repository.save(
                        AnalysisResult(
                            status = "collected",
                            message = "원문만 다시 수집한 기록입니다. 다시 분석해 주세요.",
                            document = fresh,
                        ),
                        AnalyzeRequest(url = rec.sourceUrl, title = rec.title, sourceType = "text"),
                    )
                }
                if (diff.importantChanged) changedTitles += rec.title
            } catch (_: Exception) {
                // 네트워크 오류 등은 다음 주기에 다시 시도
            }
        }
        if (changedTitles.isNotEmpty()) {
            DetectionNotifier.showSimple(
                app, DetectionNotifier.NOTIF_CHANGE,
                "약관의 중요한 내용이 변경되었습니다.",
                changedTitles.joinToString(", ").take(100),
            )
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "terms_recheck"

        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<RecheckWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
