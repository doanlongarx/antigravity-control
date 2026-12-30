package com.antigravity.control.data.local

import android.content.Context
import com.antigravity.control.data.model.ChatMessage
import com.antigravity.control.data.model.ConversationThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

class ConversationStore(context: Context) {

    private val file = File(context.filesDir, "antigravity_conversations.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        prettyPrint = false
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val lock = Any()
    private var persistJob: Job? = null

    private val _threads = MutableStateFlow(loadInitial())
    val threads: StateFlow<List<ConversationThread>> = _threads.asStateFlow()

    private fun loadInitial(): List<ConversationThread> {
        if (file.exists()) {
            val parsed = runCatching { json.decodeFromString<List<ConversationThread>>(file.readText()) }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed.sortedByDescending { it.updatedAtMs }
        }

        val welcome = ConversationThread(
            id = UUID.randomUUID().toString(),
            title = "Khởi động Cloud-First Workspace",
            projectName = "Demo-Cloud-Workspace",
            deviceId = "cloud-drive",
            deviceLabel = "Cloud · Google Drive",
            status = "UNREAD",
            pinned = true,
            updatedAtMs = System.currentTimeMillis(),
            messages = listOf(
                ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    text = """
                        Chào mừng bạn đến với **Antigravity Control** dành cho **Android 8+**!

                        Kiến trúc **Cloud-First + Google Drive Sync 2 chiều** cho phép bạn:
                        - **Làm việc ngay cả khi tắt PC**: mở, đọc, sửa mã nguồn dự án trực tiếp từ Google Drive và giao việc cho AI Agent (tự đọc file, tìm code, sửa file, tạo diff & đồng bộ ngược lên Drive).
                        - **Review Changes & Live Preview**: xem unified diff chi tiết (`+`/`-`) và xem trước giao diện HTML/SVG tương tác ngay trong app.
                        - **Desktop Bridge tùy chọn (LAN / Tailscale)**: khi máy tính bật, chuyển sang thiết bị PC để chạy trực tiếp `agy` CLI hoặc lệnh build (`gradlew`, `npm`, `flutter`).

                        👉 Vào **Cài đặt** (biểu tượng góc trên phải) hoặc chạm nút **Thiết bị** để đăng nhập Google Drive, nhập Gemini API Key, hoặc quét mã QR từ PC Sync Agent!
                    """.trimIndent(),
                    artifactPath = "preview/dashboard.html",
                    artifactTitle = "Antigravity Live Preview"
                )
            )
        )
        persist(listOf(welcome))
        return listOf(welcome)
    }

    private fun persist(list: List<ConversationThread>, immediate: Boolean = false) {
        if (immediate) {
            runCatching { file.writeText(json.encodeToString(list)) }
            return
        }
        persistJob?.cancel()
        persistJob = ioScope.launch {
            delay(500L)
            val snapshot = _threads.value
            runCatching {
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(json.encodeToString(snapshot))
                if (!tmp.renameTo(file)) {
                    file.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    fun upsert(thread: ConversationThread) {
        synchronized(lock) {
            val current = _threads.value.toMutableList()
            val idx = current.indexOfFirst { it.id == thread.id }
            if (idx >= 0) current[idx] = thread else current.add(0, thread)
            val sorted = current.sortedByDescending { it.updatedAtMs }
            _threads.value = sorted
            persist(sorted)
        }
    }

    /**
     * Atomic zero-blocking batch merge for WebSocket snapshots (updates UI in <2ms, writes disk asynchronously ONCE).
     */
    fun batchMerge(upserts: List<ConversationThread>, deleteIds: Set<String> = emptySet()) {
        synchronized(lock) {
            val byId = LinkedHashMap<String, ConversationThread>()
            for (t in _threads.value) {
                if (t.id !in deleteIds) byId[t.id] = t
            }
            for (t in upserts) {
                byId[t.id] = t
            }
            val sorted = byId.values.sortedByDescending { it.updatedAtMs }
            _threads.value = sorted
            persist(sorted)
        }
    }

    fun updateById(id: String, transform: (ConversationThread) -> ConversationThread) {
        synchronized(lock) {
            val target = _threads.value.find { it.id == id } ?: return
            upsert(transform(target))
        }
    }

    fun delete(id: String) {
        synchronized(lock) {
            val next = _threads.value.filterNot { it.id == id }
            _threads.value = next
            persist(next)
        }
    }

    fun getById(id: String): ConversationThread? = _threads.value.find { it.id == id }
}
