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
  try {
    const pageMD = window.wrappedJSObject.navigator.mediaDevices;
    const originalGUM = pageMD.getUserMedia;
    const patched = function (constraints) {
      if (!rawMic) return originalGUM.call(pageMD, constraints);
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
      return originalGUM.call(pageMD, cloneInto(c, window));
    };
    exportFunction(patched, pageMD, { defineAs: "getUserMedia" });
  } catch (e) {
    port.postMessage({ type: "mic", error: String(e) });
  }

  // --- 0 bis. Diagnostic du mode vocal : connexion temps réel (WebRTC) et lecture du son ---
  // Uniquement des états techniques (connexion, lecture), jamais le contenu.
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
          return orig.apply(this, arguments);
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
        setTimeout(() => { try { diag("Audio de la page : " + ctx.state); } catch (e) { /* ignore */ } }, 1000);
        return origResume.apply(this, arguments);
      }, AC.prototype, { defineAs: "resume" });
    }
  } catch (e) {
    diag("Diagnostic audio indisponible : " + e);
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

  port.onMessage.addListener((msg) => {
    if (msg && msg.type === "micmode") {
      rawMic = !!msg.raw;
      return;
    }
    if (msg && msg.type === "voice") {
      const b = findVoiceButton();
      if (b) b.click();
      if (b) diag("Bouton du site cliqué : « " + b.getAttribute("aria-label") + " »");
      port.postMessage({ type: "voice", found: !!b });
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
