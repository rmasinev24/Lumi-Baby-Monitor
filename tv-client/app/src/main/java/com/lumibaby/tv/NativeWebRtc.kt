package com.lumibaby.tv

import android.content.Context
import org.json.JSONObject
import org.webrtc.*
import java.util.concurrent.Executors

/** Native WebRTC receiver/answerer. Media never passes through the signalling WebSocket. */
class NativeWebRtc(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onVideo: (VideoTrack?) -> Unit,
    private val onDataChannel: (DataChannel) -> Unit
) {
    private val egl = EglBase.create()
    private val factory: PeerConnectionFactory
    private val audioSource: AudioSource
    private val audioTrack: AudioTrack
    private var peer: PeerConnection? = null
    private val pendingCandidates = mutableListOf<IceCandidate>()
    private val executor = Executors.newSingleThreadExecutor()

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        val constraints = MediaConstraints()
        audioSource = factory.createAudioSource(constraints)
        audioTrack = factory.createAudioTrack("lumi-tv-parent-audio", audioSource).apply { setEnabled(false) }
    }

    fun eglContext() = egl.eglBaseContext

    fun createPeer(onIce: (IceCandidate) -> Unit) {
        closePeer()
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        peer = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                onStatus(when (state) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "Видео соединено"
                    PeerConnection.IceConnectionState.CHECKING -> "Устанавливаем видеосвязь…"
                    PeerConnection.IceConnectionState.DISCONNECTED -> "Связь прервана"
                    PeerConnection.IceConnectionState.FAILED -> "Не удалось установить связь"
                    else -> "Ожидаем камеру…"
                })
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidate(candidate: IceCandidate) { onIce(candidate) }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) {}
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onDataChannel(channel: DataChannel) { onDataChannel(channel) }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
                val track = receiver.track()
                if (track is VideoTrack) onVideo(track)
                if (track is AudioTrack) track.setEnabled(true)
            }
            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver.track()
                if (track is VideoTrack) onVideo(track)
                if (track is AudioTrack) track.setEnabled(true)
            }
        })
        peer?.addTrack(audioTrack, listOf("lumi-tv-parent"))
    }

    fun acceptOffer(sdp: String, onAnswer: (String) -> Unit) {
        val p = peer ?: return
        p.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                drainCandidates()
                p.createAnswer(object : SdpObserver {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        p.setLocalDescription(object : SdpObserver {
                            override fun onSetSuccess() { onAnswer(desc.description) }
                            override fun onSetFailure(error: String) { onStatus("Ошибка SDP: $error") }
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onCreateFailure(error: String) {}
                        }, desc)
                    }
                    override fun onCreateFailure(error: String) { onStatus("Не удалось создать ответ: $error") }
                    override fun onSetSuccess() {}
                    override fun onSetFailure(error: String) {}
                }, MediaConstraints())
            }
            override fun onSetFailure(error: String) { onStatus("Не удалось принять предложение: $error") }
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onCreateFailure(error: String) {}
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    fun addIce(candidate: JSONObject) {
        val ice = IceCandidate(
            candidate.optString("sdpMid"),
            candidate.optInt("sdpMLineIndex"),
            candidate.optString("candidate")
        )
        val p = peer ?: return
        if (p.remoteDescription == null) pendingCandidates.add(ice) else p.addIceCandidate(ice)
    }

    private fun drainCandidates() {
        val p = peer ?: return
        pendingCandidates.toList().forEach { p.addIceCandidate(it) }
        pendingCandidates.clear()
    }

    fun setParentMic(enabled: Boolean) { audioTrack.setEnabled(enabled) }

    fun sendControl(type: String, value: Any) {
        val p = peer ?: return
        val channel = p.dataChannels.firstOrNull() ?: return
        val payload = JSONObject().put("type", type).put(
            when (type) { "mic" -> "enabled"; "quality" -> "value"; else -> "enabled" }, value
        ).toString().toByteArray()
        channel.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(payload), false))
    }

    fun closePeer() {
        peer?.close()
        peer?.dispose()
        peer = null
        pendingCandidates.clear()
        onVideo(null)
    }

    fun release() {
        closePeer()
        audioTrack.dispose()
        audioSource.dispose()
        factory.dispose()
        egl.release()
        executor.shutdown()
    }
}
