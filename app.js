(() => {
  "use strict";
  const $ = id => document.getElementById(id);

  // После запуска backend укажите здесь его HTTPS-адрес.
  // Пример: https://baby-signal.example.com
  const SIGNALING_SERVER_URL = window.LUMI_SIGNALING_URL || "https://YOUR-SIGNALING-SERVER.example";

  const state = {
    mode: "parent", socket: null, pc: null, localStream: null,
    remoteStream: null, roomCode: "", role: "", connected: false,
    muted: false, night: false, talkStream: null, talkSender: null,
    pendingCandidates: [], soundCtx: null, soundAnalyser: null,
    soundRAF: null, motionTimer: null, elapsedTimer: null,
    startedAt: null, callTimer: null, cameraStarting: false
  };

  const toast = message => {
    const el = $("toast");
    if (!el) return;
    el.textContent = message;
    el.classList.add("show");
    clearTimeout(toast.timer);
    toast.timer = setTimeout(() => el.classList.remove("show"), 3000);
  };

  function logEvent(message) {
    const list = $("eventsList");
    if (!list) return;
    list.querySelector(".empty-event")?.remove();
    const item = document.createElement("div");
    item.className = "event-item";
    const dot = document.createElement("i");
    dot.className = "event-dot";
    const body = document.createElement("div");
    body.textContent = message;
    const time = document.createElement("small");
    time.textContent = new Date().toLocaleTimeString("ru-RU", {hour:"2-digit", minute:"2-digit"});
    body.appendChild(time);
    item.append(dot, body);
    list.prepend(item);
    while (list.children.length > 8) list.lastChild.remove();
  }

  function setStatus(id, message, online = false) {
    const el = $(id);
    if (!el) return;
    el.innerHTML = "<i></i>" + message;
    el.classList.toggle("online", online);
  }

  function setMode(mode) {
    state.mode = mode;
    document.querySelectorAll(".mode-tab").forEach(button =>
      button.classList.toggle("active", button.dataset.mode === mode)
    );
    $("parentPanel").classList.toggle("active", mode === "parent");
    $("cameraPanel").classList.toggle("active", mode === "camera");
  }

  document.querySelectorAll(".mode-tab").forEach(button =>
    button.addEventListener("click", () => setMode(button.dataset.mode))
  );

  $("themeBtn").onclick = () => {
    document.body.classList.toggle("dark");
    $("themeBtn").textContent = document.body.classList.contains("dark") ? "☾" : "☼";
  };
  $("nightBtn").onclick = () => {
    state.night = !state.night;
    document.body.classList.toggle("dark", state.night);
    $("nightBtn").classList.toggle("active", state.night);
    $("nightBtn").querySelector("small").textContent = state.night ? "Включён" : "Мягкий экран";
  };
  $("soundBtn").onclick = () => {
    state.muted = !state.muted;
    $("remoteVideo").muted = state.muted;
    $("soundBtn").classList.toggle("active", !state.muted);
    $("soundBtn").querySelector("small").textContent = state.muted ? "Выключен" : "Включён";
  };
  $("fullscreenBtn").onclick = () => {
    const video = $("remoteVideo");
    if (video.requestFullscreen) video.requestFullscreen();
    else if (video.webkitEnterFullscreen) video.webkitEnterFullscreen();
  };
  $("clearEventsBtn").onclick = () => {
    $("eventsList").innerHTML = '<div class="empty-event">История очищена.</div>';
  };
  $("startCameraBtn").onclick = startCamera;
  $("stopCameraBtn").onclick = stopCamera;
  $("connectBtn").onclick = connectToCamera;
  $("talkBtn").onclick = toggleTalk;
  $("copyCodeBtn").onclick = async () => {
    try {
      await navigator.clipboard.writeText(state.roomCode);
      toast("Код скопирован");
    } catch {
      $("myPeerId").focus?.();
      toast("Не удалось скопировать код");
    }
  };
  $("showQrBtn").onclick = showQr;
  $("closeQrBtn").onclick = () => $("qrModal").classList.add("hidden");
  $("qrModal").addEventListener("click", event => {
    if (event.target === $("qrModal")) $("qrModal").classList.add("hidden");
  });

  function signalingUrl() {
    if (!SIGNALING_SERVER_URL || SIGNALING_SERVER_URL.includes("YOUR-SIGNALING-SERVER")) {
      throw new Error("Сначала укажите HTTPS-адрес сигнализационного сервера в app.js");
    }
    return SIGNALING_SERVER_URL.replace(/\/+$/, "");
  }

  async function fetchIceServers() {
    try {
      const response = await fetch(signalingUrl() + "/config", {cache:"no-store"});
      if (!response.ok) throw new Error("Config HTTP " + response.status);
      const config = await response.json();
      if (Array.isArray(config.iceServers) && config.iceServers.length) return config.iceServers;
    } catch (error) {
      console.warn("Не удалось получить ICE config, используем STUN:", error);
    }
    return [{urls:"stun:stun.l.google.com:19302"}];
  }

  function createSocket() {
    if (!window.io) throw new Error("Не загружена библиотека Socket.IO");
    return window.io(signalingUrl(), {
      transports: ["websocket", "polling"],
      reconnection: true,
      reconnectionAttempts: Infinity,
      reconnectionDelay: 1000,
      timeout: 15000
    });
  }

  function createPeerConnection(iceServers) {
    const pc = new RTCPeerConnection({
      iceServers,
      bundlePolicy: "max-bundle",
      rtcpMuxPolicy: "require"
    });
    state.pc = pc;
    state.pendingCandidates = [];

    pc.onicecandidate = event => {
      if (event.candidate && state.socket?.connected) {
        state.socket.emit("signal:ice-candidate", {
          roomCode: state.roomCode,
          candidate: event.candidate.toJSON()
        });
      }
    };

    pc.oniceconnectionstatechange = () => {
      const ice = pc.iceConnectionState;
      $("connectionQuality").textContent = "ICE: " + ice;
      logEvent("ICE: " + ice);
      if (ice === "connected" || ice === "completed") {
        state.connected = true;
        setStatus(state.role === "camera" ? "cameraStatus" : "parentStatus", "Подключено", true);
      } else if (ice === "failed") {
        state.connected = false;
        toast("Не удалось установить WebRTC-соединение. Проверьте TURN и VPN.");
      } else if (ice === "disconnected") {
        state.connected = false;
        logEvent("Связь временно потеряна");
      }
    };

    pc.onconnectionstatechange = () => {
      const connection = pc.connectionState;
      $("connectionQuality").textContent = "WebRTC: " + connection;
      if (connection === "failed") {
        toast("WebRTC: соединение не удалось");
        logEvent("WebRTC connection failed");
      }
    };

    pc.ontrack = event => {
      let stream = event.streams[0];
      if (!stream) {
        if (!state.remoteStream) state.remoteStream = new MediaStream();
        if (!state.remoteStream.getTracks().includes(event.track)) {
          state.remoteStream.addTrack(event.track);
        }
        stream = state.remoteStream;
      }
      if (state.role === "parent") {
        state.remoteStream = stream;
        $("remoteVideo").srcObject = stream;
        $("remoteVideo").muted = state.muted;
        $("videoPlaceholder").classList.add("hidden");
        $("liveLabel").textContent = "LIVE";
        $("connectMessage").textContent = "Камера подключена.";
        $("remoteVideo").play().catch(() => {});
        startSoundMeter(stream);
        startMotionMeter($("remoteVideo"));
      } else if (event.track.kind === "audio") {
        let audio = $("talkAudio");
        if (!audio) {
          audio = document.createElement("audio");
          audio.id = "talkAudio";
          audio.autoplay = true;
          audio.playsInline = true;
          document.body.appendChild(audio);
        }
        audio.srcObject = stream;
        audio.play().catch(() => {});
        logEvent("Подключён обратный звук");
      }
    };

    pc.onicegatheringstatechange = () => {
      logEvent("ICE gathering: " + pc.iceGatheringState);
    };
    return pc;
  }

  async function flushPendingCandidates(pc) {
    const candidates = state.pendingCandidates.splice(0);
    for (const candidate of candidates) {
      try { await pc.addIceCandidate(candidate); }
      catch (error) { console.warn("ICE candidate rejected:", error); }
    }
  }

  function receiveCandidate(candidate) {
    if (!state.pc || !state.pc.remoteDescription) {
      state.pendingCandidates.push(candidate);
      return;
    }
    state.pc.addIceCandidate(candidate).catch(error => {
      console.warn("addIceCandidate failed:", error);
      logEvent("Не удалось применить ICE-кандидат");
    });
  }

  function bindSignalingCommon(socket) {
    socket.on("signal:ice-candidate", payload => {
      if (payload?.candidate) receiveCandidate(payload.candidate);
    });
    socket.on("room:peer-left", () => {
      state.connected = false;
      setStatus(state.role === "camera" ? "cameraStatus" : "parentStatus", "Ожидание родителя", false);
      logEvent("Второе устройство отключилось");
      if (state.role === "parent") resetParentVideo();
    });
    socket.on("connect_error", error => {
      toast("Нет связи с сигнализационным сервером");
      logEvent("Socket.IO: " + (error.message || "connect_error"));
    });
    socket.on("disconnect", reason => {
      logEvent("Сигнализация отключена: " + reason);
      state.connected = false;
    });
    socket.on("connect", () => logEvent("Сигнализационный сервер подключён"));
  }

  async function startCamera() {
    if (state.cameraStarting) return;
    state.cameraStarting = true;
    $("startCameraBtn").disabled = true;
    try {
      if (!navigator.mediaDevices?.getUserMedia) throw new Error("Камера доступна только через HTTPS");
      state.role = "camera";
      state.localStream = await navigator.mediaDevices.getUserMedia({
        video: {facingMode:{ideal:"environment"}, width:{ideal:1280}, height:{ideal:720}},
        audio: {echoCancellation:true, noiseSuppression:true, autoGainControl:true}
      });
      $("localVideo").srcObject = state.localStream;
      $("cameraPlaceholder").classList.add("hidden");

      state.socket = createSocket();
      bindSignalingCommon(state.socket);

      state.socket.on("room:peer-joined", () => {
        setStatus("cameraStatus", "Родитель подключается", true);
        logEvent("Родитель вошёл в комнату");
      });

      state.socket.on("signal:offer", async ({sdp}) => {
        try {
          if (!state.localStream) throw new Error("Камера остановлена");
          if (state.pc) state.pc.close();
          const iceServers = await fetchIceServers();
          const pc = createPeerConnection(iceServers);
          await pc.setRemoteDescription({type:"offer", sdp});
          await flushPendingCandidates(pc);

          // Reuse the audio/video transceivers created by the parent's offer.
          // This keeps both sides on the same negotiated m-lines (no surprise
          // extra audio/video sections in the SDP answer).
          for (const track of state.localStream.getTracks()) {
            const transceiver = pc.getTransceivers().find(item =>
              item.receiver.track.kind === track.kind && !item.sender.track
            );
            if (transceiver) {
              await transceiver.sender.replaceTrack(track);
              transceiver.direction = track.kind === "audio" ? "sendrecv" : "sendonly";
            } else {
              pc.addTrack(track, state.localStream);
            }
          }

          const answer = await pc.createAnswer();
          await pc.setLocalDescription(answer);
          state.socket.emit("signal:answer", {
            roomCode: state.roomCode,
            sdp: pc.localDescription.sdp
          });
          logEvent("SDP Answer отправлен родителю");
          $("cameraStatus").classList.add("online");
        } catch (error) {
          console.error("Camera offer handling failed:", error);
          toast("Ошибка ответа камеры: " + error.message);
          logEvent("Ошибка SDP Answer: " + error.message);
        }
      });

      state.socket.emit("room:create", {}, response => {
        if (!response?.ok) {
          toast(response?.error || "Не удалось создать комнату");
          return;
        }
        state.roomCode = response.roomCode;
        $("myPeerId").textContent = response.roomCode;
        $("copyCodeBtn").disabled = false;
        $("showQrBtn").disabled = false;
        $("stopCameraBtn").disabled = false;
        setStatus("cameraStatus", "Камера активна", true);
        logEvent("Комната создана: " + response.roomCode);
        toast("Камера готова. Код: " + response.roomCode);
        startSoundMeter(state.localStream);
        startMotionMeter($("localVideo"));
      });
    } catch (error) {
      console.error(error);
      toast(error.message || "Не удалось запустить камеру");
      $("startCameraBtn").disabled = false;
      if (state.localStream) state.localStream.getTracks().forEach(track => track.stop());
      state.localStream = null;
    } finally {
      state.cameraStarting = false;
    }
  }

  async function connectToCamera() {
    const roomCode = $("peerCode").value.trim().toUpperCase();
    if (!roomCode) return toast("Введите код камеры");
    $("connectBtn").disabled = true;
    $("connectMessage").textContent = "Подключаемся к комнате…";
    try {
      state.role = "parent";
      state.roomCode = roomCode;
      state.socket = createSocket();
      bindSignalingCommon(state.socket);

      state.socket.emit("room:join", {roomCode, role:"parent"}, async response => {
        if (!response?.ok) {
          $("connectBtn").disabled = false;
          $("connectMessage").textContent = response?.error || "Не удалось войти в комнату";
          toast(response?.error || "Комната не найдена");
          return;
        }
        try {
          const iceServers = await fetchIceServers();
          const pc = createPeerConnection(iceServers);

          // Parent explicitly offers receiving audio + video, and an audio sender
          // for optional push-to-talk. No fake media tracks are needed.
          state.talkSender = pc.addTransceiver("audio", {direction:"sendrecv"}).sender;
          pc.addTransceiver("video", {direction:"recvonly"});

          const offer = await pc.createOffer();
          await pc.setLocalDescription(offer);
          state.socket.emit("signal:offer", {
            roomCode: state.roomCode,
            sdp: pc.localDescription.sdp
          });
          $("connectMessage").textContent = "Запрос отправлен. Ожидаем ответ камеры…";
          logEvent("SDP Offer отправлен камере");
          clearTimeout(state.callTimer);
          state.callTimer = setTimeout(() => {
            if (!state.connected) {
              $("connectBtn").disabled = false;
              $("connectMessage").textContent = "Камера не ответила. Проверьте оба устройства.";
              toast("Истекло время ожидания камеры");
            }
          }, 30000);
        } catch (error) {
          console.error(error);
          $("connectBtn").disabled = false;
          $("connectMessage").textContent = "Ошибка WebRTC: " + error.message;
          toast("Не удалось создать WebRTC Offer");
        }
      });

      state.socket.on("signal:answer", async ({sdp}) => {
        try {
          if (!state.pc) throw new Error("PeerConnection отсутствует");
          await state.pc.setRemoteDescription({type:"answer", sdp});
          await flushPendingCandidates(state.pc);
          clearTimeout(state.callTimer);
          $("connectMessage").textContent = "Ответ камеры получен. Устанавливаем связь…";
          $("connectBtn").disabled = false;
          logEvent("SDP Answer принят");
        } catch (error) {
          console.error(error);
          $("connectMessage").textContent = "Ошибка SDP Answer: " + error.message;
          toast("Ошибка согласования WebRTC");
          $("connectBtn").disabled = false;
        }
      });
    } catch (error) {
      console.error(error);
      $("connectBtn").disabled = false;
      $("connectMessage").textContent = error.message;
      toast(error.message);
    }
  }

  async function toggleTalk() {
    if (!state.pc || !state.connected || !state.talkSender) {
      toast("Сначала подключите камеру");
      return;
    }
    if (state.talkStream) {
      await state.talkSender.replaceTrack(null);
      state.talkStream.getTracks().forEach(track => track.stop());
      state.talkStream = null;
      $("talkBtn").classList.remove("active");
      $("talkBtn").querySelector("small").textContent = "Нажмите для связи";
      toast("Микрофон выключен");
      return;
    }
    try {
      state.talkStream = await navigator.mediaDevices.getUserMedia({audio:{echoCancellation:true, noiseSuppression:true}, video:false});
      await state.talkSender.replaceTrack(state.talkStream.getAudioTracks()[0]);
      $("talkBtn").classList.add("active");
      $("talkBtn").querySelector("small").textContent = "Микрофон включён";
      toast("Говорите — вас слышно");
    } catch (error) {
      toast("Нет доступа к микрофону: " + error.message);
      state.talkStream?.getTracks().forEach(track => track.stop());
      state.talkStream = null;
    }
  }

  function showQr() {
    if (!state.roomCode) return;
    $("qrCode").innerHTML = "";
    $("qrModalCode").innerHTML = "";
    const url = new URL(location.href);
    url.searchParams.set("room", state.roomCode);
    if (window.QRCode) {
      new QRCode($("qrCode"), {text:url.href, width:140, height:140, colorDark:"#322b48", colorLight:"#ffffff"});
      new QRCode($("qrModalCode"), {text:url.href, width:190, height:190, colorDark:"#322b48", colorLight:"#ffffff"});
    }
    $("qrModalId").textContent = state.roomCode;
    $("qrWrap").classList.remove("hidden");
    $("qrModal").classList.remove("hidden");
  }

  function resetParentVideo() {
    clearTimeout(state.callTimer);
    $("remoteVideo").srcObject = null;
    $("videoPlaceholder").classList.remove("hidden");
    $("liveLabel").textContent = "ОЖИДАНИЕ";
    $("connectionQuality").textContent = "Ожидаем соединение";
    stopMeters();
  }

  async function stopCamera() {
    try { state.socket?.emit("room:leave"); } catch {}
    state.socket?.disconnect();
    state.pc?.close();
    state.localStream?.getTracks().forEach(track => track.stop());
    state.localStream = null;
    state.socket = null;
    state.pc = null;
    state.roomCode = "";
    $("localVideo").srcObject = null;
    $("cameraPlaceholder").classList.remove("hidden");
    $("myPeerId").textContent = "Сначала запустите камеру";
    $("copyCodeBtn").disabled = true;
    $("showQrBtn").disabled = true;
    $("stopCameraBtn").disabled = true;
    $("startCameraBtn").disabled = false;
    setStatus("cameraStatus", "Не запущена", false);
    stopMeters();
    logEvent("Камера остановлена");
  }

  function startElapsed() {
    clearInterval(state.elapsedTimer);
    state.startedAt = Date.now();
    state.elapsedTimer = setInterval(() => {
      if (!state.startedAt) return;
      const seconds = Math.floor((Date.now() - state.startedAt) / 1000);
      $("elapsed").textContent =
        String(Math.floor(seconds / 60)).padStart(2,"0") + ":" +
        String(seconds % 60).padStart(2,"0");
    }, 1000);
  }

  function startSoundMeter(stream) {
    try {
      if (state.soundCtx) state.soundCtx.close();
      const context = new (window.AudioContext || window.webkitAudioContext)();
      const source = context.createMediaStreamSource(stream);
      const analyser = context.createAnalyser();
      analyser.fftSize = 256;
      source.connect(analyser);
      state.soundCtx = context;
      state.soundAnalyser = analyser;
      const data = new Uint8Array(analyser.frequencyBinCount);
      const tick = () => {
        if (!state.soundAnalyser) return;
        analyser.getByteFrequencyData(data);
        const avg = data.reduce((sum, value) => sum + value, 0) / data.length;
        const level = Math.min(100, Math.round(avg * 1.65));
        $("soundMeter").style.width = level + "%";
        $("soundState").textContent = level > 32 ? "Активность" : "Тихо";
        $("soundActivity").textContent = level > 32 ? "Обнаружен звук" : "Звуковой фон спокойный";
        state.soundRAF = requestAnimationFrame(tick);
      };
      tick();
    } catch (error) { console.warn("Sound meter unavailable:", error); }
  }

  function startMotionMeter(video) {
    clearInterval(state.motionTimer);
    let previous = null;
    const canvas = document.createElement("canvas");
    canvas.width = 80; canvas.height = 45;
    const context = canvas.getContext("2d", {willReadFrequently:true});
    state.motionTimer = setInterval(() => {
      if (!video || video.readyState < 2 || !video.videoWidth) return;
      try {
        context.drawImage(video, 0, 0, 80, 45);
        const frame = context.getImageData(0, 0, 80, 45).data;
        if (previous) {
          let diff = 0;
          for (let i = 0; i < frame.length; i += 16) {
            diff += Math.abs(frame[i]-previous[i]) + Math.abs(frame[i+1]-previous[i+1]) + Math.abs(frame[i+2]-previous[i+2]);
          }
          const score = Math.min(100, Math.round(diff / (frame.length / 16) / 2.3));
          $("motionMeter").style.width = score + "%";
          $("motionState").textContent = score > 23 ? "Изменения" : "Спокойно";
          $("motionActivity").textContent = score > 23 ? "Изображение меняется" : "Кадр стабилен";
        }
        previous = new Uint8ClampedArray(frame);
      } catch {}
    }, 1200);
  }

  function stopMeters() {
    if (state.soundRAF) cancelAnimationFrame(state.soundRAF);
    if (state.soundCtx) { state.soundCtx.close().catch(()=>{}); state.soundCtx = null; }
    clearInterval(state.motionTimer);
    $("soundMeter").style.width = "0";
    $("motionMeter").style.width = "0";
    $("soundActivity").textContent = "Ожидание аудиопотока";
    $("motionActivity").textContent = "Ожидание камеры";
    $("soundState").textContent = "—";
    $("motionState").textContent = "—";
  }

  const params = new URLSearchParams(location.search);
  const roomFromUrl = params.get("room") || params.get("camera");
  if (roomFromUrl) {
    $("peerCode").value = roomFromUrl;
    setMode("parent");
    $("connectMessage").textContent = "Код комнаты получен из QR. Нажмите «Подключить».";
  }

  if ("serviceWorker" in navigator && location.protocol.startsWith("http")) {
    navigator.serviceWorker.register("./sw.js").catch(console.warn);
  }
})();
