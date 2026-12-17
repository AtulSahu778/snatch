package com.linkgrabber.app

import android.app.Application
import com.linkgrabber.app.engine.DownloadEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point that initializes the embedded yt-dlp engine off the main thread
 * so cold start remains instantaneous.
 */
class LinkGrabberApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            DownloadEngine.ensureInitialized(applicationContext)
        }
    }
}
