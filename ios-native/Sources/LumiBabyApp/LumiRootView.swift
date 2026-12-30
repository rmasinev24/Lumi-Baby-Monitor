import SwiftUI
import WebRTC
import LumiBabyCore

private enum LumiTab: String, CaseIterable {
    case monitor = "Монитор"
    case events = "События"
    case settings = "Настройки"
    var symbol: String {
        switch self {
        case .monitor: "video.fill"
        case .events: "waveform.path"
        case .settings: "slider.horizontal.3"
        }
    }
}

struct LumiRootView: View {
    @StateObject private var transport = LumiCloudflareTransport()
    @StateObject private var pipManager = LumiPiPManager()
    @State private var selectedTab: LumiTab = .monitor
    @State private var role: LumiRole = .parent
    @State private var connectionMode: LumiConnectionMode = .direct
    @State private var remoteTorch = false
    @State private var remoteScreenDimmed = false
    @State private var code = ""
    @State private var quality = "720p"
    @State private var errorMessage: String?
    @State private var busy = false
    @State private var showPairSheet = false
    @State private var events: [String] = []
    @State private var nightVision = false

    private let background = Color(red: 0.035, green: 0.04, blue: 0.075)

    var body: some View {
        ZStack {
            background.ignoresSafeArea()
            RadialGradient(colors: [Color.indigo.opacity(0.28), .clear],
                           center: .topTrailing, startRadius: 8, endRadius: 420)
                .ignoresSafeArea()
            Group {
                switch selectedTab {
                case .monitor: monitorScreen
                case .events: eventsScreen
                case .settings: settingsScreen
                }
            }
            if transport.isScreenDimmed {
                Color.black.ignoresSafeArea()
                    .overlay {
                        Text("Коснитесь экрана, чтобы включить")
                            .font(.system(size: 11, weight: .medium))
                            .foregroundStyle(.white.opacity(0.25))
                    }
                    .contentShape(Rectangle())
                    .onTapGesture { transport.setScreenDimmed(false) }
                    .transition(.opacity)
            }
        }
        .safeAreaInset(edge: .bottom) { tabBar }
        .sheet(isPresented: $showPairSheet) { pairingSheet.presentationDetents([.medium, .large]) }
        .alert("Не удалось выполнить действие", isPresented: Binding(
            get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } }
        )) {
            Button("Понятно", role: .cancel) { errorMessage = nil }
        } message: { Text(errorMessage ?? "") }
        .onChange(of: transport.remoteVideoTrackID) { _, _ in
            pipManager.attach(transport.remoteVideoTrack)
        }
        .onChange(of: transport.status) { _, value in
            events.insert("\(Date.now.formatted(date: .omitted, time: .shortened)) · \(value)", at: 0)
            events = Array(events.prefix(40))
        }
    }

    private var monitorScreen: some View {
        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 20) {
                header
                rolePicker
                connectionPicker
                videoPanel
                if transport.isRunning {
                    activeControls
                    Button(role == .camera ? "Остановить камеру" : "Отключить монитор",
                           systemImage: "stop.fill", role: .destructive) {
                        Task { await transport.stop() }
                    }
                    .buttonStyle(.bordered).tint(.red).frame(maxWidth: .infinity)
                } else {
                    Button {
                        runStart()
                    } label: {
                        Label(role == .camera ? "Запустить детскую камеру" : "Запустить родительский монитор",
                              systemImage: "power")
                            .font(.system(size: 15, weight: .semibold))
                            .frame(maxWidth: .infinity).padding(.vertical, 16)
                    }
                    .buttonStyle(.borderedProminent).tint(.indigo).disabled(busy)
                }
                statusCard
                if transport.isRunning {
                    Button {
                        showPairSheet = true
                    } label: {
                        Label(role == .camera ? "Код подключения" : "Подключить детскую камеру",
                              systemImage: "link")
                            .frame(maxWidth: .infinity).padding(.vertical, 13)
                    }
                    .buttonStyle(.bordered)
                }
                Text(connectionMode == .direct
                    ? "Direct: оба устройства должны быть в одной Wi‑Fi сети. В PWA выберите Direct."
                    : "Cloudflare: работает через интернет. Выберите такой же режим в PWA.")
                    
                    .font(.system(size: 11)).foregroundStyle(.white.opacity(0.45))
                    .padding(.horizontal, 4)
            }
            .padding(.horizontal, 20).padding(.top, 18).padding(.bottom, 28)
        }
    }

    private var header: some View {
        HStack {
            VStack(alignment: .leading, spacing: 4) {
                Text("Lumi Baby").font(.system(size: 30, weight: .bold, design: .rounded))
                Text("Ваш маленький мир под присмотром")
                    .font(.system(size: 12)).foregroundStyle(.white.opacity(0.55))
            }
            Spacer()
            Image(systemName: "moon.zzz.fill").font(.system(size: 18))
                .frame(width: 46, height: 46).background(.ultraThinMaterial, in: Circle())
        }
    }

    private var rolePicker: some View {
        Picker("Роль устройства", selection: $role) {
            Text("Родитель").tag(LumiRole.parent)
            Text("Детская камера").tag(LumiRole.camera)
        }
        .pickerStyle(.segmented)
        .disabled(transport.isRunning || busy)
    }

    private var connectionPicker: some View {
        Picker("Способ подключения", selection: $connectionMode) {
            Text("Direct · Wi‑Fi").tag(LumiConnectionMode.direct)
            Text("Cloudflare · Интернет").tag(LumiConnectionMode.cloudflare)
        }
        .pickerStyle(.segmented)
        .disabled(transport.isRunning || busy)
    }

    private var videoPanel: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label(role == .camera ? "Предпросмотр камеры" : "Видео с детской камеры",
                      systemImage: "video.fill").font(.system(size: 14, weight: .semibold))
                Spacer()
                HStack(spacing: 6) {
                    Circle().fill(transport.isConnected ? .green : .orange).frame(width: 6, height: 6)
                    Text(transport.isConnected ? "LIVE" : "ОЖИДАНИЕ")
                        .font(.system(size: 9, weight: .bold)).tracking(0.8)
                }.foregroundStyle(.white.opacity(0.75))
            }
            ZStack {
                RoundedRectangle(cornerRadius: 24).fill(Color(red: 0.10, green: 0.11, blue: 0.17))
                if role == .camera, let track = transport.localVideoTrack {
                    LumiVideoView(track: track)
                        .saturation(nightVision ? 0.15 : 1)
                        .brightness(nightVision ? 0.18 : 0)
                        .contrast(nightVision ? 1.35 : 1)
                        .clipShape(RoundedRectangle(cornerRadius: 22))
                } else if role == .parent, let track = transport.remoteVideoTrack {
                    LumiVideoView(track: track).clipShape(RoundedRectangle(cornerRadius: 22))
                } else {
                    VStack(spacing: 12) {
                        Image(systemName: "moon.zzz").font(.system(size: 38, weight: .light))
                            .foregroundStyle(.white.opacity(0.7))
                        Text(role == .camera ? "Камера готова к запуску" : "Ожидаем подключения")
                            .font(.system(size: 15, weight: .semibold))
                        Text(role == .camera ? "Изображение появится после запуска камеры" :
                             "Введите код с устройства рядом с малышом")
                            .font(.system(size: 11)).foregroundStyle(.white.opacity(0.5))
                            .multilineTextAlignment(.center)
                    }.padding(24)
                }
            }
            .aspectRatio(16/9, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 26))
            .overlay {
                ZStack(alignment: .topLeading) {
                    RoundedRectangle(cornerRadius: 26).stroke(.white.opacity(0.08))
                    if role == .parent {
                        LumiPiPHostView(displayLayer: pipManager.displayLayer)
                            .frame(width: 320, height: 180)
                            .opacity(0.001)
                            .allowsHitTesting(false)
                    }
                }
            }
        }
        .padding(14).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 30))
    }

    private var activeControls: some View {
        VStack(alignment: .leading, spacing: 12) {
            if role == .camera {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                    control("Микрофон", symbol: "mic.fill", active: transport.isCameraMicEnabled) {
                        transport.setCameraMicrophone(!transport.isCameraMicEnabled)
                    }
                    control("Камера", symbol: "arrow.triangle.2.circlepath.camera", active: true) {
                        perform { try transport.switchCamera() }
                    }
                    control("Фонарик", symbol: "flashlight.on.fill", active: transport.isTorchEnabled) {
                        perform { try transport.setTorch(!transport.isTorchEnabled) }
                    }
                    control("Ночное видение", symbol: "moon.stars.fill", active: nightVision) {
                        nightVision.toggle()
                    }
                    control("Затемнить экран", symbol: "moon.fill", active: transport.isScreenDimmed) {
                        transport.setScreenDimmed(true)
                    }
                }
            } else {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                    control("Разговор", symbol: "mic.fill", active: transport.isParentMicEnabled) {
                        transport.setParentMicrophone(!transport.isParentMicEnabled)
                    }
                    control("PiP", symbol: "pip", active: pipManager.isActive) {
                        pipManager.start()
                    }.disabled(!pipManager.isPossible)
                    if connectionMode == .direct && transport.controlChannelReady {
                        control("Микрофон камеры", symbol: "mic.badge.plus", active: transport.isRemoteCameraMicEnabled) {
                            transport.toggleRemoteCameraMic()
                        }
                        control("Сменить камеру", symbol: "camera.rotate", active: true) {
                            transport.remoteSwitchCamera()
                        }
                        control("Фонарик", symbol: "flashlight.on.fill", active: remoteTorch) {
                            remoteTorch.toggle()
                            transport.remoteSetTorch(remoteTorch)
                        }
                        control("Затемнить", symbol: "moon.fill", active: remoteScreenDimmed) {
                            remoteScreenDimmed.toggle()
                            transport.remoteSetScreenDimmed(remoteScreenDimmed)
                        }
                    }
                }
            }
            if role == .camera || (role == .parent && connectionMode == .direct && transport.controlChannelReady) {
                Picker("Качество видео", selection: $quality) {
                    Text("480p").tag("480p")
                    Text("720p").tag("720p")
                    Text("1080p").tag("1080p")
                }.pickerStyle(.segmented).onChange(of: quality) { _, value in
                    if role == .camera { transport.setQuality(value) }
                    else { transport.remoteSetQuality(value) }
                }
            }
        }
    }

    private func control(_ title: String, symbol: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 8) {
                Image(systemName: symbol).font(.system(size: 18, weight: .semibold))
                Text(title).font(.system(size: 10, weight: .medium))
            }
            .foregroundStyle(active ? .white : .white.opacity(0.5))
            .frame(maxWidth: .infinity).padding(.vertical, 14)
            .background(active ? Color.white.opacity(0.13) : Color.white.opacity(0.05),
                        in: RoundedRectangle(cornerRadius: 18))
        }.buttonStyle(.plain)
    }

    private var statusCard: some View {
        HStack(spacing: 12) {
            Image(systemName: transport.isConnected ? "wifi" : "wifi.slash")
                .font(.system(size: 18)).foregroundStyle(transport.isConnected ? .green : .orange)
                .frame(width: 40, height: 40).background(.white.opacity(0.07), in: Circle())
            VStack(alignment: .leading, spacing: 3) {
                Text(transport.status).font(.system(size: 13, weight: .semibold))
                Text("Cloudflare Realtime · защищённый WebRTC")
                    .font(.system(size: 10)).foregroundStyle(.white.opacity(0.48))
            }
            Spacer()
        }.padding(15).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 20))
    }

    private var pairingSheet: some View {
        VStack(alignment: .leading, spacing: 18) {
            Capsule().fill(.white.opacity(0.2)).frame(width: 36, height: 5).frame(maxWidth: .infinity)
            Text(role == .parent ? "Подключение камеры" : "Код сопряжения")
                .font(.system(size: 23, weight: .bold, design: .rounded))
            Text(role == .parent
                 ? "Введите временный код с детской камеры PWA или другого Lumi Baby."
                 : "Покажите этот код родительскому монитору. Код действует пять минут.")
                .font(.system(size: 13)).foregroundStyle(.white.opacity(0.6))
            if role == .parent {
                TextField("8-значный код", text: $code)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    .font(.system(size: 22, weight: .bold, design: .monospaced))
                    .padding(16).background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 16))
                    .onChange(of: code) { _, value in
                        code = String(PairingCode.normalize(value).filter { $0.isLetter || $0.isNumber }.prefix(8))
                    }
                Button {
                    Task {
                        busy = true
                        do {
                            try await transport.connect(code: code, mode: connectionMode)
                            showPairSheet = false
                        } catch { errorMessage = error.localizedDescription }
                        busy = false
                    }
                } label: {
                    if busy { ProgressView().frame(maxWidth: .infinity).padding(.vertical, 12) }
                    else { Text("Подключиться").frame(maxWidth: .infinity).padding(.vertical, 12) }
                }
                .buttonStyle(.borderedProminent).tint(.indigo).disabled(busy || !PairingCode.isValid(code))
            } else {
                Text(transport.pairingCode ?? "Нажмите «Создать код»")
                    .font(.system(size: 27, weight: .bold, design: .monospaced))
                    .tracking(5).frame(maxWidth: .infinity).padding(18)
                    .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 16))
                Button {
                    Task {
                        busy = true
                        do { try await transport.createPairingCode(mode: connectionMode) }
                        catch { errorMessage = error.localizedDescription }
                        busy = false
                    }
                } label: {
                    Label("Создать код подключения", systemImage: "qrcode")
                        .frame(maxWidth: .infinity).padding(.vertical, 12)
                }
                .buttonStyle(.borderedProminent).tint(.indigo).disabled(busy || transport.pairingCode != nil)
                if transport.pairingCode != nil {
                    ShareLink(item: transport.pairingCode ?? "") {
                        Label("Поделиться кодом", systemImage: "square.and.arrow.up")
                            .frame(maxWidth: .infinity).padding(.vertical, 10)
                    }.buttonStyle(.bordered)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(24).padding(.top, 12)
        .background(background.ignoresSafeArea())
    }

    private var eventsScreen: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("События").font(.system(size: 30, weight: .bold, design: .rounded))
                if events.isEmpty {
                    ContentUnavailableView("Пока нет событий", systemImage: "waveform.path",
                                           description: Text("Здесь будет история подключений и состояния камеры."))
                } else {
                    ForEach(Array(events.enumerated()), id: \.offset) { item in
                        let event = item.element
                        Label(event, systemImage: "circle.fill")
                            .font(.system(size: 12)).padding(14)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16))
                    }
                }
            }.padding(22).padding(.top, 18)
        }
    }

    private var settingsScreen: some View {
        Form {
            Section("Приложение") {
                LabeledContent("Название", value: "Lumi Baby")
                LabeledContent("Версия", value: "1.0.0")
                LabeledContent("Минимальная iOS", value: "17.0")
            }
            Section("Подключение") {
                LabeledContent("Транспорт", value: connectionMode.title)
                LabeledContent("Код сопряжения", value: "8 символов · 5 минут")
                Text(connectionMode == .direct
                    ? "Для прямого подключения оба устройства должны быть в одной Wi‑Fi сети. В PWA выберите Direct."
                    : "Для подключения через интернет выберите Cloudflare в PWA на втором устройстве.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section("Приватность и безопасность") {
                Text("Камера и микрофон включаются только после вашего действия. Микрофоны по умолчанию выключены. Код сопряжения временный.")
                    .font(.footnote).foregroundStyle(.secondary)
                Text("Lumi Baby — дополнительное средство наблюдения, а не замена присмотру взрослого.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .scrollContentBackground(.hidden).background(background)
    }

    private var tabBar: some View {
        HStack(spacing: 8) {
            ForEach(LumiTab.allCases, id: \.self) { tab in
                Button {
                    withAnimation(.snappy(duration: 0.25)) { selectedTab = tab }
                } label: {
                    VStack(spacing: 5) {
                        Image(systemName: tab.symbol).font(.system(size: 18, weight: .semibold))
                        Text(tab.rawValue).font(.system(size: 10, weight: .medium))
                    }
                    .foregroundStyle(selectedTab == tab ? .white : .white.opacity(0.48))
                    .frame(maxWidth: .infinity).padding(.vertical, 11)
                }.buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12).padding(.top, 8).background(.ultraThinMaterial)
    }

    private func runStart() {
        busy = true
        Task {
            do { try await transport.start(role: role); showPairSheet = true }
            catch { errorMessage = error.localizedDescription }
            busy = false
        }
    }

    private func perform(_ action: () throws -> Void) {
        do { try action() } catch { errorMessage = error.localizedDescription }
    }
}
