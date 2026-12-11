// Script injecté dans claude.ai par l'appli OttoClaude.
// Il ne lit que la page claude.ai et ne parle qu'à l'appli (messagerie native GeckoView).
(function () {
  "use strict";
  const port = browser.runtime.connectNative("ottoclaude");

  // --- 0. Micro « brut » ---
  // Si la page demande un traitement audio (annulation d'écho, réduction de bruit, gain auto),
  // le moteur ouvre le micro en mode « voix d'appel », qui ne capte rien sur certaines box.
  // On coupe ces traitements pour qu'il ouvre une entrée micro normale (comme Waze ou Maps).
  let rawMic = false;  // désactivé par défaut ; réglable dans l'appli (Raccourcis > Audio)

  // --- 0 ter. Micro coupé pendant que Claude parle (« chacun son tour ») ---
  // Dans la voiture, le micro de la box entend la voix de Claude dans les haut-parleurs :
  // claude.ai croit qu'on lui parle, se coupe et répond à sa propre voix.
  // Tant que la page joue du son, on coupe les pistes micro (elles envoient du silence),
  // puis on les rallume juste après. Réglable dans l'appli (Fonctions automatiques).
  let halfDuplex = true;
  const micTracks = new Set();
  function keepTracks(promise) {
    try {
      promise.then(exportFunction(function (stream) {
        try {
          const tracks = stream.getAudioTracks();
          for (let i = 0; i < tracks.length; i++) micTracks.add(tracks[i]);
        } catch (e) { /* ignore */ }
      }, window));
    } catch (e) { /* ignore */ }
    return promise;
  }
  let micMuted = false;
  function setMicMuted(muted) {
    if (muted === micMuted) return;
    micMuted = muted;
    micTracks.forEach((t) => {
      try {
        if (t.readyState === "ended") micTracks.delete(t);
        else t.enabled = !muted;
      } catch (e) { micTracks.delete(t); }
    });
  }
  try {
    const pageMD = window.wrappedJSObject.navigator.mediaDevices;
    const originalGUM = pageMD.getUserMedia;
    const patched = function (constraints) {
      if (!rawMic) return keepTracks(originalGUM.call(pageMD, constraints));
      let c = {};
      try {
        const src = constraints && constraints.wrappedJSObject ? constraints.wrappedJSObject : constraints;
        c = src ? JSON.parse(JSON.stringify(src)) : {};
      } catch (e) { c = { audio: true }; }
      if (rawMic && c.audio) {
        const a = (typeof c.audio === "object") ? c.audio : {};
        a.echoCancellation = false;
        a.noiseSuppression = false;
        a.autoGainControl = false;
        c.audio = a;
      }
      port.postMessage({ type: "mic", raw: rawMic });
      return keepTracks(originalGUM.call(pageMD, cloneInto(c, window)));
    };
    exportFunction(patched, pageMD, { defineAs: "getUserMedia" });
  } catch (e) {
    port.postMessage({ type: "mic", error: String(e) });
  }

  // --- 0 bis. Diagnostic du mode vocal : connexion temps réel (WebRTC) et lecture du son ---
  // Uniquement des états techniques (connexion, lecture), jamais le contenu.
  // IMPORTANT : dans les fonctions remplacées, toujours appeler l'original avec
  // Reflect.apply(orig, this, arguments). Avec orig.apply(this, arguments), c'est le apply de la
  // PAGE qui lit « arguments » (objet du script de l'extension) : Firefox l'interdit
  // (« Permission denied to access property "length" »), l'appel échoue et la page casse.
  // C'est ce qui empêchait AudioContext.resume() de marcher en 0.15-0.17 (mode vocal « déconnecté »).
  function diag(text) { try { port.postMessage({ type: "diag", text: text }); } catch (e) { /* ignore */ } }
  try {
    const PC = window.wrappedJSObject.RTCPeerConnection;
    if (PC) {
      const seen = new WeakSet();
      const watch = (pc) => {
        if (seen.has(pc)) return;
        seen.add(pc);
        diag("WebRTC : connexion créée");
        pc.addEventListener("connectionstatechange", () => diag("WebRTC : " + pc.connectionState));
        pc.addEventListener("iceconnectionstatechange", () => diag("WebRTC ICE : " + pc.iceConnectionState));
      };
      ["setLocalDescription", "setRemoteDescription"].forEach((name) => {
        const orig = PC.prototype[name];
        exportFunction(function () {
          try { watch(this); } catch (e) { /* ignore */ }
          return Reflect.apply(orig, this, arguments);
        }, PC.prototype, { defineAs: name });
      });
    } else {
      diag("WebRTC absent du moteur");
    }
  } catch (e) {
    diag("Diagnostic WebRTC indisponible : " + e);
  }
  try {
    const AC = window.wrappedJSObject.AudioContext;
    if (AC) {
      const origResume = AC.prototype.resume;
      exportFunction(function () {
        const ctx = this;
        let t0 = 0;
        try {
          t0 = ctx.currentTime;
          diag("Audio : reprise demandée (" + ctx.sampleRate + " Hz, geste actif : " + navigator.userActivation.isActive + ")");
        } catch (e) { /* ignore */ }
        setTimeout(() => {
          try {
            const dt = ctx.currentTime - t0;
            diag("Audio de la page : " + ctx.state + " (" + ctx.sampleRate + " Hz, horloge " + (dt > 0.2 ? "qui avance" : "bloquée") + ")");
          } catch (e) { /* ignore */ }
        }, 1000);
        return Reflect.apply(origResume, this, arguments);
      }, AC.prototype, { defineAs: "resume" });
    }
  } catch (e) {
    diag("Diagnostic audio indisponible : " + e);
  }
  // Son joué par la page (voix de Claude) : on note jusqu'à quand il dure, contexte par contexte.
  const playing = new Map();   // AudioContext (vue de l'extension) -> fin prévue (horloge du contexte)
  try {
    const ABS = window.wrappedJSObject.AudioBufferSourceNode;
    if (ABS) {
      const origStart = ABS.prototype.start;
      exportFunction(function (when) {
        try {
          const ctx = this.context;
          const dur = this.buffer ? this.buffer.duration : 0;
          const begin = Math.max(Number(when) || 0, ctx.currentTime);
          if (dur > 0 && dur < 120) {
            const end = begin + dur;
            if (!playing.has(ctx) || playing.get(ctx) < end) playing.set(ctx, end);
          }
        } catch (e) { /* ignore */ }
        return Reflect.apply(origStart, this, arguments);
      }, ABS.prototype, { defineAs: "start" });
    }
  } catch (e) {
    diag("Suivi de la voix de Claude indisponible : " + e);
  }
  function pageIsSpeaking() {
    let speaking = false;
    playing.forEach((end, ctx) => {
      try {
        if (ctx.state === "closed") { playing.delete(ctx); return; }
        if (ctx.currentTime < end + 0.35) speaking = true;
      } catch (e) { playing.delete(ctx); }
    });
    return speaking;
  }

  // Messages d'erreur et d'avertissement de claude.ai liés à l'audio (pas le contenu des conversations).
  try {
    const pc = window.wrappedJSObject.console;
    ["warn", "error"].forEach((level) => {
      const orig = pc[level];
      exportFunction(function () {
        try {
          const parts = [];
          for (let i = 0; i < arguments.length && i < 3; i++) {
            const a = arguments[i];
            let t = "";
            try {
              t = typeof a === "string" ? a : (a && a.message) ? (a.name ? a.name + ": " : "") + a.message : JSON.stringify(a);
            } catch (x) { t = String(a); }
            if (t) parts.push(String(t));
          }
          const text = parts.join(" ").replace(/\s+/g, " ").slice(0, 300);
          if (/audio|voice|vocal|micro|mic\b|webrtc|websocket|speech|dictat|context|track|opus|encoder|recorder|player|getusermedia|notallowed|notsupported|notreadable/i.test(text)) {
            diag("Console " + level + " : " + text);
          }
        } catch (e) { /* ignore */ }
        return Reflect.apply(orig, this, arguments);
      }, pc, { defineAs: level });
    });
  } catch (e) {
    diag("Capture de la console indisponible : " + e);
  }

  // Test du son lancé depuis l'appli (Raccourcis > Audio) : horloge audio, bip, micro + Web Audio.
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  async function audioSelfTest() {
    const W = window.wrappedJSObject;
    try {
      const MR = W.MediaRecorder;
      diag("Test : AudioEncoder " + (typeof W.AudioEncoder !== "undefined" ? "oui" : "non")
          + ", MediaRecorder webm/opus " + (!!MR && MR.isTypeSupported("audio/webm;codecs=opus") ? "oui" : "non")
          + ", ogg/opus " + (!!MR && MR.isTypeSupported("audio/ogg;codecs=opus") ? "oui" : "non")
          + ", AudioWorklet " + (typeof W.AudioWorkletNode !== "undefined" ? "oui" : "non")
          + ", WebRTC " + (typeof W.RTCPeerConnection !== "undefined" ? "oui" : "non"));
    } catch (e) { diag("Test : fonctions illisibles (" + e + ")"); }
    for (const rate of [0, 16000, 24000]) {
      let ctx = null;
      try {
        ctx = rate ? new AudioContext({ sampleRate: rate }) : new AudioContext();
        await Promise.race([ctx.resume(), sleep(1500)]);
        if (!rate) {
          const osc = ctx.createOscillator();
          const g = ctx.createGain();
          g.gain.value = 0.15;
          osc.frequency.value = 660;
          osc.connect(g).connect(ctx.destination);
          osc.start();
          osc.stop(ctx.currentTime + 0.4);
        }
        const t0 = ctx.currentTime;
        await sleep(1000);
        const dt = ctx.currentTime - t0;
        diag("Test son " + (rate ? rate + " Hz" : "par défaut (" + ctx.sampleRate + " Hz)") + " : " + ctx.state
            + ", horloge " + (dt > 0.5 ? "OK" : "BLOQUÉE") + " (" + dt.toFixed(2) + " s en 1 s)");
      } catch (e) {
        diag("Test son " + (rate || "par défaut") + " : erreur " + e);
      }
      try { if (ctx) await ctx.close(); } catch (e) { /* ignore */ }
    }
    // Comme le mode vocal : micro avec traitement (écho, volume auto) + Web Audio.
    let stream = null, ctx = null;
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: !rawMic, noiseSuppression: !rawMic, autoGainControl: !rawMic } });
      const track = stream.getAudioTracks()[0];
      let st = {};
      try { st = track.getSettings(); } catch (e) { /* ignore */ }
      diag("Test micro : ouvert (« " + track.label + " », " + (st.sampleRate || "?") + " Hz, écho " + st.echoCancellation + ")");
      ctx = new AudioContext();
      await Promise.race([ctx.resume(), sleep(1500)]);
      const src = ctx.createMediaStreamSource(stream);
      const an = ctx.createAnalyser();
      an.fftSize = 2048;
      src.connect(an);
      const buf = new Float32Array(an.fftSize);
      const t0 = ctx.currentTime;
      let peak = 0;
      for (let i = 0; i < 15; i++) {
        await sleep(100);
        an.getFloatTimeDomainData(buf);
        for (let j = 0; j < buf.length; j++) peak = Math.max(peak, Math.abs(buf[j]));
      }
      const dt = ctx.currentTime - t0;
      diag("Test micro + Web Audio : " + ctx.state + ", horloge " + (dt > 0.7 ? "OK" : "BLOQUÉE")
          + " (" + dt.toFixed(2) + " s en 1,5 s), niveau max " + Math.round(peak * 100) + " %");
    } catch (e) {
      diag("Test micro + Web Audio : erreur " + e);
    }
    try { if (stream) stream.getTracks().forEach((t) => t.stop()); } catch (e) { /* ignore */ }
    try { if (ctx) await ctx.close(); } catch (e) { /* ignore */ }
    diag("Test du son de la page : terminé");
  }

  ["playing", "error"].forEach((ev) => {
    document.addEventListener(ev, (e) => {
      const t = e.target;
      if (!t || !/^(AUDIO|VIDEO)$/.test(t.tagName || "")) return;
      diag("Son " + t.tagName.toLowerCase() + " : " + (ev === "error" && t.error ? "erreur " + t.error.code : ev));
    }, true);
  });

  // --- 1. Mémoriser la conversation en cours (pour la rouvrir au prochain lancement) ---
  let lastHref = "";
  let baselineTimer = null;
  function checkUrl() {
    if (location.href === lastHref) return;
    lastHref = location.href;
    port.postMessage({ type: "url", href: location.href });
    // Nouvelle conversation affichée : on ne renvoie pas son historique (ni au tableau de bord, ni à la voix).
    baseline = null;
    clearTimeout(baselineTimer);
    baselineTimer = setTimeout(() => { baseline = currentReply().text; lastSent = baseline; }, 4000);
  }

  // --- 2. Réponse : version courte (tableau de bord) et complète (lecture à voix haute) ---
  let baseline = null;   // dernière réponse déjà présente à l'arrivée sur la page
  let lastSent = null;
  let wasStreaming = false;
  let checkTimer = null;

  function currentReply() {
    let nodes = document.querySelectorAll("[data-is-streaming]");
    if (nodes.length === 0) nodes = document.querySelectorAll(".font-claude-response, .font-claude-message");
    if (nodes.length === 0) return { text: "", streaming: false, el: null };
    const el = nodes[nodes.length - 1];
    const streaming = el.getAttribute("data-is-streaming") === "true";
    return { text: (el.innerText || "").trim(), streaming: streaming, el: el };
  }

  // Texte lisible à voix haute : sans blocs de code, sans adresses web, sans symboles Markdown.
  function forSpeech(el, text) {
    let t = text;
    if (el) {
      const clone = el.cloneNode(true);
      clone.querySelectorAll("pre").forEach((p) => p.replaceWith(" (bloc de code) "));
      t = (clone.innerText || clone.textContent || text);
    }
    return t.replace(/https?:\/\/\S+/g, " (lien) ")
            .replace(/[*_`#>|~\[\]]/g, " ")
            .replace(/[ \t]+/g, " ")
            .replace(/\n{2,}/g, "\n")
            .trim();
  }

  function shorten(text) {
    let t = text.replace(/[*_`#>|~\[\]]/g, " ").replace(/\s+/g, " ").trim();
    const m = t.match(/^(.{8,}?[.!?…])(\s|$)/);
    if (m) t = m[1];
    if (t.length > 80) t = t.slice(0, 77).replace(/\s+\S*$/, "") + "…";
    return t;
  }

  function checkReply() {
    if (baseline === null) return;
    const r = currentReply();
    if (r.streaming) {
      if (!wasStreaming) port.postMessage({ type: "state", state: "thinking" });
      wasStreaming = true;
      return;
    }
    wasStreaming = false;
    if (!r.text || r.text === lastSent || r.text === baseline) return;
    lastSent = r.text;
    if (voiceOn) return;   // mode vocal : claude.ai lit déjà sa réponse (sinon double voix)
    port.postMessage({ type: "reply", text: shorten(r.text), full: forSpeech(r.el, r.text) });
  }

  const observer = new MutationObserver(() => {
    // Début de réponse : on prévient tout de suite ; fin de réponse : on attend qu'elle soit stable.
    const r = currentReply();
    if (r.streaming && !wasStreaming && baseline !== null) {
      wasStreaming = true;
      port.postMessage({ type: "state", state: "thinking" });
    }
    clearTimeout(checkTimer);
    checkTimer = setTimeout(checkReply, 1500);
  });
  function startObserver() {
    observer.observe(document.documentElement, {
      childList: true, subtree: true, characterData: true,
      attributes: true, attributeFilter: ["data-is-streaming"]
    });
  }
  if (document.documentElement) startObserver();
  else document.addEventListener("DOMContentLoaded", startObserver);

  // --- 3. Bouton « mode vocal » de l'appli : on clique sur celui du site ---
  function findVoiceButton() {
    const buttons = Array.from(document.querySelectorAll("button[aria-label]"));
    const label = (b) => b.getAttribute("aria-label") || "";
    const strict = /voice mode|mode vocal|conversation vocale|start voice|voice conversation/i;
    const loose = /voice|vocal|voix/i;
    return buttons.find((b) => strict.test(label(b)))
        || buttons.find((b) => loose.test(label(b)) && !/dict/i.test(label(b)));
  }

  // Mode vocal en cours : la barre du bas affiche un bouton « Arrêter » (texte, pas seulement une icône).
  function findVoiceStopButton() {
    const buttons = Array.from(document.querySelectorAll("button"));
    return buttons.find((b) => {
      const text = (b.textContent || "").replace(/[•.…\s]+/g, " ").trim();
      const label = b.getAttribute("aria-label") || "";
      if (/(end|stop|exit|quit|leave).*voice|(arrêter|quitter|terminer|fermer).*(vocal|voix)/i.test(label)) return true;
      return /^(arrêter|stop|end|terminer)$/i.test(text) && b.offsetParent !== null;
    }) || null;
  }

  let voiceOn = false;
  let voiceSeen = 0;      // lectures consécutives qui contredisent l'état connu
  setInterval(() => {
    let now = false;
    try { now = !!findVoiceStopButton(); } catch (e) { /* ignore */ }
    if (now !== voiceOn) {
      voiceSeen++;
      if (voiceSeen >= 2) {
        voiceOn = now;
        voiceSeen = 0;
        port.postMessage({ type: "voicestate", active: voiceOn });
        if (!voiceOn) setMicMuted(false);
      }
    } else {
      voiceSeen = 0;
    }
  }, 600);
  // Chacun son tour : micro coupé tant que la voix de Claude sort des haut-parleurs.
  setInterval(() => setMicMuted(halfDuplex && voiceOn && pageIsSpeaking()), 120);

  function tapInfo(b, out, what) {
    const r = b.getBoundingClientRect();
    const vv = window.visualViewport;
    const scale = vv ? vv.scale : 1;
    const ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
    const x = (r.left + r.width / 2 - ox) * scale, y = (r.top + r.height / 2 - oy) * scale;
    const visible = r.width > 0 && r.height > 0 && x >= 0 && y >= 0
        && x <= (vv ? vv.width * scale : innerWidth) && y <= (vv ? vv.height * scale : innerHeight);
    const name = b.getAttribute("aria-label") || (b.textContent || "").trim();
    if (visible) {
      out.x = x;
      out.y = y;
      out.dpr = window.devicePixelRatio || 1;
      diag(what + " : bouton du site touché (« " + name + " »)");
    } else {
      b.click();
      diag(what + " : bouton du site cliqué hors écran (« " + name + " »)");
    }
  }

  port.onMessage.addListener((msg) => {
    if (msg && msg.type === "micmode") {
      rawMic = !!msg.raw;
      return;
    }
    if (msg && msg.type === "voicequery") {
      port.postMessage({ type: "voicestate", active: voiceOn });
      return;
    }
    if (msg && msg.type === "halfduplex") {
      halfDuplex = !!msg.on;
      if (!halfDuplex) setMicMuted(false);
      return;
    }
    if (msg && msg.type === "selftest") {
      audioSelfTest();
      return;
    }
    if (msg && msg.type === "voice") {
      // Un clic simulé (b.click()) ne compte pas comme un geste de l'utilisateur : Firefox refuse
      // alors de démarrer l'audio de la page (« suspended »). On envoie donc la position du bouton
      // à l'appli, qui simule un vrai toucher sur l'écran. Repli sur le clic si la position est inconnue.
      // Si le mode vocal tourne déjà, on touche « Arrêter » (et pas « Utiliser le mode vocal »,
      // qui lançait une deuxième conversation vocale : double voix).
      const stop = findVoiceStopButton();
      const b = stop || findVoiceButton();
      const out = { type: "voice", found: !!b, stopping: !!stop };
      if (b) tapInfo(b, out, stop ? "Arrêt du mode vocal" : "Démarrage du mode vocal");
      if (stop) setMicMuted(false);
      port.postMessage(out);
    }
  });

  // --- 4. Erreurs de la page, pour le journal de diagnostic ---
  window.addEventListener("error", (e) => {
    port.postMessage({ type: "diag", text: "Erreur page : " + (e.message || "?") });
  });
  window.addEventListener("unhandledrejection", (e) => {
    let r = "?";
    try { r = String(e.reason && (e.reason.message || e.reason)); } catch (x) { /* ignore */ }
    port.postMessage({ type: "diag", text: "Promesse rejetée : " + r.slice(0, 200) });
  });

  checkUrl();
  setInterval(checkUrl, 2000);
})();
