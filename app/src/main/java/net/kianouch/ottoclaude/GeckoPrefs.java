package net.kianouch.ottoclaude;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Réglages internes du moteur Firefox (GeckoView), écrits dans un petit fichier lu au démarrage.
 *
 * Par défaut (depuis la 0.18) : comportement d'origine de Firefox. Quand une page ouvre le micro
 * avec annulation d'écho, Firefox pour Android met le son sur le canal « appel ».
 *
 * Option « sortie musique » (expérimentale) : seule la sortie du son passe sur le canal musique ;
 * le micro reste ouvert exactement comme avant.
 *
 * Historique : la 0.17 changeait aussi l'entrée du micro (mode « média ») ; la box a redémarré une
 * fois juste après, et le vrai blocage du mode vocal venait en fait du diagnostic de l'extension
 * (voir ottoclaude.js, Reflect.apply). L'ancien réglage « gecko_audio_media » est donc ignoré.
 */
final class GeckoPrefs {

    static final String PREF_OUTPUT_MEDIA = "gecko_output_media";   // false par défaut

    private GeckoPrefs() {
    }

    static boolean outputMedia(SharedPreferences prefs) {
        return prefs.getBoolean(PREF_OUTPUT_MEDIA, false);
    }

    /** Écrit le fichier de réglages et renvoie son chemin (null si l'écriture échoue). */
    static String write(Context ctx, SharedPreferences prefs) {
        String yaml = "# Fichier écrit par OttoClaude à chaque démarrage. Ne pas modifier.\n"
                + "prefs:\n"
                + "  media.cubeb.output_voice_routing: " + !outputMedia(prefs) + "\n";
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
