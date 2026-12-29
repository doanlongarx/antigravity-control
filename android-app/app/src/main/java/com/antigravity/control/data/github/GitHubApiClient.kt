package com.antigravity.control.data.github

import com.antigravity.control.data.model.GitHubReleaseAssetItem
import com.antigravity.control.data.model.GitHubReleaseSummary
import com.antigravity.control.data.model.GitHubWorkflowRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

data class GitHubFileChange(
    val path: String,
    val contentBytes: ByteArray?, // null means DELETED
    val deleted: Boolean = false
)

data class GitHubPushResult(
    val commitSha: String,
    val branch: String,
    val filesCommitted: Int,
    val commitUrl: String
)

/**
 * Direct Mobile DevOps over GitHub REST API v3 (works on Android 8+ even while PC is OFF!):
 * 1. Atomic multi-file Commit & Push via Git Data API (Blob -> Tree -> Commit -> Ref)
 * 2. Live GitHub Actions CI/CD workflow monitor
 * 3. Direct GitHub Releases APK/EXE listing
 */
class GitHubApiClient(private val http: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    companion object {
        private const val API = "https://api.github.com"

        fun normalizeRepoSlug(raw: String): String {
            val s = raw.trim().removeSuffix(".git").removeSuffix("/")
            val m = Regex("github\\.com[:/]([^/\\s]+/[^/\\s]+)$", RegexOption.IGNORE_CASE).find(s)
            return m?.groupValues?.get(1) ?: s
        }
    }

    private fun Request.Builder.withGitHubHeaders(token: String): Request.Builder {
        header("Accept", "application/vnd.github+json")
        header("X-GitHub-Api-Version", "2022-11-28")
        header("User-Agent", "AntigravityControl-Android")
        if (token.isNotBlank()) {
            header("Authorization", "Bearer ${token.trim()}")
        }
        return this
    }

    private fun executeJson(req: Request): String {
        http.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val msg = runCatching {
                    json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content
                }.getOrNull() ?: body.take(220)
                error("GitHub API ${res.code}: $msg")
            }
            return body
        }
    }

    /**
     * Pushes all modified/added/deleted project files directly to GitHub in one atomic commit!
     */
    suspend fun commitAndPushChanges(
        repoInput: String,
        branchInput: String,
        commitMessage: String,
        token: String,
        changes: List<GitHubFileChange>
    ): Result<GitHubPushResult> = withContext(Dispatchers.IO) {
        runCatching {
            val repo = normalizeRepoSlug(repoInput)
            require(repo.contains("/")) { "Tên repo phải có dạng owner/repo (vd: doanlongarx/antigravity-control)" }
            require(token.isNotBlank()) { "Cần nhập GitHub Personal Access Token (PAT) trong Cài đặt > mục 5 để Commit & Push." }
            require(changes.isNotEmpty()) { "Không có tệp thay đổi nào để commit." }
            val branch = branchInput.trim().ifBlank { "main" }

            // 1. Get HEAD commit SHA of target branch
            val refJson = executeJson(
                Request.Builder()
                    .url("$API/repos/$repo/git/ref/heads/$branch")
                    .withGitHubHeaders(token)
                    .build()
            )
            val headCommitSha = json.parseToJsonElement(refJson)
                .jsonObject["object"]?.jsonObject?.get("sha")?.jsonPrimitive?.content
                ?: error("Không tìm thấy nhánh '$branch' trên $repo")

            // 2. Get base tree SHA from HEAD commit
            val headCommitJson = executeJson(
                Request.Builder()
                    .url("$API/repos/$repo/git/commits/$headCommitSha")
                    .withGitHubHeaders(token)
                    .build()
            )
            val baseTreeSha = json.parseToJsonElement(headCommitJson)
                .jsonObject["tree"]?.jsonObject?.get("sha")?.jsonPrimitive?.content
                ?: error("Không đọc được base tree SHA")

            // 3. Create blobs for added/modified files & assemble Git tree entries
            val treeItems = buildJsonArray {
                for (change in changes) {
                    val cleanPath = change.path.trimStart('/')
                    if (change.deleted || change.contentBytes == null) {
                        add(buildJsonObject {
                            put("path", cleanPath)
                            put("mode", "100644")
                            put("type", "blob")
                            put("sha", JsonNull)
                        })
                    } else {
                        val b64 = Base64.getEncoder().encodeToString(change.contentBytes)
                        val blobBody = buildJsonObject {
                            put("content", b64)
                            put("encoding", "base64")
                        }.toString()
                        val blobRes = executeJson(
                            Request.Builder()
                                .url("$API/repos/$repo/git/blobs")
                                .withGitHubHeaders(token)
                                .post(blobBody.toRequestBody(jsonMedia))
                                .build()
                        )
                        val blobSha = json.parseToJsonElement(blobRes)
                            .jsonObject["sha"]?.jsonPrimitive?.content
                            ?: error("Tạo blob thất bại cho $cleanPath")

                        add(buildJsonObject {
                            put("path", cleanPath)
                            put("mode", "100644")
                            put("type", "blob")
                            put("sha", blobSha)
                        })
                    }
                }
            }

            // 4. Create new tree
            val treePayload = buildJsonObject {
                put("base_tree", baseTreeSha)
                put("tree", treeItems)
            }.toString()
            val newTreeRes = executeJson(
                Request.Builder()
                    .url("$API/repos/$repo/git/trees")
                    .withGitHubHeaders(token)
                    .post(treePayload.toRequestBody(jsonMedia))
                    .build()
            )
            val newTreeSha = json.parseToJsonElement(newTreeRes)
                .jsonObject["sha"]?.jsonPrimitive?.content
                ?: error("Tạo Git tree thất bại")

            // 5. Create new commit
            val commitPayload = buildJsonObject {
                put("message", commitMessage.trim().ifBlank { "Update from Antigravity Control (Android)" })
                put("tree", newTreeSha)
                put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(headCommitSha)) })
            }.toString()
            val newCommitRes = executeJson(
                Request.Builder()
                    .url("$API/repos/$repo/git/commits")
                    .withGitHubHeaders(token)
                    .post(commitPayload.toRequestBody(jsonMedia))
                    .build()
            )
            val newCommitObj = json.parseToJsonElement(newCommitRes).jsonObject
            val newCommitSha = newCommitObj["sha"]?.jsonPrimitive?.content
                ?: error("Tạo commit thất bại")

            // 6. Fast-forward branch ref
            val patchPayload = buildJsonObject {
                put("sha", newCommitSha)
                put("force", false)
            }.toString()
            executeJson(
                Request.Builder()
                    .url("$API/repos/$repo/git/refs/heads/$branch")
                    .withGitHubHeaders(token)
                    .patch(patchPayload.toRequestBody(jsonMedia))
                    .build()
            )

            GitHubPushResult(
                commitSha = newCommitSha,
                branch = branch,
                filesCommitted = changes.size,
                commitUrl = "https://github.com/$repo/commit/$newCommitSha"
            )
        }
    }

    suspend fun listWorkflowRuns(repoInput: String, token: String = ""): Result<List<GitHubWorkflowRun>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val repo = normalizeRepoSlug(repoInput)
                require(repo.contains("/")) { "Repo không hợp lệ: $repoInput" }
                val raw = executeJson(
                    Request.Builder()
                        .url("$API/repos/$repo/actions/runs?per_page=15")
                        .withGitHubHeaders(token)
                        .build()
                )
                val arr = json.parseToJsonElement(raw).jsonObject["workflow_runs"]?.jsonArray
                    ?: return@runCatching emptyList()
                arr.map { elem ->
                    val o = elem.jsonObject
                    val headCommit = o["head_commit"]?.jsonObject
                    GitHubWorkflowRun(
                        id = o["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                        name = o["name"]?.jsonPrimitive?.content ?: "Workflow",
                        status = o["status"]?.jsonPrimitive?.content ?: "unknown",
                        conclusion = o["conclusion"]?.jsonPrimitive?.content?.takeIf { it != "null" },
                        headBranch = o["head_branch"]?.jsonPrimitive?.content.orEmpty(),
                        commitMessage = headCommit?.get("message")?.jsonPrimitive?.content?.lineSequence()?.firstOrNull().orEmpty(),
                        createdAt = o["created_at"]?.jsonPrimitive?.content.orEmpty(),
                        updatedAt = o["updated_at"]?.jsonPrimitive?.content.orEmpty(),
                        htmlUrl = o["html_url"]?.jsonPrimitive?.content.orEmpty()
                    )
                }
            }
        }

    suspend fun listReleases(repoInput: String, token: String = ""): Result<List<GitHubReleaseSummary>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val repo = normalizeRepoSlug(repoInput)
                require(repo.contains("/")) { "Repo không hợp lệ: $repoInput" }
                val raw = executeJson(
                    Request.Builder()
                        .url("$API/repos/$repo/releases?per_page=8")
                        .withGitHubHeaders(token)
                        .build()
                )
                val arr = json.parseToJsonElement(raw).jsonArray
                arr.map { elem ->
                    val o = elem.jsonObject
                    val assets = o["assets"]?.jsonArray?.map { a ->
                        val ao = a.jsonObject
                        GitHubReleaseAssetItem(
                            name = ao["name"]?.jsonPrimitive?.content.orEmpty(),
                            downloadUrl = ao["browser_download_url"]?.jsonPrimitive?.content.orEmpty(),
                            sizeBytes = ao["size"]?.jsonPrimitive?.longOrNull ?: 0L
                        )
                    }.orEmpty()
                    GitHubReleaseSummary(
                        tagName = o["tag_name"]?.jsonPrimitive?.content.orEmpty(),
                        name = o["name"]?.jsonPrimitive?.content.orEmpty(),
                        publishedAt = o["published_at"]?.jsonPrimitive?.content.orEmpty(),
                        htmlUrl = o["html_url"]?.jsonPrimitive?.content.orEmpty(),
                        assets = assets
                    )
                }
            }
        }
}
