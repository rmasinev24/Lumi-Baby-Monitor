package com.lumibaby.tv

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.os.Build
import android.util.Rational
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.view.WindowManager
import android.view.SurfaceHolder
import android.view.TextureView
import android.graphics.SurfaceTexture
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
    private lateinit var videoBox: FrameLayout
    private lateinit var header: LinearLayout
    private lateinit var controls: LinearLayout
    private lateinit var footer: TextView
    private var textureView: TextureView? = null
    private var textureRenderer: LumiTextureRenderer? = null
    private var renderModeIndex = 2
    private var videoAspectRatio = 16f / 9f
    private lateinit var renderModeButton: Button
    private lateinit var diagnosticsText: TextView
    private var testPattern: View? = null
    private var diagnosticsVisible = false
    private val diagnosticLog = ArrayDeque<String>()
    private var receivedFrames = 0L
    private var lastFrameSize = "—"
    private var lastFrameAt = 0L
    @Volatile private var rendererFirstFrameAt = 0L
    @Volatile private var rendererResolution = "—"
    @Volatile private var surfaceState = "не создана"
    @Volatile private var surfaceSize = "—"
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
    private var qualityIndex = 2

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
        header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brandTitle = TextView(this).apply {
            text = "Lumi Baby"
            textSize = 25f
            setTextColor(Color.WHITE)
            letterSpacing = .16f
        }
        status = TextView(this).apply {
            text = "РОДИТЕЛЬСКИЙ МОНИТОР  ·  ОЖИДАНИЕ"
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
        videoBox = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateTextureVideoLayout() }
        }
        videoBox.addView(video, FrameLayout.LayoutParams(-1, -1))
        content.addView(videoBox, LinearLayout.LayoutParams(0, -1, 3f).apply {
            height = -1
            weight = 3f
        })
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(26, 12, 0, 12)
        }
        val instructionHint = TextView(this).apply {
            text = "Подключение к детской камере"
            textSize = 15f
            setTextColor(Color.LTGRAY)
        }
        codeInput = EditText(this).apply {
            hint = "Код сопряжения"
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
        connectButton = makeButton("Подключить камеру") { connect() }
        micButton = makeButton("Говорить · выкл.") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 71)
            } else {
                setParentMicEnabled(!micOn)
            }
        }.apply { isEnabled = false }
        flipButton = makeButton("Сменить камеру") { rtc?.sendControl("flip", true) }.apply { isEnabled = false }
        qualityButton = makeButton("Качество · 1080p") {
            qualityIndex = (qualityIndex + 1) % qualityModes.size
            val mode = qualityModes[qualityIndex]
            qualityButton.text = "Качество · " + qualityLabels[qualityIndex].lowercase()
            rtc?.sendControl("quality", mode)
            showStatus("Запрошено качество " + qualityLabels[qualityIndex] + " на детской камере…")
        }.apply { isEnabled = false }
        controls.addView(instructionHint)
        controls.addView(codeInput, LinearLayout.LayoutParams(-1, 58).apply { topMargin = 10 })
        controls.addView(connectButton)
        controls.addView(micButton)
        controls.addView(flipButton)
        controls.addView(qualityButton)
        val pipButton = makeButton("Картинка в картинке  ↗") { enterLumiPip() }
        controls.addView(pipButton)
        val diagnosticsButton = makeButton("Техническая информация") { toggleDiagnostics() }
        controls.addView(diagnosticsButton)
        content.addView(controls, LinearLayout.LayoutParams(0, -1, 2f))
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 18; bottomMargin = 12 })
        diagnosticsText = TextView(this).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(225, 8, 12, 20))
            setPadding(16, 12, 16, 12)
            visibility = View.GONE
        }
        videoBox.addView(diagnosticsText, FrameLayout.LayoutParams(-1, -1))
        diagnosticsText.bringToFront()

        footer = TextView(this).apply {
            text = "Видео и звук передаются напрямую между устройствами"
            textSize = 13f
            setTextColor(Color.rgb(145, 158, 184))
            gravity = Gravity.CENTER
        }
        root.addView(footer)
        setContentView(root)
        video.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceState = "создана"
                surfaceSize = "${holder.surfaceFrame.width()}×${holder.surfaceFrame.height()}"
                addDiagnostic("Surface создана · $surfaceSize")
                runOnUiThread { if (diagnosticsVisible) refreshDiagnostics() }
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                surfaceState = "активна"
                surfaceSize = "${width}×${height}"
                addDiagnostic("Surface изменена · ${width}×${height}")
                runOnUiThread { if (diagnosticsVisible) refreshDiagnostics() }
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceState = "уничтожена"
                addDiagnostic("Surface уничтожена")
                runOnUiThread { if (diagnosticsVisible) refreshDiagnostics() }
            }
        })
        video.init(TvEgl.base.eglBaseContext, object : org.webrtc.RendererCommon.RendererEvents {
            override fun onFirstFrameRendered() {
                rendererFirstFrameAt = SystemClock.elapsedRealtime()
                addDiagnostic("RENDERER: первый кадр реально отрисован")
                runOnUiThread { showStatus("Renderer отрисовал первый кадр") }
            }
            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
                rendererResolution = "${videoWidth}×${videoHeight} · поворот ${rotation}°"
                addDiagnostic("RENDERER: разрешение $rendererResolution")
                runOnUiThread { if (diagnosticsVisible) refreshDiagnostics() }
            }
        })
        applyRenderMode()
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
        background = roundedBackground(Color.rgb(34, 52, 82), Color.rgb(83, 117, 166))
        setOnFocusChangeListener { view, focused ->
            (view as Button).apply {
                background = if (focused) roundedBackground(Color.rgb(48, 105, 158), Color.rgb(196, 224, 255), 3)
                    else roundedBackground(Color.rgb(34, 52, 82), Color.rgb(83, 117, 166))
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
                rtc?.sendControl("quality", "high")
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
                receivedFrames++
                lastFrameSize = "${frame.buffer.width}×${frame.buffer.height}"
                lastFrameAt = SystemClock.elapsedRealtime()
                if (!firstFrameReported) {
                    firstFrameReported = true
                    runOnUiThread { showStatus("Видеокадры поступают · $lastFrameSize") }
                }
                renderFrame(frame)
            }
            remoteVideoSink = diagnosticSink
            track.addSink(diagnosticSink)
            showStatus("Видеодорожка получена · ждём первый кадр…")
        } else {
            showStatus("Ожидаем видеодорожку…")
        }
    }

    private fun renderFrame(frame: VideoFrame) {
        if (renderModeIndex == 2) {
            val rotation = frame.rotation
            val width = if (rotation == 90 || rotation == 270) frame.buffer.height else frame.buffer.width
            val height = if (rotation == 90 || rotation == 270) frame.buffer.width else frame.buffer.height
            if (width > 0 && height > 0) {
                videoAspectRatio = width.toFloat() / height.toFloat()
                runOnUiThread { updateTextureVideoLayout() }
            }
            textureRenderer?.onFrame(frame)
        } else {
            video.onFrame(frame)
        }
    }

    /** Fit the TextureView inside the available video area without distorting the source aspect ratio. */
    private fun updateTextureVideoLayout() {
        val tv = textureView ?: return
        val boxWidth = videoBox.width
        val boxHeight = videoBox.height
        if (boxWidth <= 0 || boxHeight <= 0 || videoAspectRatio <= 0f) return
        val boxRatio = boxWidth.toFloat() / boxHeight.toFloat()
        val targetWidth: Int
        val targetHeight: Int
        if (boxRatio > videoAspectRatio) {
            targetHeight = boxHeight
            targetWidth = (boxHeight * videoAspectRatio).toInt()
        } else {
            targetWidth = boxWidth
            targetHeight = (boxWidth / videoAspectRatio).toInt()
        }
        val params = (tv.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(targetWidth, targetHeight, Gravity.CENTER)
        params.width = targetWidth.coerceAtLeast(1)
        params.height = targetHeight.coerceAtLeast(1)
        params.gravity = Gravity.CENTER
        tv.layoutParams = params
    }

    private fun cycleRenderMode() {
        renderModeIndex = (renderModeIndex + 1) % 3
        applyRenderMode()
    }

    private fun applyRenderMode() {
        val labels = listOf("SURFACE", "SURFACE OVERLAY", "TEXTURE / EGL")
        remoteVideoSink?.let { sink -> remoteVideo?.removeSink(sink) }
        remoteVideoSink = null
        videoBox.removeView(video)
        textureView?.let { videoBox.removeView(it) }
        textureRenderer?.release()
        textureRenderer = null
        textureView = null
        if (renderModeIndex == 2) {
            val tv = TextureView(this)
            val renderer = LumiTextureRenderer(TvEgl.base.eglBaseContext) { message -> addDiagnostic(message) }
            tv.surfaceTextureListener = renderer
            textureView = tv
            textureRenderer = renderer
            videoBox.addView(tv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            updateTextureVideoLayout()
        } else {
            video.setZOrderMediaOverlay(renderModeIndex == 1)
            videoBox.addView(video, FrameLayout.LayoutParams(-1, -1))
        }
        remoteVideo?.let { track ->
            val sink = VideoSink { frame -> renderFrame(frame) }
            remoteVideoSink = sink
            track.addSink(sink)
        }
        addDiagnostic("Режим вывода изменён: ${labels[renderModeIndex]}")
        if (diagnosticsVisible) refreshDiagnostics()
    }


    private fun enterLumiPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            showStatus("PiP не поддерживается этой версией Android.")
            return
        }
        if (remoteVideo == null) {
            showStatus("Сначала подключите детскую камеру.")
            return
        }
        try {
            val ratio = if (videoAspectRatio >= 1.0f && videoAspectRatio <= 2.39f) videoAspectRatio else 16f / 9f
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
                .build()
            setPictureInPictureParams(params)
            enterPictureInPictureMode(params)
        } catch (error: Exception) {
            showStatus("Не удалось открыть PiP: " + (error.message ?: "ошибка Android"))
        }
    }

    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, newConfig)
        header.visibility = if (inPictureInPictureMode) View.GONE else View.VISIBLE
        controls.visibility = if (inPictureInPictureMode) View.GONE else View.VISIBLE
        footer.visibility = if (inPictureInPictureMode) View.GONE else View.VISIBLE
        if (inPictureInPictureMode) {
            videoBox.background = null
            videoBox.layoutParams = LinearLayout.LayoutParams(-1, -1, 1f)
        } else {
            videoBox.background = roundedBackground(Color.BLACK, Color.rgb(83, 117, 166))
            videoBox.layoutParams = LinearLayout.LayoutParams(0, -1, 3f)
            updateTextureVideoLayout()
        }
    }

    private fun addDiagnostic(message: String) {
        val line = "${System.currentTimeMillis()}  $message"
        diagnosticLog.addLast(line)
        while (diagnosticLog.size > 250) diagnosticLog.removeFirst()
        if (diagnosticsVisible) refreshDiagnostics()
    }

    private fun refreshDiagnostics() {
        val age = if (lastFrameAt == 0L) "нет" else "${SystemClock.elapsedRealtime() - lastFrameAt} мс назад"
        diagnosticsText.text = buildString {
            appendLine("LUMI TV DIAGNOSTICS")
            appendLine("Состояние: ${status.text}")
            appendLine("Видеотрек: ${if (remoteVideo != null) "получен" else "нет"}")
            appendLine("Кадры всего: $receivedFrames")
            appendLine("Последний кадр: $lastFrameSize")
            appendLine("Последний кадр был: $age")
            appendLine("Режим вывода: ${listOf("SURFACE", "SURFACE OVERLAY", "TEXTURE / EGL")[renderModeIndex]}")
            appendLine("Рендерер View: ${if (renderModeIndex == 2) textureView?.width else video.width}×${if (renderModeIndex == 2) textureView?.height else video.height}")
            appendLine("Surface: $surfaceState · $surfaceSize")
            appendLine("Surface valid: ${video.holder.surface?.isValid == true}")
            appendLine("Renderer resolution: $rendererResolution")
            appendLine("Renderer first frame: " + if (rendererFirstFrameAt == 0L) "не было" else (SystemClock.elapsedRealtime() - rendererFirstFrameAt).toString() + " мс назад")
            appendLine("View shown: ${video.isShown} · visibility=${video.visibility}")
            appendLine("Тестовая картинка: ${if (testPattern != null) "включена" else "выключена"}")
            appendLine()
            diagnosticLog.takeLast(12).forEach { appendLine(it) }
        }
    }

    private fun toggleDiagnostics() {
        diagnosticsVisible = !diagnosticsVisible
        diagnosticsText.visibility = if (diagnosticsVisible) View.VISIBLE else View.GONE
        if (diagnosticsVisible) {
            addDiagnostic("Панель диагностики открыта")
            refreshDiagnostics()
        }
    }

    private fun toggleTestPattern() {
        if (testPattern != null) {
            videoBox.removeView(testPattern)
            testPattern = null
            addDiagnostic("Тестовая картинка выключена")
        } else {
            val pattern = object : View(this) {
                private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    val colors = intArrayOf(Color.WHITE, Color.YELLOW, Color.CYAN, Color.GREEN, Color.MAGENTA, Color.RED, Color.BLUE, Color.BLACK)
                    val barWidth = width.toFloat() / colors.size
                    colors.forEachIndexed { index, color ->
                        paint.color = color
                        canvas.drawRect(index * barWidth, 0f, (index + 1) * barWidth, height.toFloat(), paint)
                    }
                    paint.color = Color.BLACK
                    canvas.drawRect(width * .25f, height * .28f, width * .75f, height * .72f, paint)
                    paint.color = Color.WHITE
                    paint.textSize = 30f
                    canvas.drawText("LUMI VIDEO OUTPUT TEST", 28f, height * .52f, paint)
                }
            }
            testPattern = pattern
            videoBox.addView(pattern, FrameLayout.LayoutParams(-1, -1))
            pattern.bringToFront()
            addDiagnostic("Тестовая цветовая таблица включена")
        }
        if (diagnosticsVisible) refreshDiagnostics()
    }

    private fun copyDiagnostics() {
        addDiagnostic("Лог скопирован пользователем")
        val age = if (lastFrameAt == 0L) "нет" else "${SystemClock.elapsedRealtime() - lastFrameAt} мс назад"
        val report = buildString {
            appendLine("Lumi Baby TV diagnostic report")
            appendLine("Status: ${status.text}")
            appendLine("Video track: ${remoteVideo != null}")
            appendLine("Frames: $receivedFrames")
            appendLine("Last frame: $lastFrameSize")
            appendLine("Last frame age: $age")
            appendLine("Render mode: ${listOf("SURFACE", "SURFACE OVERLAY", "TEXTURE / EGL")[renderModeIndex]}")
            appendLine("Renderer view: ${if (renderModeIndex == 2) textureView?.width else video.width}x${if (renderModeIndex == 2) textureView?.height else video.height}")
            appendLine("Surface: $surfaceState · $surfaceSize · valid=${video.holder.surface?.isValid == true}")
            appendLine("Renderer resolution: $rendererResolution")
            appendLine("Renderer first frame age: " + if (rendererFirstFrameAt == 0L) "never" else (SystemClock.elapsedRealtime() - rendererFirstFrameAt).toString() + "ms")
            appendLine("Test pattern: ${testPattern != null}")
            diagnosticLog.forEach { appendLine(it) }
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Lumi TV diagnostics", report))
        showStatus("Диагностика скопирована в буфер обмена")
    }

    private fun showStatus(text: String) {
        runOnUiThread {
            status.text = text
            addDiagnostic(text)
            if (diagnosticsVisible) refreshDiagnostics()
        }
    }

    private fun stopSession() {
        signaling?.close()
        signaling = null
        rtc?.release()
        rtc = null
        remoteVideoSink?.let { sink -> remoteVideo?.removeSink(sink) }
        remoteVideoSink = null
        remoteVideo = null
        remoteVideoSink = null
        receivedFrames = 0
        lastFrameSize = "—"
        lastFrameAt = 0
        rendererFirstFrameAt = 0
        rendererResolution = "—"
        activeCode = null
        connected = false
        micOn = false
        qualityIndex = 1
        if (::qualityButton.isInitialized) qualityButton.text = "Качество · 1080p"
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
