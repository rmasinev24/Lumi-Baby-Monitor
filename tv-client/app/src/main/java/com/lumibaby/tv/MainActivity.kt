package com.lumibaby.tv

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import org.webrtc.VideoSink
import org.webrtc.VideoFrame

class MainActivity : Activity() {
    private lateinit var video: SurfaceViewRenderer
    private lateinit var status: TextView
    private lateinit var codeInput: EditText
    private lateinit var connectButton: Button
    private lateinit var micButton: Button
    private lateinit var flipButton: Button
    private lateinit var qualityButton: Button
    private var signaling: MeteredSignaling? = null
    private var rtc: NativeWebRtc? = null
    private var remoteVideo: VideoTrack? = null
    private var remoteVideoSink: VideoSink? = null
    private var firstFrameReported = false
    private var activeCode: String? = null
    private var micOn = false
    private var connected = false
    private val qualityModes = listOf("low", "medium", "high")
    private val qualityLabels = listOf("480P", "720P", "1080P")
    private var qualityIndex = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildInterface()
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 24)
            setBackgroundColor(Color.rgb(13, 13, 19))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brandTitle = TextView(this).apply {
            text = "LUMI BABY"
            textSize = 25f
            setTextColor(Color.WHITE)
            letterSpacing = .16f
        }
        status = TextView(this).apply {
            text = "Родительский монитор · готов к подключению"
            textSize = 15f
            setTextColor(Color.rgb(177, 174, 193))
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        header.addView(brandTitle, LinearLayout.LayoutParams(0, 58, 1f))
        header.addView(status, LinearLayout.LayoutParams(0, 58, 2f))
        root.addView(header)

        val content = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        video = SurfaceViewRenderer(this).apply {
            setBackgroundColor(Color.BLACK)
            setEnableHardwareScaler(true)
            setMirror(false)
            // Keep the video surface above the black placeholder/container layer on TV.
            setZOrderMediaOverlay(true)
        }
        val videoBox = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        videoBox.addView(video, FrameLayout.LayoutParams(-1, -1))
        content.addView(videoBox, LinearLayout.LayoutParams(0, -1, 3f).apply {
            height = -1
            weight = 3f
        })
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(26, 12, 0, 12)
        }
        val instructionHint = TextView(this).apply {
            text = "Введите код с детского устройства"
            textSize = 15f
            setTextColor(Color.LTGRAY)
        }
        codeInput = EditText(this).apply {
            hint = "8-значный код"
            setSingleLine(true)
            textSize = 22f
            letterSpacing = .12f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(150, 160, 185))
            setPadding(18, 8, 18, 8)
            isFocusable = true
            isFocusableInTouchMode = true
            background = roundedBackground(Color.rgb(24, 34, 58), Color.rgb(70, 190, 235), 2)
            filters = arrayOf(android.text.InputFilter.AllCaps(), android.text.InputFilter.LengthFilter(8))
        }
        connectButton = makeButton("ПОДКЛЮЧИТЬ") { connect() }
        micButton = makeButton("МИКРОФОН: ВЫКЛ") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 71)
            } else {
                setParentMicEnabled(!micOn)
            }
        }.apply { isEnabled = false }
        flipButton = makeButton("СМЕНИТЬ КАМЕРУ") { rtc?.sendControl("flip", true) }.apply { isEnabled = false }
        qualityButton = makeButton("КАЧЕСТВО: 720P") {
            qualityIndex = (qualityIndex + 1) % qualityModes.size
            val mode = qualityModes[qualityIndex]
            qualityButton.text = "КАЧЕСТВО: " + qualityLabels[qualityIndex]
            rtc?.sendControl("quality", mode)
            showStatus("Запрошено качество " + qualityLabels[qualityIndex] + " на детской камере…")
        }.apply { isEnabled = false }
        controls.addView(instructionHint)
        controls.addView(codeInput, LinearLayout.LayoutParams(-1, 58).apply { topMargin = 10 })
        controls.addView(connectButton)
        controls.addView(micButton)
        controls.addView(flipButton)
        controls.addView(qualityButton)
        content.addView(controls, LinearLayout.LayoutParams(0, -1, 2f))
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 18; bottomMargin = 12 })

        val footer = TextView(this).apply {
            text = "Видео и звук идут напрямую между устройствами. Сервер используется только для сопряжения."
            textSize = 13f
            setTextColor(Color.rgb(130, 127, 145))
        }
        root.addView(footer)
        setContentView(root)
        video.init(TvEgl.base.eglBaseContext, null)
        connectButton.requestFocus()
    }

    private fun roundedBackground(fill: Int, stroke: Int, strokeWidth: Int = 1) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f
            setColor(fill)
            setStroke(strokeWidth, stroke)
        }

    private fun makeButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 18f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        minHeight = 64
        minimumHeight = 64
        setPadding(12, 8, 12, 8)
        isFocusable = true
        isFocusableInTouchMode = true
        background = roundedBackground(Color.rgb(27, 105, 177), Color.rgb(56, 161, 220))
        setOnFocusChangeListener { view, focused ->
            (view as Button).apply {
                background = if (focused) roundedBackground(Color.rgb(28, 145, 210), Color.WHITE, 3)
                    else roundedBackground(Color.rgb(27, 105, 177), Color.rgb(56, 161, 220))
                setTextColor(Color.WHITE)
                scaleX = if (focused) 1.025f else 1f
                scaleY = if (focused) 1.025f else 1f
            }
        }
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, 66).apply { topMargin = 10 }
    }

    private fun connect() {
        val code = codeInput.text.toString().trim().uppercase().filter { it.isLetterOrDigit() }
        if (code.length != 8) {
            showStatus("Введите полный 8-символьный код.")
            return
        }
        stopSession()
        activeCode = code
        val engine = NativeWebRtc(this, { showStatus(it) }, { track -> runOnUiThread { attachVideo(track) } }) { channel ->
            runOnUiThread {
                connected = true
                micButton.isEnabled = true
                flipButton.isEnabled = true
                qualityButton.isEnabled = true
                showStatus("Канал управления готов")
            }
        }
        rtc = engine
        engine.createPeer { candidate ->
            val json = JSONObject()
                .put("type", "ice-candidate")
                .put("session", code)
                .put("candidate", JSONObject()
                    .put("candidate", candidate.sdp)
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex))
            signaling?.publish(json)
        }
        val signal = MeteredSignaling(
            onMessage = { message -> handleSignal(message) },
            onState = { text -> showStatus(text) },
            onReady = {
                signaling?.publish(JSONObject().put("type", "parent-join").put("session", code))
                showStatus("Ожидаем детскую камеру…")
            }
        )
        signaling = signal
        connectButton.isEnabled = false
        signal.connect(code)
        showStatus("Ожидаем подключения к серверу…")
    }

    private fun handleSignal(message: JSONObject) {
        if (message.optString("session") != activeCode) return
        when (message.optString("type")) {
            "offer" -> {
                val description = message.optJSONObject("description")?.optString("sdp")
                    ?: message.optString("sdp")
                if (description.isNullOrBlank()) return
                rtc?.acceptOffer(description) { answer ->
                    signaling?.publish(JSONObject()
                        .put("type", "answer")
                        .put("session", activeCode)
                        .put("description", JSONObject().put("type", "answer").put("sdp", answer)))
                    showStatus("Ответ отправлен · подключаем видеопоток…")
                }
            }
            "ice-candidate" -> message.optJSONObject("candidate")?.let { rtc?.addIce(it) }
        }
    }

    private fun setParentMicEnabled(enabled: Boolean) {
        micOn = enabled
        rtc?.setParentMic(enabled)
        if (::micButton.isInitialized) micButton.text = if (enabled) "МИКРОФОН: ВКЛ" else "МИКРОФОН: ВЫКЛ"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 71) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                setParentMicEnabled(true)
            } else {
                showStatus("Микрофон не разрешён. Просмотр видео и звука камеры продолжит работать.")
            }
        }
    }

    private fun attachVideo(track: VideoTrack?) {
        if (remoteVideo === track) return
        remoteVideoSink?.let { sink -> remoteVideo?.removeSink(sink) }
        remoteVideoSink = null
        remoteVideo = track
        firstFrameReported = false
        if (track != null) {
            track.setEnabled(true)
            video.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            val diagnosticSink = VideoSink { frame: VideoFrame ->
                if (!firstFrameReported) {
                    firstFrameReported = true
                    runOnUiThread {
                        showStatus("Видеокадры поступают · ${frame.buffer.width}×${frame.buffer.height}")
                    }
                }
                video.onFrame(frame)
            }
            remoteVideoSink = diagnosticSink
            track.addSink(diagnosticSink)
            showStatus("Видеодорожка получена · ждём первый кадр…")
        } else {
            showStatus("Ожидаем видеодорожку…")
        }
    }

    private fun showStatus(text: String) {
        runOnUiThread { status.text = text }
    }

    private fun stopSession() {
        signaling?.close()
        signaling = null
        rtc?.release()
        rtc = null
        remoteVideoSink?.let { sink -> remoteVideo?.removeSink(sink) }
        remoteVideoSink = null
        remoteVideo = null
        activeCode = null
        connected = false
        micOn = false
        qualityIndex = 1
        if (::qualityButton.isInitialized) qualityButton.text = "КАЧЕСТВО: 720P"
        if (::micButton.isInitialized) {
            micButton.text = "МИКРОФОН: ВЫКЛ"
            micButton.isEnabled = false
            flipButton.isEnabled = false
            qualityButton.isEnabled = false
        }
        if (::connectButton.isInitialized) connectButton.isEnabled = true
    }

    override fun onDestroy() {
        stopSession()
        if (::video.isInitialized) video.release()
        super.onDestroy()
    }
}
