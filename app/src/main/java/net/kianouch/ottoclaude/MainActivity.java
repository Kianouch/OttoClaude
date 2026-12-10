package net.kianouch.ottoclaude;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebRequestError;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Claude en plein écran pour la box Ottocast (version : voir app/build.gradle).
 *
 * - Moteur GeckoView (Firefox) embarqué : indépendant de la WebView trop ancienne de la box.
 * - Seul claude.ai s'ouvre dans l'appli, et uniquement en HTTPS.
 * - Tous les autres liens partent dans Firefox, ou à défaut dans le navigateur par défaut.
 * - Micro accordé à claude.ai uniquement, caméra jamais.
 * - Thème clair/sombre calé sur le mode jour/nuit d'Android.
 * - Rouvre la dernière conversation, accepte les partages, page « tunnel » hors réseau.
 * - Publie une version courte de chaque réponse comme « titre en cours » (tableau de bord).
 * - Mise à jour intégrée depuis les releases GitHub (voir Updater).
 */
public class MainActivity extends Activity {

    private static final String HOME_URL = "https://claude.ai/new";
    private static final String NATIVE_APP = "ottoclaude";
    private static final String EXT_ID = "ottoclaude@kianouch.net";
    private static final String EXT_URL = "resource://android/assets/ext/";
    private static final String PREFS = "ottoclaude";
    private static final String PREF_LAST_URL = "last_url";
    private static final float FONT_SCALE = 1.15f;
    private static final long DASHBOARD_DURATION_MS = 30_000;

    private static final int REQ_ANDROID_PERMS = 1;
    private static final int REQ_FILE = 2;

    private static final String[] FIREFOX_PACKAGES = {
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus"
    };

    private static GeckoRuntime runtime;

    private GeckoSession session;
    private boolean canGoBack;
    private boolean pageLoaded;
    private String pendingUrl;

    private Updater updater;
    private WebExtension.Port port;
    private MediaSession dashboard;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clearDashboard = this::hideDashboard;

    private GeckoSession.PermissionDelegate.Callback pendingAndroidPerms;
    private FilePrompt pendingFilePrompt;
    private GeckoResult<GeckoSession.PromptDelegate.PromptResponse> pendingFileResult;

    // ------------------------------------------------------------------ cycle de vie

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        if (runtime == null) {
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .javaScriptEnabled(true)
                    .remoteDebuggingEnabled(false)
                    .automaticFontSizeAdjustment(false)
                    .fontSizeFactor(FONT_SCALE)
                    .preferredColorScheme(colorSchemeFor(getResources().getConfiguration()))
                    .build();
            runtime = GeckoRuntime.create(getApplicationContext(), settings);
        } else {
            runtime.getSettings().setPreferredColorScheme(colorSchemeFor(getResources().getConfiguration()));
        }

        session = new GeckoSession();
        session.setNavigationDelegate(new Nav());
        session.setPermissionDelegate(new Perms());
        session.setPromptDelegate(new Prompts());
        session.open(runtime);

        FrameLayout root = new FrameLayout(this);
        GeckoView view = new GeckoView(this);
        view.setSession(session);
        root.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(makeVoiceButton(), voiceButtonParams());
        setContentView(root);

        dashboard = new MediaSession(this, "OttoClaude");

        // Adresse de départ : un partage reçu, sinon la dernière conversation, sinon une nouvelle.
        String start = urlFromIntent(getIntent());
        if (start == null) start = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST_URL, HOME_URL);
        pendingUrl = start;

        // On installe d'abord le petit module qui fait le pont avec claude.ai, puis on charge la page.
        runtime.getWebExtensionController()
                .ensureBuiltIn(EXT_URL, EXT_ID)
                .accept(ext -> {
                    session.getWebExtensionController().setMessageDelegate(ext, new Bridge(), NATIVE_APP);
                    loadPending();
                }, e -> loadPending());

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_ANDROID_PERMS);
        }

        // Mise à jour intégrée : vérification discrète une fois par jour (appui long sur le bouton rond = tout de suite).
        updater = new Updater(this);
        updater.checkDaily(getSharedPreferences(PREFS, MODE_PRIVATE));
    }

    private void loadPending() {
        if (pageLoaded || pendingUrl == null) return;
        pageLoaded = true;
        session.loadUri(pendingUrl);
        pendingUrl = null;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String url = urlFromIntent(intent);
        if (url == null) return;
        if (pageLoaded) session.loadUri(url);
        else pendingUrl = url;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        runtime.getSettings().setPreferredColorScheme(colorSchemeFor(newConfig));
        runtime.configurationChanged(newConfig);
    }

    @Override
    public void onBackPressed() {
        if (canGoBack) session.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (dashboard != null) dashboard.release();
        if (session != null) session.close();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ utilitaires

    /** Thème de claude.ai calé sur le mode nuit d'Android (jour / nuit / auto de la box). */
    private static int colorSchemeFor(Configuration c) {
        int night = c.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES
                ? GeckoRuntimeSettings.COLOR_SCHEME_DARK
                : GeckoRuntimeSettings.COLOR_SCHEME_LIGHT;
    }

    /** Texte ou lien partagé depuis une autre appli : nouvelle conversation pré-remplie. */
    private static String urlFromIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return null;
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text == null || text.toString().trim().isEmpty()) return null;
        return HOME_URL + "?q=" + Uri.encode(text.toString().trim());
    }

    /** Seul claude.ai reste dans l'appli (en HTTPS seulement). Tout le reste part dans le navigateur. */
    private static boolean isInternal(Uri uri) {
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase();
        return host.equals("claude.ai") || host.endsWith(".claude.ai");
    }

    private static boolean isClaudeOrigin(String url) {
        Uri u = Uri.parse(url);
        return "https".equals(u.getScheme()) && isInternal(u);
    }

    /** Ouvre le lien dans Firefox s'il est installé, sinon dans le navigateur par défaut. */
    private void openExternally(Uri uri) {
        for (String pkg : FIREFOX_PACKAGES) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, uri);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                i.setPackage(pkg);
                startActivity(i);
                return;
            } catch (ActivityNotFoundException ignored) {
                // Cette édition de Firefox n'est pas installée : on essaie la suivante.
            }
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, uri);
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (ActivityNotFoundException ignored) {
        }
    }

    // ------------------------------------------------------------------ bouton mode vocal

    private ImageButton makeVoiceButton() {
        ImageButton b = new ImageButton(this);
        b.setImageResource(R.drawable.ic_voice);
        b.setBackgroundResource(R.drawable.btn_voice_bg);
        b.setContentDescription("Mode vocal");
        b.setElevation(dp(4));
        b.setOnClickListener(v -> {
            if (port == null) {
                Toast.makeText(this, "Claude n'est pas encore chargé", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                port.postMessage(new JSONObject().put("type", "voice"));
            } catch (JSONException ignored) {
            }
        });
        b.setOnLongClickListener(v -> {
            updater.check(true);
            return true;
        });
        return b;
    }

    private FrameLayout.LayoutParams voiceButtonParams() {
        int size = dp(52);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size,
                Gravity.END | Gravity.CENTER_VERTICAL);
        lp.setMarginEnd(dp(10));
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ tableau de bord

    /** Publie la réponse courte comme « titre en cours » ; la box la relaie à la voiture. */
    private void showOnDashboard(String text) {
        if (text == null || text.isEmpty()) return;
        dashboard.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, text)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Claude")
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, text)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "Claude")
                .build());
        dashboard.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE)
                .build());
        dashboard.setActive(true);
        handler.removeCallbacks(clearDashboard);
        handler.postDelayed(clearDashboard, DASHBOARD_DURATION_MS);
    }

    /** Rend la main (à Spotify par exemple) au bout de 30 secondes. */
    private void hideDashboard() {
        dashboard.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_STOPPED, 0, 0f)
                .build());
        dashboard.setActive(false);
    }

    // ------------------------------------------------------------------ pont avec claude.ai

    private class Bridge implements WebExtension.MessageDelegate {
        @Override
        public void onConnect(WebExtension.Port p) {
            port = p;
            p.setDelegate(new WebExtension.PortDelegate() {
                @Override
                public void onPortMessage(Object message, WebExtension.Port from) {
                    if (message instanceof JSONObject) handleBridgeMessage((JSONObject) message);
                }

                @Override
                public void onDisconnect(WebExtension.Port from) {
                    if (port == from) port = null;
                }
            });
        }
    }

    private void handleBridgeMessage(JSONObject msg) {
        String type = msg.optString("type");
        switch (type) {
            case "url": {
                // On ne mémorise que les vraies conversations de claude.ai.
                Uri u = Uri.parse(msg.optString("href"));
                String path = u.getPath() == null ? "" : u.getPath();
                if ("https".equals(u.getScheme()) && isInternal(u) && path.startsWith("/chat/")) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(PREF_LAST_URL, u.toString()).apply();
                }
                break;
            }
            case "reply":
                showOnDashboard(msg.optString("text"));
                break;
            case "voice":
                if (!msg.optBoolean("found")) {
                    Toast.makeText(this, "Bouton du mode vocal introuvable sur cette page",
                            Toast.LENGTH_SHORT).show();
                }
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------ navigation

    private class Nav implements GeckoSession.NavigationDelegate {
        @Override
        public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest request) {
            Uri uri = Uri.parse(request.uri);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();

            // Pages internes du moteur (about:blank, data:, blob:) : autorisées.
            if (scheme.equals("about") || scheme.equals("data") || scheme.equals("blob")) {
                return GeckoResult.allow();
            }
            if (isInternal(uri)) {
                if (!scheme.equals("https")) return GeckoResult.deny(); // jamais en clair
                if (request.target == TARGET_WINDOW_NEW) {
                    s.loadUri(request.uri);
                    return GeckoResult.deny();
                }
                return GeckoResult.allow();
            }
            // Tout le reste (y compris http, intent:, mailto:) part hors de l'appli.
            openExternally(uri);
            return GeckoResult.deny();
        }

        @Override
        public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri) {
            Uri u = Uri.parse(uri);
            if (isInternal(u) && "https".equals(u.getScheme())) {
                s.loadUri(uri);
            } else {
                openExternally(u);
            }
            return null;
        }

        @Override
        public GeckoResult<String> onLoadError(GeckoSession s, String uri, WebRequestError error) {
            // Pas de réseau (tunnel, parking…) : page maison avec nouvel essai toutes les 5 s.
            String target = (uri != null && isClaudeOrigin(uri)) ? uri : HOME_URL;
            return GeckoResult.fromValue(tunnelPage(target));
        }

        @Override
        public void onCanGoBack(GeckoSession s, boolean value) {
            canGoBack = value;
        }
    }

    private static String tunnelPage(String target) {
        String html = "<!doctype html><html lang='fr'><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Dans le tunnel</title><style>"
                + ":root{color-scheme:light dark;--bg:#f5f0e8;--fg:#2b2a27;--mute:#6b675f;--acc:#d97757}"
                + "@media (prefers-color-scheme:dark){:root{--bg:#1f1e1c;--fg:#ece7de;--mute:#a39e94}}"
                + "body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;"
                + "background:var(--bg);color:var(--fg);font:18px/1.5 system-ui,sans-serif;text-align:center}"
                + "main{padding:24px;max-width:520px}.car{font-size:64px}"
                + "h1{font-size:26px;margin:.3em 0}p{color:var(--mute);margin:.4em 0}"
                + ".n{color:var(--acc);font-weight:600}button{margin-top:18px;padding:12px 28px;border:0;"
                + "border-radius:24px;background:var(--acc);color:#fff;font-size:17px}"
                + "</style></head><body><main>"
                + "<div class='car'>🚗💨🕳️</div>"
                + "<h1>La Captur est dans un tunnel</h1>"
                + "<p>Claude ne capte plus rien. Il en profite pour méditer sur le sens des phares.</p>"
                + "<p>Nouvel essai dans <span class='n' id='n'>5</span> s…</p>"
                + "<button onclick='go()'>Réessayer maintenant</button>"
                + "</main><script>"
                + "var t=" + JSONObject.quote(target) + ",n=5;"
                + "function go(){location.replace(t)}"
                + "setInterval(function(){n--;if(n<=0){go();n=5}"
                + "document.getElementById('n').textContent=n},1000);"
                + "</script></body></html>";
        return "data:text/html;charset=utf-8;base64,"
                + Base64.encodeToString(html.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    // ------------------------------------------------------------------ autorisations

    private class Perms implements GeckoSession.PermissionDelegate {
        @Override
        public void onAndroidPermissionsRequest(GeckoSession s, String[] permissions, Callback callback) {
            if (permissions == null || permissions.length == 0) {
                callback.grant();
                return;
            }
            boolean all = true;
            for (String p : permissions) {
                if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) all = false;
            }
            if (all) {
                callback.grant();
                return;
            }
            pendingAndroidPerms = callback;
            requestPermissions(permissions, REQ_ANDROID_PERMS);
        }

        @Override
        public void onMediaPermissionRequest(GeckoSession s, String uri, MediaSource[] video,
                                             MediaSource[] audio, MediaCallback callback) {
            // Micro seulement, et seulement pour claude.ai en HTTPS. Jamais la caméra.
            if (!isClaudeOrigin(uri) || audio == null || audio.length == 0
                    || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                callback.reject();
                return;
            }
            MediaSource mic = audio[0];
            for (MediaSource m : audio) {
                if (m.source == MediaSource.SOURCE_MICROPHONE) {
                    mic = m;
                    break;
                }
            }
            callback.grant((MediaSource) null, mic);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_ANDROID_PERMS || pendingAndroidPerms == null) return;
        boolean ok = results.length > 0;
        for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (ok) pendingAndroidPerms.grant();
        else pendingAndroidPerms.reject();
        pendingAndroidPerms = null;
    }

    // ------------------------------------------------------------------ envoi de fichiers

    private class Prompts implements GeckoSession.PromptDelegate {
        @Override
        public GeckoResult<PromptResponse> onFilePrompt(GeckoSession s, FilePrompt prompt) {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            if (prompt.mimeTypes != null && prompt.mimeTypes.length > 0) {
                i.putExtra(Intent.EXTRA_MIME_TYPES, prompt.mimeTypes);
            }
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == FilePrompt.Type.MULTIPLE);
            GeckoResult<PromptResponse> result = new GeckoResult<>();
            try {
                pendingFilePrompt = prompt;
                pendingFileResult = result;
                startActivityForResult(Intent.createChooser(i, null), REQ_FILE);
            } catch (ActivityNotFoundException e) {
                pendingFilePrompt = null;
                pendingFileResult = null;
                return GeckoResult.fromValue(prompt.dismiss());
            }
            return result;
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_FILE || pendingFilePrompt == null || pendingFileResult == null) return;
        FilePrompt prompt = pendingFilePrompt;
        GeckoResult<GeckoSession.PromptDelegate.PromptResponse> res = pendingFileResult;
        pendingFilePrompt = null;
        pendingFileResult = null;

        if (result != RESULT_OK || data == null) {
            res.complete(prompt.dismiss());
            return;
        }
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) {
            res.complete(prompt.dismiss());
        } else if (prompt.type == FilePrompt.Type.MULTIPLE) {
            res.complete(prompt.confirm(this, uris.toArray(new Uri[0])));
        } else {
            res.complete(prompt.confirm(this, uris.get(0)));
        }
    }
}
