package net.kianouch.ottoclaude;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Réglages internes du moteur Firefox (GeckoView), écrits dans un petit fichier lu au démarrage.
 *
 * Mode audio « média » (par défaut) : quand une page ouvre le micro avec annulation d'écho,
 * Firefox pour Android passe normalement le son en canal « appel » (sortie en voix d'appel,
 * micro en reconnaissance vocale, Bluetooth d'appel si présent). Sur la box, ce canal bloque
 * l'horloge audio de la page : claude.ai voit son audio « suspended », le remplace, puis
 * abandonne (« Mode vocal déconnecté »). En mode média, le son reste sur le canal musique et
 * le micro sur l'entrée normale ; l'annulation d'écho est faite par Firefox lui-même.
 *
 * Mode « appel » : comportement d'origine de Firefox, pour comparer.
 */
final class GeckoPrefs {

    static final String PREF_AUDIO_MEDIA = "gecko_audio_media";   // true par défaut

    private GeckoPrefs() {
    }

    static boolean mediaMode(SharedPreferences prefs) {
        return prefs.getBoolean(PREF_AUDIO_MEDIA, true);
    }

    /** Écrit le fichier de réglages et renvoie son chemin (null si l'écriture échoue). */
    static String write(Context ctx, SharedPreferences prefs) {
        boolean media = mediaMode(prefs);
        String yaml = "# Fichier écrit par OttoClaude à chaque démarrage. Ne pas modifier.\n"
                + "prefs:\n"
                + "  media.cubeb.output_voice_routing: " + !media + "\n"
                + "  media.getusermedia.microphone.prefer_voice_stream_with_processing.enabled: " + !media + "\n";
        File f = new File(ctx.getFilesDir(), "geckoview-config.yaml");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(yaml.getBytes(StandardCharsets.UTF_8));
            return f.getAbsolutePath();
        } catch (Exception e) {
            DiagLog.add("Réglages du moteur non écrits : " + e);
            return null;
        }
    }
}
