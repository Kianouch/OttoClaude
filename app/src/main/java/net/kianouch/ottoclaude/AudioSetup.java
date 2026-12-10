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
 * Réglages audio de la voiture :
 * - mode micro « brut » (entrée micro normale, comme Waze/Maps) ou « voix d'appel » (annulation d'écho) ;
 * - périphérique audio utilisé en mode « voix d'appel » (Android ne permet ce choix que pour ce canal) ;
 * - test du micro : essaie chaque micro de la box avec plusieurs types d'entrée et montre lesquels captent.
 */
final class AudioSetup {

    static final String PREF_RAW_MIC_V2 = "mic_raw_v2";   // nouvelle clé : désactivé par défaut depuis 0.12
    private static final String PREF_COMM_DEVICE = "comm_device";   // « type:nom », ou absent = automatique

    interface Listener {
        void onMicModeChanged(boolean raw);
    }

    private final Activity activity;
    private final SharedPreferences prefs;
    private final AudioManager audio;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean testing;

    AudioSetup(Activity activity, SharedPreferences prefs, Listener listener) {
        this.activity = activity;
        this.prefs = prefs;
        this.audio = (AudioManager) activity.getSystemService(Activity.AUDIO_SERVICE);
        this.listener = listener;
    }

    boolean rawMic() {
        return prefs.getBoolean(PREF_RAW_MIC_V2, false);
    }

    // ------------------------------------------------------------------ périphérique en mode appel

    /** Applique le périphérique choisi pour le canal « appel » (Android 12+). */
    void apply() {
        if (Build.VERSION.SDK_INT < 31) return;
        String wanted = prefs.getString(PREF_COMM_DEVICE, null);
        if (wanted == null) {
            audio.clearCommunicationDevice();
            return;
        }
        for (AudioDeviceInfo d : audio.getAvailableCommunicationDevices()) {
            if (key(d).equals(wanted)) {
                audio.setCommunicationDevice(d);
                return;
            }
        }
    }

    void release() {
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice();
    }

    private static String key(AudioDeviceInfo d) {
        return d.getType() + ":" + d.getProductName();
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
            default: type = "Type " + d.getType(); break;
        }
        String name = d.getProductName() == null ? "" : d.getProductName().toString().trim();
        return name.isEmpty() ? type : type + " – " + name;
    }

    // ------------------------------------------------------------------ écran « Audio »

    void showDialog() {
        String current = "Automatique";
        if (Build.VERSION.SDK_INT >= 31 && prefs.getString(PREF_COMM_DEVICE, null) != null) {
            AudioDeviceInfo d = audio.getCommunicationDevice();
            if (d != null) current = label(d);
        }
        String[] items = {
                "Mode micro : " + (rawMic() ? "brut (expérimental)" : "voix d'appel (recommandé)") + "  → changer",
                "Périphérique en mode « voix d'appel » : " + current,
                "🎤 Tester le micro (parle pendant ~15 s)",
                "📋 Voir les périphériques audio de la box",
                "🩺 Journal de diagnostic (mode vocal, connexions)"
        };
        new AlertDialog.Builder(activity)
                .setTitle("Audio")
                .setItems(items, (dlg, which) -> {
                    switch (which) {
                        case 0: toggleMicMode(); break;
                        case 1: chooseCommDevice(); break;
                        case 2: runMicTest(); break;
                        case 3: showDevices(); break;
                        default: showDiag(); break;
                    }
                })
                .setNegativeButton("Fermer", null)
                .show();
    }

    private void toggleMicMode() {
        boolean raw = !rawMic();
        prefs.edit().putBoolean(PREF_RAW_MIC_V2, raw).apply();
        listener.onMicModeChanged(raw);
        Toast.makeText(activity, raw
                ? "Micro brut : relance le mode vocal pour l'appliquer"
                : "Micro « voix d'appel » : relance le mode vocal pour l'appliquer", Toast.LENGTH_LONG).show();
    }

    private void chooseCommDevice() {
        if (Build.VERSION.SDK_INT < 31) {
            Toast.makeText(activity, "Choix impossible : Android 12 ou plus requis", Toast.LENGTH_LONG).show();
            return;
        }
        List<AudioDeviceInfo> devices = audio.getAvailableCommunicationDevices();
        List<String> names = new ArrayList<>();
        names.add("Automatique (choix d'Android)");
        for (AudioDeviceInfo d : devices) names.add(label(d));
        new AlertDialog.Builder(activity)
                .setTitle("Entrée et sortie en mode « voix d'appel »")
                .setItems(names.toArray(new String[0]), (dlg, which) -> {
                    if (which == 0) prefs.edit().remove(PREF_COMM_DEVICE).apply();
                    else prefs.edit().putString(PREF_COMM_DEVICE, key(devices.get(which - 1))).apply();
                    apply();
                    if (rawMic()) {
                        Toast.makeText(activity, "Ce choix ne s'applique qu'au mode micro « voix d'appel »",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    private void showDiag() {
        new AlertDialog.Builder(activity)
                .setTitle("Journal de diagnostic")
                .setMessage(DiagLog.dump())
                .setPositiveButton("OK", null)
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
