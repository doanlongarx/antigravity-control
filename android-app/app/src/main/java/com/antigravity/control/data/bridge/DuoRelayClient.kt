package com.antigravity.control.data.bridge

import android.util.Base64
import com.antigravity.control.data.model.PairedComputer
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * DUO-powered zero-VPS encrypted Internet Rendezvous & RPC client for Android 8.0+.
 * Matches `pc-agent/src/bridge/duoRelay.js` byte-for-byte (MQTT 3.1.1 over WSS + AES-256-GCM)
 * so Android can reach the online PC across 4G/5G/NAT from anywhere on Earth EVEN when
 * Cloudflare Quick Tunnel hits HTTP 429 or Tailscale is not installed!
 */
class DuoRelayClient(baseHttp: OkHttpClient) {

    private val wsHttp = baseHttp.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val rng = SecureRandom()

    companion object {
        val BROKERS = listOf(
            "wss://broker.emqx.io:8084/mqtt",
            "wss://broker.hivemq.com:8884/mqtt"
        )
    }

    private fun sha256(input: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))

    private fun topicHash(deviceId: String): String {
        val clean = deviceId.trim().lowercase()
        val digest = sha256("ag-duo-topic-v1:$clean")
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun aesKey(deviceId: String, token: String): SecretKeySpec {
        val clean = deviceId.trim().lowercase()
        return SecretKeySpec(sha256("ag-duo-key-v1:$clean:${token.trim()}"), "AES")
    }

    private fun encryptEnvelope(deviceId: String, token: String, payloadJson: String): String {
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey(deviceId, token), GCMParameterSpec(128, iv))
        val out = cipher.doFinal(payloadJson.toByteArray(Charsets.UTF_8))
        val ctLen = out.size - 16
        val ct = out.copyOfRange(0, ctLen)
        val tag = out.copyOfRange(ctLen, out.size)
        return buildJsonObject {
            put("v", 1)
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            put("tag", Base64.encodeToString(tag, Base64.NO_WRAP))
            put("ts", System.currentTimeMillis())
        }.toString()
    }

    private fun decryptEnvelope(deviceId: String, token: String, envelopeText: String): JsonObject? = runCatching {
        val env = json.parseToJsonElement(envelopeText) as? JsonObject ?: return null
        if (env["v"]?.jsonPrimitive?.content != "1") return null
        val iv = Base64.decode(env["iv"]?.jsonPrimitive?.content ?: return null, Base64.NO_WRAP)
        val ct = Base64.decode(env["ct"]?.jsonPrimitive?.content ?: return null, Base64.NO_WRAP)
        val tag = Base64.decode(env["tag"]?.jsonPrimitive?.content ?: return null, Base64.NO_WRAP)
        val combined = ByteArray(ct.size + tag.size)
        System.arraycopy(ct, 0, combined, 0, ct.size)
        System.arraycopy(tag, 0, combined, ct.size, tag.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, aesKey(deviceId, token), GCMParameterSpec(128, iv))
        val pt = cipher.doFinal(combined).toString(Charsets.UTF_8)
        json.parseToJsonElement(pt) as? JsonObject
    }.getOrNull()

    private fun encodeRemLen(len: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var x = len
        do {
            var digit = x % 128
            x /= 128
            if (x > 0) digit = digit or 0x80
            out.write(digit)
        } while (x > 0)
        return out.toByteArray()
    }

    private fun encodeUtf8(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return byteArrayOf(((b.size ushr 8) and 0xFF).toByte(), (b.size and 0xFF).toByte()) + b
    }

    private fun buildConnect(clientId: String): ByteString {
        val body = encodeUtf8("MQTT") + byteArrayOf(0x04, 0x02, 0x00, 45) + encodeUtf8(clientId)
        return (byteArrayOf(0x10) + encodeRemLen(body.size) + body).toByteString()
    }

    private fun buildSubscribe(packetId: Int, topic: String): ByteString {
        val body = byteArrayOf(((packetId ushr 8) and 0xFF).toByte(), (packetId and 0xFF).toByte()) +
            encodeUtf8(topic) + byteArrayOf(0x00)
        return (byteArrayOf(0x82.toByte()) + encodeRemLen(body.size) + body).toByteString()
    }

    private fun buildPublish(topic: String, payload: String): ByteString {
        val body = encodeUtf8(topic) + payload.toByteArray(Charsets.UTF_8)
        return (byteArrayOf(0x30) + encodeRemLen(body.size) + body).toByteString()
    }

    private data class MqttPacket(val type: Int, val topic: String? = null, val payload: String? = null)

    private fun parsePackets(buf: ByteArray): List<MqttPacket> {
        val res = mutableListOf<MqttPacket>()
        var off = 0
        while (off + 2 <= buf.size) {
            val header = buf[off].toInt() and 0xFF
            val type = (header ushr 4) and 0x0F
            var mul = 1
            var remLen = 0
            var pos = off + 1
            var complete = false
            while (pos < buf.size && pos < off + 5) {
                val b = buf[pos++].toInt() and 0xFF
                remLen += (b and 0x7F) * mul
                if ((b and 0x80) == 0) {
                    complete = true
                    break
                }
                mul *= 128
            }
            if (!complete || pos + remLen > buf.size) break
            val end = pos + remLen
            if (type == 3 && pos + 2 <= end) {
                val qos = (header ushr 1) and 0x03
                val tLen = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
                val tStart = pos + 2
                val tEnd = tStart + tLen
                if (tEnd <= end) {
                    val topic = String(buf, tStart, tLen, Charsets.UTF_8)
                    val pStart = if (qos > 0) tEnd + 2 else tEnd
                    val payload = if (pStart <= end) String(buf, pStart, end - pStart, Charsets.UTF_8) else ""
                    res.add(MqttPacket(type, topic, payload))
                }
            } else {
                res.add(MqttPacket(type))
            }
            off = end
        }
        return res
    }

    /**
     * Reads the PC's retained encrypted DUO beacon over WSS MQTT to discover fresh LAN/VPN/Tunnel/RDP state.
     */
    suspend fun fetchBeacon(pc: PairedComputer, timeoutMs: Long = 3500L): JsonObject? {
        if (pc.id.isBlank() || pc.token.isBlank()) return null
        val hash = topicHash(pc.id)
        val infoTopic = "ag/r/v1/$hash/info"
        val deferred = CompletableDeferred<JsonObject?>()
        val sockets = mutableListOf<WebSocket>()

        for (broker in BROKERS) {
            val req = Request.Builder().url(broker).header("Sec-WebSocket-Protocol", "mqtt").build()
            val ws = wsHttp.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(buildConnect("ag-a-${UUID.randomUUID().toString().take(8)}"))
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    for (pkt in parsePackets(bytes.toByteArray())) {
                        if (pkt.type == 2) {
                            webSocket.send(buildSubscribe(1, infoTopic))
                        } else if (pkt.type == 3 && pkt.topic == infoTopic && !pkt.payload.isNullOrBlank()) {
                            val obj = decryptEnvelope(pc.id, pc.token, pkt.payload)
                            if (obj != null && obj["online"]?.jsonPrimitive?.booleanOrNull == true) {
                                deferred.complete(obj)
                            }
                        }
                    }
                }
            })
            sockets.add(ws)
        }

        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        sockets.forEach { runCatching { it.close(1000, "done") } }
        return result
    }

    /**
     * Sends an AES-256-GCM encrypted RPC command directly to the online PC via DUO's WSS MQTT relay.
     */
    suspend fun sendEncryptedCommand(
        pc: PairedComputer,
        commandObj: JsonObject,
        timeoutMs: Long = 20_000L
    ): JsonObject? {
        if (pc.id.isBlank() || pc.token.isBlank()) return null
        val cmdId = commandObj["id"]?.jsonPrimitive?.content ?: UUID.randomUUID().toString().take(12)
        val hash = topicHash(pc.id)
        val cmdTopic = "ag/r/v1/$hash/cmd"
        val resTopic = "ag/r/v1/$hash/res"
        val deferred = CompletableDeferred<JsonObject?>()
        val sockets = mutableListOf<WebSocket>()
        val enriched = buildJsonObject {
            put("id", cmdId)
            commandObj.forEach { (k, v) -> if (k != "id") put(k, v) }
        }.toString()
        val encrypted = encryptEnvelope(pc.id, pc.token, enriched)

        for (broker in BROKERS) {
            val req = Request.Builder().url(broker).header("Sec-WebSocket-Protocol", "mqtt").build()
            val ws = wsHttp.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(buildConnect("ag-c-${UUID.randomUUID().toString().take(8)}"))
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    for (pkt in parsePackets(bytes.toByteArray())) {
                        if (pkt.type == 2) {
                            webSocket.send(buildSubscribe(2, resTopic))
                            webSocket.send(buildPublish(cmdTopic, encrypted))
                        } else if (pkt.type == 3 && pkt.topic == resTopic && !pkt.payload.isNullOrBlank()) {
                            val obj = decryptEnvelope(pc.id, pc.token, pkt.payload)
                            if (obj != null && obj["id"]?.jsonPrimitive?.content == cmdId) {
                                deferred.complete(obj)
                            }
                        }
                    }
                }
            })
            sockets.add(ws)
        }

        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        sockets.forEach { runCatching { it.close(1000, "done") } }
        return result
    }
}
