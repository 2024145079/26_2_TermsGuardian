package com.termsguardian.data

import android.content.Context
import com.termsguardian.BuildConfig

/** 간단한 앱 설정 (서버 주소, 토큰, 감지/재확인 켜기). */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString("server_url", BuildConfig.DEFAULT_SERVER_URL)!!.trimEnd('/')
        set(v) = prefs.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    var appToken: String
        get() = prefs.getString("app_token", "")!!
        set(v) = prefs.edit().putString("app_token", v.trim()).apply()

    var detectionEnabled: Boolean
        get() = prefs.getBoolean("detection_enabled", true)
        set(v) = prefs.edit().putBoolean("detection_enabled", v).apply()

    var recheckEnabled: Boolean
        get() = prefs.getBoolean("recheck_enabled", false)
        set(v) = prefs.edit().putBoolean("recheck_enabled", v).apply()
}
