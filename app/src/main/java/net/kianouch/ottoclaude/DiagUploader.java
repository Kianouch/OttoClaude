package net.kianouch.ottoclaude;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Envoi du journal de diagnostic sur GitHub, en commentaire d'un ticket du dépôt OttoClaude.
 *
 * - Le jeton GitHub (fine-grained, droit « Issues : écriture » sur le dépôt seulement) est saisi
 *   dans l'appli et gardé dans ses réglages privés : il n'est jamais dans le code ni dans le dépôt.
 * - Le dépôt est public : le journal est nettoyé avant l'envoi (identifiants remplacés),
 *   et il ne contient de toute façon aucun contenu de conversation.
 */
final class DiagUploader {

    static final String PREF_TOKEN = "gh_diag_token";
    private static final String PREF_ISSUE = "gh_diag_issue";
    static final String PREF_LAST_LINE = "gh_diag_last_line";   // dernière ligne déjà envoyée
    private static final String API = "https://api.github.com/repos/" + Updater.REPO;
    static final String TOKEN_PAGE = "https://github.com/settings/personal-access-tokens/new"
            + "?name=OttoClaude+journal&description=Envoi%20du%20journal%20de%20diagnostic&issues=write";

    interface Result {
        void done(boolean ok, String message);
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean busy;
    private String lastSent;

    DiagUploader(Context ctx, SharedPreferences prefs) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = prefs;
    }

    boolean hasToken() {
        return !prefs.getString(PREF_TOKEN, "").isEmpty();
    }

    void setToken(String token) {
        String t = token == null ? "" : token.trim();
        prefs.edit().putString(PREF_TOKEN, t).remove(PREF_ISSUE).apply();
    }

    /** Envoie le journal. {@code auto} : envoi automatique, ignoré si rien de neuf ou pas de jeton. */
    void send(String reason, boolean auto, Result result) {
        String token = prefs.getString(PREF_TOKEN, "");
        if (token.isEmpty()) {
            if (!auto && result != null) result.done(false, "Aucun jeton GitHub : Raccourcis > Audio > Jeton GitHub");
            return;
        }
        String log = clean(DiagLog.dump());
        if (auto && log.equals(lastSent)) return;
        if (busy) return;
        busy = true;
        new Thread(() -> {
            String msg;
            boolean ok = false;
            try {
                String body = "**" + reason + "** · OttoClaude " + Updater.installedVersion(ctx)
                        + " · Android " + Build.VERSION.RELEASE + " · " + stamp() + "\n\n```\n" + log + "\n```";
                int issue = prefs.getInt(PREF_ISSUE, 0);
                if (issue > 0) {
                    int code = post(token, API + "/issues/" + issue + "/comments",
                            new JSONObject().put("body", body), null);
                    if (code == 404 || code == 410) issue = 0;   // ticket supprimé : on en recrée un
                    else if (code >= 300) throw new Exception("GitHub a répondu " + code);
                }
                if (issue == 0) {
                    JSONObject created = new JSONObject();
                    int code = post(token, API + "/issues", new JSONObject()
                            .put("title", "Journal de diagnostic (envoi automatique depuis la box)")
                            .put("body", body), created);
                    if (code >= 300) throw new Exception("GitHub a répondu " + code);
                    prefs.edit().putInt(PREF_ISSUE, created.optInt("number")).apply();
                }
                lastSent = log;
                ok = true;
                msg = "Journal envoyé sur GitHub";
            } catch (Exception e) {
                msg = "Envoi du journal impossible : " + e.getMessage();
            }
            busy = false;
            final boolean fok = ok;
            final String fmsg = msg;
            DiagLog.add(fmsg);
            if (fok) prefs.edit().putString(PREF_LAST_LINE, DiagLog.lastLine()).apply();
            if (result != null) main.post(() -> result.done(fok, fmsg));
        }).start();
    }

    private static int post(String token, String url, JSONObject json, JSONObject out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("User-Agent", "OttoClaude");
            try (OutputStream o = c.getOutputStream()) {
                o.write(json.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code == 401) throw new Exception("jeton GitHub refusé (401)");
            if (code == 403) throw new Exception("jeton sans droit d'écriture sur les tickets (403)");
            if (out != null && code < 300) {
                JSONObject r = new JSONObject(read(c.getInputStream()));
                out.put("number", r.optInt("number"));
            }
            return code;
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }

    /** Retire les identifiants (organisation, conversation) avant de publier le journal. */
    static String clean(String s) {
        return s.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}", "…")
                .replace("```", "'''");
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.FRANCE).format(new Date());
    }
}
