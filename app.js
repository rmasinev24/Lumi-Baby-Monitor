(() => {
  const $ = id => document.getElementById(id);
  const state = { mode:"parent", peer:null, localStream:null, remoteStream:null, mediaCall:null, talkCall:null, talkStream:null, connected:false, muted:false, night:false, soundCtx:null, soundAnalyser:null, soundRAF:null, motionTimer:null, startAt:null, elapsedTimer:null, peerId:null, calls:[] };
  const toast = msg => { const el=$("toast"); el.textContent=msg; el.classList.add("show"); clearTimeout(toast.t); toast.t=setTimeout(()=>el.classList.remove("show"),2600); };
  const logEvent = msg => { const list=$("eventsList"); const empty=list.querySelector(".empty-event"); if(empty) empty.remove(); const item=document.createElement("div"); item.className="event-item"; const dot=document.createElement("i"); dot.className="event-dot"; const body=document.createElement("div"); body.textContent=msg; const time=document.createElement("small"); time.textContent=new Date().toLocaleTimeString("ru-RU",{hour:"2-digit",minute:"2-digit"}); body.appendChild(time); item.append(dot,body); list.prepend(item); while(list.children.length>8) list.lastChild.remove(); };
  const status = (id, text, online=false) => { const el=$(id); el.innerHTML="<i></i>"+text; el.classList.toggle("online",online); };
  const setMode = mode => { state.mode=mode; document.querySelectorAll(".mode-tab").forEach(b=>b.classList.toggle("active",b.dataset.mode===mode)); $("parentPanel").classList.toggle("active",mode==="parent"); $("cameraPanel").classList.toggle("active",mode==="camera"); };
  document.querySelectorAll(".mode-tab").forEach(b=>b.addEventListener("click",()=>setMode(b.dataset.mode)));
  $("themeBtn").onclick=()=>{document.body.classList.toggle("dark"); $("themeBtn").textContent=document.body.classList.contains("dark")?"☾":"☼";};
  $("nightBtn").onclick=()=>{state.night=!state.night; document.body.classList.toggle("dark",state.night); $("nightBtn").classList.toggle("active",state.night); $("nightBtn").querySelector("small").textContent=state.night?"Включён":"Мягкий экран";};
  $("soundBtn").onclick=()=>{state.muted=!state.muted; $("remoteVideo").muted=state.muted; $("soundBtn").classList.toggle("active",!state.muted); $("soundBtn").querySelector("small").textContent=state.muted?"Выключен":"Включён";};
  $("fullscreenBtn").onclick=()=>{const v=$("remoteVideo"); if(v.requestFullscreen) v.requestFullscreen(); else if(v.webkitEnterFullscreen) v.webkitEnterFullscreen();};
  $("clearEventsBtn").onclick=()=>{$("eventsList").innerHTML='<div class="empty-event">История очищена.</div>';};
  $("stopCameraBtn").onclick=stopCamera;
  $("startCameraBtn").onclick=startCamera;
  $("copyCodeBtn").onclick=async()=>{try{await navigator.clipboard.writeText(state.peerId||"");toast("Код скопирован");}catch(e){toast("Не удалось скопировать код");}};
  $("showQrBtn").onclick=showQr;
  $("closeQrBtn").onclick=()=>$("qrModal").classList.add("hidden");
  $("qrModal").addEventListener("click",e=>{if(e.target===$("qrModal")) $("qrModal").classList.add("hidden");});
  $("connectBtn").onclick=connectToCamera;
  $("talkBtn").onclick=toggleTalk;
  function showPlaceholder(which,show){$(which).classList.toggle("hidden",!show);}
  function peerOptions(){
  return {
    debug: 1,
    config: {
      iceServers: [
        {
          urls: "stun:stun.l.google.com:19302"
        },
        {
          urls: [
            "turn:eu-0.turn.peerjs.com:3478",
            "turn:us-0.turn.peerjs.com:3478"
          ],
          username: "peerjs",
          credential: "peerjsp"
        }
      ],
      sdpSemantics: "unified-plan"
    }
  };
}
  function createPeer(id){return new Peer(id||undefined,peerOptions());}
  async function startCamera(){
    if(!navigator.mediaDevices?.getUserMedia){toast("Откройте сайт по HTTPS и разрешите доступ к камере");return;}
    try{
      $("startCameraBtn").disabled=true;
      state.localStream=await navigator.mediaDevices.getUserMedia({video:{facingMode:"environment",width:{ideal:1280},height:{ideal:720}},audio:{echoCancellation:true,noiseSuppression:true,autoGainControl:true}});
      $("localVideo").srcObject=state.localStream; showPlaceholder("cameraPlaceholder",false);
      state.peer=createPeer();
      state.peer.on("open",id=>{state.peerId=id;$("myPeerId").textContent=id;$("copyCodeBtn").disabled=false;$("showQrBtn").disabled=false;status("cameraStatus","Камера активна",true);toast("Камера готова к подключению");logEvent("Камера запущена");});
      state.peer.on("connection",conn=>{
        conn.on("open",()=>{
          logEvent("Родительское устройство найдено");
          // Camera initiates the media call so the parent does not need to grant microphone access just to watch.
          const outgoing=state.peer.call(conn.peer,state.localStream);
          if(outgoing){state.calls.push(outgoing);outgoing.on("close",()=>{state.connected=false;});}
        });
      });
      state.peer.on("call",call=>{
        // Incoming call is the optional parent-to-camera talkback audio stream.
        call.answer();
        state.calls.push(call);
        call.on("stream",stream=>{
          const audio=document.createElement("audio");audio.autoplay=true;audio.playsInline=true;audio.srcObject=stream;audio.id="talkAudio";document.body.appendChild(audio);audio.play().catch(()=>{});
          logEvent("Подключён обратный звук");
        });
        call.on("close",()=>{const a=$("talkAudio");if(a)a.remove();});
      });
      state.peer.on("error",err=>{console.error(err);toast("Ошибка соединения: "+err.type);logEvent("Ошибка: "+err.type);});
      state.peer.on("disconnected",()=>{status("cameraStatus","Переподключение…",false);state.peer.reconnect();});
      $("stopCameraBtn").disabled=false;
      startSoundMeter(state.localStream,"camera");
      startMotionMeter($("localVideo"));
    }catch(err){$("startCameraBtn").disabled=false;toast(err.name==="NotAllowedError"?"Нет доступа к камере или микрофону":"Не удалось запустить камеру");console.error(err);}
  }
  function stopCamera(){
    if(state.localStream) state.localStream.getTracks().forEach(t=>t.stop());
    if(state.peer) state.peer.destroy();
    state.localStream=null;state.peer=null;state.peerId=null;
    $("localVideo").srcObject=null;showPlaceholder("cameraPlaceholder",true);
    $("myPeerId").textContent="Сначала запустите камеру";$("copyCodeBtn").disabled=true;$("showQrBtn").disabled=true;
    $("startCameraBtn").disabled=false;$("stopCameraBtn").disabled=true;
    status("cameraStatus","Не запущена",false);stopMeters();logEvent("Камера остановлена");
  }
  async function connectToCamera(){
    const id=$("peerCode").value.trim();
    if(!id){toast("Введите код камеры");return;}
    if(!window.Peer){toast("Не загрузилась библиотека соединения");return;}
    try{
      state.peerId=id;
      $("connectBtn").disabled=true;$("connectMessage").textContent="Подключаемся…";
      if(state.peer)state.peer.destroy();
      state.peer=createPeer();
      // Сначала регистрируем обработчик видеозвонка
state.peer.on("call",call=>{
  call.answer();
  attachCall(call);
});

state.peer.on("open",()=>{
  const conn=state.peer.connect(id,{reliable:true});

  conn.on("open",()=>{
    state.cameraConn=conn;
    $("connectMessage").textContent="Устройство найдено, ожидаем видеопоток…";
    logEvent("Найдено устройство-камера");
  });

  conn.on("error",err=>{
    console.error("PeerJS DataConnection:",err);
    $("connectBtn").disabled=false;
    $("connectMessage").textContent="Ошибка: "+(err.type||err.message);
    toast("Ошибка связи: "+(err.type||"unknown"));
    logEvent("Ошибка DataConnection: "+(err.type||err.message));
  });
});
      state.peer.on("error",err=>{console.error(err);$("connectBtn").disabled=false;$("connectMessage").textContent="Не удалось подключиться: "+err.type;toast("Ошибка подключения");});
      state.peer.on("disconnected",()=>{status("parentStatus","Соединение потеряно",false);$("connectionQuality").textContent="Нет соединения";});
    }catch(e){$("connectBtn").disabled=false;toast("Ошибка: "+e.message);}
  }
  function attachCall(call){
    state.mediaCall=call;
    call.on("stream",stream=>{state.remoteStream=stream;$("remoteVideo").srcObject=stream;$("remoteVideo").muted=state.muted;showPlaceholder("videoPlaceholder",false);status("parentStatus","Подключено",true);$("liveLabel").textContent="LIVE";$("connectionQuality").textContent="Прямая трансляция";$("connectMessage").textContent="Камера подключена.";state.connected=true;state.startAt=Date.now();startElapsed();startSoundMeter(stream,"parent");startMotionMeter($("remoteVideo"));logEvent("Камера Мирославы подключена");$("connectBtn").disabled=false;});
    call.on("close",()=>{state.connected=false;$("remoteVideo").srcObject=null;showPlaceholder("videoPlaceholder",true);status("parentStatus","Отключено",false);$("liveLabel").textContent="ОЖИДАНИЕ";$("connectionQuality").textContent="Ожидаем соединение";stopMeters();logEvent("Соединение завершено");});
    call.on("error",e=>{console.error(e);$("connectBtn").disabled=false;toast("Ошибка видеосвязи");});
  }
  async function toggleTalk(){
    if(!state.connected||!state.peerId){toast("Сначала подключите камеру");return;}
    if(state.talkStream){state.talkStream.getTracks().forEach(t=>t.stop());state.talkStream=null;$("talkBtn").classList.remove("active");$("talkBtn").querySelector("small").textContent="Нажмите для связи";toast("Микрофон выключен");return;}
    try{
      state.talkStream=await navigator.mediaDevices.getUserMedia({audio:{echoCancellation:true,noiseSuppression:true},video:false});
      const call=state.peer.call($("peerCode").value.trim(),state.talkStream);
      if(!call)throw new Error("Не удалось отправить звук");
      state.talkCall=call;$("talkBtn").classList.add("active");$("talkBtn").querySelector("small").textContent="Микрофон включён";toast("Говорите — вас слышно");logEvent("Включена обратная голосовая связь");
      call.on("close",()=>{if(state.talkStream)state.talkStream.getTracks().forEach(t=>t.stop());state.talkStream=null;$("talkBtn").classList.remove("active");});
    }catch(e){toast("Не удалось включить микрофон: "+e.message);if(state.talkStream)state.talkStream.getTracks().forEach(t=>t.stop());state.talkStream=null;}
  }
  function showQr(){
    if(!state.peerId)return;
    $("qrCode").innerHTML="";$("qrModalCode").innerHTML="";
    const url=new URL(location.href);url.searchParams.set("camera",state.peerId);
    if(window.QRCode){new QRCode($("qrCode"),{text:url.href,width:140,height:140,colorDark:"#322b48",colorLight:"#ffffff"});new QRCode($("qrModalCode"),{text:url.href,width:190,height:190,colorDark:"#322b48",colorLight:"#ffffff"});}
    $("qrModalId").textContent=state.peerId;$("qrWrap").classList.remove("hidden");$("qrModal").classList.remove("hidden");
  }
  function startElapsed(){clearInterval(state.elapsedTimer);state.elapsedTimer=setInterval(()=>{if(!state.startAt)return;const s=Math.floor((Date.now()-state.startAt)/1000);$("elapsed").textContent=String(Math.floor(s/60)).padStart(2,"0")+":"+String(s%60).padStart(2,"0");},1000);}
  function startSoundMeter(stream,role){
    try{
      if(state.soundCtx)state.soundCtx.close();
      const ctx=new (window.AudioContext||window.webkitAudioContext)();const source=ctx.createMediaStreamSource(stream);const analyser=ctx.createAnalyser();analyser.fftSize=256;source.connect(analyser);state.soundCtx=ctx;state.soundAnalyser=analyser;
      const data=new Uint8Array(analyser.frequencyBinCount);let lastAlert=0;
      const tick=()=>{if(!state.soundAnalyser)return;analyser.getByteFrequencyData(data);let avg=data.reduce((a,b)=>a+b,0)/data.length;let level=Math.min(100,Math.round(avg*1.65));$("soundMeter").style.width=level+"%";$("soundState").textContent=level>32?"Активность":"Тихо";$("soundActivity").textContent=level>32?"Обнаружен звук":"Звуковой фон спокойный";if(level>62&&Date.now()-lastAlert>12000){lastAlert=Date.now();logEvent("Повышенная звуковая активность");}state.soundRAF=requestAnimationFrame(tick);};tick();
    }catch(e){console.warn("Sound meter unavailable",e);}
  }
  function startMotionMeter(video){
    clearInterval(state.motionTimer);let previous=null;const canvas=document.createElement("canvas");canvas.width=80;canvas.height=45;const ctx=canvas.getContext("2d",{willReadFrequently:true});let last=0;
    state.motionTimer=setInterval(()=>{if(!video||video.readyState<2||video.videoWidth===0)return;try{ctx.drawImage(video,0,0,80,45);const frame=ctx.getImageData(0,0,80,45).data;if(previous){let diff=0;for(let i=0;i<frame.length;i+=16)diff+=Math.abs(frame[i]-previous[i])+Math.abs(frame[i+1]-previous[i+1])+Math.abs(frame[i+2]-previous[i+2]);const score=Math.min(100,Math.round(diff/(frame.length/16)/2.3));$("motionMeter").style.width=score+"%";$("motionState").textContent=score>23?"Изменения":"Спокойно";$("motionActivity").textContent=score>23?"Изображение меняется":"Кадр стабилен";if(score>55&&Date.now()-last>15000){last=Date.now();logEvent("Обнаружено изменение изображения");}}previous=new Uint8ClampedArray(frame);}catch(e){}},1200);
  }
  function stopMeters(){if(state.soundRAF)cancelAnimationFrame(state.soundRAF);if(state.soundCtx){state.soundCtx.close();state.soundCtx=null;}clearInterval(state.motionTimer);$("soundMeter").style.width="0";$("motionMeter").style.width="0";$("soundActivity").textContent="Ожидание аудиопотока";$("motionActivity").textContent="Ожидание камеры";$("soundState").textContent="—";$("motionState").textContent="—";}
  // Camera deep link: ?camera=PEER_ID opens the parent station with the code prefilled.
  const cameraParam=new URLSearchParams(location.search).get("camera");
  if(cameraParam){$("peerCode").value=cameraParam;setMode("parent");$("connectMessage").textContent="Код камеры получен из QR-кода. Нажмите «Подключить»."; }
  if("serviceWorker" in navigator && location.protocol.startsWith("http")) navigator.serviceWorker.register("./sw.js").catch(console.warn);
  if(location.protocol==="file:")toast("Для камеры и WebRTC откройте сайт через HTTPS (GitHub Pages).");
})();
