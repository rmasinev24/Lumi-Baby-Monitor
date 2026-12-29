package com.lumibaby.tv

import android.content.Context
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule

/** Native WebRTC receiver/answerer. Media never passes through the signalling WebSocket. */
class NativeWebRtc(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onVideo: (VideoTrack?) -> Unit,
    private val onRemoteDataChannel: (DataChannel) -> Unit
) {
    private val egl = TvEgl.base
    private val audioModule = JavaAudioDeviceModule.builder(context).createAudioDeviceModule()
    private val factory: PeerConnectionFactory
    private val audioSource: AudioSource
    private val audioTrack: AudioTrack
    private var peer: PeerConnection? = null
    private var remoteDataChannel: DataChannel? = null
    private val pendingCandidates = mutableListOf<IceCandidate>()

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioModule)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        audioSource = factory.createAudioSource(MediaConstraints())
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
            override fun onDataChannel(channel: DataChannel) {
                remoteDataChannel = channel
                onRemoteDataChannel(channel)
            }
            override fun onRenegotiationNeeded() {}
            // Unified Plan delivers remote media through onTrack. Keep onAddTrack
            // as a compatibility fallback for WebRTC builds that still invoke it.
            override fun onTrack(transceiver: RtpTransceiver) {
                handleRemoteTrack(transceiver.receiver.track())
            }
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
                handleRemoteTrack(receiver.track())
            }
        })
        // Do not create the local audio transceiver before receiving the camera offer.
        // The camera offer orders its m-lines as video first, then audio. Creating an
        // audio transceiver here would occupy MID 0 and can misalign Unified Plan m-lines.
    }

    private fun handleRemoteTrack(track: MediaStreamTrack?) {
        when (track) {
            is VideoTrack -> {
                track.setEnabled(true)
                onStatus("Видеодорожка получена · запускаем отображение…")
                onVideo(track)
            }
            is AudioTrack -> track.setEnabled(true)
        }
    }

    fun acceptOffer(sdp: String, onAnswer: (String) -> Unit) {
        val p = peer ?: return
        p.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                drainCandidates()
                // The remote offer has now established its video/audio transceivers in
                // the camera's MID order. Add the parent's microphone only afterwards,
                // so it cannot take the camera's video MID.
                p.addTrack(audioTrack, listOf("lumi-tv-parent"))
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
        val channel = remoteDataChannel ?: return
        val key = if (type == "quality") "value" else "enabled"
        val payload = JSONObject().put("type", type).put(key, value).toString().toByteArray()
        channel.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(payload), false))
    }

    fun closePeer() {
        remoteDataChannel?.dispose()
        remoteDataChannel = null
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
        audioModule.release()
    }
}

object TvEgl { val base: EglBase by lazy { EglBase.create() } }
