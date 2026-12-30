package com.bspblueprint.swiftget

import android.app.Application
import com.bspblueprint.swiftget.data.DownloadEngine
import com.bspblueprint.swiftget.data.Updater
import com.bspblueprint.swiftget.service.DownloadService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ShardlyApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var engine: DownloadEngine
        private set
    lateinit var updater: Updater
        private set

    /** Set when Shardly closed by itself last time, until the screen has shown it. */
    var crashReport: String? = null

    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
        DownloadService.createChannels(this)
        crashReport = CrashReport.check(this)
        engine = DownloadEngine(this, scope, closedByItself = crashReport != null)
        updater = Updater(this)
    }
}
