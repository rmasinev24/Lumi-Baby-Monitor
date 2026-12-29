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
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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

    private lateinit var videoPlaceholder: View
    private lateinit var videoTop: LinearLayout
    private lateinit var bottomStatusBar: LinearLayout
    private var isVideoFullscreen = false
    private var remoteCameraAudioOn = true
    private var floatingWindow: View? = null
    private var floatingWindowManager: WindowManager? = null

    private fun buildInterface() {
        val bg = Color.rgb(12, 15, 25)
        val panel = Color.rgb(27, 33, 49)
        val panel2 = Color.rgb(36, 43, 62)
        val muted = Color.rgb(174, 181, 202)
        val accent = Color.rgb(169, 145, 255)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 10, 24, 16)
            setBackgroundColor(bg)
        }

        header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 0, 8, 8)
            clipChildren = false
            clipToPadding = false
        }
        header.addView(FeatureIconView(this, "brand", true), LinearLayout.LayoutParams(52, 52).apply { rightMargin = 12 })
        header.addView(TextView(this).apply {
            text = "Lumi"; textSize = 21f; setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        header.addView(TextView(this).apply {
            text = " Baby Monitor"; textSize = 19f; setTextColor(muted)
        })
        header.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        val pairButton = makeNavButton("pair", "Подключить") { showPairingDialog() }
        header.addView(pairButton, LinearLayout.LayoutParams(-2, 48).apply { rightMargin = 8 })
        val tabs = listOf("monitor" to "Монитор", "events" to "События", "analytics" to "Аналитика", "settings" to "Настройки")
        tabs.forEachIndexed { index, item ->
            val tab = makeNavButton(item.first, item.second) {
                when (index) {
                    0 -> showStatus("Монитор")
                    2 -> showLogsScreen()
                    3 -> showOverlayPermissionHelp()
                    else -> showStatus("Раздел пока недоступен")
                }
            }
            header.addView(tab, LinearLayout.LayoutParams(-2, 48).apply { rightMargin = 4 })
        }
        header.addView(Space(this), LinearLayout.LayoutParams(0, 1, .2f))
        header.addView(TextView(this).apply {
            text = "●"; textSize = 17f; setTextColor(Color.rgb(55, 224, 132))
        })
        status = TextView(this).apply {
            text = " Ожидание"; textSize = 14f; setTextColor(muted)
        }
        header.addView(status)
        root.addView(header, LinearLayout.LayoutParams(-1, 66))

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        video = SurfaceViewRenderer(this).apply {
            setBackgroundColor(Color.BLACK)
            setEnableHardwareScaler(true)
            setMirror(false)
            setZOrderMediaOverlay(true)
        }
        videoBox = FrameLayout(this).apply {
            background = roundedBackground(Color.rgb(5, 7, 12), Color.rgb(59, 67, 87), 2)
            clipToOutline = true
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateTextureVideoLayout() }
        }
        videoBox.addView(video, FrameLayout.LayoutParams(-1, -1))
        videoPlaceholder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24, 24, 24, 24)
            isClickable = false
        }.also { placeholder ->
            (placeholder as LinearLayout).addView(TextView(this).apply {
                text = "◉"; textSize = 48f; gravity = Gravity.CENTER
                setTextColor(Color.rgb(135, 146, 190))
            })
            placeholder.addView(TextView(this).apply {
                text = "Видео с детской камеры"; textSize = 22f
                gravity = Gravity.CENTER; setTextColor(Color.rgb(229, 233, 247))
                setPadding(0, 8, 0, 4)
            })
            placeholder.addView(TextView(this).apply {
                text = "Ожидаем видеопоток  ·  16:9"; textSize = 14f
                gravity = Gravity.CENTER; setTextColor(muted)
            })
        }
        videoBox.addView(videoPlaceholder, FrameLayout.LayoutParams(-1, -1))

        videoTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(22, 14, 16, 0)
        }
        videoTop.addView(TextView(this).apply {
            text = "●"; textSize = 19f; setTextColor(Color.rgb(55, 224, 132))
        })
        val videoTitleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        videoTitleBlock.addView(TextView(this).apply {
            text = "Детская камера"; textSize = 19f
            setTextColor(Color.WHITE); setTypeface(null, android.graphics.Typeface.BOLD)
        })
        videoTitleBlock.addView(TextView(this).apply {
            text = "1080p  ·  25 fps"; textSize = 13f; setTextColor(muted)
        })
        videoTop.addView(videoTitleBlock, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = 9 })
        videoTop.addView(makeOverlayButton("fullscreen") { toggleVideoFullscreen() },
            LinearLayout.LayoutParams(44, 44).apply { rightMargin = 7 })
        videoTop.addView(makeOverlayButton("pip") { enterLumiPip() },
            LinearLayout.LayoutParams(44, 44))
        videoBox.addView(videoTop, FrameLayout.LayoutParams(-1, 66, Gravity.TOP))

        val videoBottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 0, 16, 12)
        }
        videoBottom.addView(makeOverlayButton("pause") {
            val enabled = remoteVideo?.enabled() == true
            remoteVideo?.setEnabled(!enabled)
            showStatus(if (enabled) "Видео приостановлено" else "Видео воспроизводится")
        }, LinearLayout.LayoutParams(48, 48).apply { rightMargin = 8 })
        videoBottom.addView(makeOverlayButton("volume") {
            Toast.makeText(this, "Громкость регулируется телевизором", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(48, 48).apply { rightMargin = 12 })
        videoBottom.addView(TextView(this).apply {
            text = "1080p"; textSize = 13f; setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        videoBottom.addView(TextView(this).apply {
            text = "●  Онлайн"; textSize = 13f; setTextColor(Color.rgb(65, 226, 137))
            setPadding(13, 8, 13, 8)
            background = roundedBackground(Color.rgb(39, 47, 64), Color.rgb(67, 77, 99))
        })
        videoBox.addView(videoBottom, FrameLayout.LayoutParams(-1, 62, Gravity.BOTTOM))

        body.addView(videoBox, LinearLayout.LayoutParams(0, -1, 3.2f).apply { rightMargin = 14 })

        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = null
        }
        val tileRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tileData = listOf(
            listOf("mic" to "Говорить", "camera" to "Снимок"),
            listOf("speaker" to "Звук камеры", "refresh" to "Сменить камеру"),
            listOf("quality" to "Качество", "pip" to "Картинка в картинке")
        )
        tileData.forEachIndexed { rowIndex, row ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEachIndexed { colIndex, item ->
                val action: () -> Unit = when (rowIndex * 2 + colIndex) {
                    0 -> { {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 71)
                        } else setParentMicEnabled(!micOn)
                    } }
                    1 -> { { saveSnapshot() } }
                    2 -> { {
                        remoteCameraAudioOn = !remoteCameraAudioOn
                        rtc?.sendControl("mic", remoteCameraAudioOn)
                        showStatus(if (remoteCameraAudioOn) "Звук детской камеры включён" else "Звук детской камеры выключен")
                    } }
                    3 -> { { rtc?.sendControl("flip", true); showStatus("Запрошено переключение камеры") } }
                    4 -> { {
                        qualityIndex = (qualityIndex + 1) % qualityModes.size
                        rtc?.sendControl("quality", qualityModes[qualityIndex])
                        showStatus("Качество: " + qualityLabels[qualityIndex])
                    } }
                    else -> { { enterLumiPip() } }
                }
                line.addView(makeFeatureTile(item.first, item.second, action, rowIndex == 0 && colIndex == 0),
                    LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (colIndex == 0) rightMargin = 7 else leftMargin = 7
                    })
            }
            tileRows.addView(line, LinearLayout.LayoutParams(-1, 0, 1f).apply {
                if (rowIndex < 2) bottomMargin = 8
            })
        }
        controls.addView(tileRows, LinearLayout.LayoutParams(-1, -1))
        body.addView(controls, LinearLayout.LayoutParams(0, -1, 1.08f))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))

        bottomStatusBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10, 10, 10, 10)
            background = roundedBackground(panel, Color.rgb(57, 65, 85), 2)
        }
        val statusItems = listOf(
            Triple("soundwave", "Звук", "Камера"),
            Triple("motion", "Движение", "Нет данных"),
            Triple("sleep", "Сон", "Нет данных"),
            Triple("device", "Устройство", "Ожидание подключения")
        )
        statusItems.forEachIndexed { index, item ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(10, 3, 10, 3)
                background = roundedBackground(Color.rgb(31, 38, 55), Color.rgb(50, 59, 79))
                clipChildren = false
                clipToPadding = false
            }
            cell.addView(FeatureIconView(this, item.first, false), LinearLayout.LayoutParams(54, 54).apply { rightMargin = 10 })
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            labels.addView(TextView(this).apply {
                text = item.second; textSize = 14f; setTextColor(Color.WHITE)
                includeFontPadding = false
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            })
            labels.addView(TextView(this).apply {
                text = "●  " + item.third; textSize = 12f
                includeFontPadding = false
                setTextColor(if (index == 3) Color.rgb(75, 224, 135) else muted)
                setPadding(0, 4, 0, 0)
            })
            cell.addView(labels)
            bottomStatusBar.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            if (index < 3) bottomStatusBar.addView(View(this).apply {
                setBackgroundColor(Color.rgb(63, 71, 91))
            }, LinearLayout.LayoutParams(1, 46))
        }
        root.addView(bottomStatusBar, LinearLayout.LayoutParams(-1, 92).apply { topMargin = 12 })

        diagnosticsText = TextView(this).apply {
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(235, 5, 9, 16))
            setPadding(18, 14, 18, 14)
            visibility = View.GONE
        }
        videoBox.addView(diagnosticsText, FrameLayout.LayoutParams(-1, -1))
        connectButton = Button(this).apply { visibility = View.GONE }
        root.addView(connectButton, LinearLayout.LayoutParams(0, 0))
        setContentView(root)
        pairButton.requestFocus()
        pairButton.post { showPairingDialog() }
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
                runOnUiThread { showStatus("Видео подключено") }
            }
            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
                rendererResolution = "${videoWidth}×${videoHeight} · поворот ${rotation}°"
                addDiagnostic("RENDERER: разрешение $rendererResolution")
                runOnUiThread { if (diagnosticsVisible) refreshDiagnostics() }
            }
        })
        applyRenderMode()
        videoPlaceholder.bringToFront()
        videoTop.bringToFront()
        videoBottom.bringToFront()
        diagnosticsText.bringToFront()
    }

    private fun makeOverlayButton(icon: String, action: () -> Unit): View =
        FrameLayout(this).apply {
            isFocusable = true
            isClickable = true
            background = roundedBackground(Color.argb(170, 37, 43, 60), Color.argb(110, 125, 137, 164))
            addView(FeatureIconView(context, icon, false), FrameLayout.LayoutParams(-1, -1))
            setOnFocusChangeListener { view, focused ->
                view.background = roundedBackground(
                    if (focused) Color.rgb(75, 64, 117) else Color.argb(170, 37, 43, 60),
                    if (focused) Color.rgb(178, 155, 255) else Color.argb(110, 125, 137, 164),
                    if (focused) 2 else 1
                )
            }
            setOnClickListener { action() }
        }

    private fun makeFeatureTile(glyph: String, title: String, action: () -> Unit, selected: Boolean = false): LinearLayout {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(6, 8, 6, 8)
            isFocusable = true
            isClickable = true
            background = roundedBackground(
                if (selected) Color.rgb(66, 57, 103) else Color.rgb(30, 36, 52),
                if (selected) Color.rgb(171, 146, 255) else Color.rgb(52, 60, 79),
                if (selected) 2 else 1
            )
        }
        tile.addView(FeatureIconView(this, glyph, selected), LinearLayout.LayoutParams(64, 64))
        tile.addView(TextView(this).apply {
            text = title
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(2, 5, 2, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        tile.setOnFocusChangeListener { view, focused ->
            view.background = roundedBackground(
                if (focused || selected) Color.rgb(66, 57, 103) else Color.rgb(30, 36, 52),
                if (focused || selected) Color.rgb(171, 146, 255) else Color.rgb(52, 60, 79),
                if (focused || selected) 2 else 1
            )
            view.scaleX = 1f
            view.scaleY = 1f
        }
        tile.setOnClickListener { action() }
        return tile
    }

    private fun toggleVideoFullscreen() {
        isVideoFullscreen = !isVideoFullscreen
        header.visibility = if (isVideoFullscreen) View.GONE else View.VISIBLE
        controls.visibility = if (isVideoFullscreen) View.GONE else View.VISIBLE
        bottomStatusBar.visibility = if (isVideoFullscreen) View.GONE else View.VISIBLE
        val params = videoBox.layoutParams as LinearLayout.LayoutParams
        params.weight = if (isVideoFullscreen) 1f else 3.2f
        videoBox.layoutParams = params
        showStatus(if (isVideoFullscreen) "Полноэкранный просмотр" else "Обычный режим")
    }

    @Suppress("DEPRECATION")
    private fun saveSnapshot() {
        val bitmap = textureView?.getBitmap()
        if (bitmap == null) {
            Toast.makeText(this, "Сначала подключите камеру", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = android.provider.MediaStore.Images.Media.insertImage(
                contentResolver, bitmap, "Lumi Baby · ${System.currentTimeMillis()}", "Снимок с детской камеры"
            )
            Toast.makeText(
                this,
                if (uri != null) "Снимок сохранён в галерею" else "Не удалось сохранить снимок",
                Toast.LENGTH_SHORT
            ).show()
            addDiagnostic("Snapshot saved · $uri")
        } catch (error: Exception) {
            Toast.makeText(this, "Ошибка сохранения снимка", Toast.LENGTH_SHORT).show()
            addDiagnostic("Snapshot error: ${error.message}")
        } finally {
            bitmap.recycle()
        }
    }

    private fun roundedBackground(fill: Int, stroke: Int, strokeWidth: Int = 1) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            setColor(fill)
            setStroke(strokeWidth, stroke)
        }

    private fun makeButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        minHeight = 52
        minimumHeight = 52
        setPadding(10, 6, 10, 6)
        isFocusable = true
        isFocusableInTouchMode = true
        background = roundedBackground(Color.rgb(30, 45, 68), Color.rgb(58, 78, 108))
        setOnFocusChangeListener { view, focused ->
            (view as Button).apply {
                background = if (focused) roundedBackground(Color.rgb(43, 82, 124), Color.rgb(153, 202, 255), 2)
                    else roundedBackground(Color.rgb(30, 45, 68), Color.rgb(58, 78, 108))
                setTextColor(Color.WHITE)
                scaleX = if (focused) 1.025f else 1f
                scaleY = if (focused) 1.025f else 1f
            }
        }
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, 54).apply { topMargin = 8 }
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
        BackgroundSessionService.start(this)
        addDiagnostic("Foreground session service started")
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
        if (::micButton.isInitialized) micButton.text = if (enabled) "Выключить микрофон" else "Включить микрофон"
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
        if (::videoPlaceholder.isInitialized) videoPlaceholder.visibility = if (track == null) View.VISIBLE else View.GONE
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


    private fun isTvDevice(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    private fun hasPipSystemFeature(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    // Android TV officially supports app PiP multitasking starting with Android 14 (API 34).
    // Android phones/tablets support the classic PiP API from Android 8.0 (API 26).
    private fun supportsTvPip(): Boolean {
        val apiSupported = if (isTvDevice()) {
            Build.VERSION.SDK_INT >= 34
        } else {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        }
        return apiSupported && hasPipSystemFeature()
    }

    private fun enterLumiPip() {
        addDiagnostic("PiP capability: TV=${isTvDevice()}, systemFeature=${hasPipSystemFeature()}, API=${Build.VERSION.SDK_INT}, supported=${supportsTvPip()}")
        if (!supportsTvPip()) {
            val reason = if (isTvDevice() && Build.VERSION.SDK_INT < 34) {
                "На этом Android TV системный PiP недоступен. Пробуем плавающее окно Lumi."
            } else {
                "Системный PiP недоступен. Пробуем плавающее окно Lumi."
            }
            addDiagnostic("PiP unavailable: $reason")
            showStatus(reason)
            enterFloatingWindow()
            return
        }
        if (remoteVideo == null || textureView == null) {
            showStatus("Сначала подключите детскую камеру.")
            return
        }
        try {
            val ratio = videoAspectRatio.coerceIn(1.0f, 2.39f)
            val bounds = android.graphics.Rect()
            val hasVisibleVideoBounds =
                textureView?.getGlobalVisibleRect(bounds) == true && !bounds.isEmpty

            val builder = PictureInPictureParams.Builder()
                .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            if (hasVisibleVideoBounds) {
                builder.setSourceRectHint(bounds)
            }

            val params = builder.build()
            setPictureInPictureParams(params)
            addDiagnostic("PiP: calling enterPictureInPictureMode · API=${Build.VERSION.SDK_INT}")
            val entered = enterPictureInPictureMode(params)
            addDiagnostic("PiP: enterPictureInPictureMode returned $entered")
            if (!entered) {
                showStatus("Android не принял запрос PiP. Подробности — в диагностике.")
            }
        } catch (error: Exception) {
            addDiagnostic("PiP error: ${error.javaClass.simpleName}: ${error.message}")
            showStatus("Не удалось открыть PiP: " + (error.message ?: "ошибка Android"))
        }
    }

    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, newConfig)
        addDiagnostic("PiP mode changed · inPictureInPictureMode=$inPictureInPictureMode") 
        header.visibility = if (inPictureInPictureMode) View.GONE else View.VISIBLE
        controls.visibility = if (inPictureInPictureMode) View.GONE else View.VISIBLE
        bottomStatusBar.visibility = if (inPictureInPictureMode) View.GONE else View.VISIBLE
        if (inPictureInPictureMode) {
            videoBox.background = null
            videoBox.layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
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



    private fun enterFloatingWindow() {
        if (remoteVideo == null || textureView == null || renderModeIndex != 2) {
            showStatus("Для плавающего окна подключите камеру и используйте TEXTURE / EGL.")
            addDiagnostic("Floating window unavailable: video track or TextureView missing")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            showStatus("Плавающее окно требует Android 8 или новее.")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            addDiagnostic("Overlay permission: not granted")
            showStatus("Разрешите Lumi Baby отображение поверх других приложений.")
            try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            catch (error: Exception) { addDiagnostic("Overlay settings error: ${error.javaClass.simpleName}: ${error.message}") }
            return
        }
        if (floatingWindow != null) { showStatus("Плавающее окно уже открыто."); return }
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val tv = textureView ?: return
            (tv.parent as? android.view.ViewGroup)?.removeView(tv)
            val prefs = getSharedPreferences("lumi_pip", Context.MODE_PRIVATE)
            val display = resources.displayMetrics
            val minWidth = (display.widthPixels * .20f).toInt().coerceAtLeast(280)
            val maxWidth = (display.widthPixels * .58f).toInt().coerceAtMost(900)
            var pipWidth = prefs.getInt("width", (display.widthPixels * .34f).toInt().coerceIn(minWidth, maxWidth)).coerceIn(minWidth, maxWidth)
            val barHeight = 48
            var pipHeight = (pipWidth / videoAspectRatio.coerceAtLeast(1f)).toInt() + barHeight
            val root = FrameLayout(this).apply {
                setBackground(roundedBackground(Color.rgb(10, 14, 24), Color.rgb(174, 145, 255), 2))
                clipToOutline = true
            }
            val miniVideo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
            miniVideo.addView(tv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            root.addView(miniVideo, FrameLayout.LayoutParams(-1, -1))
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 3, 8, 3)
                setBackgroundColor(Color.argb(235, 18, 22, 36))
            }
            val dragHandle = TextView(this).apply {
                text = "⠿  LUMI"
                textSize = 12f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                contentDescription = "Переместить окно Lumi"
            }
            bar.addView(dragHandle, LinearLayout.LayoutParams(0, 42, 1f))
            fun smallButton(label: String, description: String, action: () -> Unit): TextView =
                TextView(this).apply {
                    text = label; textSize = 16f; gravity = Gravity.CENTER
                    setTextColor(Color.WHITE); isClickable = true; isFocusable = false
                    contentDescription = description
                    background = roundedBackground(Color.rgb(48, 55, 76), Color.rgb(82, 91, 119))
                    setOnClickListener { action() }
                }
            lateinit var params: WindowManager.LayoutParams
            fun applySize(delta: Float) {
                pipWidth = (pipWidth * delta).toInt().coerceIn(minWidth, maxWidth)
                pipHeight = (pipWidth / videoAspectRatio.coerceAtLeast(1f)).toInt() + barHeight
                params.width = pipWidth; params.height = pipHeight
                runCatching { wm.updateViewLayout(root, params) }
                prefs.edit().putInt("width", pipWidth).apply()
                addDiagnostic("PiP size changed: ${pipWidth}x${pipHeight}")
            }
            fun place(gravityValue: Int) {
                params.gravity = gravityValue
                val left = gravityValue and Gravity.HORIZONTAL_GRAVITY_MASK
                val top = gravityValue and Gravity.VERTICAL_GRAVITY_MASK
                params.x = if (left == Gravity.RIGHT) 24 else 24
                params.y = 70
                runCatching { wm.updateViewLayout(root, params) }
                prefs.edit().putInt("gravity", gravityValue).putInt("x", params.x).putInt("y", params.y).apply()
                addDiagnostic("PiP position changed: gravity=$gravityValue")
            }
            bar.addView(smallButton("↖", "В левый верхний угол") { place(Gravity.TOP or Gravity.LEFT) },
                LinearLayout.LayoutParams(38, 38).apply { rightMargin = 4 })
            bar.addView(smallButton("↗", "В правый верхний угол") { place(Gravity.TOP or Gravity.RIGHT) },
                LinearLayout.LayoutParams(38, 38).apply { rightMargin = 4 })
            bar.addView(smallButton("−", "Уменьшить окно") { applySize(.85f) },
                LinearLayout.LayoutParams(38, 38).apply { rightMargin = 4 })
            bar.addView(smallButton("+", "Увеличить окно") { applySize(1.18f) },
                LinearLayout.LayoutParams(38, 38).apply { rightMargin = 4 })
            bar.addView(smallButton("↙", "В левый нижний угол") { place(Gravity.BOTTOM or Gravity.LEFT) },
                LinearLayout.LayoutParams(38, 38).apply { rightMargin = 4 })
            bar.addView(smallButton("↘", "В правый нижний угол") { place(Gravity.BOTTOM or Gravity.RIGHT) },
                LinearLayout.LayoutParams(38, 38).apply { rightMargin = 4 })
            bar.addView(smallButton("×", "Закрыть PiP") { closeFloatingWindow(restoreVideo = true) },
                LinearLayout.LayoutParams(38, 38))
            root.addView(bar, FrameLayout.LayoutParams(-1, barHeight, Gravity.TOP))
            params = WindowManager.LayoutParams(
                pipWidth, pipHeight,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = prefs.getInt("gravity", Gravity.TOP or Gravity.RIGHT)
                x = prefs.getInt("x", 24)
                y = prefs.getInt("y", 70)
            }
            var downX = 0f; var downY = 0f; var initialX = 0; var initialY = 0
            dragHandle.setOnTouchListener { _, event ->
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        initialX = if ((params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT) display.widthPixels - pipWidth - params.x else params.x
                        initialY = if ((params.gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM) display.heightPixels - pipHeight - params.y else params.y
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downX).toInt()
                        val dy = (event.rawY - downY).toInt()
                        params.gravity = Gravity.TOP or Gravity.LEFT
                        params.x = (initialX + dx).coerceIn(0, (display.widthPixels - pipWidth).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(0, (display.heightPixels - pipHeight).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(root, params) }
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        prefs.edit().putInt("gravity", params.gravity).putInt("x", params.x).putInt("y", params.y).apply()
                        true
                    }
                    else -> true
                }
            }
            wm.addView(root, params)
            floatingWindowManager = wm
            floatingWindow = root
            addDiagnostic("Interactive floating window shown · ${pipWidth}x${pipHeight}")
            showStatus("Плавающее окно Lumi открыто.")
        } catch (error: Exception) {
            addDiagnostic("Floating window error: ${error.javaClass.simpleName}: ${error.message}")
            showStatus("Не удалось открыть плавающее окно: ${error.message ?: "ошибка"}")
            restoreTextureToVideoBox()
        }
    }

    private fun restoreTextureToVideoBox() {
        val tv = textureView ?: return
        (tv.parent as? android.view.ViewGroup)?.removeView(tv)
        if (tv.parent == null) {
            videoBox.addView(tv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            updateTextureVideoLayout()
        }
    }

    private fun closeFloatingWindow(restoreVideo: Boolean) {
        val view = floatingWindow
        if (view != null) {
            try { floatingWindowManager?.removeView(view) } catch (_: Exception) {}
        }
        floatingWindow = null
        floatingWindowManager = null
        if (restoreVideo) restoreTextureToVideoBox()
        addDiagnostic("Floating window closed")
    }


    private fun showOverlayPermissionHelp() {
        val granted = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        val command = "adb shell appops set com.lumibaby.tv.debug SYSTEM_ALERT_WINDOW allow"
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 22, 28, 18)
            setBackgroundColor(Color.rgb(17, 22, 35))
        }
        panel.addView(TextView(this).apply {
            text = "ПЛАВАЮЩЕЕ ОКНО LUMI"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        panel.addView(TextView(this).apply {
            text = if (granted) "Разрешение «Поверх других приложений» выдано. Плавающий режим готов." else
                "Hartens не предоставляет стандартный экран выдачи этого разрешения. Android не позволяет обычному приложению выдать его самостоятельно. Ниже команда для однократной выдачи через ADB."
            textSize = 16f
            setTextColor(Color.rgb(205, 214, 233))
            setPadding(0, 14, 0, 16)
        })
        panel.addView(TextView(this).apply {
            text = "Состояние: ${if (granted) "РАЗРЕШЕНО" else "НЕ ВЫДАНО"}"
            textSize = 17f
            setTextColor(if (granted) Color.rgb(80, 220, 150) else Color.rgb(255, 190, 100))
        })
        if (!granted) {
            panel.addView(TextView(this).apply {
                text = command
                textSize = 15f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(Color.WHITE)
                setTextIsSelectable(true)
                setPadding(12, 14, 12, 14)
                setBackground(roundedBackground(Color.rgb(8, 11, 18), Color.rgb(92, 82, 139), 1))
            })
            panel.addView(makeButton("Открыть настройки приложения") {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                runCatching { startActivity(intent) }.onFailure {
                    addDiagnostic("App details settings unavailable: ${it.javaClass.simpleName}")
                    Toast.makeText(this, "На этой прошивке настройки недоступны. Используйте команду ADB.", Toast.LENGTH_LONG).show()
                }
            })
        }
        android.app.AlertDialog.Builder(this).setView(panel)
            .setPositiveButton("Проверить снова") { _, _ ->
                val nowGranted = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
                addDiagnostic("Overlay permission check from Settings: $nowGranted")
                if (!nowGranted) showOverlayPermissionHelp()
                else Toast.makeText(this, "Разрешение уже выдано", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showLogsScreen() {
        addDiagnostic("Открыт раздел Аналитика → Логи")
        val reportView = TextView(this).apply {
            textSize = 14f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.rgb(224, 231, 247))
            setPadding(22, 18, 22, 18)
            setTextIsSelectable(true)
            text = buildLogsReport()
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.rgb(10, 14, 24))
            addView(reportView)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 8)
            setBackgroundColor(Color.rgb(10, 14, 24))
        }
        content.addView(TextView(this).apply {
            text = "СИСТЕМНЫЕ ЛОГИ И ДИАГНОСТИКА"
            textSize = 19f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(18, 10, 18, 14)
        })
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val dialog = android.app.AlertDialog.Builder(this)
            .setView(content)
            .setPositiveButton("Обновить", null)
            .setNegativeButton("Закрыть", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                reportView.text = buildLogsReport()
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(roundedBackground(Color.rgb(10, 14, 24), Color.rgb(92, 82, 139), 2))
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt().coerceAtLeast(850),
            (resources.displayMetrics.heightPixels * 0.82f).toInt().coerceAtLeast(520))
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.rgb(190, 173, 255))
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.rgb(190, 198, 218))
    }

    private fun buildLogsReport(): String {
        val appVersion = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown" }
            catch (_: Exception) { "unknown" }
        return buildString {
            appendLine("LUMI BABY TV — LOGS")
            appendLine("App: $appVersion")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
            appendLine("TV / Leanback: ${isTvDevice()}")
            appendLine("PiP system feature: ${hasPipSystemFeature()}")
            appendLine("PiP supported on this device: ${supportsTvPip()}")
            appendLine("Overlay permission: ${if (Build.VERSION.SDK_INT >= 23) Settings.canDrawOverlays(this@MainActivity) else true}")
            appendLine("Floating window active: ${floatingWindow != null}")
            appendLine("PiP platform rule: TV requires Android 14 / API 34+")
            appendLine("Connected: $connected · Video track: ${remoteVideo != null}")
            appendLine("Frames: $receivedFrames · Last frame: $lastFrameSize")
            appendLine("Renderer: ${listOf("SURFACE", "SURFACE OVERLAY", "TEXTURE / EGL")[renderModeIndex]}")
            appendLine("Texture: ${textureView?.width ?: 0}×${textureView?.height ?: 0}")
            appendLine("Surface: $surfaceState · $surfaceSize")
            appendLine("Renderer resolution: $rendererResolution")
            appendLine()
            appendLine("EVENT LOG (latest first)")
            diagnosticLog.toList().asReversed().forEach { appendLine(it) }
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

    private fun showStatus(message: String) {
        runOnUiThread {
            status.text = if (connected) " Онлайн" else " Ожидание"
            addDiagnostic(message)
            if (diagnosticsVisible) refreshDiagnostics()
            if (message.isNotBlank()) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopSession() {
        BackgroundSessionService.stop(this)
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
        qualityIndex = 2
        if (::qualityButton.isInitialized) qualityButton.text = "Качество  ·  1080p"
        if (::micButton.isInitialized) {
            micButton.text = "Говорить"
            micButton.isEnabled = false
            flipButton.isEnabled = false
            qualityButton.isEnabled = false
        }
        if (::connectButton.isInitialized) connectButton.isEnabled = true
        remoteCameraAudioOn = true
    }

    override fun onDestroy() {
        addDiagnostic("MainActivity onDestroy · background service active=${BackgroundSessionService.isActive}")
        if (!BackgroundSessionService.isActive) {
            closeFloatingWindow(restoreVideo = false)
            stopSession()
            if (::video.isInitialized) video.release()
        } else {
            addDiagnostic("Activity destroyed while session service is active · keeping WebRTC session alive")
        }
        super.onDestroy()
    }
    private fun makeNavButton(icon: String, label: String, action: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(12, 0, 12, 0)
            isFocusable = true
            isClickable = true
            background = roundedBackground(Color.rgb(29, 34, 50), Color.rgb(55, 63, 84))
            addView(FeatureIconView(context, icon, false), LinearLayout.LayoutParams(24, 24).apply { rightMargin = 7 })
            addView(TextView(context).apply {
                text = label
                textSize = 14f
                includeFontPadding = false
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.rgb(226, 230, 245))
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }, LinearLayout.LayoutParams(-2, -1))
            setOnFocusChangeListener { view, focused ->
                view.background = roundedBackground(
                    if (focused) Color.rgb(69, 58, 112) else Color.rgb(29, 34, 50),
                    if (focused) Color.rgb(177, 151, 255) else Color.rgb(55, 63, 84),
                    if (focused) 2 else 1
                )
            }
            setOnClickListener { action() }
        }

    private fun showPairingDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 22, 28, 8)
            background = roundedBackground(Color.rgb(23, 29, 45), Color.rgb(92, 82, 139), 2)
        }
        content.addView(TextView(this).apply {
            text = "Подключение детской камеры"
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        })
        content.addView(TextView(this).apply {
            text = "Откройте Lumi Baby на телефоне, создайте код сопряжения и введите его здесь."
            textSize = 15f
            setTextColor(Color.rgb(174, 184, 207))
            setPadding(0, 8, 0, 18)
        })
        codeInput = EditText(this).apply {
            hint = "Введите код с телефона"
            setSingleLine(true)
            textSize = 20f
            letterSpacing = .06f
            gravity = Gravity.CENTER
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(126, 137, 165))
            setPadding(18, 12, 18, 12)
            background = roundedBackground(Color.rgb(35, 43, 64), Color.rgb(108, 94, 164), 2)
            filters = arrayOf(android.text.InputFilter.AllCaps(), android.text.InputFilter.LengthFilter(8))
            isFocusable = true
            isFocusableInTouchMode = true
        }
        content.addView(codeInput, LinearLayout.LayoutParams(-1, 58))
        content.addView(TextView(this).apply {
            text = "Код состоит из 8 букв и цифр."
            textSize = 12f
            setTextColor(Color.rgb(145, 158, 187))
            setPadding(2, 8, 0, 0)
        })
        val dialog = android.app.AlertDialog.Builder(this)
            .setView(content)
            .setNegativeButton("Позже", null)
            .setPositiveButton("Подключить", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (codeInput.text.toString().trim().length != 8) {
                    codeInput.error = "Введите 8 символов"
                    codeInput.requestFocus()
                } else {
                    dialog.dismiss()
                    connect()
                }
            }
            codeInput.requestFocus()
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(roundedBackground(Color.rgb(23, 29, 45), Color.rgb(92, 82, 139), 2))
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.62f).toInt().coerceAtLeast(560), -2)
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
            setTextColor(Color.rgb(190, 173, 255))
            textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.apply {
            setTextColor(Color.rgb(190, 198, 218))
            textSize = 14f
        }
    }

    private class FeatureIconView(
        context: Context,
        private val iconName: String,
        private val highlighted: Boolean
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (highlighted) Color.rgb(226, 216, 255) else Color.rgb(218, 224, 244)
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val scale = minOf(width, height) / 64f
            canvas.save()
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(scale, scale)
            when (iconName) {
                "brand" -> {
                    paint.style = Paint.Style.FILL
                    paint.color = Color.rgb(190, 174, 255)
                    canvas.drawCircle(0f, 0f, 30f, paint)
                    paint.color = Color.rgb(40, 35, 69)
                    canvas.drawCircle(8f, -5f, 23f, paint)
                    paint.style = Paint.Style.STROKE
                }
                "monitor" -> {
                    canvas.drawRoundRect(-25f,-19f,25f,15f,5f,5f,paint)
                    canvas.drawLine(0f,15f,0f,24f,paint)
                    canvas.drawLine(-12f,24f,12f,24f,paint)
                }
                "events" -> {
                    canvas.drawRoundRect(-20f,-22f,20f,22f,8f,8f,paint)
                    canvas.drawLine(0f,-13f,0f,1f,paint)
                    canvas.drawLine(0f,1f,10f,7f,paint)
                }
                "analytics" -> {
                    canvas.drawRoundRect(-22f,4f,-12f,22f,3f,3f,paint)
                    canvas.drawRoundRect(-5f,-9f,5f,22f,3f,3f,paint)
                    canvas.drawRoundRect(12f,-22f,22f,22f,3f,3f,paint)
                }
                "settings" -> {
                    canvas.drawCircle(0f,0f,16f,paint)
                    canvas.drawCircle(0f,0f,6f,paint)
                }
                "pair" -> {
                    canvas.drawRoundRect(-23f,-12f,5f,12f,8f,8f,paint)
                    canvas.drawRoundRect(-5f,-12f,23f,12f,8f,8f,paint)
                    canvas.drawLine(-7f,0f,7f,0f,paint)
                }
                "fullscreen" -> {
                    canvas.drawLine(-22f,-9f,-22f,-22f,paint); canvas.drawLine(-22f,-22f,-9f,-22f,paint)
                    canvas.drawLine(22f,-9f,22f,-22f,paint); canvas.drawLine(22f,-22f,9f,-22f,paint)
                    canvas.drawLine(-22f,9f,-22f,22f,paint); canvas.drawLine(-22f,22f,-9f,22f,paint)
                    canvas.drawLine(22f,9f,22f,22f,paint); canvas.drawLine(22f,22f,9f,22f,paint)
                }
                "pause" -> {
                    canvas.drawRoundRect(-15f,-22f,-5f,22f,3f,3f,paint)
                    canvas.drawRoundRect(5f,-22f,15f,22f,3f,3f,paint)
                }
                "volume" -> {
                    canvas.drawLine(-22f,-9f,-12f,-9f,paint)
                    canvas.drawLine(-12f,-9f,2f,-20f,paint)
                    canvas.drawLine(2f,-20f,2f,20f,paint)
                    canvas.drawLine(2f,20f,-12f,9f,paint)
                    canvas.drawArc(-6f,-17f,26f,17f,-55f,110f,false,paint)
                }
                "soundwave" -> {
                    canvas.drawLine(-23f,0f,-17f,0f,paint); canvas.drawLine(-17f,0f,-10f,-14f,paint)
                    canvas.drawLine(-10f,-14f,-3f,16f,paint); canvas.drawLine(-3f,16f,5f,-20f,paint)
                    canvas.drawLine(5f,-20f,13f,8f,paint); canvas.drawLine(13f,8f,24f,0f,paint)
                }
                "motion" -> {
                    canvas.drawCircle(-8f,-15f,6f,paint); canvas.drawLine(-8f,-8f,2f,3f,paint)
                    canvas.drawLine(2f,3f,18f,-5f,paint); canvas.drawLine(2f,3f,-9f,18f,paint)
                    canvas.drawLine(-9f,18f,-22f,18f,paint); canvas.drawLine(2f,3f,13f,20f,paint)
                }
                "sleep" -> {
                    canvas.drawRoundRect(-24f,-14f,24f,18f,5f,5f,paint)
                    canvas.drawLine(-18f,-14f,-18f,-22f,paint); canvas.drawLine(-18f,-22f,18f,-22f,paint)
                    canvas.drawCircle(-13f,-3f,5f,paint)
                }
                "device" -> {
                    canvas.drawRoundRect(-23f,-17f,23f,17f,5f,5f,paint)
                    canvas.drawRect(-14f,-9f,14f,9f,paint)
                }
                "mic" -> {
                    canvas.drawRoundRect(-7f, -21f, 7f, 8f, 7f, 7f, paint)
                    canvas.drawArc(-17f, -5f, 17f, 23f, 0f, 180f, false, paint)
                    canvas.drawLine(0f, 23f, 0f, 29f, paint)
                    canvas.drawLine(-9f, 29f, 9f, 29f, paint)
                }
                "camera" -> {
                    canvas.drawRoundRect(-24f, -15f, 24f, 19f, 6f, 6f, paint)
                    canvas.drawCircle(0f, 2f, 9f, paint)
                    canvas.drawRoundRect(-13f, -22f, 2f, -15f, 3f, 3f, paint)
                }
                "speaker" -> {
                    val path = android.graphics.Path().apply {
                        moveTo(-23f, -8f); lineTo(-12f, -8f); lineTo(2f, -20f)
                        lineTo(2f, 20f); lineTo(-12f, 8f); lineTo(-23f, 8f); close()
                    }
                    canvas.drawPath(path, paint)
                    canvas.drawArc(-5f, -17f, 25f, 17f, -55f, 110f, false, paint)
                    canvas.drawArc(-9f, -25f, 34f, 25f, -55f, 110f, false, paint)
                }
                "refresh" -> {
                    canvas.drawArc(-21f, -21f, 21f, 21f, 205f, 235f, false, paint)
                    canvas.drawLine(13f, -20f, 22f, -20f, paint)
                    canvas.drawLine(22f, -20f, 22f, -10f, paint)
                    canvas.drawArc(-21f, -21f, 21f, 21f, 25f, 235f, false, paint)
                    canvas.drawLine(-13f, 20f, -22f, 20f, paint)
                    canvas.drawLine(-22f, 20f, -22f, 10f, paint)
                }
                "quality" -> {
                    paint.textSize = 32f
                    paint.style = Paint.Style.FILL
                    canvas.drawText("HD", -25f, 11f, paint)
                    paint.style = Paint.Style.STROKE
                }
                "pip" -> {
                    canvas.drawRoundRect(-24f, -20f, 17f, 10f, 5f, 5f, paint)
                    canvas.drawRoundRect(-2f, 1f, 24f, 20f, 4f, 4f, paint)
                    canvas.drawLine(5f, 6f, 17f, 6f, paint)
                }
            }
            canvas.restore()
        }
    }
}


