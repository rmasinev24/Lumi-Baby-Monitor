(() => {
"use strict";
const $ = id => document.getElementById(id);
let role = "parent", pc = null, stream = null, remoteStream = null;
const setStatus = message => $("status").textContent = message;
function setRole(next) {
  role = next;
  document.querySelectorAll("[data-role]").forEach(b => b.classList.toggle("active", b.dataset.role === role));
  $("roleTitle").textContent = role === "camera" ? "Камера Мирославы" : "Родительский монитор";
  $("roleHelp").textContent = role === "camera"
    ? "iPhone 11: подготовьте камеру, создайте предложение и отправьте его родителю."
    : "iPhone 15 Pro: подготовьте монитор, вставьте предложение камеры и создайте ответ.";
  $("preview").muted = role === "camera";
}
function attachRemote(s) {
  remoteStream = s;
  if (role === "camera") {
    let audio = $("remoteAudio");
    if (!audio) {
      audio = document.createElement("audio");
      audio.id = "remoteAudio";
      audio.autoplay = true;
      audio.playsInline = true;
      document.body.appendChild(audio);
    }
    audio.srcObject = s;
    audio.play().catch(() => setStatus("Нажмите на страницу, чтобы разрешить воспроизведение звука."));
    return;
  }
  $("preview").srcObject = s;
  $("preview").muted = false;
  $("preview").play().catch(() => setStatus("Нажмите на видео, чтобы разрешить воспроизведение звука."));
}
async function prepare() {
  try {
    if (pc) pc.close();
    if (stream) stream.getTracks().forEach(t => t.stop());
    pc = new RTCPeerConnection({iceServers: []});
    pc.onconnectionstatechange = () => setStatus("WebRTC: " + pc.connectionState);
    pc.oniceconnectionstatechange = () => console.log("ICE", pc.iceConnectionState);
    pc.ontrack = event => {
      const s = event.streams[0];
      if (s) attachRemote(s);
    };
    const constraints = role === "camera"
      ? {video:{facingMode:{ideal:"environment"},width:{ideal:1280},height:{ideal:720}},audio:{echoCancellation:true,noiseSuppression:true,autoGainControl:true}}
      : {audio:{echoCancellation:true,noiseSuppression:true,autoGainControl:true}};
    stream = await navigator.mediaDevices.getUserMedia(constraints);
    stream.getTracks().forEach(track => pc.addTrack(track, stream));
    if (role === "camera") {
      $("preview").srcObject = stream;
      $("preview").muted = true;
      $("preview").play().catch(() => {});
    } else {
      $("preview").srcObject = null;
    }
    $("startBtn").disabled = true;
    $("stopBtn").disabled = false;
    setStatus(role === "camera" ? "Камера и микрофон готовы." : "Монитор и микрофон готовы. Микрофон родителя включается после подключения вручную в настройках браузера/системы.");
  } catch (error) {
    setStatus("Не удалось подготовить устройство: " + error.message);
  }
}
function waitIce() {
  if (pc.iceGatheringState === "complete") return Promise.resolve();
  return new Promise(resolve => {
    const timer = setTimeout(resolve, 20000);
    pc.addEventListener("icegatheringstatechange", () => {
      if (pc.iceGatheringState === "complete") { clearTimeout(timer); resolve(); }
    });
  });
}
async function createData() {
  try {
    if (!pc) throw new Error("Сначала нажмите «Подготовить устройство».");
    if (role === "camera") {
      if (pc.signalingState !== "stable") throw new Error("Предложение уже создано. Ожидайте ответ родителя.");
      await pc.setLocalDescription(await pc.createOffer());
    } else {
      if (pc.signalingState !== "have-remote-offer") throw new Error("Сначала вставьте и примените предложение от камеры.");
      await pc.setLocalDescription(await pc.createAnswer());
    }
    setStatus("Собираем локальные ICE-кандидаты...");
    await waitIce();
    $("outgoing").value = JSON.stringify(pc.localDescription);
    setStatus(role === "camera" ? "Предложение готово. Отправьте его родителю." : "Ответ готов. Отправьте его камере.");
  } catch (error) { setStatus("Ошибка: " + error.message); }
}
async function applyData() {
  try {
    if (!pc) throw new Error("Сначала подготовьте устройство.");
    const desc = JSON.parse($("incoming").value.trim());
    if (role === "parent" && desc.type !== "offer") throw new Error("Родителю нужно получить offer от камеры.");
    if (role === "camera" && desc.type !== "answer") throw new Error("Камере нужно получить answer от родителя.");
    await pc.setRemoteDescription(desc);
    setStatus(role === "parent" ? "Предложение принято. Теперь нажмите «Создать данные соединения»." : "Ответ принят. Устанавливаем прямое соединение...");
  } catch (error) { setStatus("Не удалось применить данные: " + error.message); }
}
async function shareData() {
  const value = $("outgoing").value;
  if (!value) return setStatus("Сначала создайте данные соединения.");
  try {
    if (navigator.share) await navigator.share({title:"Lumi Baby Local Connection",text:value});
    else { await navigator.clipboard.writeText(value); setStatus("Данные скопированы."); }
  } catch (error) { if (error.name !== "AbortError") setStatus("Не удалось поделиться: " + error.message); }
}
async function copyData() {
  try { await navigator.clipboard.writeText($("outgoing").value); setStatus("Данные скопированы."); }
  catch { setStatus("Не удалось скопировать данные."); }
}
function stop() {
  if (pc) pc.close();
  pc = null;
  if (stream) stream.getTracks().forEach(t => t.stop());
  stream = null;
  $("preview").srcObject = null;
  $("outgoing").value = "";
  $("incoming").value = "";
  $("startBtn").disabled = false;
  $("stopBtn").disabled = true;
  setStatus("Устройство остановлено.");
}
document.querySelectorAll("[data-role]").forEach(b => b.addEventListener("click", () => { stop(); setRole(b.dataset.role); }));
$("themeBtn").onclick = () => { document.body.classList.toggle("dark"); $("themeBtn").textContent = document.body.classList.contains("dark") ? "☾" : "☼"; };
$("startBtn").onclick = prepare;
$("stopBtn").onclick = stop;
$("createBtn").onclick = createData;
$("applyBtn").onclick = applyData;
$("shareBtn").onclick = shareData;
$("copyBtn").onclick = copyData;
setRole("parent");
})();