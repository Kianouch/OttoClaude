package net.kianouch.ottoclaude;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.location.Location;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebRequestError;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * OttoClaude : Claude en plein écran pour la box Ottocast (version : voir app/build.gradle).
 *
 * - Moteur GeckoView (Firefox) embarqué : indépendant de la WebView trop ancienne de la box.
 * - Seul claude.ai s'ouvre dans l'appli, en HTTPS ; les cartes partent dans Waze, le reste dans Firefox.
 * - Micro accordé à claude.ai uniquement, caméra jamais.
 * - Lecture des réponses à voix haute, musique baissée ou mise en pause pendant que Claude parle.
 * - Mode conduite (vitesse GPS) : texte et boutons plus grands (la lecture reste sur le bouton 🔊).
 * - Raccourcis (questions toutes prêtes, contexte voiture, maison), page « tunnel » avec question en attente.
 * - Tableau de bord : « Claude écoute / réfléchit » puis la réponse courte ; boutons du volant.
 * - Mise à jour intégrée depuis les releases GitHub (voir Updater).
 */
public class MainActivity extends Activity implements Driving.Listener, AudioSetup.Listener {

    private static final String HOME_URL = "https://claude.ai/new";
    private static final String NATIVE_APP = "ottoclaude";
    private static final String EXT_ID = "ottoclaude@kianouch.net";
    private static final String EXT_URL = "resource://android/assets/ext/";
    private static final String PREFS = "ottoclaude";
    private static final String PREF_LAST_URL = "last_url";
    private static final String PREF_TTS = "tts_enabled";
    private static final String PREF_PROMPTS = "quick_prompts";
    private static final String PREF_CAR_NAME = "car_name";
    private static final float FONT_SCALE = 1.15f;
    private static final float FONT_SCALE_DRIVING = 1.4f;
    private static final long DASHBOARD_DURATION_MS = 30_000;

    private static final String HOME_PROMPT = "Je rentre à la maison : regarde dans Home Assistant mon heure "
            + "d'arrivée (Waze) et prépare l'appartement (chauffage) pour mon retour. Réponds court, je conduis.";
    private static final String[] DEFAULT_PROMPTS = {
            "Trouve une station essence sur mon trajet",
            "Résume mes derniers mails importants",
            "Quoi de neuf à la maison ? (Home Assistant)",
            "Combien de temps pour rentrer à la maison ? (Waze)"
    };

    private static final int REQ_ANDROID_PERMS = 1;
    private static final int REQ_FILE = 2;
    private static final int REQ_BG_LOCATION = 3;
    private static final String PREF_BG_LOC_ASKED = "bg_location_asked";
    private static final long FUEL_CHECK_AFTER_START_MS = 90_000;   // le temps de lancer Waze

    private static final String[] FIREFOX_PACKAGES = {
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus"
    };

    private static GeckoRuntime runtime;
    /** Écran en cours, pour que les alertes Home Assistant passent par lui s'il est ouvert. */
    static volatile MainActivity current;
    /** L'écran d'OttoClaude est au premier plan (sinon c'est souvent Waze). */
    static volatile boolean visible;

    private GeckoSession session;
    private GeckoView geckoView;
    private boolean canGoBack;
    private boolean pageLoaded;
    private String pendingUrl;

    private SharedPreferences prefs;
    private Updater updater;
    private Speaker speaker;
    private Driving driving;
    private AudioSetup audioSetup;
    private boolean ttsEnabled;
    private boolean drivingMuted;
    private boolean voiceActive;

    private WebExtension.Port port;
    private MediaSession dashboard;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clearDashboard = this::hideDashboard;

    private ImageButton btnQuick, btnHome, btnTts, btnVoice;

    private GeckoSession.PermissionDelegate.Callback pendingAndroidPerms;
    private FilePrompt pendingFilePrompt;
    private GeckoResult<GeckoSession.PromptDelegate.PromptResponse> pendingFileResult;

    // ------------------------------------------------------------------ cycle de vie

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        DiagLog.init(getApplicationContext());   // journal conservé d'un démarrage à l'autre
        ttsEnabled = prefs.getBoolean(PREF_TTS, false);

        if (runtime == null) {
            GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                    .javaScriptEnabled(true)
                    .remoteDebuggingEnabled(false)
                    .automaticFontSizeAdjustment(false)
                    .fontSizeFactor(FONT_SCALE)
                    .preferredColorScheme(colorSchemeFor(getResources().getConfiguration()))
                    // Réglages internes du moteur (sortie du son, voir GeckoPrefs).
                    .configFilePath(GeckoPrefs.write(this, prefs))
                    .build();
            DiagLog.add("Démarrage OttoClaude " + Updater.installedVersion(this) + ", moteur audio "
                    + (GeckoPrefs.openSl(prefs) ? "OpenSL ES" : "AAudio") + ", sortie du son "
                    + (GeckoPrefs.outputMedia(prefs) ? "musique (expérimental)" : "d'origine (Firefox)"));
            runtime = GeckoRuntime.create(getApplicationContext(), settings);
        } else {
            runtime.getSettings().setPreferredColorScheme(colorSchemeFor(getResources().getConfiguration()));
            runtime.getSettings().setFontSizeFactor(FONT_SCALE);
        }

        session = new GeckoSession();
        session.setNavigationDelegate(new Nav());
        session.setPermissionDelegate(new Perms());
        session.setPromptDelegate(new Prompts());
        session.open(runtime);

        FrameLayout root = new FrameLayout(this);
        GeckoView view = new GeckoView(this);
        view.setSession(session);
        geckoView = view;
        root.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(makeButtonColumn(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL));
        setContentView(root);

        speaker = new Speaker(this);
        driving = new Driving(this, this);
        audioSetup = new AudioSetup(this, prefs, this);
        audioSetup.apply();
        // Le journal d'avant ce démarrage n'a pas été envoyé (plantage, redémarrage de la box…) : on l'envoie.
        if (DiagLog.previousLastLine != null
                && !DiagLog.previousLastLine.equals(prefs.getString(DiagUploader.PREF_LAST_LINE, null))) {
            scheduleAutoUpload("Journal d'avant le redémarrage", 20_000);
        }
        current = this;
        setupDashboard();

        // Adresse de départ : un partage reçu, sinon la dernière conversation, sinon une nouvelle.
        String start = urlFromIntent(getIntent());
        if (start == null) start = prefs.getString(PREF_LAST_URL, HOME_URL);
        pendingUrl = start;

        // On installe d'abord le petit module qui fait le pont avec claude.ai, puis on charge la page.
        runtime.getWebExtensionController()
                .ensureBuiltIn(EXT_URL, EXT_ID)
                .accept(ext -> {
                    session.getWebExtensionController().setMessageDelegate(ext, new Bridge(), NATIVE_APP);
                    ext.setMessageDelegate(new DiagBridge(), NATIVE_APP + "_diag");
                    loadPending();
                }, e -> loadPending());

        requestMissingPermissions();

        // Mise à jour intégrée : vérification au retour dans l'appli (1 h) + en arrière-plan avec notification (3 h).
        // Appui long sur le bouton vocal = tout de suite.
        updater = new Updater(this);
        Updater.schedule(this);
        if (getIntent().getBooleanExtra(Updater.EXTRA_OFFER, false)) updater.check(true);
        else if (Features.on(this, Features.UPDATE_NOTICE)) updater.checkDaily(prefs);
    }

    /** Une nouvelle version vient d'être détectée en arrière-plan alors que l'appli est ouverte. */
    void offerUpdateNow() {
        if (updater != null) updater.check(false);
    }

    private void requestMissingPermissions() {
        List<String> missing = new ArrayList<>();
        List<String> wanted = new ArrayList<>(List.of(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION));
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS); // avis de mise à jour
        for (String p : wanted) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (missing.isEmpty()) {
            driving.start();
            askBackgroundLocationOnce();
        } else {
            requestPermissions(missing.toArray(new String[0]), REQ_ANDROID_PERMS);
        }
    }

    /**
     * Position « toujours autorisée » : sans elle, Android coupe le GPS d'OttoClaude dès que Waze
     * passe devant (alerte essence, suivi de l'arrêt à la station). Demandé une seule fois.
     */
    private void askBackgroundLocationOnce() {
        if (prefs.getBoolean(PREF_BG_LOC_ASKED, false)) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) return;
        prefs.edit().putBoolean(PREF_BG_LOC_ASKED, true).apply();
        askBackgroundLocation();
    }

    private void askBackgroundLocation() {
        new AlertDialog.Builder(this)
                .setTitle("Position quand Waze est à l'écran")
                .setMessage("Pour l'alerte essence (station Total, détour, reprise de l'itinéraire), "
                        + "OttoClaude doit connaître la position même quand Waze est devant.\n\n"
                        + "À l'écran suivant, choisis « Toujours autoriser ».")
                .setPositiveButton("Continuer", (d, w) ->
                        requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, REQ_BG_LOCATION))
                .setNegativeButton("Plus tard", null)
                .show();
    }

    private void loadPending() {
        if (pageLoaded || pendingUrl == null) return;
        pageLoaded = true;
        session.loadUri(pendingUrl);
        pendingUrl = null;
    }

    private void load(String url) {
        if (pageLoaded) session.loadUri(url);
        else pendingUrl = url;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(Updater.EXTRA_OFFER, false)) {
            updater.check(true);
            return;
        }
        String url = urlFromIntent(intent);
        if (url != null) load(url);
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        driving.start();
        if (port != null) {
            try {
                port.postMessage(new JSONObject().put("type", "voicequery"));
            } catch (JSONException ignored) {
            }
        }
        audioSetup.apply();
        if (updater != null && Features.on(this, Features.UPDATE_NOTICE)) updater.checkDaily(prefs);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        // L'appli passe en arrière-plan : on rend la musique.
        setVoiceActive(false);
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
        if (current == this) current = null;
        visible = false;
        handler.removeCallbacksAndMessages(null);
        driving.stop();
        audioSetup.release();
        speaker.shutdown();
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

    private static String askUrl(String question) {
        return HOME_URL + "?q=" + Uri.encode(question.trim());
    }

    /** Texte ou lien partagé depuis une autre appli : nouvelle conversation pré-remplie. */
    private static String urlFromIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return null;
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text == null || text.toString().trim().isEmpty()) return null;
        return askUrl(text.toString());
    }

    /** Seul claude.ai reste dans l'appli (en HTTPS seulement). */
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

    /** Cartes -> Waze (ou Google Maps) ; tout le reste -> Firefox, sinon le navigateur par défaut. */
    private void openExternally(Uri uri) {
        Intent nav = Features.on(this, Features.MAPS_TO_WAZE) ? MapsLinks.toNavigation(uri) : null;
        if (nav != null) {
            try {
                startActivity(nav);
                // Destination retenue pour calculer un détour (station essence) : Waze ne la donne pas.
                if (MapsLinks.WAZE.equals(nav.getPackage())) FuelStop.rememberDestination(this, nav.getData());
                return;
            } catch (ActivityNotFoundException ignored) {
                // Ni Waze ni Google Maps : on retombe sur le navigateur.
            }
        }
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

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ colonne de boutons

    private LinearLayout makeButtonColumn() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(0, 0, dp(10), 0);

        btnQuick = smallButton(R.drawable.ic_bolt, "Raccourcis", v -> showQuickMenu());
        btnHome = smallButton(R.drawable.ic_home, "Je rentre à la maison", v -> ask(HOME_PROMPT));
        btnTts = smallButton(R.drawable.ic_speaker_off, "Lecture à voix haute", v -> toggleTts());
        btnVoice = new ImageButton(this);
        btnVoice.setImageResource(R.drawable.ic_voice);
        btnVoice.setBackgroundResource(R.drawable.btn_voice_bg);
        btnVoice.setContentDescription("Mode vocal (appui long : mises à jour)");
        btnVoice.setElevation(dp(4));
        btnVoice.setOnClickListener(v -> toggleVoice());
        btnVoice.setOnLongClickListener(v -> {
            updater.check(true);
            return true;
        });

        col.addView(btnQuick);
        col.addView(btnHome);
        col.addView(btnTts);
        col.addView(btnVoice);
        applyButtonSizes(false);
        refreshTtsIcon();
        return col;
    }

    private ImageButton smallButton(int icon, String description, android.view.View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setBackgroundResource(R.drawable.btn_small_bg);
        b.setContentDescription(description);
        b.setElevation(dp(3));
        b.setOnClickListener(click);
        return b;
    }

    private void applyButtonSizes(boolean big) {
        int small = dp(big ? 56 : 44), main = dp(big ? 68 : 54), gap = dp(big ? 14 : 10);
        for (ImageButton b : new ImageButton[]{btnQuick, btnHome, btnTts}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(small, small);
            lp.bottomMargin = gap;
            b.setLayoutParams(lp);
        }
        btnVoice.setLayoutParams(new LinearLayout.LayoutParams(main, main));
    }

    // ------------------------------------------------------------------ voix

    private boolean shouldSpeak() {
        if (voiceActive) return false;                 // claude.ai parle déjà lui-même
        return ttsEnabled;                             // uniquement si activé avec le bouton 🔊
    }

    private void toggleTts() {
        if (speaker.isSpeaking()) {                    // un appui pendant la lecture : on se tait
            speaker.stop();
            return;
        }
        ttsEnabled = !ttsEnabled;
        prefs.edit().putBoolean(PREF_TTS, ttsEnabled).apply();
        refreshTtsIcon();
        toast(shouldSpeak() ? "Lecture des réponses à voix haute : activée" : "Lecture à voix haute : coupée");
    }

    /** Icône du haut-parleur : allumée si les réponses sont lues automatiquement. */
    private void refreshTtsIcon() {
        boolean on = ttsEnabled;
        btnTts.setImageResource(on ? R.drawable.ic_speaker : R.drawable.ic_speaker_off);
    }

    private void toggleVoice() {
        if (port == null) {
            toast("Claude n'est pas encore chargé");
            return;
        }
        // La page décide : « Arrêter » si le mode vocal tourne déjà, sinon « Utiliser le mode vocal ».
        DiagLog.add("Bouton mode vocal touché (l'appli le croyait " + (voiceActive ? "actif" : "arrêté") + ")");
        speaker.stop();
        try {
            port.postMessage(new JSONObject().put("type", "voice"));
        } catch (JSONException ignored) {
        }
    }

    /**
     * Vrai toucher sur la page (appui puis relâché), aux coordonnées en pixels de l'écran de la vue.
     * Contrairement à un clic simulé en JavaScript, Firefox le compte comme un geste de l'utilisateur :
     * la page a alors le droit de démarrer son audio (sinon le mode vocal reste « suspended »).
     */
    private void tapPage(float x, float y) {
        if (geckoView == null) return;
        if (x < 0 || y < 0 || x > geckoView.getWidth() || y > geckoView.getHeight()) {
            DiagLog.add("Toucher hors de l'écran (" + (int) x + ", " + (int) y + ")");
            return;
        }
        long down = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        geckoView.dispatchTouchEvent(ev);
        ev.recycle();
        final float fx = x, fy = y;
        handler.postDelayed(() -> {
            MotionEvent up = MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, fx, fy, 0);
            up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            geckoView.dispatchTouchEvent(up);
            up.recycle();
        }, 60);
        DiagLog.add("Toucher envoyé au bouton du site (" + (int) x + ", " + (int) y + ")");
    }

    /** Mode vocal de claude.ai : la musique est en pause tant qu'il est actif. */
    private void setVoiceActive(boolean on) {
        voiceActive = on;
        speaker.holdMusic(on && Features.on(this, Features.MUSIC_PAUSE));
        refreshTtsIcon();
    }

    @Override
    public void onMicModeChanged(boolean raw) {
        sendMicMode(raw);
    }

    @Override
    public void testPageAudio() {
        if (port == null) {
            toast("Claude n'est pas encore chargé");
            return;
        }
        DiagLog.add("Test du son de la page : lancé (un bip doit sonner)");
        try {
            port.postMessage(new JSONObject().put("type", "selftest"));
        } catch (JSONException ignored) {
        }
        toast("Test du son lancé : résultat dans le journal dans ~20 s");
        scheduleAutoUpload("Test du son de la page", 22_000);
    }

    @Override
    public void restartApp() {
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i == null) {
            toast("Ferme et rouvre OttoClaude pour appliquer le réglage");
            return;
        }
        // Le moteur Firefox ne peut être recréé qu'au démarrage du processus : on relance l'appli
        // (Android démarre un nouveau processus pour l'écran demandé) puis on arrête celui-ci.
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
        Runtime.getRuntime().exit(0);
    }

    /** Envoi automatique du journal sur GitHub (si un jeton est enregistré), après un essai. */
    private String autoUploadReason = "";
    private final Runnable autoUpload = () -> audioSetup.uploader().send(autoUploadReason, true, null);

    private void scheduleAutoUpload(String reason, long delayMs) {
        if (!audioSetup.uploader().hasToken() || !Features.on(this, Features.LOG_UPLOAD)) return;
        autoUploadReason = reason;
        handler.removeCallbacks(autoUpload);
        handler.postDelayed(autoUpload, delayMs);
    }

    /** Micro coupé pendant que Claude parle (contre l'écho des haut-parleurs de la voiture). */
    private void sendHalfDuplex() {
        if (port == null) return;
        try {
            port.postMessage(new JSONObject().put("type", "halfduplex")
                    .put("on", Features.on(this, Features.HALF_DUPLEX)));
        } catch (JSONException ignored) {
        }
    }

    private void sendMicMode(boolean raw) {
        if (port == null) return;
        try {
            port.postMessage(new JSONObject().put("type", "micmode").put("raw", raw));
        } catch (JSONException ignored) {
        }
    }

    // ------------------------------------------------------------------ alertes Home Assistant

    /** Alerte envoyée par Home Assistant : lue à voix haute (même si la lecture auto est coupée) et affichée. */
    void announce(String text) {
        showOnDashboard("⚠ " + text, 60_000);
        speaker.speak(text);
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ mode conduite

    @Override
    public void onDrivingChanged(boolean isDriving) {
        drivingMuted = false;
        if (Features.on(this, Features.DRIVING_MODE)) {
            runtime.getSettings().setFontSizeFactor(isDriving ? FONT_SCALE_DRIVING : FONT_SCALE);
            applyButtonSizes(isDriving);
            toast(isDriving ? "Mode conduite : texte et boutons agrandis" : "Mode conduite terminé");
        }
        refreshTtsIcon();
        handler.removeCallbacks(autoFuelCheck);
        if (isDriving && FuelStop.isLow(this)) handler.postDelayed(autoFuelCheck, FUEL_CHECK_AFTER_START_MS);
    }

    @Override
    public void onPosition(Location loc) {
        String resume = FuelStop.onPosition(this, loc);
        if (resume != null) {
            speaker.speak(resume);
            showOnDashboard("⛽ " + resume, 60_000);
        }
    }

    // ------------------------------------------------------------------ essence basse

    private final Runnable autoFuelCheck = () -> {
        if (FuelStop.autoAllowed(this)) checkFuel(true);
    };

    private Location haPosition;   // position envoyée par Home Assistant avec l'alerte (secours)

    /** Home Assistant : essence sous 10 %. On cherche si la voiture roule, sinon au prochain départ. */
    void onFuelLow(boolean moving, Location fromHa) {
        if (fromHa != null) haPosition = fromHa;
        if (!(moving || driving.isDriving())) return;
        handler.removeCallbacks(autoFuelCheck);
        handler.postDelayed(autoFuelCheck, 5_000);
    }

    /** Cherche la station Total la plus pratique et la propose (auto : alerte, sinon Raccourcis). */
    private void checkFuel(boolean auto) {
        Location here = driving.lastLocation();
        long now = System.currentTimeMillis();
        if ((here == null || now - here.getTime() > 5 * 60_000L)
                && haPosition != null && now - haPosition.getTime() < 10 * 60_000L) {
            here = haPosition;   // GPS coupé en arrière-plan : position vue par Home Assistant
        }
        if (here == null) {
            if (!auto) toast("Position GPS inconnue pour l'instant");
            return;
        }
        if (auto) FuelStop.markAutoRun(this);
        else toast("Je cherche la station Total la plus pratique…");
        int pct = FuelStop.isLow(this) ? FuelStop.percent(this) : -1;
        final Location from = here;
        DiagLog.add("Essence : recherche de station (" + (auto ? "alerte" : "à la main") + ")");
        new Thread(() -> {
            FuelStop.Offer o = null;
            String error = null;
            try {
                o = FuelStop.search(getApplicationContext(), from, pct);
            } catch (Exception e) {
                error = e.getClass().getSimpleName();
                DiagLog.add("Essence : recherche impossible (" + error + ")");
            }
            final FuelStop.Offer offer = o;
            final boolean failed = error != null;
            handler.post(() -> {
                if (offer != null) showFuelOffer(offer);
                else if (!auto) toast(failed ? "Recherche impossible (réseau ?)" : "Aucune station Total à moins de 25 km");
            });
        }).start();
    }

    private AlertDialog fuelDialog;

    private void showFuelOffer(FuelStop.Offer o) {
        if (isFinishing()) return;
        FuelStop.rememberOffer(this, o);
        speaker.speak(o.speech());
        showOnDashboard("⛽ " + o.summary(), 60_000);
        if (!visible) {
            FuelStop.notifyOffer(this, o);
            return;
        }
        FuelStop.cancelNotification(this);
        if (fuelDialog != null && fuelDialog.isShowing()) fuelDialog.dismiss();
        fuelDialog = new AlertDialog.Builder(this)
                .setTitle(o.title())
                .setMessage(o.summary() + (o.dest == null
                        ? "\n\nDestination Waze inconnue : pas de calcul de détour."
                        : "\n\nTrajet vers " + o.dest.name + " (estimation sans trafic)."))
                .setPositiveButton("Ajouter l'arrêt", (d, w) -> {
                    speaker.stop();
                    try {
                        startActivity(o.wazeIntent());
                    } catch (ActivityNotFoundException e) {
                        toast("Waze n'est pas installé");
                    }
                })
                .setNegativeButton("Non merci", (d, w) -> speaker.stop())
                .show();
    }

    // ------------------------------------------------------------------ raccourcis

    private List<String> prompts() {
        String saved = prefs.getString(PREF_PROMPTS, null);
        List<String> list = new ArrayList<>();
        for (String s : (saved == null ? String.join("\n", DEFAULT_PROMPTS) : saved).split("\n")) {
            if (!s.trim().isEmpty()) list.add(s.trim());
        }
        return list;
    }

    private void showQuickMenu() {
        List<String> p = prompts();
        List<String> items = new ArrayList<>();
        items.add("📍 Contexte voiture (position, autonomie, trajet)");
        items.addAll(p);
        items.add("✏️ Modifier la liste");
        items.add("🚗 Nom de la voiture : " + carName());
        items.add("🎛 Audio : micro, sortie, test du micro");
        items.add("⛽ Station Total la plus pratique");
        items.add("⚙️ Fonctions automatiques (activer / couper)");
        final int edit = 1 + p.size(), car = edit + 1, audio = edit + 2, fuel = edit + 3, features = edit + 4;
        new AlertDialog.Builder(this)
                .setTitle("Raccourcis")
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    if (which == 0) askWithCarContext();
                    else if (which == edit) editPrompts();
                    else if (which == car) editCarName();
                    else if (which == audio) audioSetup.showDialog();
                    else if (which == features) showFeatures();
                    else if (which == fuel) {
                        if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                != PackageManager.PERMISSION_GRANTED) askBackgroundLocation();
                        checkFuel(false);
                    }
                    else ask(p.get(which - 1));
                })
                .show();
    }

    /** Activer / couper les fonctions automatiques (alertes, essence, mode conduite…). */
    private void showFeatures() {
        boolean[] checked = new boolean[Features.KEYS.length];
        for (int i = 0; i < checked.length; i++) checked[i] = Features.on(this, Features.KEYS[i]);
        new AlertDialog.Builder(this)
                .setTitle("Fonctions automatiques")
                .setMultiChoiceItems(Features.LABELS, checked, (d, which, isChecked) -> {
                    String key = Features.KEYS[which];
                    Features.set(this, key, isChecked);
                    DiagLog.add("Fonction " + key.replace("feat_", "") + (isChecked ? " activée" : " coupée"));
                    if (key.equals(Features.MUSIC_PAUSE)) speaker.holdMusic(voiceActive && isChecked);
                    if (key.equals(Features.HALF_DUPLEX)) sendHalfDuplex();
                    if (key.equals(Features.FUEL) && !isChecked) {
                        handler.removeCallbacks(autoFuelCheck);
                        FuelStop.cancelNotification(this);
                    }
                    if (key.equals(Features.DRIVING_MODE) && !isChecked) {
                        runtime.getSettings().setFontSizeFactor(FONT_SCALE);
                        applyButtonSizes(false);
                    }
                })
                .setPositiveButton("OK", null)
                .show();
    }

    private void editPrompts() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(5);
        input.setText(String.join("\n", prompts()));
        int pad = dp(20);
        input.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this)
                .setTitle("Une question par ligne")
                .setView(input)
                .setPositiveButton("Enregistrer", (d, w) ->
                        prefs.edit().putString(PREF_PROMPTS, input.getText().toString().trim()).apply())
                .setNeutralButton("Par défaut", (d, w) -> prefs.edit().remove(PREF_PROMPTS).apply())
                .setNegativeButton("Annuler", null)
                .show();
    }

    /** Nom donné à la voiture dans le contexte envoyé à Claude (réglé dans l'appli, jamais dans le code). */
    private String carName() {
        return prefs.getString(PREF_CAR_NAME, "ma voiture");
    }

    private void editCarName() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setText(carName());
        input.setSelectAllOnFocus(true);
        int pad = dp(20);
        input.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this)
                .setTitle("Nom de la voiture")
                .setMessage("Utilisé dans le « contexte voiture » envoyé à Claude (ex. : ma Captur).")
                .setView(input)
                .setPositiveButton("Enregistrer", (d, w) ->
                        prefs.edit().putString(PREF_CAR_NAME, input.getText().toString().trim()).apply())
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void ask(String question) {
        speaker.stop();
        load(askUrl(question));
    }

    private void askWithCarContext() {
        toast("Je récupère la position…");
        new Thread(() -> {
            String sentence = driving.contextSentence(carName());
            handler.post(() -> ask(sentence));
        }).start();
    }

    // ------------------------------------------------------------------ tableau de bord et volant

    private void setupDashboard() {
        dashboard = new MediaSession(this, "OttoClaude");
        // Touches du volant / de la voiture, quand OttoClaude est le « média en cours ».
        dashboard.setCallback(new MediaSession.Callback() {
            @Override public void onSkipToNext() { toggleVoice(); }
            @Override public void onSkipToPrevious() { toggleVoice(); }
            @Override public void onPause() { speaker.stop(); }
            @Override public void onStop() { speaker.stop(); }
            @Override public void onPlay() { }
        });
    }

    /** Publie un texte comme « titre en cours » ; la box le relaie au combiné de la voiture. */
    /** Itinéraire de Claude (Home Assistant) lancé dans Waze. */
    void showNavigationStarted(String name) {
        showOnDashboard("🧭 " + (name == null ? "Navigation lancée dans Waze" : name), 20_000);
    }

    private void showOnDashboard(String text, long durationMs) {
        if (text == null || text.isEmpty()) return;
        dashboard.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, text)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Claude")
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, text)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "Claude")
                .build());
        dashboard.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .build());
        dashboard.setActive(true);
        handler.removeCallbacks(clearDashboard);
        handler.postDelayed(clearDashboard, durationMs);
    }

    /** Rend la main (à Spotify par exemple). */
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
            sendMicMode(audioSetup.rawMic());
            sendHalfDuplex();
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

    /** Messages du script d'arrière-plan (diagnostic réseau). */
    private static class DiagBridge implements WebExtension.MessageDelegate {
        @Override
        public void onConnect(WebExtension.Port p) {
            p.setDelegate(new WebExtension.PortDelegate() {
                @Override
                public void onPortMessage(Object message, WebExtension.Port from) {
                    if (message instanceof JSONObject) DiagLog.add(((JSONObject) message).optString("text"));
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
                    prefs.edit().putString(PREF_LAST_URL, u.toString()).apply();
                }
                break;
            }
            case "diag":
                DiagLog.add(msg.optString("text"));
                break;
            case "mic":
                if (msg.has("error")) toast("Micro brut indisponible : " + msg.optString("error"));
                break;
            case "state":
                if ("thinking".equals(msg.optString("state"))) showOnDashboard("Claude réfléchit…", 60_000);
                break;
            case "reply":
                showOnDashboard(msg.optString("text"), DASHBOARD_DURATION_MS);
                if (shouldSpeak()) speaker.speak(msg.optString("full", msg.optString("text")));
                break;
            case "voicestate": {
                // État réel du mode vocal sur la page (il peut changer sans notre bouton).
                boolean active = msg.optBoolean("active");
                if (active != voiceActive) {
                    DiagLog.add("Mode vocal de la page : " + (active ? "actif" : "arrêté"));
                    setVoiceActive(active);
                    if (!active) hideDashboard();
                }
                if (active) speaker.stop();
                break;
            }
            case "voice":
                if (msg.optBoolean("found")) {
                    boolean starting = !msg.optBoolean("stopping");
                    setVoiceActive(starting);
                    if (starting) {
                        scheduleAutoUpload("Mode vocal lancé", 35_000);
                        showOnDashboard("Claude écoute…", 15_000);
                    } else {
                        hideDashboard();
                    }
                }
                if (msg.has("x") && msg.has("y")) {
                    double dpr = msg.optDouble("dpr", 1);
                    tapPage((float) (msg.optDouble("x") * dpr), (float) (msg.optDouble("y") * dpr));
                }
                if (!msg.optBoolean("found")) {
                    setVoiceActive(false);
                    hideDashboard();
                    toast("Bouton du mode vocal introuvable sur cette page");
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
            // Tout le reste (cartes, autres sites, http, intent:, mailto:) part hors de l'appli.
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
            // Pas de réseau (tunnel, parking…) : page maison, nouvel essai toutes les 5 s.
            String target = (uri != null && isClaudeOrigin(uri)) ? uri : HOME_URL;
            return GeckoResult.fromValue(tunnelPage(target));
        }

        @Override
        public void onCanGoBack(GeckoSession s, boolean value) {
            canGoBack = value;
        }
    }

    /**
     * Page « tunnel ». On peut y taper (ou dicter au clavier) une question : elle est mise dans
     * l'adresse de la prochaine tentative, donc elle survit aux échecs et part au retour du réseau.
     */
    private static String tunnelPage(String target) {
        String queued = "";
        try {
            String q = Uri.parse(target).getQueryParameter("q");
            if (q != null) queued = q;
        } catch (UnsupportedOperationException ignored) {
        }
        String html = "<!doctype html><html lang='fr'><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Dans le tunnel</title><style>"
                + ":root{color-scheme:light dark;--bg:#f5f0e8;--fg:#2b2a27;--mute:#6b675f;--acc:#d97757;--field:#fff}"
                + "@media (prefers-color-scheme:dark){:root{--bg:#1f1e1c;--fg:#ece7de;--mute:#a39e94;--field:#2b2a27}}"
                + "body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;"
                + "background:var(--bg);color:var(--fg);font:18px/1.5 system-ui,sans-serif;text-align:center}"
                + "main{padding:24px;max-width:560px;width:100%;box-sizing:border-box}.car{font-size:64px}"
                + "h1{font-size:26px;margin:.3em 0}p{color:var(--mute);margin:.4em 0}"
                + ".n{color:var(--acc);font-weight:600}"
                + "textarea{width:100%;box-sizing:border-box;margin-top:14px;padding:12px;border-radius:12px;"
                + "border:1px solid var(--mute);background:var(--field);color:var(--fg);font:17px system-ui,sans-serif}"
                + "button{margin-top:12px;padding:12px 26px;border:0;border-radius:24px;background:var(--acc);"
                + "color:#fff;font-size:17px}"
                + "</style></head><body><main>"
                + "<div class='car'>🚗💨🕳️</div>"
                + "<h1>La Captur est dans un tunnel</h1>"
                + "<p>Claude ne capte plus rien. Il en profite pour méditer sur le sens des phares.</p>"
                + "<p>Nouvel essai dans <span class='n' id='n'>5</span> s…</p>"
                + "<textarea id='q' rows='2' placeholder='Une question en attendant ? Elle partira à la sortie du tunnel.'>"
                + escapeHtml(queued) + "</textarea>"
                + "<button onclick='go()'>Réessayer maintenant</button>"
                + "</main><script>"
                + "var base=" + JSONObject.quote(HOME_URL) + ",t=" + JSONObject.quote(target) + ",n=5;"
                + "function go(){var v=document.getElementById('q').value.trim();"
                + "location.replace(v?base+'?q='+encodeURIComponent(v):t)}"
                + "window.addEventListener('online',go);"
                + "setInterval(function(){n--;if(n<=0){go();n=5}"
                + "document.getElementById('n').textContent=n},1000);"
                + "</script></body></html>";
        return "data:text/html;charset=utf-8;base64,"
                + Base64.encodeToString(html.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;");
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
                DiagLog.add("Micro refusé à la page (" + Uri.parse(uri).getHost() + ", sources : "
                        + (audio == null ? 0 : audio.length) + ")");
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
            DiagLog.add("Micro accordé à claude.ai : " + mic.name);
        }

        @Override
        public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s, ContentPermission perm) {
            // Lecture automatique du son : sans elle, le moteur bloque la voix de Claude
            // (surtout quand le mode vocal est lancé par le bouton de l'appli ou du volant,
            // qui ne compte pas comme un vrai geste sur la page). Autorisée pour claude.ai seulement.
            boolean autoplay = perm.permission == PERMISSION_AUTOPLAY_AUDIBLE
                    || perm.permission == PERMISSION_AUTOPLAY_INAUDIBLE;
            if (autoplay && isClaudeOrigin(perm.uri)) {
                DiagLog.add("Lecture du son autorisée à claude.ai (" + permissionName(perm.permission) + ")");
                return GeckoResult.fromValue(ContentPermission.VALUE_ALLOW);
            }
            DiagLog.add("Autorisation demandée par " + Uri.parse(perm.uri).getHost() + " : "
                    + permissionName(perm.permission) + " (non accordée)");
            return GeckoSession.PermissionDelegate.super.onContentPermissionRequest(s, perm);
        }
    }

    private static String permissionName(int p) {
        switch (p) {
            case GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE: return "son automatique";
            case GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE: return "lecture muette";
            case GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION: return "position";
            case GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION: return "notifications";
            case GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE: return "stockage";
            case GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS: return "accès au stockage";
            default: return "type " + p;
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_ANDROID_PERMS) return;
        if (Arrays.asList(perms).contains(Manifest.permission.ACCESS_FINE_LOCATION)) {
            driving.start();
            if (pendingAndroidPerms == null) askBackgroundLocationOnce();
        }
        if (pendingAndroidPerms == null) return;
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
