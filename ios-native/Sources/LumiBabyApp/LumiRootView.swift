import SwiftUI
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

private enum DeviceRole: String, CaseIterable {
    case parent = "Родитель"
    case camera = "Детская камера"
}

struct LumiRootView: View {
    @State private var selectedTab: LumiTab = .monitor
    @State private var role: DeviceRole = .parent
    @State private var pairingCode = ""
    @State private var isMuted = false
    @State private var talkEnabled = false
    @State private var nightVision = false
    @State private var showingPairing = false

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
        }
        .safeAreaInset(edge: .bottom) {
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
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12).padding(.top, 8)
            .background(.ultraThinMaterial)
        }
        .sheet(isPresented: $showingPairing) { pairingSheet.presentationDetents([.medium]) }
    }

    private var monitorScreen: some View {
        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 22) {
                header
                Picker("Роль устройства", selection: $role) {
                    ForEach(DeviceRole.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)

                videoPanel

                if role == .parent {
                    HStack(spacing: 12) {
                        controlButton("Звук", symbol: isMuted ? "speaker.slash.fill" : "speaker.wave.2.fill",
                                      active: !isMuted) { isMuted.toggle() }
                        controlButton("Разговор", symbol: "mic.fill", active: talkEnabled) {
                            talkEnabled.toggle()
                        }
                        controlButton("Ночное видение", symbol: "moon.stars.fill", active: nightVision) {
                            nightVision.toggle()
                        }
                    }
                    Button { showingPairing = true } label: {
                        Label("Подключить детскую камеру", systemImage: "link")
                            .font(.system(size: 15, weight: .semibold))
                            .frame(maxWidth: .infinity).padding(.vertical, 17)
                    }
                    .buttonStyle(.borderedProminent)
                } else {
                    Button { showingPairing = true } label: {
                        Label("Создать код подключения", systemImage: "qrcode")
                            .font(.system(size: 15, weight: .semibold))
                            .frame(maxWidth: .infinity).padding(.vertical, 17)
                    }
                    .buttonStyle(.borderedProminent)
                }

                statusCard
            }
            .padding(.horizontal, 20).padding(.top, 18).padding(.bottom, 28)
        }
    }

    private var header: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 4) {
                Text("Lumi Baby").font(.system(size: 30, weight: .bold, design: .rounded))
                Text("Ваш маленький мир под присмотром")
                    .font(.system(size: 12)).foregroundStyle(.white.opacity(0.55))
            }
            Spacer()
            Image(systemName: "moon.zzz.fill")
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(.white)
                .frame(width: 46, height: 46)
                .background(.ultraThinMaterial, in: Circle())
        }
    }

    private var videoPanel: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label(role == .parent ? "Детская камера" : "Предпросмотр камеры",
                      systemImage: "video.fill")
                    .font(.system(size: 14, weight: .semibold))
                Spacer()
                HStack(spacing: 6) {
                    Circle().fill(Color.orange).frame(width: 6, height: 6)
                    Text("НЕ ПОДКЛЮЧЕНО").font(.system(size: 9, weight: .bold))
                        .tracking(0.8)
                }.foregroundStyle(.white.opacity(0.7))
            }

            ZStack {
                RoundedRectangle(cornerRadius: 26).fill(Color(red: 0.10, green: 0.11, blue: 0.17))
                LinearGradient(colors: [.indigo.opacity(0.18), .clear],
                               startPoint: .topLeading, endPoint: .bottomTrailing)
                    .clipShape(RoundedRectangle(cornerRadius: 26))
                VStack(spacing: 12) {
                    Image(systemName: "moon.zzz")
                        .font(.system(size: 38, weight: .light))
                        .foregroundStyle(.white.opacity(0.7))
                    Text(role == .parent ? "Ожидаем подключения" : "Камера готова к запуску")
                        .font(.system(size: 15, weight: .semibold))
                    Text(role == .parent
                         ? "Введите код с устройства рядом с малышом"
                         : "Разрешите доступ к камере и микрофону")
                        .font(.system(size: 11)).foregroundStyle(.white.opacity(0.5))
                        .multilineTextAlignment(.center)
                }
                .padding(24)
            }
            .aspectRatio(16/9, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 26))
            .overlay(RoundedRectangle(cornerRadius: 26).stroke(.white.opacity(0.08)))
        }
        .padding(14)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 30))
    }

    private func controlButton(_ title: String, symbol: String, active: Bool,
                               action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 9) {
                Image(systemName: symbol).font(.system(size: 18, weight: .semibold))
                Text(title).font(.system(size: 10, weight: .medium))
            }
            .foregroundStyle(active ? .white : .white.opacity(0.5))
            .frame(maxWidth: .infinity).padding(.vertical, 16)
            .background(active ? Color.white.opacity(0.13) : Color.white.opacity(0.05),
                        in: RoundedRectangle(cornerRadius: 20))
        }
        .buttonStyle(.plain)
    }

    private var statusCard: some View {
        HStack(spacing: 12) {
            Image(systemName: "wifi.slash").font(.system(size: 18))
                .foregroundStyle(.orange).frame(width: 40, height: 40)
                .background(.white.opacity(0.07), in: Circle())
            VStack(alignment: .leading, spacing: 3) {
                Text("Ожидание соединения").font(.system(size: 13, weight: .semibold))
                Text("Видео и аудио появятся после сопряжения устройств")
                    .font(.system(size: 10)).foregroundStyle(.white.opacity(0.48))
            }
            Spacer()
        }
        .padding(15).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 20))
    }

    private var pairingSheet: some View {
        VStack(alignment: .leading, spacing: 18) {
            Capsule().fill(.white.opacity(0.2)).frame(width: 36, height: 5).frame(maxWidth: .infinity)
            Text(role == .parent ? "Подключение камеры" : "Код сопряжения")
                .font(.system(size: 23, weight: .bold, design: .rounded))
            Text(role == .parent
                 ? "Введите временный код, показанный на детской камере."
                 : "После запуска трансляции код появится здесь.")
                .font(.system(size: 13)).foregroundStyle(.white.opacity(0.6))
            if role == .parent {
                TextField("8-значный код", text: $pairingCode)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    .font(.system(size: 22, weight: .bold, design: .monospaced))
                    .padding(16).background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 16))
            } else {
                Text("ABCDEFG2").font(.system(size: 27, weight: .bold, design: .monospaced))
                    .tracking(5).frame(maxWidth: .infinity).padding(18)
                    .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 16))
            }
            Button(role == .parent ? "Продолжить" : "Запустить камеру") {
                showingPairing = false
            }
            .buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
            Spacer(minLength: 0)
        }
        .padding(24).padding(.top, 12)
        .background(background.ignoresSafeArea())
    }

    private var eventsScreen: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("События").font(.system(size: 30, weight: .bold, design: .rounded))
            Text("Здесь будет история активности камеры.")
                .font(.system(size: 13)).foregroundStyle(.white.opacity(0.55))
            ContentUnavailableView("Пока нет событий",
                                   systemImage: "waveform.path",
                                   description: Text("События появятся после подключения камеры."))
            Spacer()
        }.padding(22).padding(.top, 18)
    }

    private var settingsScreen: some View {
        Form {
            Section("Устройство") {
                LabeledContent("Приложение", value: "Lumi Baby")
                LabeledContent("Версия PWA", value: "1.0.36")
                LabeledContent("Нативная версия", value: "Разработка")
            }
            Section("Видео и звук") {
                Toggle("Ночное видение", isOn: $nightVision)
                Toggle("Микрофон родителя", isOn: $talkEnabled)
            }
            Section {
                Text("Lumi Baby — дополнительное средство наблюдения, а не замена присмотру взрослого.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .scrollContentBackground(.hidden)
        .background(background)
    }
}
