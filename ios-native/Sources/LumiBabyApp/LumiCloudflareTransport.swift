import Foundation
import AVFoundation
import CoreMedia
import Combine
import WebRTC
import LumiBabyCore

enum LumiConnectionMode: String, CaseIterable, Identifiable {
    case direct
    case cloudflare
    var id: String { rawValue }
    var title: String { self == .direct ? "Direct · Wi‑Fi" : "Cloudflare · Интернет" }
}

enum LumiRole: String, CaseIterable, Identifiable {
    case camera
    case parent
    var id: String { rawValue }
    var title: String { self == .camera ? "Детская камера" : "Родительский монитор" }
}

enum LumiTransportError: LocalizedError {
    case cameraPermission
    case microphonePermission
    case noCamera
    case invalidResponse(String)
    case server(String)
    case stopped
    case missingVideoTrack

    var errorDescription: String? {
        switch self {
        case .cameraPermission: "Нет доступа к камере. Разрешите его в настройках iPhone."
        case .microphonePermission: "Нет доступа к микрофону. Разрешите его в настройках iPhone."
        case .noCamera: "Камера на устройстве не найдена."
        case .invalidResponse(let value): value
        case .server(let value): value
        case .stopped: "Подключение остановлено."
        case .missingVideoTrack: "Удалённая камера не передала видеодорожку."
        }
    }
}

@MainActor
final class LumiCloudflareTransport: NSObject, ObservableObject {
    @Published private(set) var status = "Не подключено"
    @Published private(set) var isRunning = false
    @Published private(set) var isConnected = false
    @Published private(set) var pairingCode: String?
    @Published private(set) var remoteVideoTrack: RTCVideoTrack?
    @Published private(set) var remoteVideoTrackID: String?
    @Published private(set) var localVideoTrack: RTCVideoTrack?
    @Published private(set) var isCameraMicEnabled = false
    @Published private(set) var isParentMicEnabled = false
    @Published private(set) var isTorchEnabled = false
    @Published private(set) var controlChannelReady = false
    @Published private(set) var isRemoteCameraMicEnabled = false
    @Published private(set) var isScreenDimmed = false

    private let workerURL = URL(string: "https://lumi-baby-sfu.rmasinev24.workers.dev")!
    private let factory: RTCPeerConnectionFactory
    private var peer: RTCPeerConnection?
    private var capturer: RTCCameraVideoCapturer?
    private var activeCamera: AVCaptureDevice?
    private var cameraSource: RTCVideoSource?
    private var audioTrack: RTCAudioTrack?
    private var videoSender: RTCRtpSender?
    private var audioSender: RTCRtpSender?
    private var role: LumiRole = .parent
    private var manuallyStopped = false
    private var expiryTask: Task<Void, Never>?
    private var signalling: MeteredSignallingClient?
    private var controlChannel: RTCDataChannel?
    private var pendingRemoteCandidates: [RTCIceCandidate] = []

    override init() {
        RTCInitializeSSL()
        let encoder = RTCDefaultVideoEncoderFactory()
        let decoder = RTCDefaultVideoDecoderFactory()
        factory = RTCPeerConnectionFactory(encoderFactory: encoder, decoderFactory: decoder)
        super.init()
    }

    func start(role: LumiRole) async throws {
        await stop()
        self.role = role
        manuallyStopped = false
        status = "Запрашиваем разрешения…"
        if role == .camera {
            let camera = AVCaptureDevice.authorizationStatus(for: .video)
            if camera == .notDetermined {
                guard await AVCaptureDevice.requestAccess(for: .video) else { throw LumiTransportError.cameraPermission }
            } else if camera != .authorized { throw LumiTransportError.cameraPermission }
        }
        let mic = AVAudioSession.sharedInstance().recordPermission
        if mic == .undetermined {
            let granted = await withCheckedContinuation { continuation in
                AVAudioSession.sharedInstance().requestRecordPermission { continuation.resume(returning: $0) }
            }
            guard granted else { throw LumiTransportError.microphonePermission }
        } else if mic != .granted { throw LumiTransportError.microphonePermission }

        try configureAudioSession()
        let media = try makePeer()
        if role == .camera {
            try startLocalCamera(peer: media)
        } else {
            audioTrack = makeAudioTrack()
            if let audioTrack { audioSender = media.add(audioTrack, streamIds: ["lumi-baby"]) }
        }
        isRunning = true
        status = role == .camera ? "Камера запущена. Создайте код подключения." : "Монитор готов. Введите код детской камеры."
    }

    func createPairingCode(mode: LumiConnectionMode = .direct) async throws {
        if mode == .direct {
            try await createDirectPairingCode()
            return
        }
        guard role == .camera, isRunning else { throw LumiTransportError.invalidResponse("Сначала запустите детскую камеру.") }
        let code = PairingCode.generate(using: (0..<8).map { _ in UInt8.random(in: 0...255) })
        pairingCode = code
        status = "Создаём защищённую комнату…"
        do {
            try await request("/api/room/create", code: code, body: ["role": "camera"])
            Task { [weak self] in
                guard let self else { return }
                do {
                    try await self.publishAndSubscribe(code: code, role: .camera)
                    self.status = "Сопряжение выполнено."
                } catch {
                    self.status = "Ошибка медиасвязи: \(error.localizedDescription)"
                }
            }
            status = "Код готов. Ожидаем родительский монитор."
            expiryTask?.cancel()
            expiryTask = Task { [weak self] in
                try? await Task.sleep(for: .seconds(300))
                guard let self, !self.isConnected else { return }
                await self.stop()
                self.status = "Срок действия кода истёк. Создайте новый."
            }
        } catch {
            pairingCode = nil
            throw error
        }
    }

    func connect(code rawCode: String, mode: LumiConnectionMode = .direct) async throws {
        if mode == .direct {
            try await connectDirect(code: rawCode)
            return
        }
        let code = PairingCode.normalize(rawCode)
        guard PairingCode.isValid(code) else {
            throw LumiTransportError.invalidResponse("Введите действующий 8-значный код.")
        }
        guard role == .parent, isRunning else {
            throw LumiTransportError.invalidResponse("Сначала запустите родительский монитор.")
        }
        pairingCode = code
        status = "Подключаемся к детской камере…"
        do {
            try await request("/api/room/join", code: code, body: ["role": "parent"])
            try await publishAndSubscribe(code: code, role: .parent)
            status = "Сопряжение завершено."
        } catch {
            throw error
        }
    }

    func toggleRemoteCameraMic() {
        let next = !isRemoteCameraMicEnabled
        guard sendControl(["type": "mic", "enabled": next]) else { return }
        isRemoteCameraMicEnabled = next
    }

    func remoteSwitchCamera() { _ = sendControl(["type": "flip"]) }
    func remoteSetQuality(_ value: String) { _ = sendControl(["type": "quality", "value": value]) }
    func remoteSetTorch(_ enabled: Bool) {
        _ = sendControl(["type": "torch", "enabled": enabled])
    }
    func remoteSetScreenDimmed(_ enabled: Bool) {
        _ = sendControl(["type": "screen-dim", "enabled": enabled])
    }
    func setScreenDimmed(_ enabled: Bool) {
        isScreenDimmed = enabled
    }

    func setCameraMicrophone(_ enabled: Bool) {
        audioTrack?.isEnabled = enabled
        isCameraMicEnabled = enabled
    }

    func setParentMicrophone(_ enabled: Bool) {
        audioTrack?.isEnabled = enabled
        isParentMicEnabled = enabled
    }

    func setTorch(_ enabled: Bool) throws {
        guard let device = activeCamera, device.hasTorch else {
            throw LumiTransportError.invalidResponse("Фонарик недоступен на выбранной камере.")
        }
        try device.lockForConfiguration()
        defer { device.unlockForConfiguration() }
        if enabled { try device.setTorchModeOn(level: AVCaptureDevice.maxAvailableTorchLevel) } else { device.torchMode = .off }
        isTorchEnabled = enabled
    }

    func switchCamera() throws {
        guard let capturer, let current = activeCamera else { return }
        let position: AVCaptureDevice.Position = current.position == .front ? .back : .front
        guard let next = RTCCameraVideoCapturer.captureDevices().first(where: { $0.position == position }),
              let format = RTCCameraVideoCapturer.supportedFormats(for: next).last else {
            throw LumiTransportError.noCamera
        }
        capturer.stopCapture { [weak self] in
            guard let self else { return }
            capturer.startCapture(with: next, format: format, fps: 24)
            Task { @MainActor in self.activeCamera = next; self.status = position == .front ? "Фронтальная камера" : "Основная камера" }
        }
    }

    func setQuality(_ quality: String) {
        let dimensions: (Int, Int, Int)
        switch quality {
        case "480p": dimensions = (854, 480, 20)
        case "1080p": dimensions = (1920, 1080, 30)
        default: dimensions = (1280, 720, 24)
        }
        guard let capturer, let device = activeCamera else { return }
        let formats = RTCCameraVideoCapturer.supportedFormats(for: device)
        guard let format = formats.first(where: {
            let size = CMVideoFormatDescriptionGetDimensions($0.formatDescription)
            return Int(size.width) >= dimensions.0 && Int(size.height) >= dimensions.1
        }) ?? formats.last else { return }
        capturer.stopCapture { [weak self] in
            guard let self else { return }
            capturer.startCapture(with: device, format: format, fps: dimensions.2)
            Task { @MainActor in self.status = "Качество: \(quality)" }
        }
    }

    func stop() async {
        manuallyStopped = true
        expiryTask?.cancel()
        expiryTask = nil
        if let code = pairingCode, signalling == nil {
            try? await request("/api/room/leave", code: code, body: ["role": role.rawValue])
        }
        signalling?.close()
        signalling = nil
        controlChannel?.close()
        controlChannel = nil
        controlChannelReady = false
        pendingRemoteCandidates.removeAll()
        await capturer?.stopCapture()
        capturer = nil
        activeCamera = nil
        cameraSource = nil
        peer?.close()
        peer = nil
        audioTrack = nil
        videoSender = nil
        audioSender = nil
        localVideoTrack = nil
        remoteVideoTrack = nil
        remoteVideoTrackID = nil
        pairingCode = nil
        isRunning = false
        isConnected = false
        isCameraMicEnabled = false
        isParentMicEnabled = false
        isTorchEnabled = false
        isRemoteCameraMicEnabled = false
        isScreenDimmed = false
        controlChannelReady = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        status = "Отключено"
    }

    private func createDirectPairingCode() async throws {
        guard role == .camera, isRunning else {
            throw LumiTransportError.invalidResponse("Сначала запустите детскую камеру.")
        }
        let code = PairingCode.generate(using: (0..<8).map { _ in UInt8.random(in: 0...255) })
        pairingCode = code
        let client = MeteredSignallingClient()
        client.onMessage = { [weak self] message in
            Task { @MainActor in await self?.handleDirectSignal(message) }
        }
        signalling = client
        status = "Подключаемся к серверу сигнализации…"
        do {
            try await client.connect(channel: "lumi-room-\(code)")
            status = "Код готов. Ожидаем родительский монитор."
            expiryTask?.cancel()
            expiryTask = Task { [weak self] in
                try? await Task.sleep(for: .seconds(300))
                guard let self, !self.isConnected else { return }
                await self.stop()
                self.status = "Срок действия кода истёк. Создайте новый."
            }
        } catch {
            client.close()
            signalling = nil
            pairingCode = nil
            throw error
        }
    }

    private func connectDirect(code rawCode: String) async throws {
        let code = PairingCode.normalize(rawCode)
        guard PairingCode.isValid(code) else {
            throw LumiTransportError.invalidResponse("Введите действующий 8-значный код.")
        }
        guard role == .parent, isRunning else {
            throw LumiTransportError.invalidResponse("Сначала запустите родительский монитор.")
        }
        pairingCode = code
        let client = MeteredSignallingClient()
        client.onMessage = { [weak self] message in
            Task { @MainActor in await self?.handleDirectSignal(message) }
        }
        signalling = client
        status = "Подключаемся к детской камере…"
        do {
            try await client.connect(channel: "lumi-room-\(code)")
            try await client.publish(["type": "parent-join", "session": code])
            status = "Запрос отправлен. Ожидаем видеопоток…"
        } catch {
            client.close()
            signalling = nil
            pairingCode = nil
            throw error
        }
    }

    private func sendDirectSignal(_ payload: [String: Any]) async throws {
        guard let signalling, let pairingCode else { throw LumiTransportError.stopped }
        var message = payload
        message["session"] = pairingCode
        try await signalling.publish(message)
    }

    private func handleDirectSignal(_ data: [String: Any]) async {
        guard let type = data["type"] as? String else { return }
        if type == "signalling-error" {
            status = data["message"] as? String ?? "Ошибка сигнализации."
            return
        }
        guard let pairingCode, (data["session"] as? String) == pairingCode else { return }
        do {
            switch type {
            case "parent-join":
                guard role == .camera, let peer else { return }
                let config = RTCDataChannelConfiguration()
                if let channel = peer.dataChannel(forLabel: "lumi-control", configuration: config) {
                    setControlChannel(channel)
                }
                let offer = try await makeOffer(peer)
                try await setLocal(offer, peer: peer)
                try await waitForICE(peer)
                try await sendDirectSignal([
                    "type": "offer",
                    "description": ["type": "offer", "sdp": peer.localDescription?.sdp ?? offer.sdp]
                ])
                status = "Предложение отправлено. Устанавливаем прямое соединение…"
            case "offer":
                guard role == .parent, let peer,
                      let offer = description(from: data["description"]) else { return }
                try await setRemote(offer, peer: peer)
                updateRemoteVideoTrack(from: peer)
                await drainDirectCandidates()
                let answer = try await makeAnswer(peer)
                try await setLocal(answer, peer: peer)
                try await waitForICE(peer)
                try await sendDirectSignal([
                    "type": "answer",
                    "description": ["type": "answer", "sdp": peer.localDescription?.sdp ?? answer.sdp]
                ])
                status = "Ответ отправлен. Подключаемся к детскому блоку…"
            case "answer":
                guard role == .camera, let peer,
                      let answer = description(from: data["description"]) else { return }
                try await setRemote(answer, peer: peer)
                await drainDirectCandidates()
                status = "Ответ получен. Устанавливаем прямое соединение…"
            case "ice-candidate":
                guard let candidateData = data["candidate"] as? [String: Any],
                      let sdp = candidateData["candidate"] as? String,
                      let line = candidateData["sdpMLineIndex"] as? NSNumber else { return }
                let candidate = RTCIceCandidate(sdp: sdp,
                                                sdpMLineIndex: line.int32Value,
                                                sdpMid: candidateData["sdpMid"] as? String)
                if let peer, peer.remoteDescription != nil {
                    peer.add(candidate) { _ in }
                } else {
                    pendingRemoteCandidates.append(candidate)
                }
            case "signalling-error":
                status = data["message"] as? String ?? "Ошибка сигнализации."
            default:
                break
            }
        } catch {
            status = "Ошибка сопряжения: \(error.localizedDescription)"
        }
    }

    private func drainDirectCandidates() async {
        guard let peer, peer.remoteDescription != nil else { return }
        let candidates = pendingRemoteCandidates
        pendingRemoteCandidates.removeAll()
        for candidate in candidates {
            await withCheckedContinuation { continuation in
                peer.add(candidate) { _ in continuation.resume() }
            }
        }
    }

    private func setControlChannel(_ channel: RTCDataChannel) {
        controlChannel = channel
        channel.delegate = self
        controlChannelReady = channel.readyState == .open
    }

    private func sendControl(_ payload: [String: Any]) -> Bool {
        guard let channel = controlChannel, channel.readyState == .open,
              let data = try? JSONSerialization.data(withJSONObject: payload) else {
            status = "Канал управления ещё не готов."
            return false
        }
        return channel.sendData(RTCDataBuffer(data: data, isBinary: false))
    }

    private func handleControlData(_ data: Data) {
        guard role == .camera,
              let message = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = message["type"] as? String else { return }
        switch type {
        case "flip": try? switchCamera()
        case "quality": setQuality(message["value"] as? String ?? "720p")
        case "mic": setCameraMicrophone(message["enabled"] as? Bool ?? false)
        case "torch": try? setTorch(message["enabled"] as? Bool ?? false)
        case "screen-dim": setScreenDimmed(message["enabled"] as? Bool ?? false)
        default: break
        }
    }

    private func configureAudioSession() throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .videoChat, options: [.defaultToSpeaker, .allowBluetooth])
        try session.setActive(true)
    }

    private func makeAudioTrack() -> RTCAudioTrack {
        let source = factory.audioSource(with: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil))
        let track = factory.audioTrack(with: source, trackId: "lumi-audio-\(UUID().uuidString)")
        track.isEnabled = false
        return track
    }

    private func makePeer() throws -> RTCPeerConnection {
        let config = RTCConfiguration()
        config.iceServers = []
        config.sdpSemantics = .unifiedPlan
        let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        guard let peer = factory.peerConnection(with: config, constraints: constraints, delegate: self) else {
            throw LumiTransportError.invalidResponse("Не удалось создать WebRTC-соединение.")
        }
        self.peer = peer
        return peer
    }

    private func startLocalCamera(peer: RTCPeerConnection) throws {
        guard let device = RTCCameraVideoCapturer.captureDevices().first(where: { $0.position == .back })
                ?? RTCCameraVideoCapturer.captureDevices().first else { throw LumiTransportError.noCamera }
        let source = factory.videoSource()
        let capturer = RTCCameraVideoCapturer(delegate: source)
        guard let format = RTCCameraVideoCapturer.supportedFormats(for: device).max(by: {
            let a = CMVideoFormatDescriptionGetDimensions($0.formatDescription)
            let b = CMVideoFormatDescriptionGetDimensions($1.formatDescription)
            return a.width * a.height < b.width * b.height
        }) else { throw LumiTransportError.noCamera }
        capturer.startCapture(with: device, format: format, fps: 24)
        let video = factory.videoTrack(with: source, trackId: "lumi-camera-video")
        videoSender = peer.add(video, streamIds: ["lumi-baby"])
        let audio = makeAudioTrack()
        audioSender = peer.add(audio, streamIds: ["lumi-baby"])
        cameraSource = source
        self.capturer = capturer
        activeCamera = device
        localVideoTrack = video
        audioTrack = audio
    }

    private func publishAndSubscribe(code: String, role: LumiRole) async throws {
        status = "Создаём медиасессию…"
        let session = try await request("/api/session", code: code, body: ["role": role.rawValue])
        guard let sessionId = session["sessionId"] as? String, !sessionId.isEmpty else {
            throw LumiTransportError.invalidResponse("Сервер не вернул идентификатор медиасессии.")
        }
        guard let peer else { throw LumiTransportError.stopped }
        let offer = try await makeOffer(peer)
        try await setLocal(offer, peer: peer)
        try await waitForICE(peer)
        var tracks: [[String: Any]] = []
        for transceiver in peer.transceivers {
            let mid = transceiver.mid
            let kind = transceiver.sender.track?.kind
            let name = role == .camera ? (kind == "video" ? "camera-video" : "camera-audio") : "parent-audio"
            tracks.append(["location": "local", "mid": mid, "trackName": name])
        }
        guard !tracks.isEmpty else { throw LumiTransportError.invalidResponse("Нет медиадорожек для публикации.") }
        let published = try await request("/api/publish", code: code, body: [
            "role": role.rawValue,
            "sessionDescription": ["type": "offer", "sdp": peer.localDescription?.sdp ?? offer.sdp],
            "tracks": tracks
        ])
        guard let answer = description(from: published["sessionDescription"]) else {
            throw LumiTransportError.invalidResponse("Cloudflare не вернул SDP-ответ публикации.")
        }
        try await setRemote(answer, peer: peer)
        updateRemoteVideoTrack(from: peer)

        status = "Публикуем медиа и ожидаем второе устройство…"
        for _ in 0..<60 {
            if manuallyStopped { throw LumiTransportError.stopped }
            do {
                let subscribed = try await request("/api/subscribe", code: code, body: ["role": role.rawValue])
                guard let sfuOffer = description(from: subscribed["sessionDescription"]) else {
                    throw LumiTransportError.invalidResponse("Cloudflare не вернул SDP-предложение подписки.")
                }
                try await setRemote(sfuOffer, peer: peer)
                updateRemoteVideoTrack(from: peer)
                let sfuAnswer = try await makeAnswer(peer)
                try await setLocal(sfuAnswer, peer: peer)
                try await waitForICE(peer)
                _ = try await request("/api/renegotiate", code: code, body: [
                    "role": role.rawValue,
                    "sessionDescription": ["type": "answer", "sdp": peer.localDescription?.sdp ?? sfuAnswer.sdp]
                ])
                status = "Медиа подключено. Ожидаем видеопоток…"
                return
            } catch {
                if error.localizedDescription.localizedCaseInsensitiveContains("not published yet") ||
                    error.localizedDescription.contains("409") {
                    try await Task.sleep(for: .seconds(1))
                    continue
                }
                throw error
            }
        }
        throw LumiTransportError.server("Второе устройство не опубликовало медиа за 60 секунд.")
    }

    private func request(_ path: String, code: String, body: [String: Any]) async throws -> [String: Any] {
        var request = URLRequest(url: workerURL.appendingPathComponent(path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))))
        request.httpMethod = "POST"
        request.timeoutInterval = 20
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        // The existing Worker intentionally accepts only the published PWA origin.
        // Native URLSession requests must send that same allow-listed Origin explicitly.
        request.setValue("https://rmasinev24.github.io", forHTTPHeaderField: "Origin")
        request.setValue(code, forHTTPHeaderField: "X-Lumi-Pair-Code")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw LumiTransportError.server("Нет ответа от сервера сопряжения.")
        }
        let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        guard (200..<300).contains(http.statusCode), json["error"] == nil else {
            throw LumiTransportError.server(json["error"] as? String ?? "Cloudflare HTTP \(http.statusCode)")
        }
        return json
    }

    private func description(from value: Any?) -> RTCSessionDescription? {
        guard let object = value as? [String: Any],
              let type = object["type"] as? String,
              let sdp = object["sdp"] as? String else { return nil }
        return RTCSessionDescription(type: type == "offer" ? .offer : .answer, sdp: sdp)
    }

    private func updateRemoteVideoTrack(from peer: RTCPeerConnection) {
        if let track = peer.transceivers.compactMap({ $0.receiver.track as? RTCVideoTrack }).first {
            remoteVideoTrack = track
            remoteVideoTrackID = String(ObjectIdentifier(track).hashValue)
        }
    }

    private func makeOffer(_ peer: RTCPeerConnection) async throws -> RTCSessionDescription {
        try await withCheckedThrowingContinuation { continuation in
            peer.offer(for: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)) { sdp, error in
                if let error { continuation.resume(throwing: error) }
                else if let sdp { continuation.resume(returning: sdp) }
                else { continuation.resume(throwing: LumiTransportError.invalidResponse("Не удалось создать SDP offer.")) }
            }
        }
    }

    private func makeAnswer(_ peer: RTCPeerConnection) async throws -> RTCSessionDescription {
        try await withCheckedThrowingContinuation { continuation in
            peer.answer(for: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)) { sdp, error in
                if let error { continuation.resume(throwing: error) }
                else if let sdp { continuation.resume(returning: sdp) }
                else { continuation.resume(throwing: LumiTransportError.invalidResponse("Не удалось создать SDP answer.")) }
            }
        }
    }

    private func setLocal(_ description: RTCSessionDescription, peer: RTCPeerConnection) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            peer.setLocalDescription(description) { error in
                if let error { continuation.resume(throwing: error) }
                else { continuation.resume() }
            }
        }
    }

    private func setRemote(_ description: RTCSessionDescription, peer: RTCPeerConnection) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            peer.setRemoteDescription(description) { error in
                if let error { continuation.resume(throwing: error) }
                else { continuation.resume() }
            }
        }
    }

    private func waitForICE(_ peer: RTCPeerConnection) async throws {
        for _ in 0..<200 {
            if peer.iceGatheringState == .complete { return }
            if manuallyStopped { throw LumiTransportError.stopped }
            try await Task.sleep(for: .milliseconds(100))
        }
        throw LumiTransportError.server("Истекло время сбора ICE-кандидатов.")
    }
}

extension LumiCloudflareTransport: RTCDataChannelDelegate {
    nonisolated func dataChannelDidChangeState(_ dataChannel: RTCDataChannel) {
        Task { @MainActor in
            self.controlChannelReady = dataChannel.readyState == .open
        }
    }

    nonisolated func dataChannel(_ dataChannel: RTCDataChannel, didReceiveMessageWith buffer: RTCDataBuffer) {
        let data = buffer.data
        Task { @MainActor in self.handleControlData(data) }
    }
}

extension LumiCloudflareTransport: RTCPeerConnectionDelegate {
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {
        if let track = stream.videoTracks.first {
            Task { @MainActor in
                self.remoteVideoTrack = track
                self.remoteVideoTrackID = String(ObjectIdentifier(track).hashValue)
            }
        }
    }
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    nonisolated func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        Task { @MainActor in
            self.isConnected = newState == .connected || newState == .completed
            if self.isConnected { self.status = "Соединение установлено" }
            else if newState == .failed { self.status = "Ошибка ICE-соединения" }
        }
    }
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        Task { @MainActor in
            guard let signalling = self.signalling, let session = self.pairingCode else { return }
            let payload: [String: Any] = [
                "type": "ice-candidate",
                "session": session,
                "candidate": [
                    "candidate": candidate.sdp,
                    "sdpMid": candidate.sdpMid ?? "",
                    "sdpMLineIndex": candidate.sdpMLineIndex
                ]
            ]
            try? await signalling.publish(payload)
        }
    }
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {
        Task { @MainActor in self.setControlChannel(dataChannel) }
    }
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didStartReceivingOn transceiver: RTCRtpTransceiver) {}
    nonisolated func peerConnection(_ peerConnection: RTCPeerConnection, didAdd rtpReceiver: RTCRtpReceiver, streams: [RTCMediaStream]) {
        if let track = rtpReceiver.track as? RTCVideoTrack {
            Task { @MainActor in self.remoteVideoTrack = track }
        }
    }
}
