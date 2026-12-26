package tv.darshini.app

import android.app.Application
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import tv.darshini.app.diagnostics.CrashReportStore
import tv.darshini.app.diagnostics.RuntimeDiagnosticsManager
import tv.darshini.app.update.GitHubReleaseChecker
import tv.darshini.app.ui.accessibility.isReducedMotionEnabled
import tv.darshini.data.remote.jellyfin.JellyfinImageAuthInterceptor
import tv.darshini.data.preferences.PreferencesRepository
import tv.darshini.domain.model.Result
import tv.darshini.domain.model.SyncCadence
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath

import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import tv.darshini.data.manager.recording.RecordingReconcileWorker
import tv.darshini.data.sync.ProviderSyncWorker
import tv.darshini.data.sync.XtreamIndexWorker
import tv.darshini.player.timeshift.TimeshiftDiskManager
import javax.inject.Inject
import okhttp3.OkHttpClient

@HiltAndroidApp
class StreamVaultApp : Application(), SingletonImageLoader.Factory {
    private val runtimeDiagnosticsManager by lazy { RuntimeDiagnosticsManager(this) }
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var databaseMaintenanceManager: tv.darshini.data.sync.DatabaseMaintenanceManager

    @Inject
    lateinit var gitHubReleaseChecker: GitHubReleaseChecker

    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var jellyfinImageAuthInterceptor: JellyfinImageAuthInterceptor

    private val imageOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .addInterceptor(jellyfinImageAuthInterceptor)
            .build()
    }

    override fun onCreate() {
        Log.i("ColdStartDbg", "StreamVaultApp.onCreate START t=${System.currentTimeMillis()}")
        super.onCreate()
        CrashReportStore.install(this)
        runtimeDiagnosticsManager.start()
        applicationScope.launch {
            // Clean up any timeshift temp directories left behind by crashes, OOM kills, or
            // force-stops from the previous run. activeSessionDir = null means wipe everything.
            TimeshiftDiskManager(applicationContext).cleanupStaleDirectories(activeSessionDir = null)
        }
        applicationScope.launch {
            refreshCachedAppUpdateIfNeeded()
        }
        
        // Schedule daily data maintenance: EPG pruning, stale-favorite cleanup, and DB compaction checks.
        // BLD-H02: Require network + device idle so the worker doesn't drain battery.
        val gcConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .setRequiresDeviceIdle(true)
            .build()

        val gcWorkRequest = PeriodicWorkRequestBuilder<tv.darshini.data.sync.SyncWorker>(24, java.util.concurrent.TimeUnit.HOURS)
            .setConstraints(gcConstraints)
            .build()
            
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "DataMaintenanceWorker",
            ExistingPeriodicWorkPolicy.KEEP,
            gcWorkRequest
        )

        applicationScope.launch {
            val cadence = preferencesRepository.providerSyncCadence.first()
            if (cadence == SyncCadence.MANUAL) {
                // Honest "manual": no launch refresh and no recurring background catalog sync.
                ProviderSyncWorker.cancelPeriodic(this@StreamVaultApp)
            } else {
                ProviderSyncWorker.enqueuePeriodic(this@StreamVaultApp)
                val now = System.currentTimeMillis()
                val lastSync = preferencesRepository.lastLaunchSyncTimestamp.first() ?: 0L
                // Sync only sections whose top-level destination is visible. For "Every launch" the
                // user narrows this further via the Sync Content checkboxes; other cadences sync all visible.
                val visibleSections = visibleSyncSections(preferencesRepository.appTopLevelDestinations.first())
                val startSections = if (cadence == SyncCadence.EVERY_LAUNCH) {
                    preferencesRepository.syncOnStartSections.first() intersect visibleSections
                } else {
                    visibleSections
                }
                if (startSections.isNotEmpty() && cadence.isLaunchSyncDue(lastSync, now)) {
                    preferencesRepository.setLastLaunchSyncTimestamp(now)
                    ProviderSyncWorker.enqueueLaunchStaleCheck(
                        this@StreamVaultApp,
                        force = true,
                        sections = startSections
                    )
                }
            }
        }
        applicationScope.launch {
            // Push-only Drive sync; MANUAL cancels the periodic work outright.
            tv.darshini.data.sync.DriveBackupWorker.enqueuePeriodic(
                this@StreamVaultApp,
                preferencesRepository.driveSyncCadence.first()
            )
        }
        applicationScope.launch {
            // Heal a search index that lost titles, so search finds everything in the catalog.
            databaseMaintenanceManager.repairSearchIndexIfStale()
        }
        XtreamIndexWorker.enqueuePeriodic(this)
        XtreamIndexWorker.enqueueLaunchStaleCheck(this)
        RecordingReconcileWorker.enqueuePeriodic(this)
        RecordingReconcileWorker.enqueueOneShot(this)
        Log.i("ColdStartDbg", "StreamVaultApp.onCreate END t=${System.currentTimeMillis()}")
    }

    override fun onTerminate() {
        runtimeDiagnosticsManager.stop()
        super.onTerminate()
    }

    private suspend fun refreshCachedAppUpdateIfNeeded() {
        val autoCheckEnabled = preferencesRepository.autoCheckAppUpdates.first()
        if (!autoCheckEnabled) {
            return
        }

        // Every launch: the startup update dialog reads this cache. One GitHub API call per cold start.
        preferencesRepository.setLastAppUpdateCheckTimestamp(System.currentTimeMillis())
        when (val result = gitHubReleaseChecker.fetchLatestRelease()) {
            is Result.Success -> {
                preferencesRepository.setCachedAppUpdateRelease(
                    versionName = result.data.versionName,
                    versionCode = result.data.versionCode,
                    releaseUrl = result.data.releaseUrl,
                    downloadUrl = result.data.downloadUrl,
                    releaseNotes = result.data.releaseNotes,
                    publishedAt = result.data.publishedAt
                )
            }
            else -> Unit
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { imageOkHttpClient }
                    )
                )
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.15) // Conservative TV memory cache
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(this.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(1024L * 1024L * 100L) // 100MB disk cache
                    .build()
            }
            // Limit concurrent decoding and fetching to 6 for TV hardware constraints
            .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(6))
            .decoderCoroutineContext(Dispatchers.Default.limitedParallelism(4))
            .crossfade(!isReducedMotionEnabled(context))
            .build()
    }
}
