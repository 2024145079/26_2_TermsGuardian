package com.termsguardian

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.termsguardian.data.ApiClient
import com.termsguardian.data.AppSettings
import com.termsguardian.data.Repository
import com.termsguardian.data.db.AppDatabase
import com.termsguardian.work.RecheckWorker

class TermsGuardianApp : Application() {
    lateinit var settings: AppSettings
        private set
    lateinit var repository: Repository
        private set
    lateinit var db: AppDatabase
        private set
    lateinit var api: ApiClient
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = AppSettings(this)
        db = AppDatabase.create(this)
        api = ApiClient(settings)
        repository = Repository(api, db.analysisDao())
        createChannels()
        RecheckWorker.schedule(this, settings.recheckEnabled)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_DETECT, "약관 감지", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "약관 페이지에 들어갔을 때 알림" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CAPTURE, "화면 공유 수집", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CHANGE, "약관 변경", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    companion object {
        const val CH_DETECT = "detect"
        const val CH_CAPTURE = "capture"
        const val CH_CHANGE = "change"
        lateinit var instance: TermsGuardianApp
            private set
    }
}
