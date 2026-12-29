package com.lumibaby.tv

import android.graphics.SurfaceTexture
import android.view.TextureView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.RendererCommon
import org.webrtc.VideoFrame

/** TextureView-backed WebRTC renderer using the app's shared EGL context. */
class LumiTextureRenderer(
    sharedContext: EglBase.Context,
    private val onDiagnostic: (String) -> Unit
) : TextureView.SurfaceTextureListener {
    private val eglRenderer = EglRenderer("LumiTextureRenderer")
    @Volatile private var surfaceReady = false

    init {
        eglRenderer.init(sharedContext, EglBase.CONFIG_RGBA, GlRectDrawer())
    }

    fun onFrame(frame: VideoFrame) {
        if (surfaceReady) eglRenderer.onFrame(frame)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        try {
            surface.setDefaultBufferSize(width.coerceAtLeast(1), height.coerceAtLeast(1))
            eglRenderer.createEglSurface(surface)
            surfaceReady = true
            onDiagnostic("TEXTURE: SurfaceTexture доступна ${width}×${height}")
        } catch (e: Exception) {
            onDiagnostic("TEXTURE: ошибка создания EGL surface: ${e.message}")
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        onDiagnostic("TEXTURE: размер SurfaceTexture ${width}×${height}")
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        surfaceReady = false
        eglRenderer.releaseEglSurface { onDiagnostic("TEXTURE: EGL surface освобождена") }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    fun release() {
        surfaceReady = false
        eglRenderer.release()
    }
}
