(() => {
"use strict";
const $=id=>document.getElementById(id);
let role="parent", pc=null, local=null, socket=null, remote=null, room=localStorage.getItem("lumi05-room")||makeCode(), started=false, makingOffer=false, talkTrack=null;
function makeCode(){return Array.from(crypto.getRandomValues(new Uint8Array(8)),x=>x.toString(16).padStart(2,"0")).join("").slice(0,12).toUpperCase()}
function status(s){$("status").textContent=s}
function showRoom(){$("roomCode").textContent=room}
function setRole(r){role=r;document.querySelectorAll("[data-role]").forEach(b=>b.classList.toggle("active",b.dataset.role===r));$("roleTitle").textContent=r==="camera"?"Камера Мирославы":"Родительский монитор";$("parentControls").classList.toggle("hidden",r!=="parent");$("video").muted=r==="camera"}
function send(data){if(socket?.readyState===WebSocket.OPEN)socket.send(JSON.stringify(data))}
function makePeer(){
 if(pc)pc.close();
 pc=new RTCPeerConnection({iceServers:[]});
 
 pc.ontrack=e=>{remote=e.streams[0];$("video").srcObject=remote;$("video").muted=false;$("video").play().catch(()=>status("Нажмите на видео, чтобы включить звук."));$("soundBtn").disabled=false};
 pc.onconnectionstatechange=()=>status(pc.connectionState==="connected"?"Соединение установлено": "Соединение: "+pc.connectionState);
 pc.oniceconnectionstatechange=()=>{if(pc.iceConnectionState==="failed")status("Не удалось соединиться. Проверьте, что оба iPhone в одной Wi-Fi сети.")};
 return pc;
}
async function waitIce(){
 if(pc.iceGatheringState==="complete")return;
 await new Promise(resolve=>{const timer=setTimeout(resolve,18000);pc.addEventListener("icegatheringstatechange",()=>{if(pc.iceGatheringState==="complete"){clearTimeout(timer);resolve()}},{once:false})});
}
async function createOffer(){
 if(role!=="camera"||!pc||makingOffer)return;
 try{makingOffer=true;const offer=await pc.createOffer();await pc.setLocalDescription(offer);await waitIce();send({type:"offer",sdp:pc.localDescription})}catch(e){status("Ошибка создания соединения: "+e.message)}finally{makingOffer=false}
}
async function handle(data){
 try{
  if(data.type==="ready"){if(role==="camera")await createOffer();return}
  if(data.type==="offer"&&role==="parent"){
   if(!pc)return;
   await pc.setRemoteDescription(data.sdp);
   const answer=await pc.createAnswer();await pc.setLocalDescription(answer);await waitIce();send({type:"answer",sdp:pc.localDescription});return;
  }
  if(data.type==="answer"&&role==="camera"){await pc.setRemoteDescription(data.sdp);return}
 }catch(e){status("Ошибка согласования: "+e.message)}
}
async function start(){
 try{
  if(!window.LUMI_SIGNAL_URL||window.LUMI_SIGNAL_URL.includes("YOUR-WORKER"))throw Error("Сначала настройте адрес сигналинг-сервера в signal-config.js.");
  $("startBtn").disabled=true;
  const constraints=role==="camera"?{video:{facingMode:{ideal:"environment"},width:{ideal:1280},height:{ideal:720}},audio:{echoCancellation:true,noiseSuppression:true,autoGainControl:true}}:{audio:{echoCancellation:true,noiseSuppression:true,autoGainControl:true}};
  local=await navigator.mediaDevices.getUserMedia(constraints);
  if(role==="camera"){$("video").srcObject=local;$("video").muted=true;await $("video").play().catch(()=>{})}
  makePeer();local.getTracks().forEach(t=>pc.addTrack(t,local));
  if(role==="parent"){talkTrack=local.getAudioTracks()[0];talkTrack.enabled=false;$("talkBtn").disabled=false}
  const url=new URL(window.LUMI_SIGNAL_URL);url.searchParams.set("room",room);url.searchParams.set("role",role);
  socket=new WebSocket(url);
  socket.onopen=()=>{started=true;$("stopBtn").disabled=false;status("Сервер сигналинга подключён. Ждём второй iPhone…");send({type:"ready"})};
  socket.onmessage=e=>{try{handle(JSON.parse(e.data))}catch{}};
  socket.onerror=()=>status("Ошибка связи с сервером сигналинга.");
  socket.onclose=()=>{if(started)status("Сигналинг отключён. Нажмите «Запустить» для повтора.")};
 }catch(e){status(e.message);$("startBtn").disabled=false}
}
function stop(){started=false;socket?.close();socket=null;pc?.close();pc=null;local?.getTracks().forEach(t=>t.stop());local=null;remote=null;$("video").srcObject=null;$("startBtn").disabled=false;$("stopBtn").disabled=true;$("soundBtn").disabled=true;$("talkBtn").disabled=true;status("Отключено.")}
document.querySelectorAll("[data-role]").forEach(b=>b.onclick=()=>{if(started)stop();setRole(b.dataset.role)});
$("startBtn").onclick=start;$("stopBtn").onclick=stop;
$("soundBtn").onclick=()=>{$("video").muted=false;$("video").play().catch(()=>{});$("soundBtn").textContent="Звук включён"};
$("talkBtn").onclick=()=>{if(!talkTrack)return;talkTrack.enabled=!talkTrack.enabled;$("talkBtn").textContent=talkTrack.enabled?"Выключить микрофон":"Говорить с малышкой"};
$("newCodeBtn").onclick=()=>{if(started)stop();room=makeCode();localStorage.setItem("lumi05-room",room);showRoom()};
$("copyCodeBtn").onclick=()=>navigator.clipboard.writeText(room).then(()=>status("Код пары скопирован."));
$("saveCodeBtn").onclick=()=>{const v=$("joinCode").value.trim().toUpperCase();if(!/^[A-F0-9]{12}$/.test(v)){status("Введите корректный шестизначный код.");return}if(started)stop();room=v;localStorage.setItem("lumi05-room",room);showRoom();status("Код пары сохранён.")};
showRoom();setRole("parent");
})();