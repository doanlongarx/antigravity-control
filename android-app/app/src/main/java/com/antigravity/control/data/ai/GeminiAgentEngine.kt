package com.antigravity.control.data.ai

import com.antigravity.control.data.drive.DriveSyncManager
import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.local.WorkspaceStorage
import com.antigravity.control.data.models.ModelCatalogManager
import com.antigravity.control.data.model.ActivityItem
import com.antigravity.control.data.model.ChatMessage
import com.antigravity.control.data.model.ComposerAttachment
import com.antigravity.control.data.model.PendingApproval
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.StepItem
import com.antigravity.control.data.model.ToolCallRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

data class ApprovalDecision(
    val approved: Boolean,
    val allowForConversation: Boolean = false,
    val instruction: String? = null
)

data class AgentRunResult(
    val finalText: String,
    val toolCalls: List<ToolCallRecord>,
    val modifiedPaths: List<String>,
    val artifactPath: String? = null
)

/**
 * Cloud-First Gemini AI Agent running natively on Android 8+ even when PC is powered OFF!
 * Uses real Gemini API Function Calling to inspect, search, edit, create files in the
 * Google Drive synced workspace and push updates back to Drive.
 */
class GeminiAgentEngine(
    private val prefs: PreferencesStore,
    private val storage: WorkspaceStorage,
    private val driveSync: DriveSyncManager,
    private val modelCatalog: ModelCatalogManager,
    baseHttp: OkHttpClient
) {
    private val http: OkHttpClient = baseHttp.newBuilder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun runAgentTurn(
        projectName: String?,
        history: List<ChatMessage>,
        userPrompt: String,
        model: String,
        effort: String,
        permissionPreset: PermissionPreset,
        attachments: List<ComposerAttachment> = emptyList(),
        onStepUpdate: (List<StepItem>) -> Unit,
        onFocusUpdate: (String?) -> Unit = {},
        onActivityUpdate: (List<ActivityItem>) -> Unit = {},
        onToolEvent: (ToolCallRecord) -> Unit,
        onRequestApproval: suspend (PendingApproval) -> ApprovalDecision
    ): AgentRunResult = withContext(Dispatchers.IO) {
        val apiKey = prefs.settings.value.geminiApiKey.trim()
        require(apiKey.isNotBlank()) {
            "Chưa cấu hình Gemini API Key. Vào Cài đặt > AI & Mô hình để nhập key miễn phí từ Google AI Studio (aistudio.google.com)."
        }

        var autoApproveConversation = (permissionPreset == PermissionPreset.TURBO)
        val executedTools = mutableListOf<ToolCallRecord>()
        val modifiedPaths = mutableListOf<String>()
        var detectedArtifact: String? = null

        val steps = mutableListOf(
            StepItem("Phân tích yêu cầu & ngữ cảnh dự án", done = false, active = true, status = "in_progress")
        )
        val liveActivities = mutableListOf<ActivityItem>()
        onStepUpdate(steps.toList())
        onFocusUpdate("Đang phân tích yêu cầu và ngữ cảnh dự án…")

        val contents = mutableListOf<JsonObject>()
        // Include recent conversation context
        for (msg in history.takeLast(8)) {
            if (msg.role == "user" || msg.role == "assistant") {
                contents.add(buildJsonObject {
                    put("role", if (msg.role == "user") "user" else "model")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", msg.text) })
                    })
                })
            }
        }
        contents.add(buildJsonObject {
            put("role", "user")
            put("parts", buildJsonArray {
                val promptWithTextAttachments = buildString {
                    append(userPrompt)
                    attachments.filter { !it.isImage && !it.textContent.isNullOrBlank() }.forEach { att ->
                        append("\n\n--- Tệp đính kèm: ${att.name} ---\n")
                        append(att.textContent!!.take(8000))
                    }
                }
                add(buildJsonObject { put("text", promptWithTextAttachments) })
                attachments.filter { it.isImage }.take(4).forEach { img ->
                    runCatching {
                        val file = java.io.File(img.localPath)
                        if (file.exists() && file.length() in 1..(4 * 1024 * 1024)) {
                            val b64 = java.util.Base64.getEncoder().encodeToString(file.readBytes())
                            add(buildJsonObject {
                                put("inlineData", buildJsonObject {
                                    put("mimeType", img.mimeType.ifBlank { "image/jpeg" })
                                    put("data", b64)
                                })
                            })
                        }
                    }
                }
            })
        })

        val systemText = buildString {
            appendLine("Bạn là Antigravity Control Cloud Agent chạy trực tiếp trên Android 8+.")
            appendLine("Bạn đang làm việc Cloud-First trên thư mục dự án đồng bộ Google Drive (hoạt động ngay cả khi PC tắt).")
            if (!projectName.isNullOrBlank()) {
                if (storage.listAllRelativeFiles(projectName).isEmpty()) {
                    runCatching { driveSync.ensureProjectIndexLoaded(projectName) }
                }
                val allFiles = storage.listAllRelativeFiles(projectName)
                val topDirs = allFiles.mapNotNull { it.substringBefore('/', "").takeIf { d -> d.isNotBlank() } }
                    .distinct().sorted().take(25)
                val files = allFiles.take(80)
                appendLine("Dự án đang mở: $projectName (Tổng ${allFiles.size} tệp trên Google Drive)")
                if (topDirs.isNotEmpty()) {
                    appendLine("Thư mục chính: ${topDirs.joinToString(", ")}")
                }
                appendLine("Cây tệp mẫu (${files.size}/${allFiles.size}): ${files.joinToString(", ")}")

                // Smart Context Injection: stream tiny spec files on-demand from Google Drive without downloading whole repo!
                val specCandidates = listOf(
                    "AGENTS.md",
                    "PROGRESS.md",
                    "CLAUDE.md",
                    "README.md",
                    "package.json",
                    "settings.gradle.kts",
                    "pubspec.yaml"
                )
                var budget = 4200
                for (spec in specCandidates) {
                    if (budget <= 200) break
                    val matchedPath = allFiles.firstOrNull { it.equals(spec, ignoreCase = true) } ?: continue
                    val raw = runCatching { driveSync.ensureFileCached(projectName, matchedPath) }.getOrNull() ?: continue
                    if (raw.isBlank()) continue
                    val snippet = raw.take(minOf(1400, budget))
                    appendLine("\n--- Ngữ cảnh tự động: $matchedPath ---")
                    appendLine(snippet)
                    budget -= snippet.length
                }
            } else {
                appendLine("Hiện chưa chọn dự án cụ thể; hãy trả lời trực tiếp hoặc gợi ý người dùng chọn dự án.")
            }
            appendLine("\nLuôn dùng tool read_file / list_files / search_code để kiểm tra code thật trước khi sửa.")
            appendLine("Khi sửa code xong, hãy tóm tắt rõ ràng các thay đổi bằng tiếng Việt (hoặc ngôn ngữ người dùng dùng).")
        }

        val maxRounds = 8
        var finalAssistantText = ""
        val primaryApiModel = modelCatalog.resolveCloudApiModelId(model)
        var activeApiModel = primaryApiModel
        var fallbackNotice: String? = null

        for (round in 1..maxRounds) {
            val (responseJson, usedModel) = callGeminiApiWithFallback(
                apiKey = apiKey,
                preferredModelId = model,
                currentApiModel = activeApiModel,
                effort = effort,
                systemInstruction = systemText,
                contents = contents,
                enableWorkspaceTools = !projectName.isNullOrBlank(),
                onModelSwitched = { fromModel, nextModel, reason ->
                    val label = "Hết hạn mức $fromModel ($reason) → chuyển sang $nextModel…"
                    onFocusUpdate(label)
                    if (steps.isNotEmpty() && !steps[0].done) {
                        steps[0] = steps[0].copy(title = label, active = true, status = "in_progress")
                    } else {
                        steps.add(StepItem(label, done = false, active = true, status = "in_progress"))
                    }
                    onStepUpdate(steps.toList())
                }
            )
            if (usedModel != activeApiModel) {
                activeApiModel = usedModel
            }
            if (usedModel != primaryApiModel && fallbackNotice == null) {
                fallbackNotice = "> ⚡ `$primaryApiModel` hết hạn mức API Key (429/không khả dụng) — đã tự động chuyển sang **`$usedModel`** để hoàn tất."
            }
            val candidate = responseJson["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: error("Gemini không trả về phản hồi hợp lệ.")
            val contentObj = candidate["content"]?.jsonObject ?: error("Thiếu nội dung phản hồi.")
            val parts = contentObj["parts"]?.jsonArray ?: JsonArray(emptyList())

            // Append assistant turn to conversation contents
            contents.add(contentObj)

            val functionCalls = parts.mapNotNull { it.jsonObject["functionCall"]?.jsonObject }
            val textChunks = parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }

            if (functionCalls.isEmpty()) {
                finalAssistantText = textChunks.joinToString("\n").trim()
                steps[0] = steps[0].copy(done = true, active = false, status = "done")
                onStepUpdate(steps.toList())
                onFocusUpdate(null)
                break
            }

            if (steps.isNotEmpty()) {
                steps[0] = steps[0].copy(done = true, active = false, status = "done")
            }

            val functionResponseParts = mutableListOf<JsonObject>()

            for (fc in functionCalls) {
                val toolName = fc["name"]?.jsonPrimitive?.content.orEmpty()
                val args = fc["args"]?.jsonObject ?: JsonObject(emptyMap())
                val toolId = UUID.randomUUID().toString()
                val stepLabel = describeTool(toolName, args)
                val activityLabel = describeOfficialActivity(toolName, args)
                steps.add(StepItem(stepLabel, done = false, active = true, status = "in_progress"))
                onStepUpdate(steps.toList())
                onFocusUpdate(stepLabel)
                liveActivities.add(ActivityItem(id = toolId, label = activityLabel, kind = toolName, status = "running"))
                onActivityUpdate(liveActivities.toList())

                val runningRecord = ToolCallRecord(
                    id = toolId,
                    name = toolName,
                    summary = stepLabel,
                    status = "running"
                )
                onToolEvent(runningRecord)

                val toolResultText = executeTool(
                    projectName = projectName.orEmpty(),
                    toolName = toolName,
                    args = args,
                    autoApprove = autoApproveConversation,
                    onAllowConversation = { autoApproveConversation = true },
                    onModified = { path ->
                        if (path !in modifiedPaths) modifiedPaths.add(path)
                        if (path.endsWith(".html", true) || path.endsWith(".svg", true)) {
                            detectedArtifact = path
                        }
                    },
                    onRequestApproval = onRequestApproval
                )

                val isDenied = toolResultText.startsWith("DENIED:")
                val completedRecord = runningRecord.copy(
                    output = toolResultText.take(1500),
                    status = if (isDenied) "denied" else "done"
                )
                executedTools.add(completedRecord)
                onToolEvent(completedRecord)

                val lastIdx = steps.lastIndex
                if (lastIdx >= 0) {
                    steps[lastIdx] = steps[lastIdx].copy(done = true, active = false, status = "done")
                    onStepUpdate(steps.toList())
                }
                val actIdx = liveActivities.indexOfLast { it.id == toolId }
                if (actIdx >= 0) {
                    liveActivities[actIdx] = liveActivities[actIdx].copy(
                        status = if (isDenied) "error" else "done",
                        detail = toolResultText.take(300)
                    )
                    onActivityUpdate(liveActivities.toList())
                }

                functionResponseParts.add(buildJsonObject {
                    put("functionResponse", buildJsonObject {
                        put("name", toolName)
                        put("response", buildJsonObject {
                            put("result", toolResultText)
                        })
                    })
                })
            }

            contents.add(buildJsonObject {
                put("role", "user")
                put("parts", JsonArray(functionResponseParts))
            })
        }

        if (finalAssistantText.isBlank()) {
            finalAssistantText = "Đã hoàn tất xử lý tác vụ trên dự án ${projectName ?: ""}."
        }
        val outputText = if (!fallbackNotice.isNullOrBlank()) {
            "$fallbackNotice\n\n$finalAssistantText"
        } else {
            finalAssistantText
        }

        AgentRunResult(
            finalText = outputText,
            toolCalls = executedTools,
            modifiedPaths = modifiedPaths,
            artifactPath = detectedArtifact
        )
    }

    private fun describeTool(name: String, args: JsonObject): String {
        val p = args["path"]?.jsonPrimitive?.content ?: args["directory"]?.jsonPrimitive?.content ?: ""
        return when (name) {
            "list_files" -> "Liệt kê tệp trong ${p.ifBlank { "/" }}"
            "read_file" -> "Đọc tệp $p"
            "search_code" -> "Tìm kiếm \"${args["query"]?.jsonPrimitive?.content.orEmpty()}\""
            "write_file" -> "Ghi tệp $p"
            "edit_file" -> "Chỉnh sửa tệp $p"
            "delete_file" -> "Xóa tệp $p"
            "sync_to_drive" -> "Đồng bộ thay đổi lên Google Drive"
            "ask_user" -> "Hỏi xác nhận từ bạn"
            else -> "Thực thi $name"
        }
    }

    private fun describeOfficialActivity(name: String, args: JsonObject): String {
        val rawPath = args["path"]?.jsonPrimitive?.content ?: args["directory"]?.jsonPrimitive?.content ?: ""
        val base = rawPath.substringAfterLast('/').ifBlank { rawPath }
        return when (name) {
            "list_files" -> "Listed files in ${base.ifBlank { "/" }}"
            "read_file" -> "Analyzed ${base.ifBlank { "file" }}"
            "search_code" -> "Searched \"${args["query"]?.jsonPrimitive?.content.orEmpty().take(36)}\""
            "write_file" -> "Created ${base.ifBlank { "file" }}"
            "edit_file" -> "Edited ${base.ifBlank { "file" }}"
            "delete_file" -> "Deleted ${base.ifBlank { "file" }}"
            "sync_to_drive" -> "Synced changes to Google Drive"
            else -> "Ran $name"
        }
    }

    private suspend fun executeTool(
        projectName: String,
        toolName: String,
        args: JsonObject,
        autoApprove: Boolean,
        onAllowConversation: () -> Unit,
        onModified: (String) -> Unit,
        onRequestApproval: suspend (PendingApproval) -> ApprovalDecision
    ): String {
        return runCatching {
            when (toolName) {
                "list_files" -> {
                    val dir = args["directory"]?.jsonPrimitive?.content.orEmpty()
                    if (storage.listAllRelativeFiles(projectName).isEmpty()) {
                        runCatching { driveSync.ensureProjectIndexLoaded(projectName) }
                    }
                    val all = storage.listAllRelativeFiles(projectName)
                        .filter { dir.isBlank() || it.startsWith(dir.trimEnd('/') + "/") }
                    if (all.isEmpty()) "(Thư mục trống)" else all.joinToString("\n")
                }

                "read_file" -> {
                    val path = args["path"]?.jsonPrimitive?.content ?: error("Thiếu path")
                    val lines = driveSync.ensureFileCached(projectName, path).lines()
                    val start = (args["start_line"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1)
                    val end = (args["end_line"]?.jsonPrimitive?.intOrNull ?: lines.size).coerceAtMost(lines.size)
                    lines.subList(start - 1, end)
                        .mapIndexed { idx, line -> "${start + idx}: $line" }
                        .joinToString("\n")
                }

                "search_code" -> {
                    val q = args["query"]?.jsonPrimitive?.content ?: error("Thiếu query")
                    val hits = driveSync.searchProjectCloudCode(projectName, q)
                    if (hits.isEmpty()) "Không tìm thấy kết quả cho \"$q\"" else hits.joinToString("\n")
                }

                "write_file" -> {
                    val path = args["path"]?.jsonPrimitive?.content ?: error("Thiếu path")
                    val content = args["content"]?.jsonPrimitive?.content ?: error("Thiếu content")
                    val old = runCatching { driveSync.ensureFileCached(projectName, path) }.getOrDefault("")
                    val preview = DiffGenerator.generateFileDiff(
                        path,
                        old,
                        content,
                        if (old.isEmpty()) "ADDED" else "MODIFIED"
                    ).diff

                    if (!autoApprove) {
                        val decision = onRequestApproval(
                            PendingApproval(
                                id = UUID.randomUUID().toString(),
                                kind = "WRITE_FILE",
                                title = "Ghi tệp $path",
                                description = "AI đề xuất tạo/cập nhật tệp $path trong dự án $projectName",
                                targetPath = path,
                                previewDiff = preview
                            )
                        )
                        if (!decision.approved) {
                            return "DENIED: Người dùng từ chối ghi $path. ${decision.instruction.orEmpty()}"
                        }
                        if (decision.allowForConversation) onAllowConversation()
                    }
                    storage.writeWorkingFile(projectName, path, content)
                    onModified(path)
                    "Đã ghi thành công $path (${content.length} ký tự)."
                }

                "edit_file" -> {
                    val path = args["path"]?.jsonPrimitive?.content ?: error("Thiếu path")
                    val target = args["target"]?.jsonPrimitive?.content ?: error("Thiếu target")
                    val replacement = args["replacement"]?.jsonPrimitive?.content ?: error("Thiếu replacement")
                    val current = driveSync.ensureFileCached(projectName, path)
                    if (!current.contains(target)) {
                        return "ERROR: Không tìm thấy đoạn target trong $path."
                    }
                    val updated = current.replaceFirst(target, replacement)
                    val preview = DiffGenerator.generateFileDiff(path, current, updated, "MODIFIED").diff

                    if (!autoApprove) {
                        val decision = onRequestApproval(
                            PendingApproval(
                                id = UUID.randomUUID().toString(),
                                kind = "EDIT_FILE",
                                title = "Chỉnh sửa $path",
                                description = "AI đề xuất cập nhật mã nguồn trong $path",
                                targetPath = path,
                                previewDiff = preview
                            )
                        )
                        if (!decision.approved) {
                            return "DENIED: Người dùng từ chối sửa $path. ${decision.instruction.orEmpty()}"
                        }
                        if (decision.allowForConversation) onAllowConversation()
                    }
                    storage.writeWorkingFile(projectName, path, updated)
                    onModified(path)
                    "Đã chỉnh sửa thành công $path."
                }

                "delete_file" -> {
                    val path = args["path"]?.jsonPrimitive?.content ?: error("Thiếu path")
                    if (!autoApprove) {
                        val decision = onRequestApproval(
                            PendingApproval(
                                id = UUID.randomUUID().toString(),
                                kind = "DELETE_FILE",
                                title = "Xóa tệp $path",
                                description = "AI yêu cầu xóa tệp $path khỏi dự án $projectName",
                                targetPath = path
                            )
                        )
                        if (!decision.approved) return "DENIED: Người dùng từ chối xóa $path."
                        if (decision.allowForConversation) onAllowConversation()
                    }
                    val ok = storage.deleteWorkingFile(projectName, path)
                    if (ok) onModified(path)
                    if (ok) "Đã xóa $path" else "Tệp không tồn tại: $path"
                }

                "sync_to_drive" -> {
                    if (!prefs.settings.value.isDriveSignedIn()) {
                        return "Google Drive chưa đăng nhập. Thay đổi vẫn được lưu cục bộ an toàn."
                    }
                    val (dl, ul, del) = driveSync.syncSingleProject(projectName)
                    "Đồng bộ Google Drive thành công: ↑$ul tải lên, ↓$dl tải xuống, ×$del xóa."
                }

                "ask_user" -> {
                    val q = args["question"]?.jsonPrimitive?.content ?: "Bạn muốn tiếp tục như thế nào?"
                    val opts = args["options"]?.jsonArray?.map { it.jsonPrimitive.content } ?: listOf("Tiếp tục", "Dừng lại")
                    val decision = onRequestApproval(
                        PendingApproval(
                            id = UUID.randomUUID().toString(),
                            kind = "QUESTION",
                            title = "Câu hỏi từ AI Agent",
                            description = q,
                            options = opts
                        )
                    )
                    "Người dùng trả lời: ${decision.instruction ?: if (decision.approved) opts.firstOrNull().orEmpty() else "Từ chối"}"
                }

                else -> "Tool không được hỗ trợ: $toolName"
            }
        }.getOrElse { err -> "ERROR: ${err.message}" }
    }

    private class GeminiHttpException(
        val statusCode: Int,
        val rawBody: String,
        message: String
    ) : IllegalStateException(message)

    private suspend fun callGeminiApiWithFallback(
        apiKey: String,
        preferredModelId: String,
        currentApiModel: String?,
        effort: String,
        systemInstruction: String,
        contents: List<JsonObject>,
        enableWorkspaceTools: Boolean,
        onModelSwitched: (from: String, to: String, reason: String) -> Unit = { _, _, _ -> }
    ): Pair<JsonObject, String> {
        val candidates = LinkedHashSet<String>()
        if (!currentApiModel.isNullOrBlank()) candidates.add(currentApiModel)
        candidates.addAll(modelCatalog.resolveCloudApiFallbackChain(preferredModelId))
        val list = candidates.toList()

        var refreshedOn404 = false
        var sawRateLimit = false
        var lastError: Throwable? = null
        val tried = mutableListOf<String>()

        for (i in list.indices) {
            val candidate = list[i]
            tried.add(candidate)
            try {
                val res = callGeminiApi(
                    apiKey = apiKey,
                    model = candidate,
                    effort = effort,
                    systemInstruction = systemInstruction,
                    contents = contents,
                    enableWorkspaceTools = enableWorkspaceTools,
                    includeThinking = true
                )
                return res to candidate
            } catch (e: GeminiHttpException) {
                lastError = e
                // Some Flash/2.0 models reject thinkingConfig with HTTP 400 -> retry once without thinkingConfig
                if (e.statusCode == 400 && e.rawBody.contains("thinking", ignoreCase = true)) {
                    runCatching {
                        return callGeminiApi(
                            apiKey = apiKey,
                            model = candidate,
                            effort = effort,
                            systemInstruction = systemInstruction,
                            contents = contents,
                            enableWorkspaceTools = enableWorkspaceTools,
                            includeThinking = false
                        ) to candidate
                    }.onFailure { lastError = it }
                }
                if (e.statusCode == 401 || e.statusCode == 403) {
                    error("Gemini API Key không hợp lệ hoặc không có quyền truy cập (HTTP ${e.statusCode}). Vào Cài đặt > AI & Mô hình để kiểm tra lại key.")
                }
                if (e.statusCode == 404 && !refreshedOn404) {
                    refreshedOn404 = true
                    runCatching { modelCatalog.refreshGeminiDeveloperModels() }
                }
                val canCascade = e.statusCode == 429 || e.statusCode == 404 || e.statusCode == 503 || e.statusCode == 500
                if (e.statusCode == 429) sawRateLimit = true
                if (canCascade && i < list.lastIndex) {
                    onModelSwitched(candidate, list[i + 1], "HTTP ${e.statusCode}")
                    continue
                }
                if (!canCascade) throw e
            }
        }

        if (sawRateLimit) {
            val onlinePc = prefs.settings.value.pairedComputers.firstOrNull { it.isOnline }
            val pcTip = if (onlinePc != null) {
                "\n3. PC **${onlinePc.name}** hiện đang trực tuyến — hãy chọn thiết bị này ở góc trên trái để chạy trực tiếp bằng gói **Google AI Pro** (Antigravity Quota) không cần Gemini API Key!"
            } else {
                "\n3. Nếu máy tính đang bật, ghép đôi & chọn **PC Desktop Bridge** ở góc trên trái để chạy bằng gói **Google AI Pro** (Antigravity Quota) không tốn giới hạn API Key."
            }
            error(
                "Gemini API Key hiện đã hết hạn mức (HTTP 429) trên tất cả mô hình dự phòng (đã thử: ${tried.joinToString(", ")}).\n\n" +
                    "**Cách xử lý nhanh:**\n" +
                    "1. Chờ khoảng 30–60 giây (nếu là giới hạn lượt/phút RPM) rồi nhấn **Chạy lại**.\n" +
                    "2. Vào **Cài đặt > AI & Mô hình** kiểm tra hoặc đổi sang Gemini API Key khác tại `aistudio.google.com` (tạo dự án mới hoặc bật Billing).$pcTip"
            )
        }

        throw (lastError ?: IllegalStateException("Không thể kết nối Gemini API."))
    }

    private fun callGeminiApi(
        apiKey: String,
        model: String,
        effort: String,
        systemInstruction: String,
        contents: List<JsonObject>,
        enableWorkspaceTools: Boolean,
        includeThinking: Boolean = true
    ): JsonObject {
        val body = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemInstruction) })
                })
            })
            put("contents", JsonArray(contents))
            if (enableWorkspaceTools) {
                put("tools", buildToolsSchema())
            }
            put("generationConfig", buildJsonObject {
                put("temperature", 0.3)
                val budget = when (effort.lowercase()) {
                    "low" -> 1024
                    "medium" -> 4096
                    "high" -> 8192
                    "xhigh" -> 16384
                    else -> null
                }
                if (includeThinking && budget != null && (model.contains("2.5") || model.contains("3.") || model.contains("4."))) {
                    put("thinkingConfig", buildJsonObject {
                        put("thinkingBudget", budget)
                    })
                }
            })
        }.toString()

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val raw = http.newCall(req).execute().use { res ->
            val str = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw GeminiHttpException(
                    statusCode = res.code,
                    rawBody = str,
                    message = "Gemini API lỗi (${res.code}): ${extractReadableApiError(str)}"
                )
            }
            str
        }
        return json.parseToJsonElement(raw).jsonObject
    }

    private fun extractReadableApiError(rawBody: String): String {
        return runCatching {
            val msg = json.parseToJsonElement(rawBody).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
            msg?.lines()?.firstOrNull()?.take(220) ?: rawBody.take(220)
        }.getOrElse { rawBody.take(220) }
    }

    /**
     * Intelligently merges two conflicting versions (Android offline edit vs PC Drive version)
     * and returns only the clean merged file contents.
     */
    suspend fun mergeConflictWithAi(
        filePath: String,
        androidContent: String,
        pcContent: String,
        model: String
    ): String = withContext(Dispatchers.IO) {
        val apiKey = prefs.settings.value.geminiApiKey.trim()
        require(apiKey.isNotBlank()) { "Cần nhập Gemini API Key trong Cài đặt để dùng AI Gộp xung đột." }

        val resolvedModel = modelCatalog.resolveCloudApiModelId(model)
        val systemText = "Bạn là chuyên gia gộp xung đột mã nguồn (3-way merge). Hãy kết hợp đầy đủ các thay đổi hợp lý từ cả bản Android và bản PC Windows, không làm mất code quan trọng. CHỈ trả về nội dung mã nguồn hoàn chỉnh sau khi gộp, không giải thích thêm và không chèn đánh dấu conflict."
        val prompt = """
            Tệp xung đột: $filePath

            === BẢN ANDROID (CỤC BỘ) ===
            ${androidContent.take(30000)}

            === BẢN WINDOWS PC (GOOGLE DRIVE) ===
            ${pcContent.take(30000)}
        """.trimIndent()

        val contents = listOf(
            buildJsonObject {
                put("role", "user")
                put("parts", buildJsonArray { add(buildJsonObject { put("text", prompt) }) })
            }
        )
        val (res, _) = callGeminiApiWithFallback(
            apiKey = apiKey,
            preferredModelId = model,
            currentApiModel = resolvedModel,
            effort = "medium",
            systemInstruction = systemText,
            contents = contents,
            enableWorkspaceTools = false
        )
        val raw = res["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
            ?.joinToString("\n")
            ?.trim()
            ?: error("AI không trả về nội dung gộp.")

        // Strip optional surrounding markdown code fence
        val fenced = Regex("^```[a-zA-Z0-9_-]*\\r?\\n([\\s\\S]*?)\\r?\\n```$").find(raw)
        fenced?.groupValues?.get(1) ?: raw
    }

    private fun buildToolsSchema(): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("functionDeclarations", buildJsonArray {
                add(toolDecl("list_files", "Liệt kê tệp trong thư mục dự án", mapOf("directory" to "Thư mục con (tùy chọn)"), emptyList()))
                add(toolDecl("read_file", "Đọc nội dung tệp mã nguồn", mapOf("path" to "Đường dẫn tương đối", "start_line" to "Dòng bắt đầu", "end_line" to "Dòng kết thúc"), listOf("path")))
                add(toolDecl("search_code", "Tìm chuỗi văn bản trong toàn bộ dự án", mapOf("query" to "Từ khóa cần tìm"), listOf("query")))
                add(toolDecl("write_file", "Tạo mới hoặc ghi đè tệp mã nguồn", mapOf("path" to "Đường dẫn tệp", "content" to "Toàn bộ nội dung mới"), listOf("path", "content")))
                add(toolDecl("edit_file", "Thay thế một đoạn mã cụ thể trong tệp", mapOf("path" to "Đường dẫn tệp", "target" to "Đoạn cũ chính xác", "replacement" to "Đoạn thay thế mới"), listOf("path", "target", "replacement")))
                add(toolDecl("delete_file", "Xóa tệp khỏi dự án", mapOf("path" to "Đường dẫn tệp"), listOf("path")))
                add(toolDecl("sync_to_drive", "Đẩy các thay đổi dự án lên Google Drive ngay lập tức", emptyMap(), emptyList()))
                add(buildJsonObject {
                    put("name", "ask_user")
                    put("description", "Hỏi người dùng khi cần làm rõ yêu cầu")
                    put("parameters", buildJsonObject {
                        put("type", "OBJECT")
                        put("properties", buildJsonObject {
                            put("question", buildJsonObject { put("type", "STRING"); put("description", "Câu hỏi") })
                            put("options", buildJsonObject {
                                put("type", "ARRAY")
                                put("items", buildJsonObject { put("type", "STRING") })
                            })
                        })
                        put("required", buildJsonArray { add(JsonPrimitive("question")) })
                    })
                })
            })
        })
    }

    private fun toolDecl(
        name: String,
        description: String,
        props: Map<String, String>,
        required: List<String>
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("parameters", buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                props.forEach { (k, desc) ->
                    put(k, buildJsonObject {
                        put("type", if (k.endsWith("_line")) "INTEGER" else "STRING")
                        put("description", desc)
                    })
                }
            })
            if (required.isNotEmpty()) {
                put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
            }
        })
    }
}
