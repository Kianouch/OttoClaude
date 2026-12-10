package net.kianouch.ottoclaude;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;

/**
 * Voix d'Android pour lire les réponses, et gestion de la musique :
 * - pendant la lecture : la musique (Spotify…) est baissée, puis revient ;
 * - pendant le mode vocal de claude.ai : la musique est mise en pause, puis reprend.
 */
final class Speaker implements TextToSpeech.OnInitListener {

    private static final int CHUNK = 3000;

    private final AudioManager audio;
    private final TextToSpeech tts;
    private final AudioFocusRequest duck;   // baisser la musique
    private final AudioFocusRequest hold;   // mettre la musique en pause
    private volatile boolean ready;
    private volatile int pending;
    private volatile int gen;   // numéro de lecture : ignore les fins de lectures précédentes
    private boolean holding;
    private String queued;            // texte demandé avant que la voix soit prête
    private Runnable onAllDone;       // appelé quand tout a été lu

    Speaker(Context context) {
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        duck = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(change -> { })
                .build();
        hold = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(change -> { })
                .build();
        tts = new TextToSpeech(context.getApplicationContext(), this);
    }

    @Override
    public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) return;
        tts.setLanguage(Locale.FRANCE);
        tts.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { finished(id); }
            @Override public void onError(String id) { finished(id); }
            @Override public void onStop(String id, boolean interrupted) { finished(id); }
        });
        ready = true;
        String q;
        synchronized (this) {
            q = queued;
            queued = null;
        }
        if (q != null) speak(q);
    }

    /** Action à lancer quand toute la lecture est terminée (utilisé pour les alertes en arrière-plan). */
    void setOnAllDone(Runnable r) {
        onAllDone = r;
    }

    private synchronized void finished(String id) {
        if (id == null || !id.startsWith("g" + gen + "-")) return;
        if (pending > 0) pending--;
        if (pending == 0) {
            audio.abandonAudioFocusRequest(duck);
            if (onAllDone != null) onAllDone.run();
        }
    }

    /** Lit le texte en entier (découpé en morceaux), en baissant la musique pendant ce temps. */
    synchronized void speak(String text) {
        if (text == null || text.trim().isEmpty()) return;
        if (!ready) {
            queued = text;
            return;
        }
        tts.stop();
        audio.requestAudioFocus(duck);
        String t = text.trim();
        gen++;
        pending = 0;
        int part = 0;
        for (int i = 0; i < t.length(); i += CHUNK) {
            String chunk = t.substring(i, Math.min(t.length(), i + CHUNK));
            tts.speak(chunk, part == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
                    null, "g" + gen + "-" + part);
            part++;
            pending++;
        }
    }

    synchronized void stop() {
        gen++;
        if (ready) tts.stop();
        pending = 0;
        audio.abandonAudioFocusRequest(duck);
    }

    boolean isSpeaking() {
        return ready && tts.isSpeaking();
    }

    /** Mode vocal de claude.ai : met la musique en pause (true) ou la laisse reprendre (false). */
    synchronized void holdMusic(boolean on) {
        if (on == holding) return;
        holding = on;
        if (on) audio.requestAudioFocus(hold);
        else audio.abandonAudioFocusRequest(hold);
    }

    boolean isHoldingMusic() {
        return holding;
    }

    void shutdown() {
        stop();
        holdMusic(false);
        tts.shutdown();
    }
}
