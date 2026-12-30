package com.antigravity.control

import android.app.Application
import com.antigravity.control.data.ai.GeminiAgentEngine
import com.antigravity.control.data.bridge.DesktopBridgeClient
import com.antigravity.control.data.bridge.DuoRelayClient
import com.antigravity.control.data.drive.DriveSyncManager
import com.antigravity.control.data.drive.GoogleDriveApi
import com.antigravity.control.data.drive.GoogleDriveAuth
import com.antigravity.control.data.github.GitHubApiClient
import com.antigravity.control.data.local.ConversationStore
import com.antigravity.control.data.local.MediaCacheManager
import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.local.WorkspaceStorage
import com.antigravity.control.data.models.ModelCatalogManager
import com.antigravity.control.data.quota.QuotaRepository
import com.antigravity.control.system.AppLogger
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
    lateinit var duoRelayClient: DuoRelayClient
        private set
    lateinit var appUpdateManager: AppUpdateManager
        private set
    lateinit var quotaRepository: QuotaRepository
        private set
    lateinit var modelCatalogManager: ModelCatalogManager
        private set
    lateinit var gitHubApiClient: GitHubApiClient
        private set
    lateinit var mediaCacheManager: MediaCacheManager
        private set

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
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
        duoRelayClient = DuoRelayClient(httpClient)
        appUpdateManager = AppUpdateManager(this, httpClient)
        quotaRepository = QuotaRepository(this, prefs, googleDriveApi, httpClient)
        gitHubApiClient = GitHubApiClient(httpClient)
        mediaCacheManager = MediaCacheManager(this, httpClient)

        DriveSyncWorker.schedule(this)
    }
}
