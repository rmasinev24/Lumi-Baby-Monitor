(() => {
  const $ = id => document.getElementById(id);
  const state = {
    mode:"parent", peer:null, localStream:null, remoteStream:null,
    mediaCall:null, talkCall:null, talkStream:null, connected:false,
    muted:false, night:false, soundCtx:null, soundAnalyser:null,
    soundRAF:null, motionTimer:null, startAt:null, elapsedTimer:null,
    peerId:null, calls:[], monitorAudioContext:null, monitorAudioStream:null,
    callTimeout:null
  };

  const toast = msg => {
    const el=$("toast"); el.textContent=msg; el.classList.add("show");
    clearTimeout(toast.t); toast.t=setTimeout(()=>el.classList.remove("show"),2800);
  };
  const logEvent = msg => {
    const list=$("eventsList");
    const empty=list.querySelector(".empty-event");
    if(empty) empty.remove();
    const item=document.createElement("div"); item.className="event-item";
    const dot=document.createElement("i"); dot.className="event-dot";
    const body=document.createElement("div"); body.textContent=msg;
    const time=document.createElement("small");
    time.textContent=new Date().toLocaleTimeString("ru-RU",{hour:"2-digit",minute:"2-digit"});
    body.appendChild(time); item.append(dot,body); list.prepend(item);
    while(list.children.length>8) list.lastChild.remove();
  };
  const status = (id,text,online=false) => {
    const el=$(id); el.innerHTML="<i></i>"+text; el.classList.toggle("online",online);
  };
  const setMode = mode => {
    state.mode=mode;
    document.querySelectorAll(".mode-tab").forEach(b=>b.classList.toggle("active",b.dataset.mode===mode));
    $("parentPanel").classList.toggle("active",mode==="parent");
    $("cameraPanel").classList.toggle("active",mode==="camera");
  };
  document.querySelectorAll(".mode-tab").forEach(b=>b.addEventListener("click",()=>setMode(b.dataset.mode)));
  $("themeBtn").onclick=()=>{
    document.body.classList.toggle("dark");
    $("themeBtn").textContent=document.body.classList.contains("dark")?"☾":"☼";
  };
  $("nightBtn").onclick=()=>{
    state.night=!state.night; document.body.classList.toggle("dark",state.night);
    $("nightBtn").classList.toggle("active",state.night);
    $("nightBtn").querySelector("small").textContent=state.night?"Включён":"Мягкий экран";
  };
  $("soundBtn").onclick=()=>{
    state.muted=!state.muted; $("remoteVideo").muted=state.muted;
    $("soundBtn").classList.toggle("active",!state.muted);
    $("soundBtn").querySelector("small").textContent=state.muted?"Выключен":"Включён";
  };
  $("fullscreenBtn").onclick=()=>{
    const v=$("remoteVideo");
    if(v.requestFullscreen) v.requestFullscreen();
    else if(v.webkitEnterFullscreen) v.webkitEnterFullscreen();
  };
  $("clearEventsBtn").onclick=()=>{$("eventsList").innerHTML='<div class="empty-event">История очищена.</div>';};
  $("stopCameraBtn").onclick=stopCamera;
  $("startCameraBtn").onclick=startCamera;
  $("copyCodeBtn").onclick=async()=>{
    try{await navigator.clipboard.writeText(state.peerId||"");toast("Код скопирован");}
    catch(e){toast("Не удалось скопировать код");}
  };
  $("showQrBtn").onclick=showQr;
  $("closeQrBtn").onclick=()=>$("qrModal").classList.add("hidden");
  $("qrModal").addEventListener("click",e=>{if(e.target===$("qrModal")) $("qrModal").classList.add("hidden");});
  $("connectBtn").onclick=connectToCamera;
  $("talkBtn").onclick=toggleTalk;

  function showPlaceholder(which,show){$(which).classList.toggle("hidden",!show);}

  function peerOptions(){
    return {
      debug:1,
      config:{
        iceServers:[
          {urls:"stun:stun.l.google.com:19302"},
          {
            urls:["turn:eu-0.turn.peerjs.com:3478","turn:us-0.turn.peerjs.com:3478"],
            username:"peerjs",
            credential:"peerjsp"
          }
        ],
        sdpSemantics:"unified-plan"
      }
    };
  }
  function createPeer(id){return new Peer(id||undefined,peerOptions());}

  async function startCamera(){
    if(!navigator.mediaDevices?.getUserMedia){
      toast("Откройте сайт по HTTPS и разрешите доступ к камере"); return;
    }
    try{
      $("startCameraBtn").disabled=true;
      state.localStream=await navigator.mediaDevices.getUserMedia({
        video:{facingMode:"environment",width:{ideal:1280},height:{ideal:720}},
        audio:{echoCancellation:true,noiseSuppression:true,autoGainControl:true}
      });
      $("localVideo").srcObject=state.localStream;
      showPlaceholder("cameraPlaceholder",false);
      state.peer=createPeer();

      state.peer.on("call",call=>{
        const kind=call.metadata&&call.metadata.kind;
        if(kind==="monitor"){
          logEvent("Получен запрос видеомонитора");
          call.answer(state.localStream);
          state.calls.push(call);
          call.on("error",err=>{
            console.error("Camera monitor call:",err);
            logEvent("Ошибка видеосвязи: "+(err.type||err.message||"unknown"));
          });
          call.on("close",()=>{state.connected=false;logEvent("Видеосоединение закрыто");});
          return;
        }
        if(kind==="talkback"){
          logEvent("Получен запрос обратной связи");
          call.answer();
          state.calls.push(call);
          call.on("stream",stream=>{
            let audio=$("talkAudio");
            if(!audio){
              audio=document.createElement("audio"); audio.autoplay=true;
              audio.playsInline=true; audio.id="talkAudio"; document.body.appendChild(audio);
            }
            audio.srcObject=stream; audio.play().catch(()=>{});
            logEvent("Подключён обратный звук");
          });
          call.on("close",()=>{
            const a=$("talkAudio");
            if(a){a.pause();a.srcObject=null;a.remove();}
          });
          call.on("error",err=>{
            console.error("Talkback call:",err);
            logEvent("Ошибка обратного звука: "+(err.type||err.message||"unknown"));
          });
          return;
        }
        call.answer();
        call.on("stream",stream=>{
          let audio=$("talkAudio");
          if(!audio){
            audio=document.createElement("audio");audio.autoplay=true;
            audio.playsInline=true;audio.id="talkAudio";document.body.appendChild(audio);
          }
          audio.srcObject=stream;audio.play().catch(()=>{});
        });
      });

      state.peer.on("open",id=>{
        state.peerId=id; $("myPeerId").textContent=id;
        $("copyCodeBtn").disabled=false; $("showQrBtn").disabled=false;
        status("cameraStatus","Камера активна",true);
        toast("Камера готова к подключению"); logEvent("Камера запущена");
      });
      state.peer.on("error",err=>{
        console.error("Camera PeerJS error:",err);
        toast("Ошибка соединения: "+(err.type||"unknown"));
        logEvent("Ошибка PeerJS камеры: "+(err.type||err.message||"unknown"));
      });
      state.peer.on("disconnected",()=>{
        status("cameraStatus","Переподключение…",false);
        try{state.peer.reconnect();}catch(e){console.error("Peer reconnect:",e);}
      });

      $("stopCameraBtn").disabled=false;
      startSoundMeter(state.localStream,"camera");
      startMotionMeter($("localVideo"));
    }catch(err){
      $("startCameraBtn").disabled=false;
      toast(err.name==="NotAllowedError"?"Нет доступа к камере или микрофону":"Не удалось запустить камеру");
      console.error(err);
    }
  }

  function stopCamera(){
    state.calls.forEach(call=>{try{call.close();}catch(e){}});
    state.calls=[];
    if(state.localStream) state.localStream.getTracks().forEach(t=>t.stop());
    if(state.peer) state.peer.destroy();
    state.localStream=null; state.peer=null; state.peerId=null;
    $("localVideo").srcObject=null; showPlaceholder("cameraPlaceholder",true);
    $("myPeerId").textContent="Сначала запустите камеру";
    $("copyCodeBtn").disabled=true; $("showQrBtn").disabled=true;
    $("startCameraBtn").disabled=false; $("stopCameraBtn").disabled=true;
    status("cameraStatus","Не запущена",false);
    stopMeters(); logEvent("Камера остановлена");
  }

  function createSilentAudioStream(){
    const AudioCtx=window.AudioContext||window.webkitAudioContext;
    if(!AudioCtx) throw new Error("Web Audio API недоступен");
    const ctx=new AudioCtx();
    const oscillator=ctx.createOscillator();
    const gain=ctx.createGain();
    const destination=ctx.createMediaStreamDestination();
    gain.gain.value=0;
    oscillator.connect(gain); gain.connect(destination); oscillator.start();
    state.monitorAudioContext=ctx; state.monitorAudioStream=destination.stream;
    return destination.stream;
  }
  function stopMonitorAudio(){
    if(state.monitorAudioStream) state.monitorAudioStream.getTracks().forEach(t=>t.stop());
    if(state.monitorAudioContext){state.monitorAudioContext.close().catch(()=>{});state.monitorAudioContext=null;}
    state.monitorAudioStream=null;
  }

  async function connectToCamera(){
    const id=$("peerCode").value.trim();
    if(!id){toast("Введите код камеры");return;}
    if(!window.Peer){toast("Не загрузилась библиотека соединения");return;}
    try{
      $("connectBtn").disabled=true;
      $("connectMessage").textContent="Подключаемся к серверу…";
      state.connected=false;
      clearTimeout(state.callTimeout);
      if(state.peer) state.peer.destroy();
      stopMonitorAudio();
      state.peer=createPeer();

      state.peer.on("call",call=>{
        if(call.metadata&&call.metadata.kind==="talkback"){
          call.answer();
          call.on("stream",stream=>{
            let audio=$("parentTalkAudio");
            if(!audio){
              audio=document.createElement("audio");audio.id="parentTalkAudio";
              audio.autoplay=true;audio.playsInline=true;document.body.appendChild(audio);
            }
            audio.srcObject=stream;audio.play().catch(()=>{});
          });
          return;
        }
        call.answer();
        attachCall(call);
      });

      state.peer.on("open",()=>{
        $("connectMessage").textContent="Сервер найден. Запрашиваем видеопоток…";
        const offerStream=createMonitorOfferStream();
        const call=state.peer.call(id,offerStream,{metadata:{kind:"monitor",version:"0.1.3"}});
        if(!call) throw new Error("PeerJS не создал MediaConnection");
        state.mediaCall=call;
        attachCall(call);
        state.callTimeout=setTimeout(()=>{
          if(!state.connected){
            $("connectBtn").disabled=false;
            $("connectMessage").textContent="Нет видеопотока. Проверьте камеру и сеть.";
            toast("Камера не ответила за 25 секунд");
            logEvent("Тайм-аут ожидания видеопотока");
            try{call.close();}catch(e){}
            stopMonitorAudio();
          }
        },25000);
      });

      state.peer.on("error",err=>{
        console.error("Parent PeerJS error:",err);
        $("connectBtn").disabled=false;
        const reason=err.type||err.message||"unknown";
        $("connectMessage").textContent="Ошибка PeerJS: "+reason;
        toast("Ошибка подключения: "+reason);
        logEvent("Ошибка PeerJS родителя: "+reason);
      });
      state.peer.on("disconnected",()=>{
        status("parentStatus","Потеряна связь с сервером",false);
        $("connectionQuality").textContent="Нет соединения с PeerJS";
        $("connectBtn").disabled=false;
        logEvent("Потеряно соединение с сервером сигнализации");
      });
    }catch(e){
      $("connectBtn").disabled=false;
      $("connectMessage").textContent="Ошибка: "+e.message;
      toast("Ошибка: "+e.message); stopMonitorAudio();
    }
  }

  function attachCall(call){
    state.mediaCall=call;
    call.on("stream",stream=>{
      clearTimeout(state.callTimeout);
      state.remoteStream=stream;
      $("remoteVideo").srcObject=stream;
      $("remoteVideo").muted=state.muted;
      showPlaceholder("videoPlaceholder",false);
      status("parentStatus","Подключено",true);
      $("liveLabel").textContent="LIVE";
      $("connectionQuality").textContent="Видеопоток активен";
      $("connectMessage").textContent="Камера подключена.";
      state.connected=true; state.startAt=Date.now();
      startElapsed(); startSoundMeter(stream,"parent");
      startMotionMeter($("remoteVideo"));
      logEvent("Камера Мирославы подключена");
      $("connectBtn").disabled=false;
      $("remoteVideo").play().catch(err=>console.warn("Remote video playback:",err));
    });
    call.on("close",()=>{
      clearTimeout(state.callTimeout);
      state.connected=false; $("remoteVideo").srcObject=null;
      showPlaceholder("videoPlaceholder",true);
      status("parentStatus","Отключено",false);
      $("liveLabel").textContent="ОЖИДАНИЕ";
      $("connectionQuality").textContent="Ожидаем соединение";
      $("connectBtn").disabled=false; stopMeters(); stopMonitorAudio();
      logEvent("Соединение завершено");
    });
    call.on("error",e=>{
      clearTimeout(state.callTimeout);
      console.error("PeerJS media call error:",e);
      $("connectBtn").disabled=false;
      const reason=e.type||e.message||"unknown";
      $("connectMessage").textContent="Ошибка видеопотока: "+reason;
      toast("Ошибка видеосвязи: "+reason);
      logEvent("Ошибка MediaConnection: "+reason);
      stopMonitorAudio();
    });
    const attachIce=()=>{
      const pc=call.peerConnection;
      if(!pc)return;
      pc.addEventListener("iceconnectionstatechange",()=>{
        const s=pc.iceConnectionState;
        $("connectionQuality").textContent="WebRTC: "+s;
        logEvent("ICE-состояние: "+s);
      });
      pc.addEventListener("icegatheringstatechange",()=>{
        logEvent("ICE gathering: "+pc.iceGatheringState);
      });
    };
    attachIce();
  }

  async function toggleTalk(){
    if(!state.connected||!state.peerId&&!$("peerCode").value.trim()){
      toast("Сначала подключите камеру");return;
    }
    if(state.talkStream){
      state.talkStream.getTracks().forEach(t=>t.stop()); state.talkStream=null;
      if(state.talkCall) state.talkCall.close();
      $("talkBtn").classList.remove("active");
      $("talkBtn").querySelector("small").textContent="Нажмите для связи";
      toast("Микрофон выключен");return;
    }
    try{
      state.talkStream=await navigator.mediaDevices.getUserMedia({
        audio:{echoCancellation:true,noiseSuppression:true},video:false
      });
      const call=state.peer.call($("peerCode").value.trim(),state.talkStream,{
        metadata:{kind:"talkback",version:"0.1.2"}
      });
      if(!call) throw new Error("Не удалось отправить звук");
      state.talkCall=call;
      $("talkBtn").classList.add("active");
      $("talkBtn").querySelector("small").textContent="Микрофон включён";
      toast("Говорите — вас слышно"); logEvent("Включена обратная голосовая связь");
      call.on("close",()=>{
        if(state.talkStream) state.talkStream.getTracks().forEach(t=>t.stop());
        state.talkStream=null; $("talkBtn").classList.remove("active");
      });
      call.on("error",e=>{console.error("Talkback error:",e);toast("Ошибка обратного звука");});
    }catch(e){
      toast("Не удалось включить микрофон: "+e.message);
      if(state.talkStream) state.talkStream.getTracks().forEach(t=>t.stop());
      state.talkStream=null;
    }
  }

  function showQr(){
    if(!state.peerId)return;
    $("qrCode").innerHTML=""; $("qrModalCode").innerHTML="";
    const url=new URL(location.href); url.searchParams.set("camera",state.peerId);
    if(window.QRCode){
      new QRCode($("qrCode"),{text:url.href,width:140,height:140,colorDark:"#322b48",colorLight:"#ffffff"});
      new QRCode($("qrModalCode"),{text:url.href,width:190,height:190,colorDark:"#322b48",colorLight:"#ffffff"});
    }
    $("qrModalId").textContent=state.peerId;
    $("qrWrap").classList.remove("hidden"); $("qrModal").classList.remove("hidden");
  }

  function startElapsed(){
    clearInterval(state.elapsedTimer);
    state.elapsedTimer=setInterval(()=>{
      if(!state.startAt)return;
      const s=Math.floor((Date.now()-state.startAt)/1000);
      $("elapsed").textContent=String(Math.floor(s/60)).padStart(2,"0")+":"+String(s%60).padStart(2,"0");
    },1000);
  }

  function startSoundMeter(stream,role){
    try{
      if(state.soundCtx) state.soundCtx.close();
      const ctx=new (window.AudioContext||window.webkitAudioContext)();
      const source=ctx.createMediaStreamSource(stream);
      const analyser=ctx.createAnalyser(); analyser.fftSize=256; source.connect(analyser);
      state.soundCtx=ctx; state.soundAnalyser=analyser;
      const data=new Uint8Array(analyser.frequencyBinCount); let lastAlert=0;
      const tick=()=>{
        if(!state.soundAnalyser)return;
        analyser.getByteFrequencyData(data);
        const avg=data.reduce((a,b)=>a+b,0)/data.length;
        const level=Math.min(100,Math.round(avg*1.65));
        $("soundMeter").style.width=level+"%";
        $("soundState").textContent=level>32?"Активность":"Тихо";
        $("soundActivity").textContent=level>32?"Обнаружен звук":"Звуковой фон спокойный";
        if(level>62&&Date.now()-lastAlert>12000){lastAlert=Date.now();logEvent("Повышенная звуковая активность");}
        state.soundRAF=requestAnimationFrame(tick);
      };
      tick();
    }catch(e){console.warn("Sound meter unavailable",e);}
  }

  function startMotionMeter(video){
    clearInterval(state.motionTimer);
    let previous=null;
    const canvas=document.createElement("canvas"); canvas.width=80; canvas.height=45;
    const ctx=canvas.getContext("2d",{willReadFrequently:true}); let last=0;
    state.motionTimer=setInterval(()=>{
      if(!video||video.readyState<2||video.videoWidth===0)return;
      try{
        ctx.drawImage(video,0,0,80,45);
        const frame=ctx.getImageData(0,0,80,45).data;
        if(previous){
          let diff=0;
          for(let i=0;i<frame.length;i+=16)
            diff+=Math.abs(frame[i]-previous[i])+Math.abs(frame[i+1]-previous[i+1])+Math.abs(frame[i+2]-previous[i+2]);
          const score=Math.min(100,Math.round(diff/(frame.length/16)/2.3));
          $("motionMeter").style.width=score+"%";
          $("motionState").textContent=score>23?"Изменения":"Спокойно";
          $("motionActivity").textContent=score>23?"Изображение меняется":"Кадр стабилен";
          if(score>55&&Date.now()-last>15000){last=Date.now();logEvent("Обнаружено изменение изображения");}
        }
        previous=new Uint8ClampedArray(frame);
      }catch(e){}
    },1200);
  }

  function stopMeters(){
    if(state.soundRAF)cancelAnimationFrame(state.soundRAF);
    if(state.soundCtx){state.soundCtx.close();state.soundCtx=null;}
    clearInterval(state.motionTimer);
    $("soundMeter").style.width="0"; $("motionMeter").style.width="0";
    $("soundActivity").textContent="Ожидание аудиопотока";
    $("motionActivity").textContent="Ожидание камеры";
    $("soundState").textContent="—"; $("motionState").textContent="—";
  }

  const cameraParam=new URLSearchParams(location.search).get("camera");
  if(cameraParam){
    $("peerCode").value=cameraParam; setMode("parent");
    $("connectMessage").textContent="Код камеры получен из QR-кода. Нажмите «Подключить».";
  }
  if("serviceWorker" in navigator && location.protocol.startsWith("http"))
    navigator.serviceWorker.register("./sw.js").catch(console.warn);
  if(location.protocol==="file:")
    toast("Для камеры и WebRTC откройте сайт через HTTPS (GitHub Pages).");
})();