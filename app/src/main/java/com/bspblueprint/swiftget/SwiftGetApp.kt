package com.bspblueprint.swiftget

import android.app.Application
import com.bspblueprint.swiftget.data.DownloadEngine
import com.bspblueprint.swiftget.data.Updater
import com.bspblueprint.swiftget.service.DownloadService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class SwiftGetApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var engine: DownloadEngine
        private set
    lateinit var updater: Updater
        private set

    override fun onCreate() {
        super.onCreate()
        DownloadService.createChannels(this)
        engine = DownloadEngine(this, scope)
        updater = Updater(this)
    }
}
