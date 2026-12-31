package com.antigravity.control.data.bridge

import com.antigravity.control.data.model.ComposerAttachment
import com.antigravity.control.data.model.ComposerLinkChip
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.DiffFile
import com.antigravity.control.data.model.DriveSearchItem
import com.antigravity.control.data.model.LiveSyncedPrefs
import com.antigravity.control.data.model.LiveTimerState
import com.antigravity.control.data.model.PairedComputer
import com.antigravity.control.data.model.PendingApproval
import com.antigravity.control.data.model.PendingReviewChanges
import com.antigravity.control.data.model.QueuedMessageItem
import com.antigravity.control.data.model.RemoteDraftAttachment
import com.antigravity.control.data.model.UploadedAttachmentRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class BridgeHealth(
    val online: Boolean,
    val viaTailscale: Boolean,
    val viaInternetTunnel: Boolean = false,
    val viaDuoRelay: Boolean = false,
    val duoRelayReady: Boolean = false,
    val nativeWindowOpen: Boolean = false,
    val tunnelUrl: String? = null,
    val deviceName: String = "",
    val agyVersion: String? = null,
    val windowsAppVersion: String? = null,
    val protocolVersion: Int = 1,
    val projectCount: Int = 0
)

data class BridgeStreamEvent(
    val type: String,
    val runId: String? = null,
    val kind: String? = null,
    val text: String = "",
    val exitCode: Int? = null,
    val isDelta: Boolean = false,
    val conversationId: String? = null,
    val stepType: String? = null,
    val stepState: String? = null,
    val focusHint: String? = null,
    val finalResponse: String? = null,
    val pendingApproval: PendingApproval? = null,
    val percent: Int? = null,
    val phase: String? = null,
    val verified: Boolean? = null,
    val error: String? = null,
    val clientReqId: String? = null
)

class DesktopBridgeClient(private val baseHttp: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true }
    private val fastHttp = baseHttp.newBuilder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(4000, TimeUnit.MILLISECONDS)
        .build()

    private val tunnelHttp = baseHttp.newBuilder()
        .connectTimeout(4500, TimeUnit.MILLISECONDS)
        .readTimeout(6000, TimeUnit.MILLISECONDS)
        .build()

    // Dedicated low-latency WebSocket client with 12s RFC6455 ping keepalive (prevents Huawei HarmonyOS silent TCP kills!)
    private val wsHttp = baseHttp.newBuilder()
        .connectTimeout(4000, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * 3-Tier Smart Auto-Failover Health Check:
     * 1) Direct LAN (< 5ms at home Wi-Fi)
     * 2) Direct Tailscale VPN (encrypted mesh)
     * 3) Worldwide Cloudflare HTTPS/WSS Tunnel (`https://<id>.trycloudflare.com`, works anywhere on Earth over 4G/5G!)
     */
    suspend fun checkHealth(pc: PairedComputer): BridgeHealth = withContext(Dispatchers.IO) {
        data class ProbeTarget(val baseUrl: String, val viaTs: Boolean, val viaInet: Boolean, val client: OkHttpClient)
        val targets = buildList {
            if (pc.lanHost.isNotBlank()) add(ProbeTarget("http://${pc.lanHost}:${pc.port}", false, false, fastHttp))
            if (!pc.tailscaleHost.isNullOrBlank()) add(ProbeTarget("http://${pc.tailscaleHost}:${pc.port}", true, false, fastHttp))
            if (!pc.tunnelUrl.isNullOrBlank() && pc.tunnelUrl.startsWith("http", ignoreCase = true)) {
                add(ProbeTarget(pc.tunnelUrl.trim().trimEnd('/'), false, true, tunnelHttp))
            }
        }

        for (target in targets) {
            val req = Request.Builder()
                .url("${target.baseUrl}/api/health")
                .header("Authorization", "Bearer ${pc.token}")
                .build()
            val health = runCatching {
                target.client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                    val liveTunnel = obj["tunnelUrl"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http", true) }
                    BridgeHealth(
                        online = true,
                        viaTailscale = target.viaTs,
                        viaInternetTunnel = target.viaInet,
                        duoRelayReady = obj["duoRelayReady"]?.jsonPrimitive?.content == "true",
                        nativeWindowOpen = obj["nativeWindowOpen"]?.jsonPrimitive?.content == "true",
                        tunnelUrl = liveTunnel ?: pc.tunnelUrl,
                        deviceName = obj["deviceName"]?.jsonPrimitive?.content ?: pc.name,
                        agyVersion = obj["agyVersion"]?.jsonPrimitive?.content,
                        windowsAppVersion = obj["appVersion"]?.jsonPrimitive?.content,
                        protocolVersion = obj["protocolVersion"]?.jsonPrimitive?.intOrNull ?: 1,
                        projectCount = obj["projectCount"]?.jsonPrimitive?.intOrNull ?: 0
                    )
                }
            }.getOrNull()
            if (health != null) return@withContext health
        }

        BridgeHealth(online = false, viaTailscale = false, viaInternetTunnel = false, tunnelUrl = pc.tunnelUrl, deviceName = pc.name)
    }

    suspend fun listProjects(pc: PairedComputer): List<String> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${pc.activeBaseUrl()}/api/projects")
            .header("Authorization", "Bearer ${pc.token}")
            .build()
        runCatching {
            fastHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                val arr = json.parseToJsonElement(res.body?.string().orEmpty())
                    .jsonObject["projects"]?.jsonArray ?: return@use emptyList()
                arr.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.content?.takeIf { n -> n.isNotBlank() } }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun getGitDiff(pc: PairedComputer, projectName: String): List<DiffFile> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(projectName, "UTF-8")
        val req = Request.Builder()
            .url("${pc.activeBaseUrl()}/api/projects/$encoded/diff")
            .header("Authorization", "Bearer ${pc.token}")
            .build()
        baseHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("Bridge diff lỗi (${res.code})")
            val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
            val arr = obj["files"]?.jsonArray ?: return@use emptyList()
            arr.map { item ->
                val f = item.jsonObject
                DiffFile(
                    path = f["path"]?.jsonPrimitive?.content.orEmpty(),
                    status = f["status"]?.jsonPrimitive?.content ?: "MODIFIED",
                    additions = f["additions"]?.jsonPrimitive?.intOrNull ?: 0,
                    deletions = f["deletions"]?.jsonPrimitive?.intOrNull ?: 0,
                    diff = f["diff"]?.jsonPrimitive?.content.orEmpty()
                )
            }
        }
    }

    /**
     * Streams an Android attachment (image, audio, video, document) to PC Bridge `/api/native/upload`
     * with exact byte-level progress and SHA-256 verification before Antigravity Zin presses Send!
     */
    suspend fun uploadAttachment(
        pc: PairedComputer,
        batchId: String,
        attachment: ComposerAttachment,
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<UploadedAttachmentRef> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(attachment.localPath)
            require(file.exists() && file.isFile) { "Không tìm thấy tệp đính kèm ${attachment.name}" }
            val totalBytes = file.length()
            val sha256 = run {
                val md = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            }
            val encName = URLEncoder.encode(attachment.name, "UTF-8")
            val encMime = URLEncoder.encode(attachment.mimeType, "UTF-8")
            val encBatch = URLEncoder.encode(batchId, "UTF-8")
            val mediaType = runCatching { attachment.mimeType.toMediaType() }.getOrDefault("application/octet-stream".toMediaType())

            val body = object : RequestBody() {
                override fun contentType() = mediaType
                override fun contentLength() = totalBytes
                override fun writeTo(sink: BufferedSink) {
                    var sent = 0L
                    var lastReport = 0L
                    file.inputStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            sink.write(buf, 0, read)
                            sent += read
                            if (sent - lastReport >= 24_576L || sent == totalBytes) {
                                lastReport = sent
                                onProgress(sent, totalBytes)
                            }
                        }
                    }
                }
            }

            val req = Request.Builder()
                .url("${pc.activeBaseUrl()}/api/native/upload?name=$encName&mime=$encMime&batchId=$encBatch&size=$totalBytes&sha256=$sha256")
                .header("Authorization", "Bearer ${pc.token}")
                .post(body)
                .build()

            val uploadClient = baseHttp.newBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()

            uploadClient.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("Tải lên ${attachment.name} thất bại (${res.code}): $raw")
                val obj = json.parseToJsonElement(raw).jsonObject
                if (obj["ok"]?.jsonPrimitive?.content != "true") {
                    error(obj["error"]?.jsonPrimitive?.content ?: "Xác minh tệp thất bại")
                }
                UploadedAttachmentRef(
                    name = obj["name"]?.jsonPrimitive?.content ?: attachment.name,
                    mimeType = obj["mimeType"]?.jsonPrimitive?.content ?: attachment.mimeType,
                    sizeBytes = obj["sizeBytes"]?.jsonPrimitive?.content?.toLongOrNull() ?: totalBytes,
                    sha256 = obj["sha256"]?.jsonPrimitive?.content ?: sha256,
                    localPath = obj["localPath"]?.jsonPrimitive?.content.orEmpty()
                )
            }
        }
    }

    suspend fun triggerPcDriveSync(pc: PairedComputer): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${pc.activeBaseUrl()}/api/sync")
            .header("Authorization", "Bearer ${pc.token}")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        baseHttp.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("Lỗi gọi PC sync (${res.code}): $raw")
            raw
        }
    }

    /**
     * Fetches official Antigravity PC sessions mirrored in real time by `Antigravity Control Support`.
     */
    suspend fun fetchNativeSessions(pc: PairedComputer): List<ConversationThread> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${pc.activeBaseUrl()}/api/native/sessions")
            .header("Authorization", "Bearer ${pc.token}")
            .build()
        runCatching {
            fastHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                val arr = obj["sessions"]?.jsonArray ?: return@use emptyList()
                arr.mapNotNull { elem ->
                    runCatching { json.decodeFromJsonElement<ConversationThread>(elem) }.getOrNull()
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchNativeSessionDetail(pc: PairedComputer, sessionId: String): ConversationThread? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(sessionId, "UTF-8")
        val req = Request.Builder()
            .url("${pc.activeBaseUrl()}/api/native/sessions/$encoded")
            .header("Authorization", "Bearer ${pc.token}")
            .build()
        runCatching {
            fastHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val elem = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject["session"] ?: return@use null
                json.decodeFromJsonElement<ConversationThread>(elem)
            }
        }.getOrNull()
    }

    /**
     * Sends a follow-up prompt from Android back to an official Antigravity PC session / PC Bridge inbox.
     */
    suspend fun sendNativeSessionReply(
        pc: PairedComputer,
        sessionId: String,
        prompt: String,
        projectName: String?,
        model: String,
        effort: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(sessionId, "UTF-8")
            val body = buildJsonObject {
                put("prompt", prompt)
                if (!projectName.isNullOrBlank()) put("projectName", projectName)
                put("model", model)
                put("effort", effort)
            }.toString()
            val req = Request.Builder()
                .url("${pc.activeBaseUrl()}/api/native/sessions/$encoded/reply")
                .header("Authorization", "Bearer ${pc.token}")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            baseHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("PC Bridge trả lỗi (${res.code}): $raw")
                val obj = json.parseToJsonElement(raw).jsonObject
                val mode = obj["mode"]?.jsonPrimitive?.content.orEmpty()
                val msg = obj["message"]?.jsonPrimitive?.content
                when {
                    mode == "agy_cli" -> "Đã gửi lệnh chạy trực tiếp bằng agy CLI trên ${pc.name}!"
                    !msg.isNullOrBlank() -> msg
                    else -> "Đã gửi lệnh sang ${pc.name} thành công."
                }
            }
        }
    }

    /**
     * Maintains a sub-second real-time LAN/VPN/Global Internet WSS mirror stream of official
     * Antigravity PC sessions AND 2-way synced Model/Effort/Permission/Project preferences!
     */
    fun connectLiveMirror(
        pc: PairedComputer,
        onSnapshot: (List<ConversationThread>) -> Unit,
        onSessionUpdate: (ConversationThread) -> Unit,
        onPrefsUpdate: (LiveSyncedPrefs) -> Unit = {},
        onLiveDraftUpdate: (text: String, cursorStart: Int, cursorEnd: Int, chips: List<ComposerLinkChip>, source: String) -> Unit = { _, _, _, _, _ -> },
        onLiveDraftCleared: () -> Unit = {},
        onLiveDraftAttachmentsUpdate: (List<RemoteDraftAttachment>) -> Unit = {},
        onQueuedMessagesUpdate: (List<QueuedMessageItem>) -> Unit = {},
        onQueuedMessageAck: (action: String, index: Int, text: String, ok: Boolean, error: String?) -> Unit = { _, _, _, _, _ -> },
        onLiveTimerUpdate: (LiveTimerState, serverNowMs: Long) -> Unit = { _, _ -> },
        onServerClockSample: (Long) -> Unit = {},
        onPendingChangesUpdate: (PendingReviewChanges) -> Unit = {},
        onQuotaUpdate: (String) -> Unit = {},
        onClosed: () -> Unit
    ): WebSocket {
        val req = Request.Builder()
            .url(pc.activeWsUrl())
            .build()
        return wsHttp.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"subscribe_live"}""")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = json.parseToJsonElement(text).jsonObject
                    val serverNow = obj["serverNowMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                    if (serverNow > 0L) onServerClockSample(serverNow)

                    when (obj["type"]?.jsonPrimitive?.content) {
                        "native_sessions_snapshot" -> {
                            val arr = obj["sessions"]?.jsonArray
                            if (arr != null) {
                                val list = arr.mapNotNull { elem ->
                                    runCatching { json.decodeFromJsonElement<ConversationThread>(elem) }.getOrNull()
                                }
                                if (list.isNotEmpty()) onSnapshot(list)
                            }
                            val lp = obj["livePrefs"]
                            if (lp != null) {
                                runCatching { json.decodeFromJsonElement<LiveSyncedPrefs>(lp) }
                                    .getOrNull()?.let(onPrefsUpdate)
                            }
                            val draft = obj["liveDraft"]?.jsonPrimitive?.content
                            val snapChips = obj["liveDraftChips"]?.jsonArray?.mapNotNull { elem ->
                                runCatching { json.decodeFromJsonElement<ComposerLinkChip>(elem) }.getOrNull()
                            }.orEmpty()
                            if (draft != null) {
                                val cStart = obj["liveDraftCursorStart"]?.jsonPrimitive?.intOrNull ?: draft.length
                                val cEnd = obj["liveDraftCursorEnd"]?.jsonPrimitive?.intOrNull ?: cStart
                                if (draft.isNotEmpty() || cStart > 0 || snapChips.isNotEmpty()) {
                                    onLiveDraftUpdate(draft, cStart, cEnd, snapChips, "pc")
                                }
                            }
                            val snapAtts = obj["liveDraftAttachments"]?.jsonArray?.mapNotNull { elem ->
                                runCatching { json.decodeFromJsonElement<RemoteDraftAttachment>(elem) }.getOrNull()
                            }
                            if (snapAtts != null) {
                                onLiveDraftAttachmentsUpdate(snapAtts)
                            }
                            val qArr = obj["queuedMessages"]?.jsonArray
                            if (qArr != null) {
                                val qList = qArr.mapNotNull { elem ->
                                    runCatching { json.decodeFromJsonElement<QueuedMessageItem>(elem) }.getOrNull()
                                }
                                onQueuedMessagesUpdate(qList)
                            }
                            val lt = obj["liveTimer"]
                            if (lt != null && lt.toString() != "null") {
                                runCatching { json.decodeFromJsonElement<LiveTimerState>(lt) }
                                    .getOrNull()?.let { onLiveTimerUpdate(it, if (serverNow > 0L) serverNow else System.currentTimeMillis()) }
                            }
                            val pcPending = obj["pendingChanges"]
                            if (pcPending != null) {
                                runCatching { json.decodeFromJsonElement<PendingReviewChanges>(pcPending) }
                                    .getOrNull()?.let(onPendingChangesUpdate)
                            }
                            val qSnap = obj["quota"]
                            if (qSnap != null && qSnap.toString() != "null") {
                                onQuotaUpdate(qSnap.toString())
                            }
                        }
                        "quota_update", "quota_switch_ack" -> {
                            val qSnap = obj["quota"]
                            if (qSnap != null && qSnap.toString() != "null") {
                                onQuotaUpdate(qSnap.toString())
                            }
                        }
                        "native_session_update" -> {
                            val elem = obj["session"] ?: return
                            val session = runCatching { json.decodeFromJsonElement<ConversationThread>(elem) }.getOrNull()
                            if (session != null) {
                                if (session.serverNowMs > 0L) onServerClockSample(session.serverNowMs)
                                onSessionUpdate(session)
                            }
                        }
                        "live_prefs_update" -> {
                            val elem = obj["prefs"] ?: return
                            val prefs = runCatching { json.decodeFromJsonElement<LiveSyncedPrefs>(elem) }.getOrNull()
                            if (prefs != null) onPrefsUpdate(prefs)
                        }
                        "live_draft_update" -> {
                            val draftText = obj["text"]?.jsonPrimitive?.content ?: ""
                            val cStart = obj["cursorStart"]?.jsonPrimitive?.intOrNull ?: draftText.length
                            val cEnd = obj["cursorEnd"]?.jsonPrimitive?.intOrNull ?: cStart
                            val chips = obj["chips"]?.jsonArray?.mapNotNull { elem ->
                                runCatching { json.decodeFromJsonElement<ComposerLinkChip>(elem) }.getOrNull()
                            }.orEmpty()
                            val src = obj["source"]?.jsonPrimitive?.content ?: "pc"
                            val cleared = obj["cleared"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
                            if (cleared && draftText.isEmpty()) {
                                onLiveDraftCleared()
                            } else {
                                onLiveDraftUpdate(draftText, cStart, cEnd, chips, src)
                            }
                        }
                        "live_draft_attachments_update" -> {
                            val arr = obj["attachments"]?.jsonArray
                            val list = arr?.mapNotNull { elem ->
                                runCatching { json.decodeFromJsonElement<RemoteDraftAttachment>(elem) }.getOrNull()
                            }.orEmpty()
                            onLiveDraftAttachmentsUpdate(list)
                        }
                        "queued_message_ack" -> {
                            val act = obj["action"]?.jsonPrimitive?.content.orEmpty()
                            val idx = obj["index"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                            val txt = obj["text"]?.jsonPrimitive?.content.orEmpty()
                            val ok = obj["ok"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
                            val err = obj["error"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                            onQueuedMessageAck(act, idx, txt, ok, err)
                        }
                        "queued_messages_update" -> {
                            val snapAtts = obj["liveDraftAttachments"]?.jsonArray?.mapNotNull { elem ->
                                runCatching { json.decodeFromJsonElement<RemoteDraftAttachment>(elem) }.getOrNull()
                            }
                            if (snapAtts != null) {
                                onLiveDraftAttachmentsUpdate(snapAtts)
                            }
                            val qArr = obj["queuedMessages"]?.jsonArray
                            val qList = qArr?.mapNotNull { elem ->
                                runCatching { json.decodeFromJsonElement<QueuedMessageItem>(elem) }.getOrNull()
                            }.orEmpty()
                            onQueuedMessagesUpdate(qList)
                        }
                        "live_timer_update" -> {
                            val lt = obj["liveTimer"]
                            if (lt != null && lt.toString() != "null") {
                                runCatching { json.decodeFromJsonElement<LiveTimerState>(lt) }
                                    .getOrNull()?.let { onLiveTimerUpdate(it, if (serverNow > 0L) serverNow else System.currentTimeMillis()) }
                            }
                        }
                        "pending_changes_update", "review_changes_ack" -> {
                            val pcPending = obj["pendingChanges"] ?: return
                            runCatching { json.decodeFromJsonElement<PendingReviewChanges>(pcPending) }
                                .getOrNull()?.let(onPendingChangesUpdate)
                        }
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onClosed()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onClosed()
            }
        })
    }

    fun buildSyncPrefsWsPayload(prefs: LiveSyncedPrefs): String = buildJsonObject {
        put("type", "sync_prefs")
        put("prefs", json.parseToJsonElement(json.encodeToString(prefs)))
    }.toString()

    fun buildLiveDraftWsPayload(text: String, cursorStart: Int = -1, cursorEnd: Int = -1, project: String? = null): String = buildJsonObject {
        put("type", "live_draft")
        put("text", text.take(8000))
        if (cursorStart >= 0) put("cursorStart", cursorStart)
        if (cursorEnd >= 0) put("cursorEnd", cursorEnd)
        if (!project.isNullOrBlank()) put("project", project)
    }.toString()

    fun buildLiveDraftAttachWsPayload(action: String, attachmentPaths: List<String> = emptyList(), index: Int = 0): String = buildJsonObject {
        put("type", "live_draft_attach")
        put("action", action)
        if (attachmentPaths.isNotEmpty()) {
            put("attachmentPaths", JsonArray(attachmentPaths.map { JsonPrimitive(it) }))
        }
        put("index", index)
    }.toString()

    fun buildQueuedMessageActionWsPayload(action: String, index: Int, text: String = ""): String = buildJsonObject {
        put("type", "queued_message_action")
        put("action", action)
        put("index", index.coerceAtLeast(0))
        if (text.isNotBlank()) put("text", text)
    }.toString()

    fun buildFocusConversationWsPayload(conversationId: String?, title: String?, project: String?): String = buildJsonObject {
        put("type", "focus_conversation")
        if (!conversationId.isNullOrBlank()) put("conversationId", conversationId)
        if (!title.isNullOrBlank()) put("title", title)
        if (!project.isNullOrBlank()) put("project", project)
    }.toString()

    fun buildNewConversationWsPayload(): String = buildJsonObject {
        put("type", "new_conversation")
    }.toString()

    fun buildQuotaPrefsWsPayload(refreshIntervalSeconds: Int, showClaude: Boolean): String = buildJsonObject {
        put("type", "quota_update_prefs")
        put("prefs", buildJsonObject {
            put("refreshIntervalSeconds", refreshIntervalSeconds.coerceAtLeast(30))
            put("showClaude", showClaude)
        })
    }.toString()

    fun buildReviewChangesActionWsPayload(action: String, project: String?): String = buildJsonObject {
        put("type", "review_changes_action")
        put("action", action)
        if (!project.isNullOrBlank()) put("project", project)
    }.toString()

    suspend fun searchDriveFiles(pc: PairedComputer, query: String, limit: Int = 25): List<DriveSearchItem> = withContext(Dispatchers.IO) {
        runCatching {
            val encQ = URLEncoder.encode(query.trim(), "UTF-8")
            val req = Request.Builder()
                .url("${pc.activeBaseUrl()}/api/drive/search?q=$encQ&limit=$limit")
                .header("Authorization", "Bearer ${pc.token}")
                .build()
            fastHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching emptyList()
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                obj["files"]?.jsonArray?.mapNotNull { elem ->
                    runCatching { json.decodeFromJsonElement<DriveSearchItem>(elem) }.getOrNull()
                }.orEmpty()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchDriveFileMeta(pc: PairedComputer, fileId: String): DriveSearchItem? = withContext(Dispatchers.IO) {
        runCatching {
            val encId = URLEncoder.encode(fileId.trim(), "UTF-8")
            val req = Request.Builder()
                .url("${pc.activeBaseUrl()}/api/drive/meta?id=$encId")
                .header("Authorization", "Bearer ${pc.token}")
                .build()
            fastHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                val f = obj["file"] ?: return@runCatching null
                if (f.toString() == "null") null else json.decodeFromJsonElement<DriveSearchItem>(f)
            }
        }.getOrNull()
    }

    suspend fun postLivePrefs(pc: PairedComputer, prefs: LiveSyncedPrefs): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val body = buildJsonObject {
                put("prefs", json.parseToJsonElement(json.encodeToString(prefs)))
            }.toString()
            val req = Request.Builder()
                .url("${pc.activeBaseUrl()}/api/prefs/live")
                .header("Authorization", "Bearer ${pc.token}")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            fastHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    fun openStreamingSession(
        pc: PairedComputer,
        payloadJson: String,
        onEvent: (BridgeStreamEvent) -> Unit,
        onClosed: () -> Unit,
        onFailure: (String) -> Unit
    ): WebSocket {
        val req = Request.Builder()
            .url(pc.activeWsUrl())
            .build()

        return wsHttp.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(payloadJson)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = json.parseToJsonElement(text).jsonObject
                    val type = obj["type"]?.jsonPrimitive?.content.orEmpty()
                    val runId = obj["runId"]?.jsonPrimitive?.content
                    val kind = obj["kind"]?.jsonPrimitive?.content
                    val exitCode = obj["exitCode"]?.jsonPrimitive?.intOrNull

                    if (kind == "approval_request" || type == "approval_request") {
                        val ap = obj["approval"]?.jsonObject
                        if (ap != null) {
                            val opts = ap["options"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }.orEmpty()
                            val pending = PendingApproval(
                                id = ap["approvalId"]?.jsonPrimitive?.content ?: (runId ?: "ap"),
                                kind = ap["kind"]?.jsonPrimitive?.content ?: "SHELL_COMMAND",
                                title = ap["title"]?.jsonPrimitive?.content ?: "Antigravity PC cần xác nhận",
                                description = ap["description"]?.jsonPrimitive?.content ?: "Xác nhận thao tác từ xa",
                                targetPath = ap["targetPath"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" },
                                previewDiff = ap["previewDiff"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" },
                                options = opts
                            )
                            onEvent(BridgeStreamEvent(type = "approval_request", runId = runId, kind = "approval_request", pendingApproval = pending))
                            return
                        }
                    }

                    if (kind == "agy_json" && obj["data"] != null) {
                        val d = obj["data"]!!.jsonObject
                        val agyEvent = d["event"]?.jsonPrimitive?.content.orEmpty()
                        when (agyEvent) {
                            "init" -> {
                                val convId = d["conversation_id"]?.jsonPrimitive?.content
                                val mdl = d["init"]?.jsonObject?.get("model")?.jsonPrimitive?.content.orEmpty()
                                onEvent(
                                    BridgeStreamEvent(
                                        type = type,
                                        runId = runId,
                                        kind = "agy_init",
                                        conversationId = convId,
                                        focusHint = if (mdl.isNotBlank()) "Đang chạy trực tiếp trên PC ($mdl)…" else "Đang chạy trực tiếp trên Antigravity PC…"
                                    )
                                )
                                return
                            }
                            "step_update" -> {
                                val su = d["step_update"]?.jsonObject ?: return
                                val convId = su["conversation_id"]?.jsonPrimitive?.content
                                val stepType = su["step_type"]?.jsonPrimitive?.content
                                val state = su["state"]?.jsonPrimitive?.content
                                val delta = su["text_delta"]?.jsonPrimitive?.content.orEmpty()
                                val focusText = when (stepType) {
                                    "thinking" -> "Antigravity PC đang suy luận…"
                                    "tool_call", "command" -> su["tool_name"]?.jsonPrimitive?.content?.let { "PC đang thực thi: $it…" }
                                        ?: "PC đang thực thi công cụ…"
                                    "agent_response" -> if (state == "ACTIVE") "Antigravity PC đang trả lời…" else null
                                    else -> null
                                }
                                onEvent(
                                    BridgeStreamEvent(
                                        type = type,
                                        runId = runId,
                                        kind = "agy_step",
                                        text = delta,
                                        isDelta = delta.isNotEmpty(),
                                        conversationId = convId,
                                        stepType = stepType,
                                        stepState = state,
                                        focusHint = focusText
                                    )
                                )
                                return
                            }
                            "result" -> {
                                val resObj = d["result"]?.jsonObject
                                val convId = resObj?.get("conversation_id")?.jsonPrimitive?.content
                                val finalResp = resObj?.get("response")?.jsonPrimitive?.content
                                onEvent(
                                    BridgeStreamEvent(
                                        type = type,
                                        runId = runId,
                                        kind = "agy_result",
                                        conversationId = convId,
                                        finalResponse = finalResp
                                    )
                                )
                                return
                            }
                        }
                        val fallbackText = d["text"]?.jsonPrimitive?.content
                            ?: d["message"]?.jsonPrimitive?.content
                            ?: d["delta"]?.jsonPrimitive?.content
                            ?: d["result"]?.jsonPrimitive?.content
                            ?: ""
                        if (fallbackText.isNotBlank()) {
                            onEvent(BridgeStreamEvent(type, runId, kind, fallbackText, exitCode))
                        }
                        return
                    }

                    val renderedText = obj["text"]?.jsonPrimitive?.content ?: obj["message"]?.jsonPrimitive?.content.orEmpty()
                    val pct = obj["percent"]?.jsonPrimitive?.intOrNull
                    val phase = obj["phase"]?.jsonPrimitive?.content
                    val verified = obj["verified"]?.jsonPrimitive?.content?.let { it == "true" }
                    val errStr = obj["error"]?.jsonPrimitive?.content
                    val reqId = obj["clientReqId"]?.jsonPrimitive?.content
                    onEvent(
                        BridgeStreamEvent(
                            type = type,
                            runId = runId,
                            kind = kind,
                            text = renderedText,
                            exitCode = exitCode,
                            percent = pct,
                            phase = phase,
                            verified = verified,
                            error = errStr,
                            clientReqId = reqId
                        )
                    )
                    if (type == "run_complete") {
                        webSocket.close(1000, "Done")
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onClosed()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onFailure(t.message ?: "Mất kết nối Desktop Bridge")
            }
        })
    }

    fun buildAgyRunPayload(
        project: String?,
        prompt: String,
        model: String?,
        effort: String?,
        mode: String?,
        conversationId: String? = null,
        clientReqId: String? = null,
        attachmentPaths: List<String> = emptyList(),
        verifyExact: Boolean = true
    ): String = buildJsonObject {
        put("type", "agy_run")
        if (!project.isNullOrBlank()) put("project", project)
        put("prompt", prompt)
        if (!model.isNullOrBlank()) put("model", model)
        if (!effort.isNullOrBlank()) put("effort", effort)
        if (!mode.isNullOrBlank()) put("mode", mode)
        if (!conversationId.isNullOrBlank()) put("conversationId", conversationId)
        if (!clientReqId.isNullOrBlank()) put("clientReqId", clientReqId)
        if (attachmentPaths.isNotEmpty()) {
            put("attachmentPaths", JsonArray(attachmentPaths.map { JsonPrimitive(it) }))
        }
        put("verifyExact", verifyExact)
    }.toString()

    fun buildShellExecPayload(project: String?, command: String): String = buildJsonObject {
        put("type", "shell_exec")
        if (!project.isNullOrBlank()) put("project", project)
        put("command", command)
    }.toString()

    suspend fun sendApprovalResponse(
        pc: PairedComputer,
        runId: String,
        approvalId: String,
        approved: Boolean,
        allowForConversation: Boolean,
        instruction: String?
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(runId, "UTF-8")
            val body = buildJsonObject {
                put("approvalId", approvalId)
                put("approved", approved)
                put("allowForConversation", allowForConversation)
                if (!instruction.isNullOrBlank()) put("instruction", instruction)
            }.toString()
            val req = Request.Builder()
                .url("${pc.activeBaseUrl()}/api/runs/$encoded/approve")
                .header("Authorization", "Bearer ${pc.token}")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            baseHttp.newCall(req).execute().use { res -> res.isSuccessful }
        }
    }

    fun buildApprovalResponsePayload(
        runId: String,
        approvalId: String,
        approved: Boolean,
        allowForConversation: Boolean,
        instruction: String?
    ): String = buildJsonObject {
        put("type", "approval_response")
        put("runId", runId)
        put("approvalId", approvalId)
        put("approved", approved)
        put("allowForConversation", allowForConversation)
        if (!instruction.isNullOrBlank()) put("instruction", instruction)
    }.toString()

    fun buildStopPayload(runId: String): String = buildJsonObject {
        put("type", "stop_run")
        put("runId", runId)
    }.toString()
}
