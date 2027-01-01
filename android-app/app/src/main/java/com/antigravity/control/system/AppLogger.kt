package com.antigravity.control.system

import android.content.Context
import android.os.Build
import android.os.Process
import com.antigravity.control.BuildConfig
import com.antigravity.control.data.bridge.DuoRelayClient
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.PairedComputer
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class AppLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: String, // INFO, WARN, ERROR, CRASH
    val scope: String,
    val message: String
)

data class TelegramLogSendResult(
    val ok: Boolean,
    val message: String = "",
    val error: String = ""
)

/**
 * In-app diagnostic logger + uncaught crash recorder + bundled Telegram error exporter.
 * Captures crashes persistently so the next launch automatically shows the exact stack trace
 * and bundles all errors + own-PID logcat into a single `.txt` file sent to Telegram.
 */
object AppLogger {

    private const val MAX_ENTRIES = 1000
    private val lock = Any()
    private val buffer = ArrayList<AppLogEntry>(256)
    private var nextId = 1L
    private var logsDir: File? = null
    private var crashFile: File? = null
    private var crashHandlerInstalled = false

    private val _entries = MutableStateFlow<List<AppLogEntry>>(emptyList())
    val entries: StateFlow<List<AppLogEntry>> = _entries.asStateFlow()

    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val fileFmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun init(context: Context) {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        logsDir = dir
        crashFile = File(dir, "last_crash.txt")

        // Reload previous crash trace only if it belongs to the current app versionCode; auto-clean stale crashes from older versions
        val prevCrash = runCatching { crashFile?.takeIf { it.exists() }?.readText(Charsets.UTF_8) }.getOrNull()
        if (!prevCrash.isNullOrBlank()) {
            val currentVerMarker = "(${BuildConfig.VERSION_CODE})"
            if (prevCrash.contains(currentVerMarker)) {
                log("CRASH", "CrashReport", "Phát hiện lỗi crash từ phiên trước:\n${prevCrash.take(4000)}")
            } else {
                runCatching { crashFile?.delete() }
            }
        }
        info("App", "Khởi động Antigravity Control v${BuildConfig.VERSION_NAME} (API ${Build.VERSION.SDK_INT} · ${Build.MANUFACTURER} ${Build.MODEL})")
        installCrashHandler()
    }

    private fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val trace = "Time: ${Date()}\nThread: ${thread.name}\nApp: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nDevice: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})\n\n$sw"
                crashFile?.writeText(trace, Charsets.UTF_8)
                log("CRASH", "Uncaught", "${throwable.javaClass.simpleName}: ${throwable.message}\n${sw.toString().take(2500)}")
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun info(scope: String, message: String) = log("INFO", scope, message)
    fun warn(scope: String, message: String) = log("WARN", scope, message)
    fun error(scope: String, message: String, err: Throwable? = null) {
        val detail = if (err != null) "$message — ${err.javaClass.simpleName}: ${err.message}" else message
        log("ERROR", scope, detail)
    }

    fun log(level: String, scope: String, message: String) {
        synchronized(lock) {
            buffer.add(
                AppLogEntry(
                    id = nextId++,
                    timestampMs = System.currentTimeMillis(),
                    level = level.uppercase(),
                    scope = scope,
                    message = message.take(4000)
                )
            )
            if (buffer.size > MAX_ENTRIES) {
                buffer.removeAt(0)
            }
            _entries.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
        runCatching { crashFile?.delete() }
        info("App", "Đã xóa nhật ký cũ.")
    }

    private fun readOwnLogcatErrors(): String = runCatching {
        val pid = Process.myPid()
        val proc = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", "250", "--pid=$pid", "*:W"))
        BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
            br.readLines().takeLast(180).joinToString("\n")
        }
    }.getOrDefault("")

    fun buildBundledText(errorsOnly: Boolean): Triple<String, Int, Int> {
        val snap = _entries.value
        val errors = snap.count { it.level == "ERROR" || it.level == "CRASH" }
        val warns = snap.count { it.level == "WARN" }
        val filtered = if (errorsOnly) {
            snap.filter { it.level == "ERROR" || it.level == "CRASH" || it.level == "WARN" }
        } else snap

        val sb = StringBuilder()
        sb.appendLine("====================================================")
        sb.appendLine("Antigravity Control Android v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
        sb.appendLine("Thiết bị: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")
        sb.appendLine("Thời gian xuất: ${Date()}")
        sb.appendLine("Thống kê: ${snap.size} dòng | $errors lỗi/crash | $warns cảnh báo")
        sb.appendLine("====================================================")
        sb.appendLine()

        val savedCrash = runCatching { crashFile?.takeIf { it.exists() }?.readText(Charsets.UTF_8) }.getOrNull()
        if (!savedCrash.isNullOrBlank()) {
            sb.appendLine("--- LAST UNCAUGHT CRASH STACK TRACE ---")
            sb.appendLine(savedCrash.trim())
            sb.appendLine()
        }

        sb.appendLine(if (errorsOnly) "--- TỔNG HỢP LỖI & CẢNH BÁO (${filtered.size} dòng) ---" else "--- TOÀN BỘ NHẬT KÝ ỨNG DỤNG (${filtered.size} dòng) ---")
        if (filtered.isEmpty()) {
            sb.appendLine("(Không ghi nhận lỗi/cảnh báo nào trong phiên hiện tại)")
        } else {
            filtered.forEach { e ->
                val ts = synchronized(timeFmt) { timeFmt.format(Date(e.timestampMs)) }
                sb.appendLine("[$ts] [${e.level}] [${e.scope}] ${e.message}")
            }
        }

        val logcat = readOwnLogcatErrors()
        if (logcat.isNotBlank()) {
            sb.appendLine()
            sb.appendLine("--- ANDROID LOGCAT (PID ${Process.myPid()} · WARN/ERROR) ---")
            sb.appendLine(logcat)
        }

        return Triple(sb.toString(), errors, warns)
    }

    /**
     * Bundles all Android errors + crash stack traces (+ PC logs when online) into ONE `.txt` file
     * and sends straight to Telegram:
     * 1) Direct Bot API `sendDocument` if user entered Bot Token & Chat ID on Android
     * 2) PC Bridge `POST /api/logs/send-telegram` -> reuses user's already-logged-in Telegram (@tinhthanhhung Saved Messages!)
     * 3) DUO Encrypted Internet Relay `send_logs_telegram` when off LAN on 4G
     */
    suspend fun sendBundledErrorsToTelegram(
        httpClient: OkHttpClient,
        settings: AppSettings,
        onlinePc: PairedComputer?,
        duoRelayClient: DuoRelayClient?,
        errorsOnly: Boolean = true
    ): TelegramLogSendResult = withContext(Dispatchers.IO) {
        val (reportText, errCnt, warnCnt) = buildBundledText(errorsOnly)
        val deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}"
        val fileName = synchronized(fileFmt) { "antigravity-errors-${fileFmt.format(Date())}.txt" }

        val botToken = settings.telegramBotToken.trim()
        val chatId = settings.telegramChatId.trim()

        // Path 1: Direct Telegram Bot API from Android (works even when PC is completely off!)
        if (botToken.isNotBlank() && botToken.contains(":") && chatId.isNotBlank()) {
            val directRes = runCatching {
                val caption = "📋 Antigravity Control v${BuildConfig.VERSION_NAME} — Gộp Log Lỗi\n" +
                    "• Thiết bị: $deviceLabel (Android ${Build.VERSION.RELEASE})\n" +
                    "• Thống kê: $errCnt lỗi/crash | $warnCnt cảnh báo"
                val body = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("chat_id", chatId)
                    .addFormDataPart("caption", caption)
                    .addFormDataPart(
                        "document",
                        fileName,
                        reportText.toRequestBody("text/plain; charset=utf-8".toMediaType())
                    )
                    .build()
                val req = Request.Builder()
                    .url("https://api.telegram.org/bot$botToken/sendDocument")
                    .post(body)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    if (obj["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                        info("Telegram", "Đã gửi $fileName về Telegram ($chatId)")
                        TelegramLogSendResult(ok = true, message = "Đã gửi file $fileName về Telegram ($chatId)!")
                    } else {
                        val desc = obj["description"]?.jsonPrimitive?.content ?: "HTTP ${resp.code}"
                        TelegramLogSendResult(ok = false, error = "Telegram lỗi: $desc")
                    }
                }
            }.getOrElse { TelegramLogSendResult(ok = false, error = "Lỗi kết nối Telegram: ${it.message}") }
            if (directRes.ok) return@withContext directRes
        }

        // Path 2: Send via Online PC Bridge (merges Android + PC logs & uses user's existing @tinhthanhhung Saved Messages!)
        if (onlinePc != null && !onlinePc.isDuoRelayActive) {
            val bridgeRes = runCatching {
                val bodyJson = buildJsonObject {
                    put("androidLogText", reportText.take(45000))
                    put("androidDeviceName", deviceLabel)
                    put("androidErrorCount", errCnt)
                    put("androidWarnCount", warnCnt)
                    put("errorsOnly", errorsOnly)
                    if (botToken.isNotBlank()) put("botToken", botToken)
                    if (chatId.isNotBlank()) put("chatId", chatId)
                }.toString()
                val req = Request.Builder()
                    .url("${onlinePc.activeBaseUrl()}/api/logs/send-telegram")
                    .header("Authorization", "Bearer ${onlinePc.token}")
                    .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    if (resp.isSuccessful && obj["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                        val fn = obj["fileName"]?.jsonPrimitive?.content ?: fileName
                        val to = obj["sentTo"]?.jsonPrimitive?.content ?: "Telegram"
                        info("Telegram", "Đã gộp log Android+PC ($fn) gửi về $to")
                        TelegramLogSendResult(ok = true, message = "Đã gộp log lỗi Android + PC ($fn) gửi thẳng về $to!")
                    } else {
                        val err = obj["error"]?.jsonPrimitive?.content ?: "HTTP ${resp.code}"
                        TelegramLogSendResult(ok = false, error = err)
                    }
                }
            }.getOrElse { TelegramLogSendResult(ok = false, error = "Lỗi gửi qua PC Bridge: ${it.message}") }
            if (bridgeRes.ok) return@withContext bridgeRes
        }

        // Path 3: Send via DUO Encrypted Internet Relay (4G anywhere on Earth!)
        if (onlinePc != null && duoRelayClient != null) {
            val relayRes = runCatching {
                duoRelayClient.sendEncryptedCommand(
                    pc = onlinePc,
                    commandObj = buildJsonObject {
                        put("type", "send_logs_telegram")
                        put("androidLogText", reportText.take(24000))
                        put("androidDeviceName", deviceLabel)
                        put("androidErrorCount", errCnt)
                        put("androidWarnCount", warnCnt)
                        put("errorsOnly", errorsOnly)
                    },
                    timeoutMs = 20_000L
                )
            }.getOrNull()
            if (relayRes != null && relayRes["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                val to = relayRes["sentTo"]?.jsonPrimitive?.content ?: "Telegram"
                return@withContext TelegramLogSendResult(ok = true, message = "Đã gộp log lỗi gửi về $to qua DUO Internet Relay!")
            }
        }

        TelegramLogSendResult(
            ok = false,
            error = "Chưa gửi được Telegram: hãy nhập Bot Token + Chat ID bên dưới, hoặc mở PC (Antigravity Control Support + DUO) để gửi tự động về Telegram đã đăng nhập."
        )
    }
}
