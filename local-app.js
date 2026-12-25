(() => {
"use strict";
const $ = id => document.getElementById(id);
let role = localStorage.getItem("lumi-role") || "parent", pc = null, stream = null, remoteStream = null, scanStream = null, scanFrame = null, qrParts = [], qrIndex = 0, receivedParts = {}, receivedTotal = 0;
const SESSION_KEY = "lumi-local-session-v047";
function saveSession(extra={}) { try { localStorage.setItem(SESSION_KEY, JSON.stringify({role, autoResume:true, savedAt:Date.now(), ...extra})); } catch {} }
const setStatus = message => $("status").textContent = message;
function setRole(next) {
  role = next;
  localStorage.setItem("lumi-role", role);
  saveSession();
  document.querySelectorAll("[data-role]").forEach(b => b.classList.toggle("active", b.dataset.role === role));
  $("roleTitle").textContent = role === "camera" ? "Камера Мирославы" : "Родительский монитор";
  $("createQrBtn").hidden = role !== "camera";
  $("scanBtn").textContent = role === "camera" ? "Сканировать QR ответа" : "Сканировать QR камеры";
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
    saveSession({prepared:true});
    $("stopBtn").disabled = false;
    setStatus(role === "camera" ? "Камера и микрофон готовы." : "Монитор и микрофон готовы. Микрофон родителя включается после подключения вручную в настройках браузера/системы.");
  } catch (error) {
    pc?.close(); pc = null;
    if (stream) stream.getTracks().forEach(t => t.stop()); stream = null;
    $("startBtn").disabled = false;
    $("stopBtn").disabled = true;
    saveSession({prepared:false});
    setStatus("Не удалось автоматически запустить устройство: " + error.message + ". Нажмите «Запустить устройство».");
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
    setStatus(role === "camera" ? "Предложение готово. Покажите QR-код родителю." : "Ответ готов. Покажите QR-код камере.");
    showQR($("outgoing").value, role === "camera" ? "Отсканируйте этот код на iPhone родителя." : "Отсканируйте этот код на iPhone камеры.");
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
function drawQRPart() {
  const target = $("qrCode");
  target.innerHTML = "";
  const payload = "LUMI2|" + (qrIndex+1) + "|" + qrParts.length + "|" + qrParts[qrIndex];
  const qr = window.qrcode(0, "L");
  qr.addData(payload, "Byte");
  qr.make();
  target.innerHTML = qr.createImgTag(5, 3);
  const img = target.querySelector("img");
  img.alt = "QR-фрагмент " + (qrIndex+1);
  img.style.width = "min(300px, 75vw)";
  img.style.height = "auto";
  img.style.imageRendering = "pixelated";
  img.style.display = "block";
  img.style.margin = "0 auto";
  $("qrProgress").textContent = "QR " + (qrIndex+1) + " из " + qrParts.length;
  $("qrPrevBtn").disabled = qrIndex === 0;
  $("qrNextBtn").textContent = qrIndex === qrParts.length-1 ? "Готово" : "Следующий QR";
  $("qrNextBtn").disabled = qrIndex === qrParts.length-1;
}
function showQR(value, caption) {
  const panel = $("qrPanel"), target = $("qrCode");
  target.innerHTML = "";
  panel.hidden = false;
  $("qrCaption").textContent = caption;
  try {
    if (typeof window.qrcode !== "function") throw new Error("QR-библиотека не загрузилась.");
    if (!window.LZString) throw new Error("Библиотека сжатия не загрузилась.");
    const packed = "LUMI1:" + LZString.compressToEncodedURIComponent(value);
    const chunkSize = 1200;
    qrParts = [];
    for (let i=0; i<packed.length; i+=chunkSize) qrParts.push(packed.slice(i,i+chunkSize));
    qrIndex = 0;
    drawQRPart();
    setStatus("Данные разделены на " + qrParts.length + " QR-кодов. Показывайте их по порядку.");
  } catch (e) {
    target.innerHTML = '<div class="qr-error"></div>';
    target.querySelector(".qr-error").textContent = "Ошибка QR: " + (e && e.message ? e.message : String(e));
    setStatus("Не удалось создать QR-код.");
  }
}
async function scanQR() {
  if (!window.jsQR) { setStatus("Сканер QR временно недоступен."); return; }
  $("scanPanel").hidden = false;
  $("scanBtn").disabled = true;
  receivedParts = {}; receivedTotal = 0;
  const video = $("scanVideo");
  try {
    if (role === "camera") {
      if (!stream || !stream.getVideoTracks().length) throw new Error("Сначала подготовьте камеру.");
      video.srcObject = stream;
    } else {
      scanStream = await navigator.mediaDevices.getUserMedia({video:{facingMode:{ideal:"environment"}},audio:false});
      video.srcObject = scanStream;
    }
    await video.play();
    const canvas = document.createElement("canvas"), ctx = canvas.getContext("2d", {willReadFrequently:true});
    let lastValue = "", lastAt = 0;
    const tick = () => {
      if ($("scanPanel").hidden) return;
      if (video.readyState >= 2) {
        canvas.width = video.videoWidth; canvas.height = video.videoHeight;
        ctx.drawImage(video,0,0,canvas.width,canvas.height);
        const frame = ctx.getImageData(0,0,canvas.width,canvas.height);
        const code = window.jsQR(frame.data,frame.width,frame.height,{inversionAttempts:"attemptBoth"});
        if (code && code.data) {
          const raw = code.data;
          const now = Date.now();
          if (raw !== lastValue || now-lastAt > 1200) {
            lastValue = raw; lastAt = now;
            if (raw.startsWith("LUMI2|")) {
              const p = raw.split("|");
              const idx = Number(p[1]), total = Number(p[2]), chunk = p.slice(3).join("|");
              if (Number.isInteger(idx) && Number.isInteger(total) && idx>0 && idx<=total && total<100) {
                receivedTotal = total;
                receivedParts[idx] = chunk;
                const count = Object.keys(receivedParts).length;
                $("scanCaption").textContent = "Получено фрагментов: " + count + " из " + total + ". Переключайте QR на втором телефоне по порядку.";
                setStatus("Получено " + count + " из " + total + " QR-фрагментов.");
                if (count === total) {
                  let packed = "";
                  for (let k=1;k<=total;k++) { if (!receivedParts[k]) return; packed += receivedParts[k]; }
                  let decoded = packed.startsWith("LUMI1:") ? LZString.decompressFromEncodedURIComponent(packed.slice(6)) : null;
                  if (!decoded) { setStatus("Не удалось собрать данные. Повторите сканирование."); return; }
                  finishScan(decoded); return;
                }
              }
            } else if (raw.startsWith("LUMI1:")) {
              const decoded = LZString.decompressFromEncodedURIComponent(raw.slice(6));
              if (decoded) { finishScan(decoded); return; }
            }
          }
        }
      }
      scanFrame = requestAnimationFrame(tick);
    };
    scanFrame = requestAnimationFrame(tick);
    $("scanCaption").textContent = "Наведите камеру на QR-код. Собираем все фрагменты.";
    setStatus("Сканирование QR-фрагментов...");
  } catch (e) { closeScanner(); setStatus("Не удалось запустить сканер: " + e.message); }
}
async function finishScan(value) {
  closeScanner();
  $("incoming").value = value;
  try {
    await applyData();
    if (role === "parent") await createData();
    else setStatus("Ответ получен. Устанавливаем прямое соединение...");
  } catch (e) { setStatus("Ошибка сканирования: " + e.message); }
}
function closeScanner() {
  if (scanFrame) cancelAnimationFrame(scanFrame);
  scanFrame = null;
  if (scanStream) scanStream.getTracks().forEach(t=>t.stop());
  scanStream = null;
  $("scanVideo").srcObject = null;
  $("scanPanel").hidden = true;
  $("scanBtn").disabled = false;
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
  closeScanner();
  $("qrPanel").hidden = true;
  if (pc) pc.close();
  pc = null;
  if (stream) stream.getTracks().forEach(t => t.stop());
  stream = null;
  $("preview").srcObject = null;
  $("outgoing").value = "";
  $("incoming").value = "";
  $("startBtn").disabled = false;
  $("stopBtn").disabled = true;
  saveSession({prepared:false,autoResume:false});
  setStatus("Устройство остановлено. Сохранённый режим можно запустить снова.");
}
document.querySelectorAll("[data-role]").forEach(b => b.addEventListener("click", () => { stop(); setRole(b.dataset.role); }));
$("themeBtn").onclick = () => { document.body.classList.toggle("dark"); $("themeBtn").textContent = document.body.classList.contains("dark") ? "☾" : "☼"; };
$("startBtn").onclick = prepare;
$("stopBtn").onclick = stop;
$("createBtn").onclick = createData;
$("applyBtn").onclick = applyData;
$("shareBtn").onclick = shareData;
$("copyBtn").onclick = copyData;
$("scanBtn").onclick = scanQR;
$("qrPrevBtn").onclick = () => { if (qrIndex>0) { qrIndex--; drawQRPart(); } };
$("qrNextBtn").onclick = () => { if (qrIndex<qrParts.length-1) { qrIndex++; drawQRPart(); } };
$("createQrBtn").onclick = createData;
$("cancelScanBtn").onclick = closeScanner;
setRole(role);
(function restoreSavedSession(){
  const saved = (()=>{try{return JSON.parse(localStorage.getItem(SESSION_KEY)||"null")}catch{return null}})();
  if(saved && saved.role) setRole(saved.role);
  if(saved && saved.autoResume){
    setStatus("Сохранён режим «"+(role==="camera"?"Камера":"Родитель")+"». Пробуем восстановить устройство…");
    window.setTimeout(()=>{ if(!pc && !stream) prepare(); }, 450);
  } else { setStatus("Выберите устройство и нажмите «Запустить устройство»."); }
})();
})();