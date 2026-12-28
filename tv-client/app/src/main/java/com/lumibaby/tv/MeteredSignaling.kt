package com.lumibaby.tv

import okhttp3.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Raw Metered Realtime wire-protocol client; interoperates with the existing Lumi PWA. */
class MeteredSignaling(
    private val onMessage: (JSONObject) -> Unit,
    private val onState: (String) -> Unit,
    private val onReady: () -> Unit
) {
    companion object {
        private const val PUBLISHABLE_KEY = "pk_live_8999cda1c4c10575b713f8ca4b1902079f661445"
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var socket: WebSocket? = null
    private var channel: String? = null
    private var ready = false
    private var subscribeRequestId: String? = null

    fun connect(pairCode: String) {
        channel = "lumi-room-$pairCode"
        val request = Request.Builder()
            .url("wss://rms.metered.ca/v1?key=$PUBLISHABLE_KEY")
            .build()
        onState("Подключаемся к серверу сопряжения…")
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onState("Авторизация сервера…")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (frame.optString("type")) {
                    "welcome" -> {
                        val room = channel ?: return
                        subscribeRequestId = UUID.randomUUID().toString()
                        webSocket.send(JSONObject()
                            .put("type", "subscribe")
                            .put("channel", room)
                            .put("requestId", subscribeRequestId).toString())
                    }
                    "ack" -> {
                        if (frame.optString("requestId") == subscribeRequestId) {
                            ready = true
                            onState("Сервер сопряжения подключён")
                            onReady()
                        }
                    }
                    "message" -> {
                        val data = frame.optJSONObject("data") ?: return
                        onMessage(data)
                    }
                    "error" -> onState("Ошибка сервера: ${frame.optString("message")}")
                    "going_away" -> onState("Сервер перезапускается…")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ready = false
                onState("Ошибка сопряжения: ${t.message ?: "нет соединения"}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                ready = false
                onState("Сервер сопряжения отключён")
            }
        })
    }

    fun publish(data: JSONObject) {
        val room = channel ?: return
        val ws = socket ?: return
        if (!ready) {
            onState("Сервер сопряжения ещё не готов")
            return
        }
        ws.send(JSONObject()
            .put("type", "publish")
            .put("channel", room)
            .put("data", data)
            .put("requestId", UUID.randomUUID().toString()).toString())
    }

    fun close() {
        ready = false
        subscribeRequestId = null
        channel = null
        socket?.close(1000, "Lumi TV stopped")
        socket = null
    }
}
