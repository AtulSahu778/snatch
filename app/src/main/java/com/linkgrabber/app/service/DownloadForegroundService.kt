package com.linkgrabber.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.linkgrabber.app.R
import com.linkgrabber.app.data.AppPreferences
import com.linkgrabber.app.data.DownloadHistoryStore
import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.DownloadPreset
import com.linkgrabber.app.data.DownloadTaskUi
import com.linkgrabber.app.data.HistoryItem
import com.linkgrabber.app.data.TaskStage
import com.linkgrabber.app.engine.DownloadEngine
import com.linkgrabber.app.engine.UrlExtractor
import com.linkgrabber.app.ui.MainActivity
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground service executing queued media downloads sequentially on Dispatchers.IO,
 * emitting live StateFlow updates to MainActivity and persistent notification progress.
 */
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueChannel = Channel<String>(Channel.UNLIMITED)
    private lateinit var prefs: AppPreferences
    private lateinit var historyStore: DownloadHistoryStore
    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var activeTaskId: String? = null

    @Volatile
    private var activeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        prefs = AppPreferences(applicationContext)
        historyStore = DownloadHistoryStore(applicationContext)
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureNotificationChannel()
        startQueueWorker()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENQUEUE -> {
                val url = intent.getStringExtra(EXTRA_URL)
                if (!url.isNullOrBlank()) {
                    val preset = DownloadPreset.fromKey(intent.getStringExtra(EXTRA_PRESET))
                    val option = intent.getStringExtra(EXTRA_OPTION_TOKEN)?.let { pendingOptions.remove(it) }
                    val subfolder = intent.getStringExtra(EXTRA_SUBFOLDER) ?: prefs.customSubfolder
                    val previewTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                    val previewDuration = intent.getIntExtra(EXTRA_DURATION, 0)
                    val previewThumb = intent.getStringExtra(EXTRA_THUMB)
                    val includeSubtitles = intent.getBooleanExtra(EXTRA_INCLUDE_SUBTITLES, false)

                    val taskId = UUID.randomUUID().toString().take(12)
                    val task = DownloadTaskUi(
                        id = taskId,
                        url = url,
                        shortUrl = UrlExtractor.formatShortUrl(url),
                        platform = UrlExtractor.detectPlatform(url),
                        preset = preset,
                        selectedOption = option,
                        title = previewTitle,
                        durationSeconds = previewDuration,
                        thumbnailUrl = previewThumb,
                        stage = TaskStage.QUEUED,
                        stageMessage = if (activeTaskId == null) "Starting…" else "Queued",
                        subfolder = subfolder,
                        includeSubtitles = includeSubtitles
                    )
                    _tasks.update { it + task }
                    startForegroundCompat("Preparing download…", 0, indeterminate = true)
                    queueChannel.trySend(taskId)
                }
            }

            ACTION_CANCEL_ACTIVE -> {
                cancelActiveInternal()
            }

            ACTION_CANCEL_TASK -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    cancelTaskInternal(taskId)
                }
            }

            ACTION_RETRY_TASK -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    cancelledTaskIds.remove(taskId)
                    _tasks.update { list ->
                        list.map {
                            if (it.id == taskId) {
                                it.copy(
                                    stage = TaskStage.QUEUED,
                                    stageMessage = if (activeTaskId == null) "Starting…" else "Queued",
                                    progressPercent = 0,
                                    errorMessage = null
                                )
                            } else it
                        }
                    }
                    startForegroundCompat("Retrying download…", 0, indeterminate = true)
                    queueChannel.trySend(taskId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startQueueWorker() {
        serviceScope.launch {
            for (taskId in queueChannel) {
                val task = _tasks.value.firstOrNull { it.id == taskId } ?: continue
                if (cancelledTaskIds.contains(taskId) || task.stage == TaskStage.CANCELLED) continue

                activeTaskId = taskId
                val job = launch {
                    runTask(task)
                }
                activeJob = job
                job.join()
                activeJob = null
                activeTaskId = null

                val anyRemaining = _tasks.value.any {
                    it.stage == TaskStage.QUEUED ||
                        it.stage == TaskStage.FETCHING ||
                        it.stage == TaskStage.DOWNLOADING_VIDEO ||
                        it.stage == TaskStage.DOWNLOADING_AUDIO ||
                        it.stage == TaskStage.MUXING ||
                        it.stage == TaskStage.SAVING
                }
                if (!anyRemaining) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
            }
        }
    }

    private suspend fun runTask(initialTask: DownloadTaskUi) {
        val taskId = initialTask.id
        if (prefs.isWifiOnly && !isUnmeteredWifiConnected()) {
            updateTask(taskId) {
                it.copy(
                    stage = TaskStage.FAILED,
                    stageMessage = "Waiting for Wi-Fi",
                    progressPercent = 0,
                    etaSeconds = -1L,
                    errorMessage = "Wi-Fi Only is enabled. Connect to Wi-Fi and tap Retry."
                )
            }
            return
        }
        try {
            val result = DownloadEngine.executeDownload(
                context = applicationContext,
                jobId = taskId,
                url = initialTask.url,
                preset = initialTask.preset,
                explicitOption = initialTask.selectedOption,
                cookiesPath = prefs.cookiesFilePath,
                subfolder = initialTask.subfolder,
                preferredTitle = initialTask.title,
                preferredDuration = initialTask.durationSeconds,
                preferredThumb = initialTask.thumbnailUrl,
                includeSubtitles = initialTask.includeSubtitles,
                isCancelled = { cancelledTaskIds.contains(taskId) },
                onMetadataLoaded = { title, duration, thumb ->
                    updateTask(taskId) {
                        it.copy(
                            title = title,
                            durationSeconds = duration,
                            thumbnailUrl = thumb
                        )
                    }
                },
                onProgress = { prog ->
                    if (!cancelledTaskIds.contains(taskId)) {
                        updateTask(taskId) {
                            it.copy(
                                stage = prog.stage,
                                stageMessage = prog.message,
                                progressPercent = prog.percent,
                                etaSeconds = prog.etaSeconds
                            )
                        }
                        val label = _tasks.value.firstOrNull { it.id == taskId }?.title?.ifBlank { null }
                            ?: initialTask.platform
                        updateNotification("$label • ${prog.message}", prog.percent, prog.percent <= 0)
                    }
                }
            )

            updateTask(taskId) {
                it.copy(
                    title = result.title,
                    durationSeconds = result.durationSeconds,
                    thumbnailUrl = result.thumbnailUrl,
                    stage = TaskStage.COMPLETED,
                    stageMessage = "Saved to Downloads/Snatch",
                    progressPercent = 100,
                    etaSeconds = -1L,
                    outputUri = result.saved.uriString,
                    outputFilePath = result.saved.filePath,
                    outputMimeType = result.mimeType,
                    fileSizeBytes = result.saved.sizeBytes
                )
            }

            historyStore.add(
                HistoryItem(
                    id = taskId,
                    title = result.title,
                    platform = initialTask.platform,
                    formatBadge = result.formatBadge,
                    sizeBytes = result.saved.sizeBytes,
                    uriString = result.saved.uriString,
                    filePath = result.saved.filePath,
                    mimeType = result.mimeType,
                    timestampMs = System.currentTimeMillis(),
                    sourceUrl = initialTask.url
                )
            )
        } catch (_: YoutubeDL.CanceledException) {
            markCancelled(taskId)
        } catch (_: InterruptedException) {
            markCancelled(taskId)
        } catch (t: Throwable) {
            if (cancelledTaskIds.contains(taskId)) {
                markCancelled(taskId)
            } else {
                updateTask(taskId) {
                    it.copy(
                        stage = TaskStage.FAILED,
                        stageMessage = "Download failed",
                        errorMessage = DownloadEngine.formatErrorMessage(t)
                    )
                }
            }
        }
    }

    private fun isUnmeteredWifiConnected(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun markCancelled(taskId: String) {
        updateTask(taskId) {
            it.copy(
                stage = TaskStage.CANCELLED,
                stageMessage = "Cancelled",
                progressPercent = 0,
                etaSeconds = -1L
            )
        }
    }

    private fun cancelActiveInternal() {
        val currentId = activeTaskId ?: return
        cancelTaskInternal(currentId)
    }

    private fun cancelTaskInternal(taskId: String) {
        cancelledTaskIds.add(taskId)
        if (taskId == activeTaskId) {
            DownloadEngine.cancelActiveProcess()
            activeJob?.cancel()
        }
        markCancelled(taskId)
    }

    private fun updateTask(taskId: String, transform: (DownloadTaskUi) -> DownloadTaskUi) {
        _tasks.update { list ->
            list.map { if (it.id == taskId) transform(it) else it }
        }
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Active media download and muxing progress"
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun startForegroundCompat(contentText: String, progress: Int, indeterminate: Boolean) {
        val notification = buildNotification(contentText, progress, indeterminate)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(contentText: String, progress: Int, indeterminate: Boolean) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(contentText, progress, indeterminate))
    }

    private fun buildNotification(contentText: String, progress: Int, indeterminate: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_CANCEL_ACTIVE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download_arrow)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .addAction(R.drawable.ic_stop_square, getString(R.string.action_cancel), cancelIntent)
            .build()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "linkgrabber_downloads"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_ENQUEUE = "com.linkgrabber.app.ACTION_ENQUEUE"
        const val ACTION_CANCEL_ACTIVE = "com.linkgrabber.app.ACTION_CANCEL_ACTIVE"
        const val ACTION_CANCEL_TASK = "com.linkgrabber.app.ACTION_CANCEL_TASK"
        const val ACTION_RETRY_TASK = "com.linkgrabber.app.ACTION_RETRY_TASK"

        const val EXTRA_URL = "extra_url"
        const val EXTRA_PRESET = "extra_preset"
        const val EXTRA_OPTION_TOKEN = "extra_option_token"
        const val EXTRA_SUBFOLDER = "extra_subfolder"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_DURATION = "extra_duration"
        const val EXTRA_THUMB = "extra_thumb"
        const val EXTRA_INCLUDE_SUBTITLES = "extra_include_subtitles"
        const val EXTRA_TASK_ID = "extra_task_id"

        private val _tasks = MutableStateFlow<List<DownloadTaskUi>>(emptyList())
        val tasks: StateFlow<List<DownloadTaskUi>> = _tasks.asStateFlow()

        private val cancelledTaskIds = ConcurrentHashMap.newKeySet<String>()
        private val pendingOptions = ConcurrentHashMap<String, DownloadOption>()

        fun enqueue(
            context: Context,
            url: String,
            preset: DownloadPreset,
            option: DownloadOption? = null,
            previewTitle: String = "",
            previewDuration: Int = 0,
            previewThumb: String? = null,
            subfolder: String? = null,
            includeSubtitles: Boolean = false
        ) {
            val token = option?.let { opt ->
                UUID.randomUUID().toString().also { pendingOptions[it] = opt }
            }
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_ENQUEUE
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_PRESET, preset.key)
                if (token != null) putExtra(EXTRA_OPTION_TOKEN, token)
                if (!subfolder.isNullOrBlank()) putExtra(EXTRA_SUBFOLDER, subfolder)
                if (previewTitle.isNotBlank()) putExtra(EXTRA_TITLE, previewTitle)
                if (previewDuration > 0) putExtra(EXTRA_DURATION, previewDuration)
                if (!previewThumb.isNullOrBlank()) putExtra(EXTRA_THUMB, previewThumb)
                if (includeSubtitles) putExtra(EXTRA_INCLUDE_SUBTITLES, true)
            }
            context.startForegroundService(intent)
        }

        fun cancelActive(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL_ACTIVE
            }
            context.startService(intent)
        }

        fun cancelTask(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            context.startService(intent)
        }

        fun retryTask(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_RETRY_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            context.startForegroundService(intent)
        }

        fun dismissTask(taskId: String) {
            _tasks.update { list -> list.filterNot { it.id == taskId } }
        }

        fun clearInactiveTasks() {
            _tasks.update { list ->
                list.filter {
                    it.stage == TaskStage.QUEUED ||
                        it.stage == TaskStage.FETCHING ||
                        it.stage == TaskStage.DOWNLOADING_VIDEO ||
                        it.stage == TaskStage.DOWNLOADING_AUDIO ||
                        it.stage == TaskStage.MUXING ||
                        it.stage == TaskStage.SAVING
                }
            }
        }
    }
}
