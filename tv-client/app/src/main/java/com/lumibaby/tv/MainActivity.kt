package com.lumibaby.tv

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var floatingButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this)
        webView = WebView(this)
        configureWebView()
        WebViewHolder.webView = webView
        WebViewHolder.activity = this

        root.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        floatingButton = Button(this).apply {
            text = "ПЛАВАЮЩЕЕ ОКНО"
            contentDescription = "Запустить плавающее окно Lumi Baby"
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            isAllCaps = false
            textSize = 14f
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { enterFloatingMode() }
            setOnFocusChangeListener { view, hasFocus ->
                view.scaleX = if (hasFocus) 1.06f else 1f
                view.scaleY = if (hasFocus) 1.06f else 1f
                view.alpha = if (hasFocus) 1f else 0.88f
            }
        }
        val buttonParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply {
            setMargins(0, 0, dp(22), dp(18))
        }
        root.addView(floatingButton, buttonParams)
        root.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        setContentView(root)
        // Keep D-pad navigation inside the Lumi web interface. The floating action
        // remains available by touch, MENU, or a long press of OK/Enter.
        floatingButton.isFocusable = false
        floatingButton.isFocusableInTouchMode = false
        webView.post { webView.requestFocus(View.FOCUS_DOWN) }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 410)
        }

        if (savedInstanceState == null) {
            webView.loadUrl(LUMI_URL)
        }
    }

    internal fun attachWebView(view: WebView) {
        if (::webView.isInitialized && webView !== view) {
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        if (root.indexOfChild(view) < 0) {
            root.addView(
                view,
                0,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        webView = view
        WebViewHolder.webView = view
        WebViewHolder.activity = this
    }

    private fun configureWebView() {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.settings.databaseEnabled = true
        webView.settings.loadsImagesAutomatically = true
        webView.settings.javaScriptCanOpenWindowsAutomatically = false
        webView.settings.setSupportMultipleWindows(false)
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val host = request.url.host ?: return true
                return !(host == "rmasinev24.github.io" || host.endsWith(".github.io"))
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                view.isFocusable = true
                view.isFocusableInTouchMode = true
                view.requestFocus(View.FOCUS_DOWN)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val host = Uri.parse(request.origin.toString()).host.orEmpty()
                if (host == "rmasinev24.github.io") {
                    runOnUiThread {
                        val allowed = request.resources.filter {
                            it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                        }.toTypedArray()
                        if (allowed.isNotEmpty()) request.grant(allowed) else request.deny()
                    }
                } else {
                    request.deny()
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_MENU ||
             event.keyCode == KeyEvent.KEYCODE_PROG_RED ||
             event.keyCode == KeyEvent.KEYCODE_F1)
        ) {
            enterFloatingMode()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER
        ) {
            enterFloatingMode()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    private fun enterFloatingMode() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разрешите Lumi Baby отображаться поверх других приложений", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }

        try {
            FloatingWindowService.launch(this, webView)
        } catch (error: Exception) {
            Toast.makeText(this, "Не удалось запустить плавающее окно: ${error.message ?: "ошибка службы"}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        restoreFromFloating()
    }

    override fun onResume() {
        super.onResume()
        WebViewHolder.activity = this
        if (FloatingWindowService.restoreRequested) restoreFromFloating()
    }

    private fun restoreFromFloating() {
        FloatingWindowService.restoreRequested = false
        FloatingWindowService.restoreInto(this, root)
        if (::webView.isInitialized) webView.evaluateJavascript(RESTORE_CSS_SCRIPT, null)
    }

    internal fun prepareFloatingView() {
        if (::webView.isInitialized) webView.evaluateJavascript(FLOATING_CSS_SCRIPT, null)
    }

    internal fun restoreFloatingView() {
        if (::webView.isInitialized) webView.evaluateJavascript(RESTORE_CSS_SCRIPT, null)
    }

    override fun onDestroy() {
        if (WebViewHolder.activity === this) WebViewHolder.activity = null
        // Do not destroy the WebView: the foreground overlay service may own it.
        if (!FloatingWindowService.isFloating && !FloatingWindowService.launchPending) {
            if (::webView.isInitialized) {
                webView.stopLoading()
                webView.destroy()
                WebViewHolder.webView = null
            }
        }
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val LUMI_URL = "https://rmasinev24.github.io/Lumi-Baby-Monitor/"
        private const val FLOATING_CSS_SCRIPT = """
            (function(){
              const videos=[...document.querySelectorAll('video')];
              const video=videos.find(v=>v.srcObject && v.srcObject.getVideoTracks && v.srcObject.getVideoTracks().some(t=>t.readyState==='live')) || document.querySelector('#preview');
              if(!video)return;
              const frame=video.closest('.local-video-frame') || video.parentElement;
              if(!frame)return;
              window.__lumiTvHidden=[];
              let branch=frame;
              while(branch && branch!==document.body){
                const parent=branch.parentElement;
                if(!parent)break;
                [...parent.children].forEach(sibling=>{
                  if(sibling!==branch){
                    window.__lumiTvHidden.push([sibling,sibling.style.display]);
                    sibling.style.display='none';
                  }
                });
                branch=parent;
              }
              window.__lumiTvFrame=frame;
              window.__lumiTvFrameStyle=frame.getAttribute('style');
              window.__lumiTvVideo=video;
              window.__lumiTvVideoStyle=video.getAttribute('style');
              frame.setAttribute('data-lumi-tv-floating','');
              frame.style.cssText += ';position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;min-height:0!important;aspect-ratio:auto!important;margin:0!important;border-radius:0!important;z-index:2147483647!important;background:#000!important;';
              video.style.cssText += ';position:absolute!important;inset:0!important;width:100%!important;height:100%!important;object-fit:contain!important;';
              let style=document.getElementById('lumi-tv-floating-style');
              if(!style){style=document.createElement('style');style.id='lumi-tv-floating-style';style.textContent='html,body{width:100%!important;height:100%!important;margin:0!important;overflow:hidden!important;background:#000!important}.local-video-frame[data-lumi-tv-floating] .video-toolbar{display:none!important}.local-video-frame[data-lumi-tv-floating] video{background:#000!important}';document.head.appendChild(style);}
            })();
        """
        private const val RESTORE_CSS_SCRIPT = """
            (function(){
              if(window.__lumiTvFrame){
                if(window.__lumiTvFrameStyle===null)window.__lumiTvFrame.removeAttribute('style');
                else window.__lumiTvFrame.setAttribute('style',window.__lumiTvFrameStyle);
                window.__lumiTvFrame.removeAttribute('data-lumi-tv-floating');
              }
              if(window.__lumiTvVideo){
                if(window.__lumiTvVideoStyle===null)window.__lumiTvVideo.removeAttribute('style');
                else window.__lumiTvVideo.setAttribute('style',window.__lumiTvVideoStyle);
              }
              (window.__lumiTvHidden||[]).forEach(([el,display])=>{if(el)el.style.display=display;});
              document.getElementById('lumi-tv-floating-style')?.remove();
              window.__lumiTvHidden=[];window.__lumiTvFrame=null;window.__lumiTvVideo=null;
            })();
        """
    }
}

internal object WebViewHolder {
    var webView: WebView? = null
    var activity: MainActivity? = null
}
