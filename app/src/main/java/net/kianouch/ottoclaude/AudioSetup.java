package net.kianouch.ottoclaude;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Réglages audio de la voiture (Raccourcis > Audio) :
 * - sortie du son du moteur : d'origine (Firefox, par défaut) ou musique (expérimental), voir {@link GeckoPrefs} ;
 * - traitement du micro demandé par la page : écho + volume auto (recommandé) ou brut ;
 * - test du son de la page claude.ai, test du micro, liste des périphériques ;
 * - journal de diagnostic, avec envoi sur GitHub ou partage.
 *
 * L'ancien choix du « périphérique en mode voix d'appel » a été retiré : le moteur Firefox ne voit
 * qu'un seul micro (« Default audio input device ») et ce choix forcé pouvait dérouter le son.
 * Le micro par défaut est aussi celui qui capte le mieux au test.
 */
final class AudioSetup {

    static final String PREF_RAW_MIC_V2 = "mic_raw_v2";   // nouvelle clé : désactivé par défaut depuis 0.12
    private static final String PREF_COMM_DEVICE = "comm_device";   // « type:nom », ou absent = automatique

    interface Listener {
        void onMicModeChanged(boolean raw);

        /** Lance le test du son dans la page claude.ai (résultat dans le journal). */
        void testPageAudio();

        /** Redémarre l'appli (nécessaire pour changer le mode audio du moteur). */
        void restartApp();
    }

    private final Activity activity;
    private final SharedPreferences prefs;
    private final AudioManager audio;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean testing;
    private final DiagUploader uploader;

    AudioSetup(Activity activity, SharedPreferences prefs, Listener listener) {
        this.activity = activity;
        this.prefs = prefs;
        this.audio = (AudioManager) activity.getSystemService(Activity.AUDIO_SERVICE);
        this.listener = listener;
        this.uploader = new DiagUploader(activity, prefs);
    }

    DiagUploader uploader() {
        return uploader;
    }

    boolean rawMic() {
        return prefs.getBoolean(PREF_RAW_MIC_V2, false);
    }

    // ------------------------------------------------------------------ périphérique en mode appel

    /**
     * Annule un éventuel ancien choix de périphérique « appel » (versions 0.11 à 0.16) :
     * forcé sur une entrée comme « Type 28 » (référence d'écho), il pouvait dérouter le son.
     */
    void apply() {
        if (prefs.contains(PREF_COMM_DEVICE)) prefs.edit().remove(PREF_COMM_DEVICE).apply();
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice();
    }

    void release() {
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice();
    }

    static String label(AudioDeviceInfo d) {
        String type;
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: type = "Micro intégré"; break;
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: type = "Haut-parleur intégré"; break;
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE: type = "Écouteur intégré"; break;
            case AudioDeviceInfo.TYPE_USB_DEVICE: type = "USB"; break;
            case AudioDeviceInfo.TYPE_USB_HEADSET: type = "Casque USB"; break;
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: type = "Accessoire USB"; break;
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: type = "Bluetooth (appel)"; break;
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: type = "Bluetooth (musique)"; break;
            case AudioDeviceInfo.TYPE_BLE_HEADSET: type = "Bluetooth LE"; break;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: type = "Casque filaire"; break;
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: type = "Écouteurs filaires"; break;
            case AudioDeviceInfo.TYPE_TELEPHONY: type = "Téléphonie"; break;
            case AudioDeviceInfo.TYPE_BUS: type = "Bus voiture"; break;
            case AudioDeviceInfo.TYPE_HDMI: type = "HDMI"; break;
            case AudioDeviceInfo.TYPE_AUX_LINE: type = "Ligne auxiliaire"; break;
            case AudioDeviceInfo.TYPE_REMOTE_SUBMIX: type = "Mixage interne"; break;
            case AudioDeviceInfo.TYPE_FM_TUNER: type = "Tuner FM"; break;
            case 28: type = "Référence d'écho"; break;   // TYPE_ECHO_REFERENCE (Android 12+)
            default: type = "Type " + d.getType(); break;
        }
        String name = d.getProductName() == null ? "" : d.getProductName().toString().trim();
        return name.isEmpty() ? type : type + " – " + name;
    }

    // ------------------------------------------------------------------ écran « Audio »

    void showDialog() {
        boolean media = GeckoPrefs.outputMedia(prefs);
        String[] items = {
                "Moteur audio : " + (GeckoPrefs.openSl(prefs) ? "OpenSL ES (recommandé)" : "AAudio") + "  → changer",
                "Sortie du son : " + (media ? "musique (expérimental)" : "d'origine (recommandé)") + "  → changer",
                "Traitement du micro : " + (rawMic() ? "brut" : "écho + volume auto (recommandé)") + "  → changer",
                "🔊 Tester le son de la page claude.ai",
                "🎤 Tester le micro (parle pendant ~15 s)",
                "📋 Voir les périphériques audio de la box",
                "🩺 Journal de diagnostic (mode vocal, connexions)",
                "🔑 Jeton GitHub pour l'envoi du journal : " + (uploader.hasToken() ? "enregistré" : "absent")
        };
        new AlertDialog.Builder(activity)
                .setTitle("Audio")
                .setItems(items, (dlg, which) -> {
                    switch (which) {
                        case 0: toggleBackend(); break;
                        case 1: toggleAudioMode(); break;
                        case 2: toggleMicMode(); break;
                        case 3: listener.testPageAudio(); break;
                        case 4: runMicTest(); break;
                        case 5: showDevices(); break;
                        case 6: showDiag(); break;
                        default: askToken(); break;
                    }
                })
                .setNegativeButton("Fermer", null)
                .show();
    }

    private void toggleBackend() {
        boolean openSl = !GeckoPrefs.openSl(prefs);
        prefs.edit().putString(GeckoPrefs.PREF_BACKEND, openSl ? "opensl" : "aaudio").commit();
        new AlertDialog.Builder(activity)
                .setTitle(openSl ? "Moteur audio : OpenSL ES" : "Moteur audio : AAudio")
                .setMessage((openSl
                        ? "Recommandé sur la box : avec AAudio, le son de la page se bloque dès que le micro est ouvert."
                        : "Moteur par défaut de Firefox. Sur la box, il bloquait le mode vocal (0.20).")
                        + "\n\nL'appli doit redémarrer pour l'appliquer.")
                .setPositiveButton("Redémarrer", (d, w) -> listener.restartApp())
                .setNegativeButton("Plus tard", null)
                .show();
    }

    private void toggleAudioMode() {
        boolean media = !GeckoPrefs.outputMedia(prefs);
        prefs.edit().putBoolean(GeckoPrefs.PREF_OUTPUT_MEDIA, media).commit();
        new AlertDialog.Builder(activity)
                .setTitle(media ? "Sortie du son : musique" : "Sortie du son : d'origine")
                .setMessage((media
                        ? "Expérimental : pendant le mode vocal, le son de claude.ai passe sur le canal musique "
                        + "au lieu du canal « appel ». Le micro ne change pas."
                        : "Comportement d'origine de Firefox (recommandé).")
                        + "\n\nL'appli doit redémarrer pour l'appliquer.")
                .setPositiveButton("Redémarrer", (d, w) -> listener.restartApp())
                .setNegativeButton("Plus tard", null)
                .show();
    }

    private void toggleMicMode() {
        boolean raw = !rawMic();
        prefs.edit().putBoolean(PREF_RAW_MIC_V2, raw).apply();
        listener.onMicModeChanged(raw);
        Toast.makeText(activity, raw
                ? "Micro brut : sans annulation d'écho ni volume auto"
                : "Micro avec annulation d'écho et volume auto", Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ jeton GitHub

    void askToken() {
        android.widget.EditText input = new android.widget.EditText(activity);
        input.setSingleLine(true);
        input.setHint("github_pat_…");
        input.setText(prefs.getString(DiagUploader.PREF_TOKEN, ""));
        new AlertDialog.Builder(activity)
                .setTitle("Jeton GitHub (envoi du journal)")
                .setMessage("1. « Créer un jeton » ouvre GitHub dans Firefox, déjà rempli (droit : tickets en écriture).\n"
                        + "2. Dans « Repository access », choisis « Only select repositories » puis OttoClaude.\n"
                        + "3. Génère le jeton, copie-le, reviens ici et colle-le (appui long dans le champ).\n\n"
                        + "Le jeton reste dans l'appli, jamais dans le dépôt.")
                .setView(input)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    uploader.setToken(input.getText().toString());
                    if (uploader.hasToken()) {
                        DiagLog.add("Jeton GitHub enregistré");
                        uploader.send("Test du jeton", false, this::toastResult);
                    }
                })
                .setNeutralButton("Créer un jeton", (d, w) -> {
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW,
                                android.net.Uri.parse(DiagUploader.TOKEN_PAGE)));
                    } catch (android.content.ActivityNotFoundException e) {
                        Toast.makeText(activity, "Aucun navigateur pour ouvrir GitHub", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Effacer", (d, w) -> {
                    uploader.setToken("");
                    Toast.makeText(activity, "Jeton effacé", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void toastResult(boolean ok, String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private void showDiag() {
        new AlertDialog.Builder(activity)
                .setTitle("Journal de diagnostic")
                .setMessage(DiagLog.dump())
                .setPositiveButton("Envoyer sur GitHub", (d, w) -> {
                    if (uploader.hasToken()) uploader.send("Envoi manuel", false, this::toastResult);
                    else askToken();
                })
                .setNeutralButton("Vider", (d, w) -> DiagLog.clear())
                .setNegativeButton("Partager", (d, w) -> shareDiag())
                .show();
    }

    /** Envoie le journal par le menu de partage d'Android (par exemple Gmail, à soi-même). */
    private void shareDiag() {
        String when = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.FRANCE)
                .format(new java.util.Date());
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Journal OttoClaude " + when)
                .putExtra(Intent.EXTRA_TEXT, DiagLog.dump());
        try {
            activity.startActivity(Intent.createChooser(send, "Envoyer le journal"));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(activity, "Aucune appli pour partager le journal", Toast.LENGTH_LONG).show();
        }
    }

    private void showDevices() {
        StringBuilder sb = new StringBuilder("Entrées (micros) :\n");
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            sb.append("• ").append(label(d)).append('\n');
        }
        sb.append("\nSorties :\n");
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            sb.append("• ").append(label(d)).append('\n');
        }
        new AlertDialog.Builder(activity)
                .setTitle("Périphériques audio")
                .setMessage(sb.toString().trim())
                .setPositiveButton("OK", null)
                .show();
    }

    // ------------------------------------------------------------------ test du micro

    private static final int[] SOURCES = {
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
    };

    private static String sourceName(int s) {
        switch (s) {
            case MediaRecorder.AudioSource.MIC: return "normal";
            case MediaRecorder.AudioSource.VOICE_RECOGNITION: return "reconnaissance vocale";
            case MediaRecorder.AudioSource.VOICE_COMMUNICATION: return "voix d'appel";
            default: return "source " + s;
        }
    }

    void runMicTest() {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(activity, "Autorise d'abord le micro pour OttoClaude", Toast.LENGTH_LONG).show();
            return;
        }
        if (testing) return;
        testing = true;
        Toast.makeText(activity, "Test du micro : parle sans t'arrêter pendant ~15 s…", Toast.LENGTH_LONG).show();
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            List<AudioDeviceInfo> inputs = new ArrayList<>();
            inputs.add(null);   // null = micro par défaut d'Android
            for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (d.getType() != AudioDeviceInfo.TYPE_REMOTE_SUBMIX && d.getType() != AudioDeviceInfo.TYPE_FM_TUNER) {
                    inputs.add(d);
                }
            }
            String best = null;
            int bestPeak = 0;
            for (AudioDeviceInfo d : inputs) {
                String dn = d == null ? "Par défaut" : label(d);
                for (int src : SOURCES) {
                    int peak = measure(src, d);
                    String verdict = peak < 0 ? "erreur" : peak < 300 ? "silence" : peak < 2000 ? "faible" : "OK";
                    sb.append(dn).append(" / ").append(sourceName(src)).append(" : ")
                            .append(verdict).append(peak >= 0 ? " (" + peak + ")" : "").append('\n');
                    if (peak > bestPeak) {
                        bestPeak = peak;
                        best = dn + " / " + sourceName(src);
                    }
                }
            }
            String summary = (best == null || bestPeak < 300)
                    ? "Aucune entrée n'a capté de son.\n\n"
                    : "Meilleur résultat : " + best + "\n\n";
            String result = summary + sb.toString().trim();
            testing = false;
            main.post(() -> new AlertDialog.Builder(activity)
                    .setTitle("Résultat du test micro")
                    .setMessage(result)
                    .setPositiveButton("OK", null)
                    .show());
        }).start();
    }

    /** Enregistre ~0,8 s et renvoie le pic (0 à 32767), ou -1 si l'entrée ne s'ouvre pas. */
    private int measure(int source, AudioDeviceInfo device) {
        int rate = 16000;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return -1;
        AudioRecord rec = null;
        try {
            rec = new AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build())
                    .setBufferSizeInBytes(Math.max(min, rate))
                    .build();
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) return -1;
            if (device != null) rec.setPreferredDevice(device);
            rec.startRecording();
            short[] buf = new short[1024];
            int peak = 0;
            long end = System.currentTimeMillis() + 800;
            boolean first = true;
            while (System.currentTimeMillis() < end) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) continue;
                if (first) {          // on ignore le tout premier bloc (bruit d'ouverture)
                    first = false;
                    continue;
                }
                for (int i = 0; i < n; i++) peak = Math.max(peak, Math.abs((int) buf[i]));
            }
            return peak;
        } catch (Exception e) {
            return -1;
        } finally {
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                rec.release();
            }
        }
    }
}
