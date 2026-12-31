package com.antigravity.control.data.quota

import android.content.Context
import com.antigravity.control.data.drive.GoogleDriveApi
import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.model.DiscoveredQuotaHost
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.QuotaBucket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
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
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.Instant
import java.util.concurrent.TimeUnit

class QuotaRepository(
    context: Context,
    private val prefs: PreferencesStore,
    private val driveApi: GoogleDriveApi,
    baseHttp: OkHttpClient
) {
    private val file = File(context.filesDir, "antigravity_quota_accounts.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private val fastHttp = baseHttp.newBuilder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    private val scanHttp = baseHttp.newBuilder()
        .connectTimeout(420, TimeUnit.MILLISECONDS)
        .readTimeout(700, TimeUnit.MILLISECONDS)
        .build()

    private val _accounts = MutableStateFlow(loadSaved())
    val accounts: StateFlow<List<QuotaAccount>> = _accounts.asStateFlow()

    private fun isDesktopPlaceholder(id: String, email: String, source: String): Boolean {
        val lowId = id.trim().lowercase()
        val lowEmail = email.trim().lowercase()
        val lowSrc = source.trim().lowercase()
        if (lowId == "desktop-agy" || lowId == "desktop account" || lowId == "desktop") return true
        if (lowEmail == "desktop (agy)" || lowEmail == "desktop account" || lowEmail == "desktop") return true
        if (!lowEmail.contains("@") && lowSrc.contains("desktop")) return true
        return false
    }

    private fun loadSaved(): List<QuotaAccount> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<QuotaAccount>>(file.readText()) }
            .getOrDefault(emptyList())
            .filterNot { isDesktopPlaceholder(it.id, it.email, it.source) }
    }

    private fun persist(list: List<QuotaAccount>) {
        val clean = list.filterNot { isDesktopPlaceholder(it.id, it.email, it.source) }
        _accounts.value = clean
        runCatching { file.writeText(json.encodeToString(clean)) }
    }

    fun mergeAccounts(incoming: List<QuotaAccount>, authoritativeActiveEmail: String? = null): List<QuotaAccount> {
        val cleanIncoming = incoming.filterNot { isDesktopPlaceholder(it.id, it.email, it.source) }
        if (cleanIncoming.isEmpty() && authoritativeActiveEmail.isNullOrBlank()) return _accounts.value
        val activeLow = authoritativeActiveEmail?.trim()?.lowercase()
            ?.takeIf { it.contains("@") }
            ?: cleanIncoming.firstOrNull { it.isActive }?.email?.lowercase()

        val map = _accounts.value
            .filterNot { isDesktopPlaceholder(it.id, it.email, it.source) }
            .associateBy { it.id.lowercase() }
            .toMutableMap()

        for (acc in cleanIncoming) {
            val key = acc.id.lowercase()
            val prev = map[key]
            val incomingNewer = prev == null || acc.updatedAtIso.isBlank() || prev.updatedAtIso.isBlank() || acc.updatedAtIso >= prev.updatedAtIso
            map[key] = if (prev != null) {
                prev.copy(
                    email = acc.email.ifBlank { prev.email },
                    label = acc.label.ifBlank { prev.label },
                    source = acc.source.ifBlank { prev.source },
                    plan = acc.plan ?: prev.plan,
                    isActive = if (activeLow != null) acc.email.equals(activeLow, true) else acc.isActive,
                    needsRelogin = acc.needsRelogin,
                    geminiWeekly = if (incomingNewer) (acc.geminiWeekly ?: prev.geminiWeekly) else (prev.geminiWeekly ?: acc.geminiWeekly),
                    gemini5h = if (incomingNewer) (acc.gemini5h ?: prev.gemini5h) else (prev.gemini5h ?: acc.gemini5h),
                    claudeWeekly = if (incomingNewer) (acc.claudeWeekly ?: prev.claudeWeekly) else (prev.claudeWeekly ?: acc.claudeWeekly),
                    claude5h = if (incomingNewer) (acc.claude5h ?: prev.claude5h) else (prev.claude5h ?: acc.claude5h),
                    updatedAtIso = if (incomingNewer) acc.updatedAtIso.ifBlank { prev.updatedAtIso } else prev.updatedAtIso
                )
            } else acc
        }
        val normalized = if (activeLow != null) {
            map.values.map { it.copy(isActive = it.email.equals(activeLow, true) || it.id.equals(activeLow, true)) }
        } else map.values.toList()

        val sorted = normalized.sortedWith(
            compareByDescending<QuotaAccount> { it.isActive }.thenBy { it.email.lowercase() }
        )
        persist(sorted)
        return sorted
    }

    fun ingestQuotaSnapshotJson(rawJson: String): Int? {
        return runCatching {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val activeEmail = root.strOrNull("activeAccountEmail")
            val interval = root["refreshIntervalSeconds"]?.jsonPrimitive?.intOrNull
            val parsed = parseAccountsPayload(rawJson)
            if (parsed.isNotEmpty() || !activeEmail.isNullOrBlank()) {
                mergeAccounts(parsed, authoritativeActiveEmail = activeEmail)
            }
            interval
        }.getOrNull()
    }

    data class RemoteSwitchStartResponse(
        val alreadyActive: Boolean = false,
        val sessionId: String = "",
        val authUrl: String = "",
        val message: String = ""
    )

    suspend fun startRemoteSwitchOnPc(baseUrl: String, token: String, email: String): Result<RemoteSwitchStartResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildJsonObject { put("email", email.trim().lowercase()) }.toString()
                val builder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/quota/switch-remote/start")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                val http = fastHttp.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
                http.newCall(builder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    val quotaElem = obj?.get("quota")?.toString()
                    if (!quotaElem.isNullOrBlank()) ingestQuotaSnapshotJson(quotaElem)
                    if (!res.isSuccessful || obj?.get("ok")?.jsonPrimitive?.booleanOrNull == false) {
                        error(obj?.str("error").orEmpty().ifBlank { "HTTP ${res.code}" })
                    }
                    RemoteSwitchStartResponse(
                        alreadyActive = obj?.get("alreadyActive")?.jsonPrimitive?.booleanOrNull == true,
                        sessionId = obj?.str("sessionId").orEmpty(),
                        authUrl = obj?.str("authUrl").orEmpty(),
                        message = obj?.str("message").orEmpty()
                    )
                }
            }
        }

    suspend fun submitRemoteSwitchCodeOnPc(baseUrl: String, token: String, sessionId: String, code: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildJsonObject {
                    put("sessionId", sessionId)
                    put("code", code.trim())
                }.toString()
                val builder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/quota/switch-remote/code")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                val http = fastHttp.newBuilder().readTimeout(45, TimeUnit.SECONDS).build()
                http.newCall(builder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    val quotaElem = obj?.get("quota")?.toString()
                    if (!quotaElem.isNullOrBlank()) ingestQuotaSnapshotJson(quotaElem)
                    if (!res.isSuccessful || obj?.get("ok")?.jsonPrimitive?.booleanOrNull == false) {
                        error(obj?.str("error").orEmpty().ifBlank { "HTTP ${res.code}" })
                    }
                    obj?.str("message").orEmpty().ifBlank { "Đã chuyển tài khoản Antigravity thành công!" }
                }
            }
        }

    suspend fun cancelRemoteSwitchOnPc(baseUrl: String, token: String, sessionId: String) =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildJsonObject { put("sessionId", sessionId) }.toString()
                val builder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/quota/switch-remote/cancel")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                fastHttp.newCall(builder.build()).execute().close()
            }
        }

    suspend fun switchAccountOnPc(baseUrl: String, token: String, email: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildJsonObject { put("email", email.trim().lowercase()) }.toString()
                val builder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/quota/switch")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                val switchHttp = fastHttp.newBuilder()
                    .readTimeout(185, TimeUnit.SECONDS)
                    .build()
                switchHttp.newCall(builder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    val quotaElem = obj?.get("quota")?.toString()
                    if (!quotaElem.isNullOrBlank()) ingestQuotaSnapshotJson(quotaElem)
                    if (!res.isSuccessful || obj?.get("ok")?.jsonPrimitive?.booleanOrNull == false) {
                        error(obj?.str("error").orEmpty().ifBlank { "HTTP ${res.code}" })
                    }
                    obj?.str("message").orEmpty().ifBlank { "Đã chuyển Antigravity sang $email" }
                }
            }
        }

    suspend fun pushQuotaPrefsToPc(baseUrl: String, token: String, refreshIntervalSeconds: Int, showClaude: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = buildJsonObject {
                    put("refreshIntervalSeconds", refreshIntervalSeconds.coerceAtLeast(30))
                    put("showClaude", showClaude)
                }.toString()
                val builder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/quota/prefs")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                fastHttp.newCall(builder.build()).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

    suspend fun registerAccountToPc(baseUrl: String, token: String, account: QuotaAccount): Boolean =
        withContext(Dispatchers.IO) {
            if (isDesktopPlaceholder(account.id, account.email, account.source)) return@withContext false
            runCatching {
                val body = json.encodeToString(account)
                val builder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/quota/register")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                fastHttp.newCall(builder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    val quotaElem = obj?.get("quota")?.toString()
                    if (!quotaElem.isNullOrBlank()) ingestQuotaSnapshotJson(quotaElem)
                    res.isSuccessful
                }
            }.getOrDefault(false)
        }

    fun removeAccount(id: String) {
        persist(_accounts.value.filterNot { it.id.equals(id, ignoreCase = true) })
    }

    /**
     * Fetches multi-account quota from Antigravity Control Support (port 4810) OR legacy AntigravityQuotaTray (port 47822).
     */
    suspend fun fetchFromHost(host: String, port: Int, token: String = ""): Result<List<QuotaAccount>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val path = if (port == 47822) "/api/accounts" else "/api/quota/accounts"
                val builder = Request.Builder().url("http://$host:$port$path")
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                val raw = fastHttp.newCall(builder.build()).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    res.body?.string().orEmpty()
                }
                val parsed = parseAccountsPayload(raw)
                prefs.update { it.copy(lastQuotaPcHost = host, lastQuotaPcPort = port) }
                mergeAccounts(parsed)
            }
        }

    /**
     * Triggers an active refresh on Antigravity Control Support (port 4810) and reads fresh quotas.
     */
    suspend fun triggerRemoteRefresh(host: String, port: Int, token: String = ""): Result<List<QuotaAccount>> =
        withContext(Dispatchers.IO) {
            if (port == 47822) return@withContext fetchFromHost(host, port, token)
            runCatching {
                val builder = Request.Builder()
                    .url("http://$host:$port/api/quota/refresh")
                    .post(okhttp3.RequestBody.create(null, ByteArray(0)))
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                val raw = fastHttp.newBuilder().readTimeout(15, TimeUnit.SECONDS).build()
                    .newCall(builder.build()).execute().use { res ->
                        if (!res.isSuccessful) error("HTTP ${res.code}")
                        res.body?.string().orEmpty()
                    }
                mergeAccounts(parseAccountsPayload(raw))
            }
        }

    /**
     * Cloud-First fallback: pulls `AntigravityControl/quota/accounts.json` from Google Drive
     * so quota works even when the PC is powered OFF or when on mobile 4G/5G!
     */
    suspend fun fetchFromGoogleDrive(): Result<List<QuotaAccount>> = withContext(Dispatchers.IO) {
        runCatching {
            val rootName = prefs.settings.value.driveRootFolderName.ifBlank { "AntigravityControl" }
            val root = driveApi.findChild("root", rootName, GoogleDriveApi.FOLDER_MIME)
                ?: error("Chưa có thư mục $rootName trên Google Drive")
            val quotaFolder = driveApi.findChild(root.id, "quota", GoogleDriveApi.FOLDER_MIME)
                ?: error("Chưa có dữ liệu Quota đồng bộ từ PC trên Drive")
            val fileNode = driveApi.findChild(quotaFolder.id, "accounts.json")
                ?: error("Chưa có tệp quota/accounts.json trên Drive")

            val raw = driveApi.downloadBytes(fileNode.id).toString(Charsets.UTF_8)
            val parsed = parseAccountsPayload(raw)
            mergeAccounts(parsed)
        }
    }

    /**
     * "Tự tìm Laptop": Scans local Wi-Fi subnet across both port 4810 (Antigravity Control Support)
     * and port 47822 (legacy AntigravityQuotaTray) concurrently!
     */
    suspend fun discoverLaptopsOnLan(): List<DiscoveredQuotaHost> = withContext(Dispatchers.IO) {
        val localIp = detectLocalIpv4() ?: return@withContext emptyList()
        val prefix = localIp.substringBeforeLast('.')
        val myOctet = localIp.substringAfterLast('.').toIntOrNull() ?: -1

        val semaphore = Semaphore(36)
        val ports = listOf(4810, 47822)

        coroutineScope {
            (1..254).filter { it != myOctet }.flatMap { hostNum ->
                val ip = "$prefix.$hostNum"
                ports.map { port ->
                    async {
                        semaphore.withPermit {
                            probeHost(ip, port)
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private fun probeHost(ip: String, port: Int): DiscoveredQuotaHost? {
        return runCatching {
            val path = if (port == 47822) "/api/accounts" else "/api/quota/accounts"
            val req = Request.Builder().url("http://$ip:$port$path").build()
            scanHttp.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val raw = res.body?.string().orEmpty()
                val obj = json.parseToJsonElement(raw).jsonObject
                val list = parseAccountsPayload(raw)
                val name = obj["deviceName"]?.jsonPrimitive?.content
                    ?: if (port == 47822) "Antigravity Quota PC ($ip)" else "Antigravity Control PC ($ip)"
                DiscoveredQuotaHost(ip, port, name, list.size)
            }
        }.getOrNull()
    }

    fun ingestStandaloneWebPayload(rawJson: String): QuotaAccount? {
        return runCatching {
            val obj = json.parseToJsonElement(rawJson).jsonObject
            val gW = parseBucket(obj["geminiWeekly"] as? JsonObject)
            val g5 = parseBucket(obj["gemini5h"] as? JsonObject)
            if (gW == null && g5 == null) return null

            val email = obj["email"]?.jsonPrimitive?.content?.trim().orEmpty()
                .ifBlank { prefs.settings.value.driveAccountEmail.ifBlank { "WebView Android" } }
            val acc = QuotaAccount(
                id = email.lowercase(),
                email = email,
                label = email,
                source = "Android Web",
                plan = obj["plan"]?.jsonPrimitive?.content,
                needsRelogin = false,
                geminiWeekly = gW,
                gemini5h = g5,
                claudeWeekly = parseBucket(obj["claudeWeekly"] as? JsonObject),
                claude5h = parseBucket(obj["claude5h"] as? JsonObject),
                updatedAtIso = Instant.now().toString()
            )
            mergeAccounts(listOf(acc))
            acc
        }.getOrNull()
    }

    fun parseAccountsPayload(raw: String): List<QuotaAccount> {
        val root = json.parseToJsonElement(raw).jsonObject
        val activeEmail = root.strOrNull("activeAccountEmail")?.lowercase()
        val arr = root["accounts"]?.jsonArray ?: root["Accounts"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val email = obj.str("email", "Email", "label", "Label", "id", "Id")
            val id = obj.str("id", "Id").ifBlank { email }.lowercase()
            val src = obj.str("source", "Source").ifBlank { "Google" }
            if (id.isBlank() || isDesktopPlaceholder(id, email, src)) return@mapNotNull null
            val isAct = obj.bool("isActive", "IsActive") ||
                (!activeEmail.isNullOrBlank() && (email.equals(activeEmail, true) || id.equals(activeEmail, true)))
            QuotaAccount(
                id = id,
                email = email.ifBlank { id },
                label = obj.str("label", "Label").ifBlank { email },
                source = src,
                plan = obj.strOrNull("plan", "Plan"),
                isActive = isAct,
                needsRelogin = obj.bool("needsRelogin", "NeedsRelogin"),
                geminiWeekly = parseBucket(obj.obj("geminiWeekly", "GeminiWeekly")),
                gemini5h = parseBucket(obj.obj("gemini5h", "Gemini5h")),
                claudeWeekly = parseBucket(obj.obj("claudeWeekly", "ClaudeWeekly")),
                claude5h = parseBucket(obj.obj("claude5h", "Claude5h")),
                updatedAtIso = obj.str("updatedAtIso", "UpdatedAtIso")
            )
        }
    }

    private fun parseBucket(obj: JsonObject?): QuotaBucket? {
        if (obj == null) return null
        val pct = (obj["percentLeft"] ?: obj["PercentLeft"])?.jsonPrimitive?.intOrNull ?: return null
        val resetIso = obj.str("resetIso", "ResetIso")
        val resetText = obj.str("resetText", "ResetText")
        return QuotaBucket(
            percentLeft = pct.coerceIn(0, 100),
            resetText = formatLiveCountdown(resetIso, resetText),
            resetIso = resetIso
        )
    }

    private fun JsonObject.str(vararg keys: String): String {
        for (k in keys) {
            val v = this[k]?.jsonPrimitive?.content
            if (!v.isNullOrBlank() && v != "null") return v
        }
        return ""
    }

    private fun JsonObject.strOrNull(vararg keys: String): String? = str(*keys).ifBlank { null }
    private fun JsonObject.bool(vararg keys: String): Boolean =
        keys.firstNotNullOfOrNull { this[it]?.jsonPrimitive?.booleanOrNull } ?: false
    private fun JsonObject.obj(vararg keys: String): JsonObject? =
        keys.firstNotNullOfOrNull { this[it] as? JsonObject }

    private fun detectLocalIpv4(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    companion object {
        fun formatLiveCountdown(resetIso: String, fallback: String = "", nowMs: Long = System.currentTimeMillis()): String {
            if (resetIso.isBlank()) return fallback
            return runCatching {
                val targetMs = Instant.parse(resetIso).toEpochMilli()
                val diffMs = targetMs - nowMs
                if (diffMs <= 0L) return "Đang làm mới"
                val totalSecs = ((diffMs + 999L) / 1000L).toInt()
                val days = totalSecs / 86_400
                val hours = (totalSecs % 86_400) / 3600
                val mins = (totalSecs % 3600) / 60
                val secs = totalSecs % 60
                when {
                    days > 0 -> if (hours > 0) "Còn ${days}ng ${hours}g" else "Còn ${days}ng"
                    hours > 0 -> if (mins > 0) "Còn ${hours}g ${mins}p" else "Còn ${hours}g"
                    mins > 0 -> "Còn ${mins}p ${secs.toString().padStart(2, '0')}s"
                    else -> "Còn ${secs}s"
                }
            }.getOrDefault(fallback)
        }

        const val ANDROID_WEBVIEW_EXTRACTOR_JS = """
            (function() {
              try {
                var raw = document.body ? document.body.innerText : '';
                if (!raw || !/Weekly\s+limit|5h\s+limit|Five\s+Hour\s+Limit/i.test(raw)) return null;
                var lines = raw.split(/\r?\n/).map(function(s){return s.trim();}).filter(Boolean);
                function pick(re) {
                  for (var i = 0; i < lines.length; i++) {
                    if (!re.test(lines[i])) continue;
                    var blk = lines.slice(i, i + 4).join(' | ');
                    var pm = blk.match(/(\d{1,3})\s*%/i);
                    var rm = blk.match(/(Resets?\s+in\s+[^|]+|Refresh(?:es)?\s+in\s+[^|]+)/i);
                    if (pm) return { percentLeft: parseInt(pm[1], 10), resetText: rm ? rm[1].trim() : '', resetIso: '' };
                  }
                  return null;
                }
                var emailM = raw.match(/[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}/);
                var planM = raw.match(/Google AI (?:Ultra|Pro|Plus)|Team (?:Premium|Standard)/i);
                var w = pick(/Weekly\s+limit/i);
                var h = pick(/(?:5h|5-hour|Five\s+Hour)\s+limit/i);
                if (!w && !h) return null;
                return JSON.stringify({
                  email: emailM ? emailM[0] : '',
                  plan: planM ? planM[0] : null,
                  geminiWeekly: w,
                  gemini5h: h
                });
              } catch (e) { return null; }
            })();
        """
    }
}
