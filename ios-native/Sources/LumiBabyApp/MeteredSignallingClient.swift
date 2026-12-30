import Foundation

@MainActor
final class MeteredSignallingClient {
    enum SignallingError: LocalizedError {
        case connectionClosed
        case server(String)
        case invalidFrame

        var errorDescription: String? {
            switch self {
            case .connectionClosed: "Соединение с сервером сигнализации закрыто."
            case .server(let message): message
            case .invalidFrame: "Сервер сигнализации вернул некорректный ответ."
            }
        }
    }

    private let apiKey = "pk_live_8999cda1c4c10575b713f8ca4b1902079f661445"
    private var socket: URLSessionWebSocketTask?
    private var receiveTask: Task<Void, Never>?
    private var welcomeContinuation: CheckedContinuation<Void, Error>?
    private var didWelcome = false
    private var pending: [String: CheckedContinuation<Void, Error>] = [:]
    private var channel: String?
    var onMessage: (([String: Any]) -> Void)?

    func connect(channel: String) async throws {
        self.channel = channel
        didWelcome = false
        var components = URLComponents(string: "wss://rms.metered.ca/v1")!
        components.queryItems = [URLQueryItem(name: "key", value: apiKey)]
        let task = URLSession.shared.webSocketTask(with: components.url!)
        socket = task
        task.resume()

        receiveTask = Task { [weak self] in
            await self?.receiveLoop()
        }

        try await withCheckedThrowingContinuation { continuation in
            if didWelcome { continuation.resume() }
            else { welcomeContinuation = continuation }
        }

        try await request([
            "type": "subscribe",
            "channel": channel
        ])
    }

    func publish(_ data: [String: Any]) async throws {
        guard let channel else { throw SignallingError.connectionClosed }
        try await request([
            "type": "publish",
            "channel": channel,
            "data": data
        ])
    }

    func close() {
        receiveTask?.cancel()
        receiveTask = nil
        socket?.cancel(with: .normalClosure, reason: nil)
        socket = nil
        welcomeContinuation?.resume(throwing: SignallingError.connectionClosed)
        welcomeContinuation = nil
        for continuation in pending.values {
            continuation.resume(throwing: SignallingError.connectionClosed)
        }
        pending.removeAll()
        channel = nil
    }

    private func request(_ body: [String: Any]) async throws {
        guard let socket else { throw SignallingError.connectionClosed }
        let requestID = UUID().uuidString
        var payload = body
        payload["requestId"] = requestID
        let data = try JSONSerialization.data(withJSONObject: payload)
        guard let text = String(data: data, encoding: .utf8) else { throw SignallingError.invalidFrame }

        try await withCheckedThrowingContinuation { continuation in
            pending[requestID] = continuation
            Task { @MainActor in
                do {
                    try await socket.send(.string(text))
                } catch {
                    self.pending.removeValue(forKey: requestID)?.resume(throwing: error)
                }
            }
        }
    }

    private func receiveLoop() async {
        guard let socket else { return }
        do {
            while !Task.isCancelled {
                let frame = try await socket.receive()
                let data: Data
                switch frame {
                case .string(let text): data = Data(text.utf8)
                case .data(let value): data = value
                @unknown default: continue
                }
                guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                      let type = object["type"] as? String else { continue }

                switch type {
                case "welcome":
                    didWelcome = true
                    welcomeContinuation?.resume()
                    welcomeContinuation = nil
                case "ack":
                    if let id = object["requestId"] as? String {
                        pending.removeValue(forKey: id)?.resume()
                    }
                case "error":
                    let message = object["message"] as? String ?? object["code"] as? String ?? "Ошибка сигнализации."
                    if let id = object["requestId"] as? String {
                        pending.removeValue(forKey: id)?.resume(throwing: SignallingError.server(message))
                    } else {
                        onMessage?(["type": "signalling-error", "message": message])
                    }
                case "message":
                    if let messageChannel = object["channel"] as? String,
                       messageChannel == channel,
                       let data = object["data"] as? [String: Any] {
                        onMessage?(data)
                    }
                case "presence":
                    onMessage?(object)
                case "going_away":
                    onMessage?(object)
                default:
                    break
                }
            }
        } catch {
            welcomeContinuation?.resume(throwing: error)
            welcomeContinuation = nil
            for continuation in pending.values { continuation.resume(throwing: error) }
            pending.removeAll()
            onMessage?(["type": "signalling-error", "message": error.localizedDescription])
        }
    }
}
