package app.clipforge.processing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import app.clipforge.AudioEnhancementSettings
import app.clipforge.MainActivity
import app.clipforge.media.CutMode
import app.clipforge.media.DeepFilterNetStrength
import app.clipforge.media.FfmpegMediaEngine
import app.clipforge.media.MediaSegment
import app.clipforge.workflow.ExternalEditPipeline
import app.clipforge.workflow.MultiCutExporter
import app.clipforge.workflow.PickedVideo
import app.clipforge.workflow.SplitExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException

class ClipForgeProcessingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var processingJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var cancellationRequested = false
    @Volatile private var timeoutFailure: String? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = intent ?: return START_NOT_STICKY

        if (request.action == ACTION_CANCEL) {
            val activeJob = processingJob?.takeIf { !it.isCompleted }
            if (activeJob == null) {
                finishCancelled("処理をキャンセルしました")
                stopSelf(startId)
                return START_NOT_STICKY
            }
            cancellationRequested = true
            updateProgress("ClipForge", "キャンセルしています")
            // FfmpegMediaEngine converts coroutine cancellation into FFmpegKit.cancel(sessionId).
            // Never cancel every FFmpeg session in the process, because auto-analysis may be active.
            activeJob.cancel(CancellationException("Cancelled by user"))
            return START_NOT_STICKY
        }

        if (processingJob?.isActive == true) return START_NOT_STICKY
        cancellationRequested = false
        timeoutFailure = null
        val redelivered = flags and START_FLAG_REDELIVERY != 0

        val title = when (request.action) {
            ACTION_PREPARE_CUT -> "カット編集を準備中"
            ACTION_CONCAT -> "動画を結合中"
            ACTION_REMUX -> "コンテナを変換中"
            ACTION_AUDIO_ENHANCEMENT -> "音声を補正中"
            ACTION_CUT -> "編集結果を保存中"
            ACTION_SPLIT -> "動画を無劣化分割中"
            else -> return START_NOT_STICKY
        }
        val initialPercent = if (request.action == ACTION_CUT) 0 else null
        clearPreviousResultNotification()
        updateProgress(title, "処理を準備しています", initialPercent)
        startProcessingForeground(
            buildProgressNotification(title, "処理を準備しています", initialPercent),
        )
        acquireWakeLock()

        processingJob = serviceScope.launch {
            val mediaEngine = FfmpegMediaEngine()
            val pipeline = ExternalEditPipeline(
                cacheRoot = cacheDir,
                context = applicationContext,
                mediaEngine = mediaEngine,
            )
            val multiCutExporter = MultiCutExporter(
                cacheRoot = cacheDir,
                context = applicationContext,
                mediaEngine = mediaEngine,
            )
            var providerLeases: ContentProviderLeaseSet? = null
            try {
                providerLeases = ContentProviderLeaseSet.acquire(
                    contentResolver = contentResolver,
                    uriStrings = providerUrisFor(request),
                )
                if (request.action == ACTION_REMUX || request.action == ACTION_AUDIO_ENHANCEMENT) {
                    requireDistinctOutputUris(request)
                }
                if (redelivered && request.action != ACTION_SPLIT) resetOutputForRedelivery(request, title)
                when (request.action) {
                    ACTION_PREPARE_CUT -> prepareCut(request, title, pipeline)
                    ACTION_CONCAT -> concat(request, title, pipeline)
                    ACTION_REMUX -> remux(request, title, pipeline)
                    ACTION_AUDIO_ENHANCEMENT -> enhanceAudio(request, title, pipeline)
                    ACTION_CUT -> cut(request, title, multiCutExporter)
                    ACTION_SPLIT -> split(request, title, pipeline, mediaEngine)
                }
            } catch (error: Throwable) {
                val timeoutMessage = timeoutFailure
                when {
                    timeoutMessage != null -> finishFailure(timeoutMessage)
                    cancellationRequested || error is CancellationException -> {
                        finishCancelled("処理をキャンセルしました")
                    }
                    else -> {
                        val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                        finishFailure("処理に失敗しました: $detail")
                    }
                }
            } finally {
                providerLeases?.close()
                releaseOutputGrant(request.getStringExtra(EXTRA_OUTPUT_URI))
                releaseWakeLock()
                cancellationRequested = false
                timeoutFailure = null
                processingJob = null
                stopSelf()
            }
        }
        return if (request.action == ACTION_SPLIT) START_NOT_STICKY else START_REDELIVER_INTENT
    }

    private suspend fun prepareCut(
        request: Intent,
        title: String,
        pipeline: ExternalEditPipeline,
    ) {
        val source = sourceFrom(request)
        val prepared = pipeline.prepareCut(source) { message, percent ->
            updateProgress(title, message, percent)
        }
        ProcessingStateStore.cutPrepared(
            sourceUri = prepared.source.uri,
            sourceName = prepared.source.displayName,
            sessionPath = prepared.sessionDir.absolutePath,
            localPath = prepared.localFile?.absolutePath,
            durationMs = prepared.durationMs,
            thumbnailPaths = prepared.thumbnailPaths,
        )
        finishPrepared("カット編集の準備が完了しました")
    }

    private suspend fun concat(
        request: Intent,
        title: String,
        pipeline: ExternalEditPipeline,
    ) {
        val uris = request.getStringArrayListExtra(EXTRA_INPUT_URIS).orEmpty()
        val names = request.getStringArrayListExtra(EXTRA_INPUT_NAMES).orEmpty()
        require(uris.size >= 2 && uris.size == names.size) { "結合する動画情報が不足しています" }
        val inputs = uris.indices.map { index ->
            PickedVideo(uri = uris[index], displayName = names[index])
        }
        val outputUri = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_URI))
        val outputName = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_NAME))
        pipeline.concatDirect(
            inputs = inputs,
            outputUri = outputUri,
            outputName = outputName,
        ) { message, percent -> updateProgress(title, message, percent) }
        finishSuccess("処理が完了しました")
    }

    private suspend fun cut(
        request: Intent,
        title: String,
        exporter: MultiCutExporter,
    ) {
        val source = sourceFrom(request)
        val sessionPath = requireNotNull(request.getStringExtra(EXTRA_SESSION_PATH))
        val localInput = request.getStringExtra(EXTRA_LOCAL_INPUT)
        val outputUri = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_URI))
        val outputName = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_NAME))
        val durationMs = request.getLongExtra(EXTRA_DURATION_MS, -1L)
        val starts = request.getLongArrayExtra(EXTRA_CUT_STARTS) ?: longArrayOf()
        val ends = request.getLongArrayExtra(EXTRA_CUT_ENDS) ?: longArrayOf()
        val cutMode = request.getStringExtra(EXTRA_CUT_MODE)
            ?.let { value -> runCatching { CutMode.valueOf(value) }.getOrNull() }
            ?: CutMode.SMART
        require(durationMs > 0L) { "動画の長さが不正です" }
        require(starts.isNotEmpty() && starts.size == ends.size) { "削除する範囲がありません" }
        val cutRanges = starts.indices.map { index -> MediaSegment(starts[index], ends[index]) }

        exporter.export(
            source = source,
            localInputPath = localInput,
            sessionPath = sessionPath,
            durationMs = durationMs,
            cutRanges = cutRanges,
            cutMode = cutMode,
            outputUri = outputUri,
            outputName = outputName,
        ) { message, percent -> updateProgress(title, message, percent) }
        finishSuccess("編集結果を保存しました")
    }

    private suspend fun split(
        request: Intent,
        title: String,
        pipeline: ExternalEditPipeline,
        mediaEngine: FfmpegMediaEngine,
    ) {
        val sessionPath = requireNotNull(request.getStringExtra(EXTRA_SESSION_PATH))
        val result = SplitExporter(cacheDir, applicationContext, mediaEngine).export(
            source = sourceFrom(request),
            localInputPath = request.getStringExtra(EXTRA_LOCAL_INPUT),
            treeUri = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_URI)),
            outputName = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_NAME)),
            durationMs = request.getLongExtra(EXTRA_DURATION_MS, -1L),
            points = request.getLongArrayExtra(EXTRA_SPLIT_POINTS)?.toList().orEmpty(),
        ) { message, percent -> updateProgress(title, message, percent) }
        pipeline.discardPreparedSession(sessionPath)
        finishSuccess(result)
    }

    private suspend fun remux(
        request: Intent,
        title: String,
        pipeline: ExternalEditPipeline,
    ) {
        val source = sourceFrom(request)
        val outputUri = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_URI))
        val outputName = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_NAME))
        requireDistinctOutputUris(source.uri, outputUri)
        pipeline.remuxDirect(source, outputUri, outputName) { message, percent ->
            updateProgress(title, message, percent)
        }
        finishSuccess("コンテナ変換が完了しました")
    }

    private suspend fun enhanceAudio(
        request: Intent,
        title: String,
        pipeline: ExternalEditPipeline,
    ) {
        pipeline.enhanceAudioDirect(
            source = sourceFrom(request),
            outputUri = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_URI)),
            outputName = requireNotNull(request.getStringExtra(EXTRA_OUTPUT_NAME)),
            strength = DeepFilterNetStrength.valueOf(requireNotNull(request.getStringExtra(EXTRA_AUDIO_STRENGTH))),
            clarifyVoice = request.getBooleanExtra(EXTRA_CLARIFY_VOICE, false),
            normalizeVolume = request.getBooleanExtra(EXTRA_NORMALIZE_VOLUME, false),
            onProgress = { message, percent -> updateProgress(title, message, percent) },
        )
        finishSuccess("音声を補正した動画を保存しました")
    }

    private fun sourceFrom(request: Intent): PickedVideo {
        val sourceUri = requireNotNull(request.getStringExtra(EXTRA_INPUT_URI))
        val sourceName = requireNotNull(request.getStringExtra(EXTRA_INPUT_NAME))
        val sourceSize = request.getLongExtra(EXTRA_INPUT_SIZE_BYTES, -1L).takeIf { it >= 0L }
        return PickedVideo(
            uri = sourceUri,
            displayName = sourceName,
            sizeBytes = sourceSize,
        )
    }

    private fun providerUrisFor(request: Intent): List<String> = when (request.action) {
        ACTION_PREPARE_CUT -> listOfNotNull(request.getStringExtra(EXTRA_INPUT_URI))

        ACTION_CONCAT -> buildList {
            addAll(request.getStringArrayListExtra(EXTRA_INPUT_URIS).orEmpty())
            request.getStringExtra(EXTRA_OUTPUT_URI)?.let(::add)
        }

        ACTION_REMUX, ACTION_AUDIO_ENHANCEMENT -> listOfNotNull(
            request.getStringExtra(EXTRA_INPUT_URI),
            request.getStringExtra(EXTRA_OUTPUT_URI),
        )

        ACTION_CUT, ACTION_SPLIT -> buildList {
            if (request.getStringExtra(EXTRA_LOCAL_INPUT) == null) {
                request.getStringExtra(EXTRA_INPUT_URI)?.let(::add)
            }
            request.getStringExtra(EXTRA_OUTPUT_URI)?.let(::add)
        }

        else -> emptyList()
    }

    private fun resetOutputForRedelivery(request: Intent, title: String) {
        val uriString = request.getStringExtra(EXTRA_OUTPUT_URI) ?: return
        updateProgress(title, "バックグラウンド処理を再開しています")
        val uri = Uri.parse(uriString)

        if (isXFilesRemoteOutput(uri)) {
            val values = ContentValues().apply { put(REMOTE_TRUNCATE_KEY, true) }
            val updated = contentResolver.update(uri, values, null, null)
            if (updated != 1) throw IOException("SMB保存先を再開用に初期化できません")
            return
        }

        val descriptor = contentResolver.openFileDescriptor(uri, "rw")
            ?: throw IOException("再開用の保存先を開けません")
        descriptor.use {
            try {
                Os.ftruncate(it.fileDescriptor, 0L)
                Os.lseek(it.fileDescriptor, 0L, OsConstants.SEEK_SET)
            } catch (error: Throwable) {
                throw IOException("再開用の保存先を初期化できません", error)
            }
        }
    }

    private fun requireDistinctOutputUris(request: Intent) = requireDistinctOutputUris(
        requireNotNull(request.getStringExtra(EXTRA_INPUT_URI)),
        requireNotNull(request.getStringExtra(EXTRA_OUTPUT_URI)),
    )

    private fun requireDistinctOutputUris(sourceUri: String, outputUri: String) {
        require(Uri.parse(sourceUri).normalizeScheme() != Uri.parse(outputUri).normalizeScheme()) { "入力と保存先が同じです" }
    }

    private fun isXFilesRemoteOutput(uri: Uri): Boolean =
        uri.authority == XFILES_REMOTE_PROVIDER_AUTHORITY && uri.getQueryParameter("mode") == "output"

    override fun onTimeout(startId: Int, fgsType: Int) {
        val message = "バックグラウンド動画処理の上限時間に達したため停止しました"
        timeoutFailure = message
        finishFailure(message)
        processingJob?.cancel(CancellationException("Foreground media processing timed out"))
        releaseWakeLock()
        stopSelf()
    }

    override fun onDestroy() {
        if (processingJob?.isActive == true) {
            if (timeoutFailure == null) cancellationRequested = true
            processingJob?.cancel()
        }
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateProgress(title: String, message: String, progressPercent: Int? = null) {
        if (cancellationRequested) {
            getSystemService(NotificationManager::class.java).notify(
                PROGRESS_NOTIFICATION_ID,
                buildProgressNotification("ClipForge", "キャンセルしています", null),
            )
            return
        }
        ProcessingStateStore.running(title, message, progressPercent)
        getSystemService(NotificationManager::class.java)
            .notify(PROGRESS_NOTIFICATION_ID, buildProgressNotification(title, message, progressPercent))
    }

    private fun finishPrepared(message: String) {
        postResultNotification(
            title = "ClipForge・準備完了",
            message = message,
            icon = android.R.drawable.stat_sys_download_done,
        )
    }

    private fun finishSuccess(message: String) {
        ProcessingStateStore.success(message)
        postResultNotification(
            title = "ClipForge・完了",
            message = message,
            icon = android.R.drawable.stat_sys_download_done,
        )
    }

    private fun finishFailure(message: String) {
        ProcessingStateStore.failure(message)
        postResultNotification(
            title = "ClipForge・エラー",
            message = message,
            icon = android.R.drawable.stat_notify_error,
        )
    }

    private fun finishCancelled(message: String) {
        ProcessingStateStore.cancelled(message)
        postResultNotification(
            title = "ClipForge・キャンセル",
            message = message,
            icon = android.R.drawable.ic_menu_close_clear_cancel,
        )
    }

    private fun postResultNotification(title: String, message: String, icon: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        stopForeground(STOP_FOREGROUND_REMOVE)
        manager.cancel(PROGRESS_NOTIFICATION_ID)
        manager.notify(
            RESULT_NOTIFICATION_ID,
            buildResultNotification(title, message, icon),
        )
    }

    private fun clearPreviousResultNotification() {
        getSystemService(NotificationManager::class.java).cancel(RESULT_NOTIFICATION_ID)
    }

    @Suppress("NewApi")
    private fun startProcessingForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 35) {
            startForeground(
                PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
            )
        } else {
            startForeground(PROGRESS_NOTIFICATION_ID, notification)
        }
    }

    private fun buildProgressNotification(
        title: String,
        message: String,
        progressPercent: Int?,
    ): Notification {
        val builder = Notification.Builder(this, PROGRESS_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(mainActivityPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setAutoCancel(false)

        if (progressPercent != null) {
            builder.setProgress(100, progressPercent.coerceIn(0, 100), false)
        } else {
            builder.setProgress(0, 0, true)
        }

        if (message != "キャンセルしています") {
            val cancelIntent = Intent(this, ClipForgeProcessingService::class.java)
                .setAction(ACTION_CANCEL)
            val cancelPending = PendingIntent.getService(
                this,
                1,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "キャンセル",
                cancelPending,
            )
        }
        return builder.build()
    }

    private fun buildResultNotification(
        title: String,
        message: String,
        icon: Int,
    ): Notification = Notification.Builder(this, RESULT_CHANNEL_ID)
        .setSmallIcon(icon)
        .setContentTitle(title)
        .setContentText(message)
        .setStyle(Notification.BigTextStyle().bigText(message))
        .setContentIntent(mainActivityPendingIntent())
        .setOngoing(false)
        .setOnlyAlertOnce(false)
        .setCategory(Notification.CATEGORY_STATUS)
        .setAutoCancel(true)
        .build()

    private fun mainActivityPendingIntent(): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                PROGRESS_CHANNEL_ID,
                "動画処理",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "ClipForgeの結合・カット処理の進捗"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                RESULT_CHANNEL_ID,
                "処理結果",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "ClipForgeの動画処理完了・失敗通知"
            },
        )
    }

    private fun acquireWakeLock() {
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ClipForge:video-processing")
            .apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private fun releaseOutputGrant(uriString: String?) {
        val uri = uriString?.let(Uri::parse) ?: return
        runCatching {
            contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
        wakeLock = null
    }

    companion object {
        private const val PROGRESS_CHANNEL_ID = "clipforge_processing"
        private const val RESULT_CHANNEL_ID = "clipforge_task_results"
        private const val PROGRESS_NOTIFICATION_ID = 4101
        private const val RESULT_NOTIFICATION_ID = 4111
        private const val ACTION_PREPARE_CUT = "app.clipforge.action.PREPARE_CUT"
        private const val ACTION_CONCAT = "app.clipforge.action.CONCAT"
        private const val ACTION_REMUX = "app.clipforge.action.REMUX"
        private const val ACTION_AUDIO_ENHANCEMENT = "app.clipforge.action.AUDIO_ENHANCEMENT"
        private const val ACTION_CUT = "app.clipforge.action.CUT"
        private const val ACTION_SPLIT = "app.clipforge.action.SPLIT"
        private const val EXTRA_SPLIT_POINTS = "splitPoints"
        private const val ACTION_CANCEL = "app.clipforge.action.CANCEL"
        private const val EXTRA_INPUT_URI = "inputUri"
        private const val EXTRA_INPUT_NAME = "inputName"
        private const val EXTRA_INPUT_SIZE_BYTES = "inputSizeBytes"
        private const val EXTRA_INPUT_URIS = "inputUris"
        private const val EXTRA_INPUT_NAMES = "inputNames"
        private const val EXTRA_SESSION_PATH = "sessionPath"
        private const val EXTRA_LOCAL_INPUT = "localInput"
        private const val EXTRA_OUTPUT_URI = "outputUri"
        private const val EXTRA_OUTPUT_NAME = "outputName"
        private const val EXTRA_AUDIO_STRENGTH = "audioStrength"
        private const val EXTRA_CLARIFY_VOICE = "clarifyVoice"
        private const val EXTRA_NORMALIZE_VOLUME = "normalizeVolume"
        private const val EXTRA_DURATION_MS = "durationMs"
        private const val EXTRA_CUT_STARTS = "cutStarts"
        private const val EXTRA_CUT_ENDS = "cutEnds"
        private const val EXTRA_CUT_MODE = "cutMode"
        private const val XFILES_REMOTE_PROVIDER_AUTHORITY = "app.local1st.files.remotefileprovider"
        private const val REMOTE_TRUNCATE_KEY = "truncate"

        fun startPrepareCut(context: Context, source: PickedVideo) {
            val intent = Intent(context, ClipForgeProcessingService::class.java)
                .setAction(ACTION_PREPARE_CUT)
                .putSource(source)
            context.startForegroundService(intent)
        }

        fun startConcat(
            context: Context,
            inputs: List<PickedVideo>,
            outputUri: String,
            outputName: String,
        ) {
            val intent = Intent(context, ClipForgeProcessingService::class.java)
                .setAction(ACTION_CONCAT)
                .putStringArrayListExtra(EXTRA_INPUT_URIS, ArrayList(inputs.map { it.uri }))
                .putStringArrayListExtra(EXTRA_INPUT_NAMES, ArrayList(inputs.map { it.displayName }))
                .putExtra(EXTRA_OUTPUT_URI, outputUri)
                .putExtra(EXTRA_OUTPUT_NAME, outputName)
            context.startForegroundService(intent)
        }

        fun startRemux(context: Context, source: PickedVideo, outputUri: String, outputName: String) {
            require(Uri.parse(source.uri).normalizeScheme() != Uri.parse(outputUri).normalizeScheme()) { "入力と保存先が同じです" }
            val intent = Intent(context, ClipForgeProcessingService::class.java)
                .setAction(ACTION_REMUX)
                .putSource(source)
                .putExtra(EXTRA_OUTPUT_URI, outputUri)
                .putExtra(EXTRA_OUTPUT_NAME, outputName)
            context.startForegroundService(intent)
        }

        fun startAudioEnhancement(
            context: Context,
            source: PickedVideo,
            outputUri: String,
            outputName: String,
            settings: AudioEnhancementSettings,
        ) {
            val intent = Intent(context, ClipForgeProcessingService::class.java)
                .setAction(ACTION_AUDIO_ENHANCEMENT)
                .putSource(source)
                .putExtra(EXTRA_OUTPUT_URI, outputUri)
                .putExtra(EXTRA_OUTPUT_NAME, outputName)
                .putExtra(EXTRA_AUDIO_STRENGTH, settings.strength.name)
                .putExtra(EXTRA_CLARIFY_VOICE, settings.clarifyVoice)
                .putExtra(EXTRA_NORMALIZE_VOLUME, settings.normalizeVolume)
            context.startForegroundService(intent)
        }

        fun startSplit(
            context: Context,
            source: PickedVideo,
            sessionPath: String,
            localInputPath: String?,
            outputTreeUri: String,
            outputName: String,
            durationMs: Long,
            points: List<Long>,
        ) {
            require(points.isNotEmpty()) { "分割点がありません" }
            val intent = Intent(context, ClipForgeProcessingService::class.java)
                .setAction(ACTION_SPLIT)
                .putSource(source)
                .putExtra(EXTRA_SESSION_PATH, sessionPath)
                .putExtra(EXTRA_OUTPUT_URI, outputTreeUri)
                .putExtra(EXTRA_OUTPUT_NAME, outputName)
                .putExtra(EXTRA_DURATION_MS, durationMs)
                .putExtra(EXTRA_SPLIT_POINTS, points.toLongArray())
            localInputPath?.let { intent.putExtra(EXTRA_LOCAL_INPUT, it) }
            context.startForegroundService(intent)
        }

        fun startCut(
            context: Context,
            source: PickedVideo,
            sessionPath: String,
            localInputPath: String?,
            outputUri: String,
            outputName: String,
            durationMs: Long,
            cutRanges: List<MediaSegment>,
            cutMode: CutMode,
        ) {
            require(cutRanges.isNotEmpty()) { "削除する範囲がありません" }
            val intent = Intent(context, ClipForgeProcessingService::class.java)
                .setAction(ACTION_CUT)
                .putSource(source)
                .putExtra(EXTRA_SESSION_PATH, sessionPath)
                .putExtra(EXTRA_OUTPUT_URI, outputUri)
                .putExtra(EXTRA_OUTPUT_NAME, outputName)
                .putExtra(EXTRA_DURATION_MS, durationMs)
                .putExtra(EXTRA_CUT_STARTS, cutRanges.map(MediaSegment::startMs).toLongArray())
                .putExtra(EXTRA_CUT_ENDS, cutRanges.map(MediaSegment::endMs).toLongArray())
                .putExtra(EXTRA_CUT_MODE, cutMode.name)
            localInputPath?.let { intent.putExtra(EXTRA_LOCAL_INPUT, it) }
            context.startForegroundService(intent)
        }

        fun cancelProcessing(context: Context) {
            context.startService(
                Intent(context, ClipForgeProcessingService::class.java).setAction(ACTION_CANCEL),
            )
        }

        private fun Intent.putSource(source: PickedVideo): Intent =
            putExtra(EXTRA_INPUT_URI, source.uri)
                .putExtra(EXTRA_INPUT_NAME, source.displayName)
                .putExtra(EXTRA_INPUT_SIZE_BYTES, source.sizeBytes ?: -1L)
    }
}
