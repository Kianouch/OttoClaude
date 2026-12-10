// Script injecté dans claude.ai par l'appli OttoClaude.
// Il ne lit que la page claude.ai et ne parle qu'à l'appli (messagerie native GeckoView).
(function () {
  "use strict";
  const port = browser.runtime.connectNative("ottoclaude");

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

  new MutationObserver(() => {
    // Début de réponse : on prévient tout de suite ; fin de réponse : on attend qu'elle soit stable.
    const r = currentReply();
    if (r.streaming && !wasStreaming && baseline !== null) {
      wasStreaming = true;
      port.postMessage({ type: "state", state: "thinking" });
    }
    clearTimeout(checkTimer);
    checkTimer = setTimeout(checkReply, 1500);
  }).observe(document.documentElement, {
    childList: true, subtree: true, characterData: true,
    attributes: true, attributeFilter: ["data-is-streaming"]
  });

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
    if (msg && msg.type === "voice") {
      const b = findVoiceButton();
      if (b) b.click();
      port.postMessage({ type: "voice", found: !!b });
    }
  });

  checkUrl();
  setInterval(checkUrl, 2000);
})();
