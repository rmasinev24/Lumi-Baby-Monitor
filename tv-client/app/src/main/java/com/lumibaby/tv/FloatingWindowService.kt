package com.lumibaby.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class FloatingWindowService : Service() {
    private lateinit var windowManager: WindowManager
    private var overlay: LinearLayout? = null
    private var monitor: WebView? = null
    private var windowParams: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForeground(NOTIFICATION_ID, buildNotification())
        activeService = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RESTORE) {
            restoreToActivity()
            return START_NOT_STICKY
        }
        if (overlay == null) {
            try {
                showOverlay()
            } catch (error: Exception) {
                recoverFailedLaunch(error)
            }
        }
        return START_STICKY
    }

    private fun showOverlay() {
        val web = WebViewHolder.webView ?: run { stopSelf(); return }
        monitor = web
        (web.parent as? android.view.ViewGroup)?.removeView(web)

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            elevation = dp(8).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.rgb(27, 25, 39))
            setPadding(dp(8), 0, dp(4), 0)
        }
        val title = TextView(this).apply {
            text = "Lumi Baby · LIVE"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(dp(8), 0, dp(8), 0)
            isFocusable = false
        }
        val restore = Button(this).apply {
            text = "Развернуть"
            textSize = 10f
            isFocusable = true
            setOnClickListener { openMainApp() }
        }
        val close = Button(this).apply {
            text = "×"
            textSize = 16f
            isFocusable = true
            setOnClickListener { openMainApp() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(42), 1f))
        header.addView(restore, LinearLayout.LayoutParams(dp(100), dp(38)))
        header.addView(close, LinearLayout.LayoutParams(dp(42), dp(38)))

        shell.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(42)
        ))
        shell.addView(web, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        header.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val params = windowParams ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = startX - (event.rawX - touchX).toInt()
                        params.y = startY + (event.rawY - touchY).toInt()
                        windowManager.updateViewLayout(shell, params)
                        return true
                    }
                }
                return false
            }
        })

        val width = minOf(dp(440), resources.displayMetrics.widthPixels - dp(24))
        val height = minOf(dp(290), resources.displayMetrics.heightPixels - dp(40))
        val params = WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(18)
            y = dp(70)
        }
        windowParams = params
        overlay = shell
        windowManager.addView(shell, params)
        isFloating = true
        launchPending = false
        WebViewHolder.activity?.prepareFloatingView()
        Toast.makeText(this, "Lumi Baby работает в плавающем окне", Toast.LENGTH_SHORT).show()
    }

    private fun recoverFailedLaunch(error: Exception) {
        val web = monitor ?: WebViewHolder.webView
        try {
            if (web != null) (web.parent as? android.view.ViewGroup)?.removeView(web)
            overlay?.let { windowManager.removeView(it) }
        } catch (_: Exception) { }
        overlay = null
        monitor = null
        isFloating = false
        launchPending = false
        activeService = null
        val activity = WebViewHolder.activity
        if (activity != null && web != null) {
            activity.runOnUiThread { activity.attachWebView(web) }
        }
        Toast.makeText(this, "Не удалось открыть плавающее окно: ${error.message ?: "ошибка Android"}", Toast.LENGTH_LONG).show()
        stopForeground(true)
        stopSelf()
    }

    private fun openMainApp() {
        restoreRequested = true
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun restoreToActivity() {
        val activity = WebViewHolder.activity
        val web = monitor ?: WebViewHolder.webView
        val shell = overlay
        if (shell != null) {
            try {
                (web?.parent as? android.view.ViewGroup)?.removeView(web)
                windowManager.removeView(shell)
            } catch (_: Exception) { }
        }
        overlay = null
        monitor = null
        isFloating = false
        launchPending = false
        activeService = null
        if (activity != null && web != null) {
            (web.parent as? android.view.ViewGroup)?.removeView(web)
            activity.attachWebView(web)
            activity.restoreFloatingView()
        }
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        try {
            overlay?.let { windowManager.removeView(it) }
        } catch (_: Exception) { }
        overlay = null
        isFloating = false
        activeService = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val channelId = "lumi_tv_monitor"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, "Lumi Baby TV", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE else PendingIntent.FLAG_UPDATE_CURRENT
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }.setContentTitle("Lumi Baby работает")
            .setContentText("Нажмите, чтобы развернуть монитор")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val NOTIFICATION_ID = 7310
        private const val ACTION_RESTORE = "com.lumibaby.tv.RESTORE"
        @Volatile var isFloating = false
            private set
        @Volatile var launchPending = false
            private set
        @Volatile var restoreRequested = false
        @Volatile private var activeService: FloatingWindowService? = null

        fun launch(context: Context, webView: WebView) {
            WebViewHolder.webView = webView
            launchPending = true
            val intent = Intent(context, FloatingWindowService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (error: Exception) {
                launchPending = false
                throw error
            }
        }

        fun restoreInto(activity: MainActivity, root: FrameLayout) {
            val service = activeService
            if (service != null) service.restoreToActivity()
            else {
                val web = WebViewHolder.webView
                if (web != null) activity.attachWebView(web)
            }
        }
    }
}
