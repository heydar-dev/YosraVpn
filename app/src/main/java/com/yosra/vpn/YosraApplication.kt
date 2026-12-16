package com.yosra.vpn

import android.app.Application
import android.content.Context
import com.yosra.vpn.engine.EngineModeStore
import com.yosra.vpn.logging.CrashReportStore
import com.yosra.vpn.ui.theme.AppThemeStore
import com.yosra.vpn.widget.YosraHomeWidgetProvider

class YosraApplication : Application() {
    override fun attachBaseContext(base: Context) {
        UpgradeReset.run(base)
        super.attachBaseContext(base)
    }

    override fun onCreate() {
        super.onCreate()
        CrashReportStore.install(this)
        AppThemeStore.get(this)
        EngineModeStore.get(this)
        YosraHomeWidgetProvider.bind(this)
    }
}
