package com.antigravity.control

import android.app.Application
import com.antigravity.control.data.ai.GeminiAgentEngine
import com.antigravity.control.data.bridge.DesktopBridgeClient
import com.antigravity.control.data.drive.DriveSyncManager
import com.antigravity.control.data.drive.GoogleDriveApi
import com.antigravity.control.data.drive.GoogleDriveAuth
import com.antigravity.control.data.github.GitHubApiClient
import com.antigravity.control.data.local.ConversationStore
import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.local.WorkspaceStorage
import com.antigravity.control.data.models.ModelCatalogManager
import com.antigravity.control.data.quota.QuotaRepository
import com.antigravity.control.system.AppUpdateManager
import com.antigravity.control.system.DriveSyncWorker
import com.antigravity.control.system.NotificationHelper
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AntigravityApp : Application() {

    lateinit var httpClient: OkHttpClient
        private set
    lateinit var prefs: PreferencesStore
        private set
    lateinit var workspaceStorage: WorkspaceStorage
        private set
    lateinit var conversationStore: ConversationStore
        private set
    lateinit var googleDriveAuth: GoogleDriveAuth
        private set
    lateinit var googleDriveApi: GoogleDriveApi
        private set
    lateinit var driveSyncManager: DriveSyncManager
        private set
    lateinit var geminiAgentEngine: GeminiAgentEngine
        private set
    lateinit var desktopBridgeClient: DesktopBridgeClient
        private set
    lateinit var appUpdateManager: AppUpdateManager
        private set
    lateinit var quotaRepository: QuotaRepository
        private set
    lateinit var modelCatalogManager: ModelCatalogManager
        private set
    lateinit var gitHubApiClient: GitHubApiClient
        private set

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannels(this)

        httpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        prefs = PreferencesStore(this)
        workspaceStorage = WorkspaceStorage(this).apply { ensureSampleProjectIfEmpty() }
        conversationStore = ConversationStore(this)
        googleDriveAuth = GoogleDriveAuth(prefs, httpClient)
        googleDriveApi = GoogleDriveApi(googleDriveAuth, httpClient)
        driveSyncManager = DriveSyncManager(prefs, googleDriveApi, workspaceStorage)
        modelCatalogManager = ModelCatalogManager(this, prefs, googleDriveApi, httpClient)
        geminiAgentEngine = GeminiAgentEngine(prefs, workspaceStorage, driveSyncManager, modelCatalogManager, httpClient)
        desktopBridgeClient = DesktopBridgeClient(httpClient)
        appUpdateManager = AppUpdateManager(this, httpClient)
        quotaRepository = QuotaRepository(this, prefs, googleDriveApi, httpClient)
        gitHubApiClient = GitHubApiClient(httpClient)

        // Automatic background storage hygiene: reclaim stale APKs, legacy duplicate snapshots & enforce LRU cache cap
        Thread {
            runCatching {
                appUpdateManager.cleanupObsoleteApkCache(BuildConfig.VERSION_NAME)
                workspaceStorage.pruneRedundantSnapshots()
                val s = prefs.settings.value
                if (s.cloudFirstMinimalStorage) {
                    workspaceStorage.enforceCacheBudget(s.maxLocalCacheMb)
                }
            }
        }.start()

        DriveSyncWorker.schedule(this)
    }
}
