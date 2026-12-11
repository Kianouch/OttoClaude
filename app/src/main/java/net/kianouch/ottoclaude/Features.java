package net.kianouch.ottoclaude;

import android.content.Context;

/**
 * Fonctions automatiques qu'on peut couper dans Raccourcis > « Fonctions automatiques ».
 * Toutes actives par défaut. Les réglages restent sur la box (préférences de l'appli).
 */
final class Features {

    static final String HA_ALERTS = "feat_ha_alerts";
    static final String FUEL = "feat_fuel";
    static final String FUEL_RESUME = "feat_fuel_resume";
    static final String DRIVING_MODE = "feat_driving_mode";
    static final String MUSIC_PAUSE = "feat_music_pause";
    static final String MAPS_TO_WAZE = "feat_maps_to_waze";
    static final String UPDATE_NOTICE = "feat_update_notice";
    static final String LOG_UPLOAD = "feat_log_upload";
    static final String HALF_DUPLEX = "feat_half_duplex";
    static final String NAV_FROM_HA = "feat_nav_from_ha";

    /** Clés et libellés, dans l'ordre du menu. */
    static final String[] KEYS = {
            HA_ALERTS, FUEL, FUEL_RESUME, DRIVING_MODE, MUSIC_PAUSE, HALF_DUPLEX, MAPS_TO_WAZE, NAV_FROM_HA,
            UPDATE_NOTICE, LOG_UPLOAD
    };
    static final String[] LABELS = {
            "🔔 Alertes Home Assistant lues à voix haute",
            "⛽ Alerte essence : station Total et détour",
            "🧭 Proposer de reprendre l'itinéraire après la station",
            "🚗 Mode conduite (texte et boutons agrandis)",
            "⏸ Musique en pause pendant le mode vocal",
            "🎙 Micro coupé pendant que Claude parle (évite l'écho)",
            "🗺 Liens de carte ouverts dans Waze",
            "🧭 Itinéraires envoyés par Claude ouverts dans Waze",
            "⬆️ Avis de mise à jour automatique",
            "📤 Envoi automatique du journal sur GitHub"
    };

    private Features() {
    }

    static boolean on(Context ctx, String key) {
        return FuelStop.prefs(ctx).getBoolean(key, true);
    }

    static void set(Context ctx, String key, boolean value) {
        FuelStop.prefs(ctx).edit().putBoolean(key, value).apply();
    }
}
