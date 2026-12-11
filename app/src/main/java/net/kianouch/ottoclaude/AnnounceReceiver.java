package net.kianouch.ottoclaude;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Alertes proactives de Home Assistant.
 *
 * Home Assistant envoie une « notification commande » à son appli compagnon sur la box
 * (command_broadcast_intent), qui transmet ici un texte à lire à voix haute :
 *   action  net.kianouch.ottoclaude.ANNOUNCE
 *   extras  text (le message), ts (heure d'envoi, en secondes)
 *
 * Une alerte de plus de 10 minutes est ignorée : si la box était éteinte, on ne lit pas
 * des alertes périmées au démarrage suivant.
 */
public class AnnounceReceiver extends BroadcastReceiver {

    static final String ACTION = "net.kianouch.ottoclaude.ANNOUNCE";
    private static final long MAX_AGE_S = 600;
    private static final int MAX_LEN = 300;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION.equals(intent.getAction())) return;
        if (!Features.on(context, Features.HA_ALERTS)) return;   // coupé dans Fonctions automatiques
        Bundle extras = intent.getExtras();
        if (extras == null) return;
        Object rawText = extras.get("text");
        if (rawText == null) return;
        String text = rawText.toString().trim();
        if (text.isEmpty()) return;
        if (text.length() > MAX_LEN) text = text.substring(0, MAX_LEN) + "…";

        Object rawTs = extras.get("ts");
        if (rawTs != null) {
            try {
                long ts = Long.parseLong(rawTs.toString().trim());
                long age = System.currentTimeMillis() / 1000 - ts;
                if (age > MAX_AGE_S || age < -MAX_AGE_S) return;   // périmée (box éteinte entre-temps)
            } catch (NumberFormatException ignored) {
            }
        }

        final String message = text;
        MainActivity screen = MainActivity.current;
        if (screen != null && !screen.isFinishing()) {
            screen.runOnUiThread(() -> screen.announce(message));
            return;
        }

        // OttoClaude n'est pas ouvert : on lit l'alerte quand même, puis on libère tout.
        PendingResult pending = goAsync();
        Handler main = new Handler(Looper.getMainLooper());
        Speaker speaker = new Speaker(context);
        final boolean[] done = {false};
        Runnable finish = () -> {
            synchronized (done) {
                if (done[0]) return;
                done[0] = true;
            }
            main.post(() -> {
                speaker.shutdown();
                pending.finish();
            });
        };
        speaker.setOnAllDone(finish);
        speaker.speak(message);
        main.postDelayed(finish, 45_000);   // filet de sécurité
    }
}
