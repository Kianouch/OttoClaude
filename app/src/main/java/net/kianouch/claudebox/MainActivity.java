package net.kianouch.claudebox;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.Window;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt;
import org.mozilla.geckoview.GeckoView;

import java.util.ArrayList;
import java.util.List;

/**
 * Claude en plein écran pour la box Ottocast.
 * Le moteur web (GeckoView, celui de Firefox) est embarqué dans l'appli :
 * il ne dépend pas de la WebView, trop ancienne, de la box.
 * - Seul claude.ai s'ouvre dans l'appli, et uniquement en HTTPS.
 * - Tous les autres liens partent dans Firefox, ou à défaut dans le navigateur par défaut.
 * - Le micro est accordé à claude.ai, et à rien d'autre.
 */
public class MainActivity extends Activity {

    private static final String START_URL = "https://claude.ai/new";
    private static final int REQ_ANDROID_PERMS = 1;
    private static final int REQ_FILE = 2;

    private static final String[] FIREFOX_PACKAGES = {
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus"
    };

    private static GeckoRuntime runtime;

    private GeckoSession session;
    private boolean canGoBack;

    private GeckoSession.PermissionDelegate.Callback pendingAndroidPerms;
    private FilePrompt pendingFilePrompt;
    private GeckoResult<GeckoSession.PromptDelegate.PromptResponse> pendingFileResult;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        if (runtime == null) {
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .javaScriptEnabled(true)
                    .remoteDebuggingEnabled(false)
                    .build();
            runtime = GeckoRuntime.create(getApplicationContext(), settings);
        }

        session = new GeckoSession();
        session.setNavigationDelegate(new Nav());
        session.setPermissionDelegate(new Perms());
        session.setPromptDelegate(new Prompts());
        session.open(runtime);

        GeckoView view = new GeckoView(this);
        view.setSession(session);
        setContentView(view);

        session.loadUri(START_URL);

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_ANDROID_PERMS);
        }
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
        String host = u.getHost();
        return "https".equals(u.getScheme()) && host != null
                && (host.equals("claude.ai") || host.endsWith(".claude.ai"));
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
        public void onCanGoBack(GeckoSession s, boolean value) {
            canGoBack = value;
        }
    }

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
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_ANDROID_PERMS || pendingAndroidPerms == null) return;
        boolean ok = results.length > 0;
        for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (ok) pendingAndroidPerms.grant();
        else pendingAndroidPerms.reject();
        pendingAndroidPerms = null;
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

    @Override
    public void onBackPressed() {
        if (canGoBack) session.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (session != null) session.close();
        super.onDestroy();
    }
}
