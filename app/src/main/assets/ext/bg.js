// Diagnostic OttoClaude : observe les connexions de claude.ai (dont le WebSocket du mode vocal)
// et envoie un résumé à l'appli (Raccourcis > Audio > Journal de diagnostic). Aucun contenu n'est lu.
const port = browser.runtime.connectNative("ottoclaude_diag");
function log(text) {
  try { port.postMessage({ type: "diag", text: text }); } catch (e) { /* appli fermée */ }
}
const filter = { urls: ["*://claude.ai/*", "*://*.claude.ai/*", "*://*.anthropic.com/*"] };
function shortUrl(u) {
  try { const x = new URL(u); return x.host + x.pathname; } catch (e) { return u; }
}

browser.webRequest.onBeforeRequest.addListener((d) => {
  if (d.type === "websocket") log("WebSocket → " + shortUrl(d.url));
}, filter);

browser.webRequest.onHeadersReceived.addListener((d) => {
  if (d.type !== "websocket" && d.statusCode < 400) return;
  const h = (d.responseHeaders || []).find((x) => x.name.toLowerCase() === "cf-mitigated");
  log((d.type === "websocket" ? "WebSocket " : d.type + " ") + d.statusCode + " " + shortUrl(d.url)
      + (h ? " (Cloudflare : " + h.value + ")" : ""));
}, filter, ["responseHeaders"]);

browser.webRequest.onErrorOccurred.addListener((d) => {
  log("Échec " + d.type + " " + shortUrl(d.url) + " : " + d.error);
}, filter);

log("Diagnostic actif");
