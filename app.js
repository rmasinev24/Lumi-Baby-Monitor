
(() => {
  "use strict";

  const SIGNALING = "wss://lumi-baby-signal.rmasinev24.workers.dev/ws";
  const $ = id => document.getElementById(id);

  const state = {
    role: "", room: "", ws: null, pc: null,
    local: null, talk: null, talkSender: null,
    connected: false, muted: false, pending: [],
    soundCtx: null, soundRAF: 0, motionTimer: 0,
    makingOffer: false
  };

  function toast(message) {
    const el = $("toast");
    if (!el) return;
    el.textContent = message;
    el.classList.add("show");
    clearTimeout(toast.timer);
    toast.timer = setTimeout(() => el.classList.remove("show"), 3000);
  }

  function log(message) {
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
    time.textContent = new Date().toLocaleTimeString("ru-RU", {
      hour: "2-digit", minute: "2-digit"
    });
    body.appendChild(time);
    item.append(dot, body);
    list.prepend(item);
    while (list.children.length > 8) list.lastChild.remove();
  }

  function setStatus(id, message, online = false) {
    const el = $(id);
    if (!el) return;
    el.textContent = "";
    const dot = document.createElement("i");
    el.append(dot, document.createTextNode(message));
    el.classList.toggle("online", online);
  }

  function setMode(value) {
    document.querySelectorAll(".mode-tab").forEach(button =>
      button.classList.toggle("active", button.dataset.mode === value)
    );
    $("parentPanel").classList.toggle("active", value === "parent");
    $("cameraPanel").classList.toggle("active", value === "camera");
  }

  document.querySelectorAll(".mode-tab").forEach(button =>
    button.addEventListener("click", () => setMode(button.dataset.mode))
  );

  $("themeBtn").onclick = () => {
    document.body.classList.toggle("dark");
    $("themeBtn").textContent =
      document.body.classList.contains("dark") ? "☾" : "☼";
  };

  $("nightBtn").onclick = () => {
    const enabled = document.body.classList.toggle("dark");
    $("nightBtn").classList.toggle("active", enabled);
    $("nightBtn").querySelector("small").textContent =
      enabled ? "Включён" : "Мягкий экран";
  };

  $("soundBtn").onclick = () => {
    state.muted = !state.muted;
    $("remoteVideo").muted = state.muted;
    $("soundBtn").classList.toggle("active", !state.muted);
    $("soundBtn").querySelector("small").textContent =
      state.muted ? "Выключен" : "Включён";
  };

  $("fullscreenBtn").onclick = () => {
    const video = $("remoteVideo");
    if (video.requestFullscreen) video.requestFullscreen();
    else if (video.webkitEnterFullscreen) video.webkitEnterFullscreen();
  };

  $("clearEventsBtn").onclick = () => {
    $("eventsList").innerHTML =
      '<div class="empty-event">История очищена.</div>';
  };

  $("startCameraBtn").onclick = startCamera;
  $("stopCameraBtn").onclick = stopCamera;
  $("connectBtn").onclick = connectParent;
  $("talkBtn").onclick = toggleTalk;
  $("showQrBtn").onclick = showQr;
  $("closeQrBtn").onclick = () =>
    $("qrModal").classList.add("hidden");

  $("qrModal").addEventListener("click", event => {
    if (event.target === $("qrModal")) {
      $("qrModal").classList.add("hidden");
    }
  });

  $("copyCodeBtn").onclick = async () => {
    try {
      await navigator.clipboard.writeText(state.room);
      toast("Код скопирован");
    } catch {
      toast("Не удалось скопировать код");
    }
  };

  function makeRoomCode() {
    const chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    const bytes = crypto.getRandomValues(new Uint8Array(6));
    return Array.from(bytes, byte => chars[byte % chars.length]).join("");
  }

  function send(data) {
    if (state.ws?.readyState === WebSocket.OPEN) {
      state.ws.send(JSON.stringify(data));
    }
  }

  function connectSocket(room, peer) {
    return new Promise((resolve, reject) => {
      const url = SIGNALING +
        "?room=" + encodeURIComponent(room) +
        "&peer=" + encodeURIComponent(peer);

      const ws = new WebSocket(url);
      const timeout = setTimeout(() => {
        ws.close();
        reject(new Error("Тайм-аут подключения к серверу"));
      }, 12000);

      ws.addEventListener("open", () => {
        clearTimeout(timeout);
        state.ws = ws;
        resolve(ws);
      }, { once: true });

      ws.addEventListener("error", () => {
        clearTimeout(timeout);
        reject(new Error("Не удалось подключиться к Cloudflare"));
      }, { once: true });

      ws.addEventListener("message", event => {
        handleServerMessage(event.data);
      });

      ws.addEventListener("close", () => {
        if (state.ws === ws) {
          state.connected = false;
          log("Соединение с сервером закрыто");
          if (state.role === "parent") {
            setStatus("parentStatus", "Отключено");
          } else {
            setStatus("cameraStatus", "Ожидание родителя");
          }
        }
      });
    });
  }

  async function handleServerMessage(raw) {
    let message;
    try {
      message = JSON.parse(raw);
    } catch {
      return;
    }

    if (message.type === "joined") {
      log("Подключились к комнате " + state.room);
      if (state.role === "parent" && message.peers?.length) {
        await createOffer();
      }
      return;
    }

    if (message.type === "peer-joined") {
      log("Второе устройство подключилось");
      if (state.role === "parent") {
        await createOffer();
      } else {
        setStatus("cameraStatus", "Родитель подключается", true);
      }
      return;
    }

    if (message.type === "peer-left") {
      state.connected = false;
      state.pc?.close();
      state.pc = null;
      state.pending = [];
      log("Второе устройство отключилось");

      if (state.role === "parent") {
        $("remoteVideo").srcObject = null;
        $("videoPlaceholder").classList.remove("hidden");
        $("liveLabel").textContent = "ОЖИДАНИЕ";
        setStatus("parentStatus", "Ожидание камеры");
      } else {
        setStatus("cameraStatus", "Ожидание родителя");
      }
      stopMeters();
      return;
    }

    if (message.type !== "signal" ||
        typeof message.data !== "string") return;

    let data;
    try {
      data = JSON.parse(message.data);
    } catch {
      return;
    }

    if (data.type === "offer" && state.role === "camera") {
      await acceptOffer(data.sdp);
    } else if (data.type === "answer" && state.role === "parent") {
      try {
        await state.pc.setRemoteDescription({
          type: "answer",
          sdp: data.sdp
        });
        await flushCandidates();
        log("Ответ камеры принят");
      } catch (error) {
        toast("Ошибка ответа: " + error.message);
      }
    } else if (data.type === "ice" && data.candidate) {
      if (state.pc?.remoteDescription) {
        state.pc.addIceCandidate(data.candidate).catch(console.warn);
      } else {
        state.pending.push(data.candidate);
      }
    }
  }

  async function getIceServers() {
    return [{ urls: "stun:stun.l.google.com:19302" }];
  }

  async function createPeerConnection() {
    const pc = new RTCPeerConnection({
      iceServers: await getIceServers()
    });

    state.pc = pc;

    pc.onicecandidate = event => {
      if (event.candidate) {
        send({
          type: "ice",
          candidate: event.candidate.toJSON()
        });
      }
    };

    pc.oniceconnectionstatechange = () => {
      $("connectionQuality").textContent =
        "ICE: " + pc.iceConnectionState;

      if (["connected", "completed"].includes(pc.iceConnectionState)) {
        state.connected = true;
        setStatus(
          state.role === "camera" ? "cameraStatus" : "parentStatus",
          "Подключено",
          true
        );
        log("WebRTC-соединение установлено");
      } else if (pc.iceConnectionState === "failed") {
        state.connected = false;
        toast("Не удалось установить WebRTC-соединение. Возможно, нужен TURN.");
      }
    };

    pc.ontrack = event => {
      const stream = event.streams[0];
      if (!stream) return;

      if (state.role === "parent") {
        $("remoteVideo").srcObject = stream;
        $("remoteVideo").muted = state.muted;
        $("videoPlaceholder").classList.add("hidden");
        $("liveLabel").textContent = "LIVE";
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
      }
    };

    return pc;
  }

  async function flushCandidates() {
    const candidates = state.pending.splice(0);
    for (const candidate of candidates) {
      try {
        await state.pc.addIceCandidate(candidate);
      } catch (error) {
        console.warn("ICE candidate:", error);
      }
    }
  }

  async function createOffer() {
    if (state.pc || state.role !== "parent") return;

    try {
      const pc = await createPeerConnection();

      state.talkSender =
        pc.addTransceiver("audio", { direction: "sendrecv" }).sender;

      pc.addTransceiver("video", { direction: "recvonly" });

      const offer = await pc.createOffer();
      await pc.setLocalDescription(offer);

      send({
        type: "offer",
        sdp: pc.localDescription.sdp
      });

      $("connectMessage").textContent =
        "Запрос отправлен. Ожидаем камеру…";

      log("Запрос видеосвязи отправлен");
    } catch (error) {
      toast("Не удалось создать соединение: " + error.message);
    }
  }

  async function acceptOffer(sdp) {
    try {
      if (state.pc) {
        state.pc.close();
        state.pc = null;
      }

      const pc = await createPeerConnection();

      await pc.setRemoteDescription({
        type: "offer",
        sdp
      });

      for (const track of state.local.getTracks()) {
        const transceiver = pc.getTransceivers().find(item =>
          item.receiver.track.kind === track.kind && !item.sender.track
        );

        if (transceiver) {
          await transceiver.sender.replaceTrack(track);
          transceiver.direction =
            track.kind === "audio" ? "sendrecv" : "sendonly";
        } else {
          pc.addTrack(track, state.local);
        }
      }

      await flushCandidates();

      const answer = await pc.createAnswer();
      await pc.setLocalDescription(answer);

      send({
        type: "answer",
        sdp: pc.localDescription.sdp
      });

      log("Ответ отправлен родительскому устройству");
    } catch (error) {
      toast("Ошибка подключения камеры: " + error.message);
      log(error.message);
    }
  }

  async function startCamera() {
    $("startCameraBtn").disabled = true;

    try {
      if (!navigator.mediaDevices?.getUserMedia) {
        throw new Error("Камера требует HTTPS");
      }

      state.role = "camera";
      state.room = makeRoomCode();
      state.pending = [];

      state.local = await navigator.mediaDevices.getUserMedia({
        video: {
          facingMode: { ideal: "environment" },
          width: { ideal: 1280 },
          height: { ideal: 720 }
        },
        audio: {
          echoCancellation: true,
          noiseSuppression: true,
          autoGainControl: true
        }
      });

      $("localVideo").srcObject = state.local;
      $("cameraPlaceholder").classList.add("hidden");

      await connectSocket(
        state.room,
        "camera-" + crypto.randomUUID()
      );

      $("myPeerId").textContent = state.room;
      $("copyCodeBtn").disabled = false;
      $("showQrBtn").disabled = false;
      $("stopCameraBtn").disabled = false;

      setStatus("cameraStatus", "Камера активна", true);
      log("Камера запущена. Комната: " + state.room);

      startSoundMeter(state.local);
      startMotionMeter($("localVideo"));
    } catch (error) {
      toast(error.message || "Не удалось запустить камеру");
      state.local?.getTracks().forEach(track => track.stop());
      state.local = null;
      $("startCameraBtn").disabled = false;
    }
  }

  async function connectParent() {
    const room = $("peerCode").value.trim().toUpperCase();

    if (!/^[A-Z0-9_-]{4,32}$/.test(room)) {
      return toast("Введите корректный код камеры");
    }

    $("connectBtn").disabled = true;
    $("connectMessage").textContent = "Подключаемся к серверу…";

    try {
      state.role = "parent";
      state.room = room;
      state.pending = [];

      await connectSocket(
        room,
        "parent-" + crypto.randomUUID()
      );

      setStatus("parentStatus", "Ожидание камеры");
      $("connectMessage").textContent =
        "Подключились к комнате. Ожидаем камеру…";
    } catch (error) {
      $("connectMessage").textContent = error.message;
      toast(error.message);
    } finally {
      $("connectBtn").disabled = false;
    }
  }

  async function toggleTalk() {
    if (!state.pc || !state.connected || !state.talkSender) {
      return toast("Сначала подключите камеру");
    }

    if (state.talk) {
      await state.talkSender.replaceTrack(null);
      state.talk.getTracks().forEach(track => track.stop());
      state.talk = null;
      $("talkBtn").classList.remove("active");
      $("talkBtn").querySelector("small").textContent =
        "Нажмите для связи";
      return;
    }

    try {
      state.talk = await navigator.mediaDevices.getUserMedia({
        audio: {
          echoCancellation: true,
          noiseSuppression: true
        }
      });

      await state.talkSender.replaceTrack(
        state.talk.getAudioTracks()[0]
      );

      $("talkBtn").classList.add("active");
      $("talkBtn").querySelector("small").textContent =
        "Микрофон включён";
    } catch (error) {
      toast("Нет доступа к микрофону: " + error.message);
    }
  }

  function showQr() {
    if (!state.room) return;

    $("qrCode").innerHTML = "";
    $("qrModalCode").innerHTML = "";

    const url = new URL(location.href);
    url.searchParams.set("room", state.room);

    if (window.QRCode) {
      new QRCode($("qrCode"), {
        text: url.href,
        width: 140,
        height: 140
      });
      new QRCode($("qrModalCode"), {
        text: url.href,
        width: 190,
        height: 190
      });
    }

    $("qrModalId").textContent = state.room;
    $("qrWrap").classList.remove("hidden");
    $("qrModal").classList.remove("hidden");
  }

  async function stopCamera() {
    state.ws?.close();
    state.pc?.close();

    state.local?.getTracks().forEach(track => track.stop());
    state.talk?.getTracks().forEach(track => track.stop());

    state.ws = null;
    state.pc = null;
    state.local = null;
    state.talk = null;
    state.room = "";
    state.connected = false;

    $("localVideo").srcObject = null;
    $("cameraPlaceholder").classList.remove("hidden");
    $("myPeerId").textContent = "Сначала запустите камеру";

    $("copyCodeBtn").disabled = true;
    $("showQrBtn").disabled = true;
    $("stopCameraBtn").disabled = true;
    $("startCameraBtn").disabled = false;

    setStatus("cameraStatus", "Не запущена");
    stopMeters();
  }

  function startSoundMeter(stream) {
    try {
      state.soundCtx?.close();

      const context =
        new (window.AudioContext || window.webkitAudioContext)();

      const analyser = context.createAnalyser();
      analyser.fftSize = 256;

      context.createMediaStreamSource(stream).connect(analyser);
      state.soundCtx = context;

      const data = new Uint8Array(analyser.frequencyBinCount);

      const tick = () => {
        analyser.getByteFrequencyData(data);

        const level = Math.min(
          100,
          Math.round(data.reduce((a, b) => a + b, 0) / data.length * 1.65)
        );

        $("soundMeter").style.width = level + "%";
        $("soundState").textContent =
          level > 32 ? "Активность" : "Тихо";
        $("soundActivity").textContent =
          level > 32 ? "Обнаружен звук" : "Звуковой фон спокойный";

        state.soundRAF = requestAnimationFrame(tick);
      };

      tick();
    } catch (error) {
      console.warn(error);
    }
  }

  function startMotionMeter(video) {
    clearInterval(state.motionTimer);

    let previous = null;
    const canvas = document.createElement("canvas");
    canvas.width = 80;
    canvas.height = 45;

    const context = canvas.getContext("2d", {
      willReadFrequently: true
    });

    state.motionTimer = setInterval(() => {
      if (!video.videoWidth || video.readyState < 2) return;

      try {
        context.drawImage(video, 0, 0, 80, 45);
        const frame = context.getImageData(0, 0, 80, 45).data;

        if (previous) {
          let diff = 0;

          for (let i = 0; i < frame.length; i += 16) {
            diff += Math.abs(frame[i] - previous[i]) +
              Math.abs(frame[i + 1] - previous[i + 1]) +
              Math.abs(frame[i + 2] - previous[i + 2]);
          }

          const score = Math.min(
            100,
            Math.round(diff / (frame.length / 16) / 2.3)
          );

          $("motionMeter").style.width = score + "%";
          $("motionState").textContent =
            score > 23 ? "Изменения" : "Спокойно";
          $("motionActivity").textContent =
            score > 23 ? "Изображение меняется" : "Кадр стабилен";
        }

        previous = new Uint8ClampedArray(frame);
      } catch {}
    }, 1200);
  }

  function stopMeters() {
    cancelAnimationFrame(state.soundRAF);
    state.soundCtx?.close().catch(() => {});
    state.soundCtx = null;
    clearInterval(state.motionTimer);

    $("soundMeter").style.width = "0";
    $("motionMeter").style.width = "0";
  }

  const roomFromUrl =
    new URLSearchParams(location.search).get("room");

  if (roomFromUrl) {
    $("peerCode").value = roomFromUrl;
    setMode("parent");
    $("connectMessage").textContent =
      "Код комнаты получен из QR. Нажмите «Подключить».";
  }

  if ("serviceWorker" in navigator &&
      location.protocol.startsWith("http")) {
    navigator.serviceWorker.register("./sw.js").catch(console.warn);
  }
})();
