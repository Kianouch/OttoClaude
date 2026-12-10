package net.kianouch.claudebox;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.HttpsURLConnection;

/**
 * Mise à jour intégrée : lit la dernière « release » publique du dépôt GitHub,
 * télécharge l'APK et la confie à l'installateur d'Android.
 *
 * Sécurité :
 * - HTTPS uniquement, adresses de github.com seulement ;
 * - Android n'installe la mise à jour que si elle est signée avec la même clé
 *   que l'appli déjà installée (clé gardée dans les Secrets GitHub).
 */
final class Updater {

    static final String REPO = "Kianouch/claude-box-webapp";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String PREF_LAST_CHECK = "last_update_check";
    private static final long CHECK_EVERY_MS = 24L * 60 * 60 * 1000;

    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean busy;

    Updater(Activity activity) {
        this.activity = activity;
    }

    /** Vérification discrète au lancement, au plus une fois par jour. */
    void checkDaily(SharedPreferences prefs) {
        long now = System.currentTimeMillis();
        if (now - prefs.getLong(PREF_LAST_CHECK, 0) < CHECK_EVERY_MS) return;
        prefs.edit().putLong(PREF_LAST_CHECK, now).apply();
        check(false);
    }

    /** @param manual true : appui long sur le bouton, on répond même s'il n'y a rien de neuf. */
    void check(boolean manual) {
        if (busy) return;
        busy = true;
        if (manual) toast("Recherche d'une mise à jour…");
        new Thread(() -> {
            try {
                JSONObject release = new JSONObject(readText(API));
                String tag = release.optString("tag_name");          // ex. « v0.6 »
                String remote = tag.startsWith("v") ? tag.substring(1) : tag;
                String apkUrl = findApk(release.optJSONArray("assets"));
                String local = currentVersion();
                if (apkUrl != null && versionCode(remote) > versionCode(local)) {
                    String notes = release.optString("body", "").trim();
                    main.post(() -> offer(remote, local, notes, apkUrl));
                } else if (manual) {
                    toast("Tu as déjà la dernière version (" + local + ")");
                }
            } catch (Exception e) {
                if (manual) toast("Impossible de vérifier les mises à jour (réseau ?)");
            } finally {
                busy = false;
            }
        }).start();
    }

    private void offer(String remote, String local, String notes, String apkUrl) {
        if (activity.isFinishing()) return;
        String msg = "Version installée : " + local + "\nNouvelle version : " + remote;
        if (!notes.isEmpty()) msg += "\n\n" + (notes.length() > 600 ? notes.substring(0, 600) + "…" : notes);
        new AlertDialog.Builder(activity)
                .setTitle("Mise à jour de Claude-box")
                .setMessage(msg)
                .setPositiveButton("Installer", (d, w) -> startInstall(apkUrl))
                .setNegativeButton("Plus tard", null)
                .show();
    }

    private void startInstall(String apkUrl) {
        // Android demande une fois l'autorisation « installer des applis inconnues » pour Claude-box.
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            toast("Autorise Claude-box à installer des applis, puis relance la mise à jour (appui long sur le bouton rond)");
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
            return;
        }
        toast("Téléchargement de la mise à jour…");
        new Thread(() -> {
            PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
            int sessionId = -1;
            try {
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(activity.getPackageName());
                sessionId = installer.createSession(params);
                try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                    HttpsURLConnection c = open(apkUrl);
                    long total = c.getContentLengthLong();
                    try (InputStream in = c.getInputStream();
                         OutputStream out = session.openWrite("claude-box.apk", 0, total)) {
                        byte[] buf = new byte[256 * 1024];
                        long done = 0;
                        int lastPct = -1;
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            done += n;
                            if (total > 0) {
                                int pct = (int) (done * 100 / total);
                                if (pct / 25 != lastPct / 25) {
                                    lastPct = pct;
                                    if (pct < 100) toast("Téléchargement : " + pct + " %");
                                }
                            }
                        }
                        session.fsync(out);
                    }
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    PendingIntent pi = PendingIntent.getBroadcast(activity, sessionId,
                            new Intent(activity, InstallReceiver.class), flags);
                    session.commit(pi.getIntentSender());
                }
            } catch (Exception e) {
                if (sessionId != -1) {
                    try {
                        installer.abandonSession(sessionId);
                    } catch (Exception ignored) {
                    }
                }
                toast("La mise à jour a échoué : " + e.getMessage());
            }
        }).start();
    }

    // ---------------------------------------------------------------- outils

    private String currentVersion() throws PackageManager.NameNotFoundException {
        return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
    }

    /** Même règle que app/build.gradle : 0.6 -> 6, 1.2 -> 102. */
    static int versionCode(String v) {
        try {
            String[] p = v.trim().split("\\.");
            return Integer.parseInt(p[0]) * 100 + (p.length > 1 ? Integer.parseInt(p[1]) : 0);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String findApk(JSONArray assets) {
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String url = a.optString("browser_download_url");
            if (a.optString("name").endsWith(".apk")
                    && url.startsWith("https://github.com/" + REPO + "/releases/download/")) {
                return url;
            }
        }
        return null;
    }

    private static HttpsURLConnection open(String url) throws Exception {
        URL u = new URL(url);
        if (!"https".equals(u.getProtocol())) throw new SecurityException("HTTPS obligatoire");
        HttpsURLConnection c = (HttpsURLConnection) u.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true); // github.com -> stockage GitHub, toujours en HTTPS
        c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream");
        c.setRequestProperty("User-Agent", "Claude-box");
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        if (!"https".equals(c.getURL().getProtocol())) throw new SecurityException("Redirection non HTTPS");
        return c;
    }

    private static String readText(String url) throws Exception {
        HttpsURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void toast(String msg) {
        main.post(() -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show());
    }
}
