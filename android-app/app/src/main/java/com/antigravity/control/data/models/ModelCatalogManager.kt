package com.antigravity.control.data.models

import android.content.Context
import com.antigravity.control.data.drive.GoogleDriveApi
import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.model.AiModelOption
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PairedComputer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Self-Updating Multi-Source AI Model Catalog for Android 8+:
 * Automatically stays up to date whenever Google ships or renames models by pulling from:
 * 1. Online PC Bridge (`GET /api/models/catalog` backed by live `agy models`)
 * 2. Google Drive (`AntigravityControl/models/catalog.json` pushed by PC when PC is off)
 * 3. Live official Google Antigravity docs (`https://antigravity.google/api/releases.json` + `docs/models.md`)
 * 4. Live Google Gemini Developer API (`https://generativelanguage.googleapis.com/v1beta/models?key=...`)
 */
class ModelCatalogManager(
    context: Context,
    private val prefs: PreferencesStore,
    private val driveApi: GoogleDriveApi,
    baseHttp: OkHttpClient
) {
    private val file = File(context.filesDir, "antigravity_model_catalog.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val http = baseHttp.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val _catalog = MutableStateFlow(loadSaved())
    val catalog: StateFlow<ModelCatalogSnapshot> = _catalog.asStateFlow()

    private fun loadSaved(): ModelCatalogSnapshot {
        if (file.exists()) {
            val parsed = runCatching { json.decodeFromString<ModelCatalogSnapshot>(file.readText()) }.getOrNull()
            if (parsed != null && parsed.models.isNotEmpty()) {
                return parsed.copy(models = parsed.models.distinctBy { it.id.lowercase() })
            }
        }
        return ModelCatalogSnapshot(
            source = "builtin",
            updatedAtIso = Instant.now().toString(),
            latestReleaseModel = "gemini-helium",
            models = builtinModels()
        )
    }

    private fun persist(snapshot: ModelCatalogSnapshot) {
        _catalog.value = snapshot
        runCatching { file.writeText(json.encodeToString(snapshot)) }
    }

    suspend fun refreshAll(onlinePc: PairedComputer? = null): ModelCatalogSnapshot = withContext(Dispatchers.IO) {
        var models: List<AiModelOption> = emptyList()
        var source = _catalog.value.source
        var latestSlug = _catalog.value.latestReleaseModel

        // 1. Live official releases.json for latest model slug
        val fetchedReleaseSlug = fetchLatestReleaseModelSlug()
        if (!fetchedReleaseSlug.isNullOrBlank()) latestSlug = fetchedReleaseSlug

        // 2. Try live PC Bridge `/api/models/catalog` (authoritative exact CLI IDs)
        if (onlinePc != null) {
            val bridgeModels = fetchFromPcBridge(onlinePc)
            if (bridgeModels.isNotEmpty()) {
                models = bridgeModels
                source = "pc_bridge"
            }
        }

        // 3. Try Google Drive `models/catalog.json` when PC is off
        if (models.isEmpty() && prefs.settings.value.isDriveSignedIn()) {
            val driveModels = fetchFromGoogleDrive()
            if (driveModels.isNotEmpty()) {
                models = driveModels
                source = "google_drive"
            }
        }

        // 4. Always consult live official `https://antigravity.google/docs/models.md` to pick up brand-new Google launches!
        val officialDocModels = fetchOfficialAntigravityDocsModels(latestSlug)
        if (models.isEmpty() && officialDocModels.isNotEmpty()) {
            models = officialDocModels
            source = "antigravity.google"
        } else if (models.isNotEmpty() && officialDocModels.isNotEmpty()) {
            val existingIds = models.map { it.id.lowercase() }.toSet()
            val existingNames = models.map { it.displayName.lowercase() }.toSet()
            val newlyLaunched = officialDocModels.filter { dm ->
                dm.id.lowercase() !in existingIds &&
                    existingNames.none { it == dm.displayName.lowercase() || it.contains(dm.displayName.lowercase()) || dm.displayName.lowercase().contains(it) } &&
                    !dm.displayName.contains("Orchestrator", ignoreCase = true)
            }.map { it.copy(isNew = true) }
            if (newlyLaunched.isNotEmpty()) {
                models = (models + newlyLaunched).distinctBy { it.id.lowercase() }
                source = "$source+antigravity.google"
            }
        }

        models = models.distinctBy { it.id.lowercase() }

        if (models.isEmpty()) {
            models = _catalog.value.models.ifEmpty { builtinModels() }
        }

        // 5. Refresh live public Gemini Developer API models if API key is configured
        val apiModels = refreshGeminiDeveloperModelsInternal()

        val next = ModelCatalogSnapshot(
            source = source,
            updatedAtIso = Instant.now().toString(),
            latestReleaseModel = latestSlug,
            models = models,
            liveGeminiApiModels = apiModels.ifEmpty { _catalog.value.liveGeminiApiModels }
        )
        persist(next)
        next
    }

    suspend fun refreshGeminiDeveloperModels(): List<String> = withContext(Dispatchers.IO) {
        val list = refreshGeminiDeveloperModelsInternal()
        if (list.isNotEmpty()) {
            persist(_catalog.value.copy(liveGeminiApiModels = list, updatedAtIso = Instant.now().toString()))
        }
        list
    }

    private fun refreshGeminiDeveloperModelsInternal(): List<String> {
        val apiKey = prefs.settings.value.geminiApiKey.trim()
        if (apiKey.isBlank()) return emptyList()
        return runCatching {
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey&pageSize=100")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                val arr = json.parseToJsonElement(res.body?.string().orEmpty())
                    .jsonObject["models"]?.jsonArray ?: return@use emptyList()
                arr.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val methods = obj["supportedGenerationMethods"]?.jsonArray
                        ?.map { it.jsonPrimitive.content }.orEmpty()
                    if ("generateContent" !in methods) return@mapNotNull null
                    val rawName = obj["name"]?.jsonPrimitive?.content.orEmpty().removePrefix("models/")
                    if (!rawName.startsWith("gemini-", ignoreCase = true)) return@mapNotNull null
                    if (rawName.contains("embedding", true) || rawName.contains("tts", true) || rawName.contains("image", true)) {
                        return@mapNotNull null
                    }
                    rawName
                }.sortedDescending()
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchLatestReleaseModelSlug(): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://antigravity.google/api/releases.json")
                .header("User-Agent", "AntigravityControl-Android")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                obj["latest"]?.jsonObject?.get("models")?.jsonObject?.get("version")?.jsonPrimitive?.content
            }
        }.getOrNull()
    }

    private fun fetchFromPcBridge(pc: PairedComputer): List<AiModelOption> {
        return runCatching {
            val req = Request.Builder()
                .url("${pc.activeBaseUrl()}/api/models/catalog")
                .header("Authorization", "Bearer ${pc.token}")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                parseCatalogJson(res.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun fetchFromGoogleDrive(): List<AiModelOption> {
        return runCatching {
            val rootName = prefs.settings.value.driveRootFolderName.ifBlank { "AntigravityControl" }
            val root = driveApi.findChild("root", rootName, GoogleDriveApi.FOLDER_MIME) ?: return emptyList()
            val folder = driveApi.findChild(root.id, "models", GoogleDriveApi.FOLDER_MIME) ?: return emptyList()
            val fileNode = driveApi.findChild(folder.id, "catalog.json") ?: return emptyList()
            parseCatalogJson(driveApi.downloadBytes(fileNode.id).toString(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    private fun fetchOfficialAntigravityDocsModels(latestSlug: String): List<AiModelOption> {
        return runCatching {
            val req = Request.Builder()
                .url("https://antigravity.google/docs/models.md")
                .header("User-Agent", "AntigravityControl-Android")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                parseOfficialDocsMarkdown(res.body?.string().orEmpty(), latestSlug)
            }
        }.getOrDefault(emptyList())
    }

    fun parseCatalogJson(raw: String): List<AiModelOption> {
        val obj = json.parseToJsonElement(raw).jsonObject
        val arr = obj["models"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { elem ->
            val m = elem.jsonObject
            val id = m["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val displayName = m["displayName"]?.jsonPrimitive?.content ?: id
            val efforts = m["supportedEfforts"]?.jsonArray?.map { it.jsonPrimitive.content }
                ?.ifEmpty { listOf("low", "medium", "high") } ?: listOf("low", "medium", "high")
            val variants = m["variantIds"]?.jsonObject?.entries?.associate {
                it.key to it.value.jsonPrimitive.content
            }.orEmpty()
            AiModelOption(
                id = id,
                displayName = displayName,
                provider = m["provider"]?.jsonPrimitive?.content ?: "gemini",
                isNew = m["isNew"]?.jsonPrimitive?.booleanOrNull ?: false,
                defaultEffort = m["defaultEffort"]?.jsonPrimitive?.content ?: efforts.last(),
                supportedEfforts = efforts,
                variantIds = variants,
                cloudApiTier = m["cloudApiTier"]?.jsonPrimitive?.content ?: "pro",
                directApiModelId = m["directApiModelId"]?.jsonPrimitive?.content
            )
        }
    }

    fun findModel(modelId: String): AiModelOption? {
        val clean = modelId.trim()
        val list = _catalog.value.models
        return list.find { it.id.equals(clean, ignoreCase = true) }
            ?: list.find { it.variantIds.values.any { v -> v.equals(clean, ignoreCase = true) } }
            ?: list.firstOrNull()
    }

    /**
     * Resolves exact `--model` flag ID for PC Bridge `agy` CLI (e.g. `gemini-4-neon-xhigh`).
     */
    fun resolveCliModelId(modelId: String, effort: String): String {
        val opt = findModel(modelId) ?: return modelId
        return opt.variantIds[effort.lowercase()]
            ?: opt.variantIds[opt.defaultEffort]
            ?: opt.variantIds.values.firstOrNull()
            ?: opt.id
    }

    /**
     * Resolves the best live public Google Gemini Developer API model ID for Cloud-First mode (when PC is OFF).
     * Automatically picks the newest live model returned by `generativelanguage.googleapis.com/v1beta/models`!
     */
    fun resolveCloudApiModelId(modelId: String): String {
        val clean = modelId.trim()
        val live = _catalog.value.liveGeminiApiModels

        // If user directly picked a live Developer API model ID
        if (live.any { it.equals(clean, ignoreCase = true) }) return clean

        val opt = findModel(clean)
        if (!opt?.directApiModelId.isNullOrBlank()) return opt!!.directApiModelId!!

        val tier = opt?.cloudApiTier ?: when {
            clean.contains("lite", true) -> "flash_lite"
            clean.contains("flash", true) || clean.contains("helium", true) || clean.contains("hydrogen", true) -> "flash"
            else -> "pro"
        }

        return pickBestLiveApiModel(live, tier)
    }

    /**
     * Ordered deduplicated Gemini Developer API fallback chain for Cloud-First mode.
     * Ensures Free-Tier API keys (where `gemini-2.5-pro` / `gemini-3.1-pro` often return HTTP 429 limit=0)
     * automatically cascade to working Flash / Flash-Lite models without failing the user's prompt.
     */
    fun resolveCloudApiFallbackChain(modelId: String): List<String> {
        val primary = resolveCloudApiModelId(modelId)
        return buildCloudApiFallbackChain(primary, _catalog.value.liveGeminiApiModels)
    }

    companion object {
        fun effortLabel(effortKey: String): String = when (effortKey.lowercase()) {
            "low" -> "Low"
            "medium" -> "Medium"
            "high" -> "High"
            "xhigh", "extra", "extra high" -> "Extra High"
            else -> effortKey.replaceFirstChar { it.uppercase() }
        }

        fun pickBestLiveApiModel(liveModels: List<String>, tier: String): String {
            fun score(id: String): Int {
                val low = id.lowercase()
                // Prefer stable/latest higher major.minor versions; avoid old 1.x or exp if stable exists
                val verMatch = Regex("gemini-(\\d+)(?:\\.(\\d+))?").find(low)
                val major = verMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val minor = verMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                var s = major * 1000 + minor * 100
                if (low.contains("latest")) s += 30
                if (low.contains("preview")) s -= 10
                if (low.contains("exp")) s -= 20
                return s
            }

            val candidates = when (tier) {
                "flash_lite" -> liveModels.filter { it.contains("flash-lite", true) || it.contains("lite", true) }
                "flash" -> liveModels.filter { it.contains("flash", true) && !it.contains("lite", true) }
                else -> liveModels.filter { it.contains("pro", true) }
            }

            val best = candidates.maxByOrNull { score(it) } ?: liveModels.maxByOrNull { score(it) }
            if (!best.isNullOrBlank()) return best

            return when (tier) {
                "flash_lite" -> "gemini-2.5-flash-lite"
                "flash" -> "gemini-2.5-flash"
                else -> "gemini-2.5-pro"
            }
        }

        fun buildCloudApiFallbackChain(primaryModel: String, liveModels: List<String>): List<String> {
            val chain = LinkedHashSet<String>()
            if (primaryModel.isNotBlank()) chain.add(primaryModel)
            // Always prioritize proven Free-Tier Flash models right after primary so 429 on Pro/Neon recovers immediately!
            listOf(
                "gemini-2.5-flash",
                "gemini-2.5-flash-lite",
                "gemini-2.0-flash",
                "gemini-2.0-flash-lite",
                "gemini-flash-latest"
            ).forEach { chain.add(it) }
            val liveFlash = pickBestLiveApiModel(liveModels, "flash")
            if (liveFlash.isNotBlank()) chain.add(liveFlash)
            val liveLite = pickBestLiveApiModel(liveModels, "flash_lite")
            if (liveLite.isNotBlank()) chain.add(liveLite)
            return chain.filter { it.isNotBlank() }.take(6)
        }

        fun parseOfficialDocsMarkdown(markdown: String, latestReleaseSlug: String = ""): List<AiModelOption> {
            val out = mutableListOf<AiModelOption>()
            val seen = mutableSetOf<String>()
            val builtinByName = builtinModels().associateBy { it.displayName.lowercase() }

            for (line in markdown.lines()) {
                if (!line.startsWith("|")) continue
                val cols = line.split("|").map { it.trim() }
                if (cols.size < 5) continue
                val name = cols[1]
                    .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "")
                    .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
                    .replace("*", "")
                    .replace("(thinking)", "", ignoreCase = true)
                    .trim()

                if (name.isBlank() || name.equals("Model", true) || name.startsWith("---")) continue
                if (!Regex("Gemini|Orchestrator|Claude|GPT", RegexOption.IGNORE_CASE).containsMatchIn(name)) continue
                val consumerAvail = "${cols[2]} ${cols[3]} ${cols[4]}"
                if (!consumerAvail.contains("✅")) continue

                val key = name.lowercase()
                if (!seen.add(key)) continue

                // Prefer rich builtin mapping when exact model matches, otherwise synthesize dynamically!
                val exact = builtinByName[key]
                if (exact != null) {
                    out.add(exact)
                } else if (name.equals("Orchestrator", ignoreCase = true)) {
                    out.addAll(builtinModels().filter { it.provider == "orchestrator" })
                } else {
                    val slug = key.replace(Regex("[^a-z0-9]+"), "-").trim('-')
                    val provider = when {
                        key.contains("orchestrator") -> "orchestrator"
                        key.contains("claude") -> "claude"
                        key.contains("gpt") -> "gpt"
                        else -> "gemini"
                    }
                    val hasXHigh = key.contains("neon") || key.contains("helium") || key.contains("hydrogen") || provider == "gemini"
                    val efforts = if (hasXHigh) listOf("low", "medium", "high", "xhigh") else listOf("low", "medium", "high")
                    val tier = if (key.contains("helium") || key.contains("hydrogen") || key.contains("flash") || key.contains("sonnet")) "flash" else "pro"
                    out.add(
                        AiModelOption(
                            id = slug,
                            displayName = name,
                            provider = provider,
                            isNew = latestReleaseSlug.isNotBlank() && slug.contains(latestReleaseSlug.lowercase()),
                            defaultEffort = if (efforts.contains("xhigh") && key.contains("neon")) "xhigh" else "medium",
                            supportedEfforts = efforts,
                            variantIds = efforts.associateWith { "$slug-$it" },
                            cloudApiTier = tier
                        )
                    )
                }
            }
            return out
        }

        fun builtinModels(): List<AiModelOption> = listOf(
            AiModelOption(
                id = "gemini-4-neon",
                displayName = "Gemini Neon",
                provider = "gemini",
                isNew = true,
                defaultEffort = "xhigh",
                supportedEfforts = listOf("low", "medium", "high", "xhigh"),
                variantIds = mapOf(
                    "low" to "gemini-4-neon-low",
                    "medium" to "gemini-4-neon-medium",
                    "high" to "gemini-4-neon-high",
                    "xhigh" to "gemini-4-neon-xhigh"
                ),
                cloudApiTier = "pro"
            ),
            AiModelOption(
                id = "gemini-4-carbon",
                displayName = "Gemini Carbon",
                provider = "gemini",
                isNew = false,
                defaultEffort = "medium",
                supportedEfforts = listOf("low", "medium", "high"),
                variantIds = mapOf(
                    "low" to "gemini-4-carbon-low",
                    "medium" to "gemini-4-carbon-medium",
                    "high" to "gemini-4-carbon-high"
                ),
                cloudApiTier = "pro"
            ),
            AiModelOption(
                id = "gemini-helium",
                displayName = "Gemini Helium",
                provider = "gemini",
                isNew = true,
                defaultEffort = "medium",
                supportedEfforts = listOf("low", "medium", "high", "xhigh"),
                variantIds = mapOf(
                    "low" to "gemini-helium-low",
                    "medium" to "gemini-helium-medium",
                    "high" to "gemini-helium-high",
                    "xhigh" to "gemini-helium-xhigh"
                ),
                cloudApiTier = "flash"
            ),
            AiModelOption(
                id = "gemini-4-hydrogen",
                displayName = "Gemini Hydrogen",
                provider = "gemini",
                isNew = false,
                defaultEffort = "medium",
                supportedEfforts = listOf("low", "medium", "high", "xhigh"),
                variantIds = mapOf(
                    "low" to "gemini-4-hydrogen-low",
                    "medium" to "gemini-4-hydrogen-medium",
                    "high" to "gemini-4-hydrogen-high",
                    "xhigh" to "gemini-4-hydrogen-xhigh"
                ),
                cloudApiTier = "flash"
            ),
            AiModelOption(
                id = "gemini-pro-orchestrator-neon",
                displayName = "Orchestrator · Gemini Neon",
                provider = "orchestrator",
                isNew = true,
                defaultEffort = "high",
                supportedEfforts = listOf("high"),
                variantIds = mapOf("high" to "gemini-pro-orchestrator-neon"),
                cloudApiTier = "pro"
            ),
            AiModelOption(
                id = "gemini-pro-orchestrator",
                displayName = "Orchestrator · Gemini Carbon",
                provider = "orchestrator",
                isNew = false,
                defaultEffort = "high",
                supportedEfforts = listOf("high"),
                variantIds = mapOf("high" to "gemini-pro-orchestrator"),
                cloudApiTier = "pro"
            ),
            AiModelOption(
                id = "claude-opus-5-5",
                displayName = "Claude Opus 5.5",
                provider = "claude",
                isNew = false,
                defaultEffort = "medium",
                supportedEfforts = listOf("low", "medium", "high"),
                variantIds = mapOf(
                    "low" to "claude-opus-5-5-low",
                    "medium" to "claude-opus-5-5-medium",
                    "high" to "claude-opus-5-5-high"
                ),
                cloudApiTier = "pro"
            ),
            AiModelOption(
                id = "claude-sonnet-5-5",
                displayName = "Claude Sonnet 5.5",
                provider = "claude",
                isNew = false,
                defaultEffort = "medium",
                supportedEfforts = listOf("low", "medium", "high"),
                variantIds = mapOf(
                    "low" to "claude-sonnet-5-5-low",
                    "medium" to "claude-sonnet-5-5-medium",
                    "high" to "claude-sonnet-5-5-high"
                ),
                cloudApiTier = "flash"
            )
        )
    }
}
