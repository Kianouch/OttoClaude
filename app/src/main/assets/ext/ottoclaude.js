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
    // Nouvelle conversation affichée : on ne renvoie pas son historique au tableau de bord.
    baseline = null;
    clearTimeout(baselineTimer);
    baselineTimer = setTimeout(() => { baseline = currentReply().text; lastSent = baseline; }, 4000);
  }

  // --- 2. Réponse courte pour le tableau de bord ---
  let baseline = null;   // dernière réponse déjà présente à l'arrivée sur la page
  let lastSent = null;
  let checkTimer = null;

  function currentReply() {
    let nodes = document.querySelectorAll("[data-is-streaming]");
    if (nodes.length === 0) nodes = document.querySelectorAll(".font-claude-response, .font-claude-message");
    if (nodes.length === 0) return { text: "", streaming: false };
    const el = nodes[nodes.length - 1];
    const streaming = el.getAttribute("data-is-streaming") === "true";
    return { text: (el.innerText || "").trim(), streaming: streaming };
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
    if (r.streaming || !r.text || r.text === lastSent || r.text === baseline) return;
    lastSent = r.text;
    port.postMessage({ type: "reply", text: shorten(r.text) });
  }

  new MutationObserver(() => {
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
