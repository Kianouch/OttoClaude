package net.kianouch.ottoclaude;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Essence basse : station Total la plus pratique, détour, et ajout dans Waze.
 *
 * Déclenchement : Home Assistant (FuelReceiver) quand le réservoir passe sous 10 %, puis à chaque
 * début de trajet tant que c'est le cas ; ou à la main (Raccourcis).
 *
 * Waze ne laisse aucune appli lire l'itinéraire en cours, ni y ajouter une étape. Donc :
 * - le détour est calculé par rapport à la destination qu'OttoClaude a lui-même envoyée à Waze
 *   (lien de carte ouvert depuis claude.ai, ou destination donnée par Home Assistant) ;
 *   sinon on donne la distance et le temps jusqu'à la station, en préférant celles devant la voiture ;
 * - « Ajouter l'arrêt » envoie la station à Waze ; quand la voiture repart de la station,
 *   OttoClaude propose de relancer la destination d'origine.
 *
 * Données : OpenStreetMap (Overpass) pour les stations, OSRM pour les temps de trajet (sans trafic).
 * Rien de personnel (position, adresse) ne va dans le journal de diagnostic : il est publié sur GitHub.
 */
final class FuelStop {

    static final String CHANNEL = "essence";
    static final int NOTIF_ID = 4201;

    private static final String P_LOW = "fuel_low";
    private static final String P_PCT = "fuel_pct";
    private static final String P_LAST_AUTO = "fuel_last_auto";
    private static final String P_DEST_LAT = "nav_dest_lat";
    private static final String P_DEST_LON = "nav_dest_lon";
    private static final String P_DEST_Q = "nav_dest_q";
    private static final String P_DEST_TS = "nav_dest_ts";
    private static final String P_STOP_LAT = "fuel_stop_lat";
    private static final String P_STOP_LON = "fuel_stop_lon";
    private static final String P_STOP_TS = "fuel_stop_ts";
    private static final String P_STOP_REACHED = "fuel_stop_reached";
    private static final String P_RESUME_URI = "fuel_resume_uri";
    private static final String P_RESUME_NAME = "fuel_resume_name";

    private static final long DEST_VALID_MS = 4 * 3600_000L;     // destination Waze retenue 4 h
    private static final long STOP_VALID_MS = 2 * 3600_000L;     // arrêt proposé : 2 h pour y passer
    private static final long AUTO_COOLDOWN_MS = 20 * 60_000L;   // pas deux annonces auto en 20 min
    private static final int MAX_CANDIDATES = 8;

    private static final String[] OVERPASS = {
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
    };
    private static final String OSRM = "https://router.project-osrm.org/table/v1/driving/";

    private FuelStop() {
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("ottoclaude", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ état de l'essence

    static boolean isLow(Context ctx) {
        return prefs(ctx).getBoolean(P_LOW, false);
    }

    static int percent(Context ctx) {
        return prefs(ctx).getInt(P_PCT, -1);
    }

    static void setFuel(Context ctx, boolean low, int pct) {
        SharedPreferences.Editor e = prefs(ctx).edit().putBoolean(P_LOW, low).putInt(P_PCT, pct);
        if (!low) e.remove(P_LAST_AUTO);
        e.apply();
        if (!low) cancelNotification(ctx);
    }

    /** Une annonce automatique est permise (essence basse, pas d'annonce dans les 20 dernières minutes). */
    static boolean autoAllowed(Context ctx) {
        if (!isLow(ctx) || !Features.on(ctx, Features.FUEL)) return false;
        long last = prefs(ctx).getLong(P_LAST_AUTO, 0);
        return System.currentTimeMillis() - last > AUTO_COOLDOWN_MS;
    }

    static void markAutoRun(Context ctx) {
        prefs(ctx).edit().putLong(P_LAST_AUTO, System.currentTimeMillis()).apply();
    }

    // ------------------------------------------------------------------ destination Waze connue

    /** Appelé quand OttoClaude envoie une navigation à Waze (lien de carte). */
    static void rememberDestination(Context ctx, Uri waze) {
        if (waze == null) return;
        String ll = null, q = null;
        try {
            ll = waze.getQueryParameter("ll");
            q = waze.getQueryParameter("q");
        } catch (UnsupportedOperationException ignored) {
        }
        SharedPreferences.Editor e = prefs(ctx).edit()
                .remove(P_DEST_LAT).remove(P_DEST_LON).remove(P_DEST_Q)
                .putLong(P_DEST_TS, System.currentTimeMillis());
        double[] c = parseLatLon(ll);
        if (c != null) {
            e.putString(P_DEST_LAT, Double.toString(c[0])).putString(P_DEST_LON, Double.toString(c[1]));
        } else if (q != null && !q.trim().isEmpty()) {
            e.putString(P_DEST_Q, q.trim());
        } else {
            e.remove(P_DEST_TS);
        }
        e.apply();
    }

    /** Destination donnée par Home Assistant (ex. retour à la maison en cours). */
    static void rememberDestination(Context ctx, double lat, double lon, String name) {
        prefs(ctx).edit()
                .putString(P_DEST_LAT, Double.toString(lat)).putString(P_DEST_LON, Double.toString(lon))
                .putString(P_DEST_Q, name == null ? "" : name)
                .putLong(P_DEST_TS, System.currentTimeMillis())
                .apply();
    }

    static void forgetDestination(Context ctx) {
        prefs(ctx).edit().remove(P_DEST_LAT).remove(P_DEST_LON).remove(P_DEST_Q).remove(P_DEST_TS).apply();
    }

    /** Destination en cours connue d'OttoClaude (géocodée si besoin : à appeler hors du fil principal). */
    static Place destination(Context ctx) {
        SharedPreferences p = prefs(ctx);
        long ts = p.getLong(P_DEST_TS, 0);
        if (ts == 0 || System.currentTimeMillis() - ts > DEST_VALID_MS) return null;
        String q = p.getString(P_DEST_Q, null);
        String lat = p.getString(P_DEST_LAT, null), lon = p.getString(P_DEST_LON, null);
        if (lat != null && lon != null) {
            try {
                Place d = new Place(Double.parseDouble(lat), Double.parseDouble(lon));
                d.name = q == null || q.isEmpty() ? "ta destination" : q;
                return d;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        if (q == null || q.isEmpty()) return null;
        try {
            if (!Geocoder.isPresent()) return null;
            List<Address> a = new Geocoder(ctx, Locale.FRANCE).getFromLocationName(q, 1);
            if (a == null || a.isEmpty() || !a.get(0).hasLatitude()) return null;
            Place d = new Place(a.get(0).getLatitude(), a.get(0).getLongitude());
            d.name = q;
            p.edit().putString(P_DEST_LAT, Double.toString(d.lat)).putString(P_DEST_LON, Double.toString(d.lon)).apply();
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ recherche

    static final class Place {
        final double lat, lon;
        String name;

        Place(double lat, double lon) {
            this.lat = lat;
            this.lon = lon;
        }

        double metersTo(double la, double lo) {
            float[] r = new float[1];
            Location.distanceBetween(lat, lon, la, lo, r);
            return r[0];
        }

        Uri wazeUri() {
            return Uri.parse(String.format(Locale.US, "https://waze.com/ul?ll=%.6f,%.6f&navigate=yes", lat, lon));
        }
    }

    /** Résultat : la station retenue et ce qu'on en dit. */
    static final class Offer {
        Place station;
        String label;            // « TotalEnergies, avenue …, Ville »
        double km = -1;          // jusqu'à la station
        int min = -1;
        boolean ahead;
        Place dest;              // destination connue, sinon null
        double detourKm = -1;
        int detourMin = -1;
        int pct = -1;
        boolean straightLine;    // temps de trajet indisponibles : distance à vol d'oiseau

        Intent wazeIntent() {
            Intent i = new Intent(Intent.ACTION_VIEW, station.wazeUri());
            i.setPackage(MapsLinks.WAZE);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return i;
        }

        String title() {
            return pct >= 0 ? "⛽ Essence à " + pct + " % : station Total" : "⛽ Station Total";
        }

        /** Texte court (notification, tableau de bord). */
        String summary() {
            StringBuilder sb = new StringBuilder(label);
            if (dest != null && detourMin >= 0) {
                sb.append(" · détour ").append(detourMin).append(" min (").append(km1(detourKm)).append(" km)");
            } else if (km >= 0) {
                sb.append(" · ").append(km1(km)).append(" km");
                if (min >= 0) sb.append(", ").append(min).append(" min");
            }
            return sb.toString();
        }

        /** Ce qui est lu à voix haute. */
        String speech() {
            StringBuilder sb = new StringBuilder();
            if (pct >= 0) sb.append("Essence à ").append(pct).append(" %. ");
            if (dest != null && detourMin >= 0) {
                sb.append("Station Total la plus pratique sur ton trajet vers ").append(dest.name).append(" : ")
                        .append(label).append(". ");
                if (detourMin <= 1 && detourKm < 1) sb.append("Elle est quasiment sur ta route. ");
                else sb.append("Détour d'environ ").append(detourMin).append(" minutes, ")
                        .append(km1(detourKm)).append(" kilomètres. ");
                sb.append("Je l'ajoute comme étape dans Waze ? Touche « Ajouter l'arrêt ».");
            } else {
                sb.append("Station Total la plus proche").append(ahead ? " devant toi" : "").append(" : ")
                        .append(label).append(", à ").append(km1(km)).append(" kilomètres");
                if (straightLine) sb.append(" à vol d'oiseau");
                else if (min >= 0) sb.append(", environ ").append(min).append(" minutes");
                sb.append(". Je ne connais pas la destination de ton trajet Waze, donc pas de calcul de détour. ")
                        .append("Touche « Ajouter l'arrêt » pour l'envoyer à Waze.");
            }
            return sb.toString();
        }
    }

    static String km1(double km) {
        return km < 10 ? String.format(Locale.FRANCE, "%.1f", km) : String.valueOf(Math.round(km));
    }

    /**
     * Cherche la station Total la plus pratique (réseau : jamais sur le fil principal).
     * @return null si aucune station Total à moins de 25 km.
     */
    static Offer search(Context ctx, Location here, int pct) throws Exception {
        double la = here.getLatitude(), lo = here.getLongitude();
        List<Place> found = stations(la, lo, 8000);
        if (found.isEmpty()) found = stations(la, lo, 25000);
        if (found.isEmpty()) return null;
        Collections.sort(found, (a, b) -> Double.compare(a.metersTo(la, lo), b.metersTo(la, lo)));
        List<Place> cand = new ArrayList<>(found.subList(0, Math.min(MAX_CANDIDATES, found.size())));

        // Sans destination : on préfère les stations devant la voiture (cap GPS), s'il y en a.
        Place dest = destination(ctx);
        if (dest != null && dest.metersTo(la, lo) < 500) {
            forgetDestination(ctx);      // déjà arrivé
            dest = null;
        }
        boolean[] ahead = new boolean[cand.size()];
        boolean anyAhead = false;
        boolean moving = here.hasBearing() && here.hasSpeed() && here.getSpeed() > 4f;
        for (int i = 0; i < cand.size(); i++) {
            if (!moving) break;
            Location s = new Location("osm");
            s.setLatitude(cand.get(i).lat);
            s.setLongitude(cand.get(i).lon);
            float diff = Math.abs(((here.bearingTo(s) - here.getBearing()) % 360 + 540) % 360 - 180);
            ahead[i] = diff <= 70;
            anyAhead |= ahead[i];
        }

        Offer o = new Offer();
        o.pct = pct;
        o.dest = dest;
        int best = -1;
        try {
            double[][] t = table(here, dest, cand);   // [0] durées, [1] distances
            double bestScore = Double.MAX_VALUE;
            for (int i = 0; i < cand.size(); i++) {
                double score;
                if (dest != null) {
                    score = t[0][i];                       // détour en secondes
                } else {
                    if (anyAhead && !ahead[i]) continue;
                    score = t[0][i];                       // temps jusqu'à la station
                }
                if (Double.isNaN(score)) continue;
                if (score < bestScore) {
                    bestScore = score;
                    best = i;
                }
            }
            if (best >= 0) {
                if (dest != null) {
                    o.detourMin = (int) Math.max(0, Math.round(t[0][best] / 60));
                    o.detourKm = Math.max(0, t[1][best] / 1000);
                    o.min = (int) Math.round(t[2][best] / 60);
                    o.km = t[3][best] / 1000;
                } else {
                    o.min = (int) Math.max(1, Math.round(t[0][best] / 60));
                    o.km = t[1][best] / 1000;
                }
            }
        } catch (Exception e) {
            DiagLog.add("Essence : temps de trajet indisponibles (" + e.getClass().getSimpleName() + ")");
        }
        if (best < 0) {
            // Pas de temps de trajet : la plus proche à vol d'oiseau (devant si possible).
            o.dest = null;
            for (int i = 0; i < cand.size(); i++) {
                if (!anyAhead || ahead[i]) {
                    best = i;
                    break;
                }
            }
            o.km = cand.get(best).metersTo(la, lo) / 1000;
            o.straightLine = true;
        }
        o.station = cand.get(best);
        o.ahead = anyAhead && ahead[best];
        o.label = label(ctx, o.station);
        DiagLog.add("Essence : " + found.size() + " station(s) Total trouvée(s), "
                + (o.dest != null ? "détour calculé vers la destination connue" : "destination Waze inconnue")
                + (o.straightLine ? ", sans temps de trajet" : ""));
        return o;
    }

    /** Stations Total (TotalEnergies, Total Access…) autour d'un point, via OpenStreetMap. */
    private static List<Place> stations(double la, double lo, int radius) throws Exception {
        String around = String.format(Locale.US, "(around:%d,%.6f,%.6f)", radius, la, lo);
        String q = "[out:json][timeout:20];("
                + "nwr[\"amenity\"=\"fuel\"][\"brand\"~\"total\",i]" + around + ";"
                + "nwr[\"amenity\"=\"fuel\"][\"name\"~\"total\",i]" + around + ";"
                + "nwr[\"amenity\"=\"fuel\"][\"operator\"~\"total\",i]" + around + ";"
                + ");out center tags;";
        Exception last = null;
        for (String url : OVERPASS) {
            try {
                JSONObject json = new JSONObject(post(url, "data=" + Uri.encode(q)));
                JSONArray els = json.optJSONArray("elements");
                List<Place> out = new ArrayList<>();
                if (els == null) return out;
                for (int i = 0; i < els.length(); i++) {
                    JSONObject e = els.getJSONObject(i);
                    JSONObject tags = e.optJSONObject("tags");
                    if (tags == null) tags = new JSONObject();
                    String access = tags.optString("access", "");
                    if (access.equals("private") || access.equals("no")) continue;
                    if (!tags.optString("disused:amenity", "").isEmpty()) continue;
                    double plat, plon;
                    if (e.has("lat")) {
                        plat = e.getDouble("lat");
                        plon = e.getDouble("lon");
                    } else if (e.has("center")) {
                        plat = e.getJSONObject("center").getDouble("lat");
                        plon = e.getJSONObject("center").getDouble("lon");
                    } else {
                        continue;
                    }
                    Place p = new Place(plat, plon);
                    p.name = osmLabel(tags);
                    out.add(p);
                }
                return out;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("Overpass");
    }

    private static String osmLabel(JSONObject tags) {
        String brand = tags.optString("brand", "");
        String name = tags.optString("name", "");
        String head = !brand.isEmpty() ? brand : (!name.isEmpty() ? name : "Total");
        if (name.toLowerCase(Locale.ROOT).contains("access") && !head.toLowerCase(Locale.ROOT).contains("access")) {
            head += " Access";
        }
        String street = tags.optString("addr:street", "");
        String city = tags.optString("addr:city", "");
        StringBuilder sb = new StringBuilder(head);
        if (!street.isEmpty()) sb.append(", ").append(street);
        if (!city.isEmpty()) sb.append(", ").append(city);
        return sb.toString();
    }

    /** Libellé lisible : celui d'OpenStreetMap, complété par l'adresse d'Android s'il manque la rue. */
    private static String label(Context ctx, Place s) {
        String l = s.name == null ? "Total" : s.name;
        if (l.contains(",")) return l;
        try {
            if (Geocoder.isPresent()) {
                List<Address> a = new Geocoder(ctx, Locale.FRANCE).getFromLocation(s.lat, s.lon, 1);
                if (a != null && !a.isEmpty()) {
                    String street = a.get(0).getThoroughfare(), city = a.get(0).getLocality();
                    if (street != null) l += ", " + street;
                    if (city != null) l += ", " + city;
                }
            }
        } catch (Exception ignored) {
        }
        return l;
    }

    /**
     * Temps de trajet OSRM pour chaque station candidate.
     * Avec destination : [0] détour (s), [1] détour (m), [2] temps jusqu'à la station (s), [3] distance (m).
     * Sans destination : [0] temps jusqu'à la station (s), [1] distance (m).
     * NaN quand OSRM ne trouve pas de route.
     */
    private static double[][] table(Location here, Place dest, List<Place> cand) throws Exception {
        StringBuilder coords = new StringBuilder();
        coords.append(String.format(Locale.US, "%.6f,%.6f", here.getLongitude(), here.getLatitude()));
        if (dest != null) coords.append(String.format(Locale.US, ";%.6f,%.6f", dest.lon, dest.lat));
        for (Place p : cand) coords.append(String.format(Locale.US, ";%.6f,%.6f", p.lon, p.lat));
        int n = cand.size(), first = dest != null ? 2 : 1;
        StringBuilder src = new StringBuilder("0"), dst = new StringBuilder(dest != null ? "1" : "");
        for (int i = 0; i < n; i++) {
            if (dest != null) src.append(';').append(first + i);
            if (dst.length() > 0) dst.append(';');
            dst.append(first + i);
        }
        String url = OSRM + coords + "?sources=" + src + "&destinations=" + dst + "&annotations=duration,distance";
        JSONObject json = new JSONObject(get(url));
        if (!"Ok".equals(json.optString("code"))) throw new Exception("OSRM " + json.optString("code"));
        JSONArray dur = json.getJSONArray("durations"), dis = json.getJSONArray("distances");
        if (dest == null) {
            double[][] r = new double[2][n];
            for (int i = 0; i < n; i++) {
                r[0][i] = num(dur.getJSONArray(0), i);
                r[1][i] = num(dis.getJSONArray(0), i);
            }
            return r;
        }
        // Lignes : 0 = ici, 1..n = stations. Colonnes : 0 = destination, 1..n = stations.
        double directT = num(dur.getJSONArray(0), 0), directD = num(dis.getJSONArray(0), 0);
        double[][] r = new double[4][n];
        for (int i = 0; i < n; i++) {
            double toT = num(dur.getJSONArray(0), i + 1), toD = num(dis.getJSONArray(0), i + 1);
            double fromT = num(dur.getJSONArray(i + 1), 0), fromD = num(dis.getJSONArray(i + 1), 0);
            r[0][i] = toT + fromT - directT;
            r[1][i] = toD + fromD - directD;
            r[2][i] = toT;
            r[3][i] = toD;
        }
        return r;
    }

    private static double num(JSONArray a, int i) {
        return a.isNull(i) ? Double.NaN : a.optDouble(i, Double.NaN);
    }

    private static String get(String url) throws Exception {
        return http(url, null);
    }

    private static String post(String url, String form) throws Exception {
        return http(url, form);
    }

    private static String http(String url, String form) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(25_000);
        c.setRequestProperty("User-Agent", "OttoClaude (appli Android perso, station essence)");
        c.setRequestProperty("Accept", "application/json");
        try {
            if (form != null) {
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(form.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new Exception("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int r;
                while ((r = in.read(b)) > 0) buf.write(b, 0, r);
                return buf.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    static double[] parseLatLon(String ll) {
        if (ll == null) return null;
        String[] p = ll.replace(" ", "").split(",");
        if (p.length != 2) return null;
        try {
            return new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ proposition

    /** L'utilisateur a reçu la proposition : on retient la station et l'itinéraire à reprendre. */
    static void rememberOffer(Context ctx, Offer o) {
        SharedPreferences.Editor e = prefs(ctx).edit()
                .putString(P_STOP_LAT, Double.toString(o.station.lat))
                .putString(P_STOP_LON, Double.toString(o.station.lon))
                .putLong(P_STOP_TS, System.currentTimeMillis())
                .putBoolean(P_STOP_REACHED, false)
                .remove(P_RESUME_URI).remove(P_RESUME_NAME);
        if (o.dest != null) {
            e.putString(P_RESUME_URI, o.dest.wazeUri().toString()).putString(P_RESUME_NAME, o.dest.name);
        }
        e.apply();
    }

    /** Notification avec boutons (Waze est souvent à l'écran à ce moment-là). */
    static void notifyOffer(Context ctx, Offer o) {
        PendingIntent go = PendingIntent.getActivity(ctx, 42, o.wazeIntent(),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent no = PendingIntent.getBroadcast(ctx, 43,
                new Intent(ctx, FuelReceiver.class).setAction(FuelReceiver.ACTION_DISMISS),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(ctx, 44,
                new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        showNotification(ctx, new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_map)
                .setContentTitle(o.title())
                .setContentText(o.summary())
                .setStyle(new Notification.BigTextStyle().bigText(o.summary()))
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Ajouter l'arrêt", go).build())
                .addAction(new Notification.Action.Builder(null, "Non merci", no).build())
                .setCategory(Notification.CATEGORY_RECOMMENDATION)
                .setAutoCancel(true)
                .setTimeoutAfter(15 * 60_000L)
                .build());
    }

    private static void showNotification(Context ctx, Notification n) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Essence et station",
                NotificationManager.IMPORTANCE_HIGH);
        ch.setSound(null, null);   // la voix d'OttoClaude annonce déjà
        nm.createNotificationChannel(ch);
        try {
            nm.notify(NOTIF_ID, n);
        } catch (SecurityException ignored) {
            // notifications refusées : l'annonce vocale reste
        }
    }

    static void cancelNotification(Context ctx) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(NOTIF_ID);
    }

    // ------------------------------------------------------------------ après l'arrêt

    /**
     * Suivi GPS : arrivée à la destination retenue (on l'oublie), passage à la station proposée,
     * puis départ de la station → proposer de reprendre l'itinéraire d'origine.
     * @return le texte à annoncer pour reprendre l'itinéraire, ou null.
     */
    static String onPosition(Context ctx, Location loc) {
        SharedPreferences p = prefs(ctx);
        long now = System.currentTimeMillis();

        String dlat = p.getString(P_DEST_LAT, null), dlon = p.getString(P_DEST_LON, null);
        if (dlat != null && dlon != null) {
            try {
                Place d = new Place(Double.parseDouble(dlat), Double.parseDouble(dlon));
                if (d.metersTo(loc.getLatitude(), loc.getLongitude()) < 300) forgetDestination(ctx);
            } catch (NumberFormatException ignored) {
            }
        }

        long ts = p.getLong(P_STOP_TS, 0);
        if (ts == 0) return null;
        if (now - ts > STOP_VALID_MS) {
            clearStop(ctx);
            return null;
        }
        double slat, slon;
        try {
            slat = Double.parseDouble(p.getString(P_STOP_LAT, ""));
            slon = Double.parseDouble(p.getString(P_STOP_LON, ""));
        } catch (NumberFormatException e) {
            clearStop(ctx);
            return null;
        }
        double dist = new Place(slat, slon).metersTo(loc.getLatitude(), loc.getLongitude());
        boolean reached = p.getBoolean(P_STOP_REACHED, false);
        if (!reached) {
            if (dist < 150 && (!loc.hasSpeed() || loc.getSpeed() < 2f)) {
                p.edit().putBoolean(P_STOP_REACHED, true).apply();
                cancelNotification(ctx);
                DiagLog.add("Essence : arrêt à la station proposée");
            }
            return null;
        }
        if (dist < 700) return null;
        // Reparti de la station.
        String uri = p.getString(P_RESUME_URI, null), name = p.getString(P_RESUME_NAME, "ta destination");
        clearStop(ctx);
        if (uri == null || !Features.on(ctx, Features.FUEL_RESUME)) return null;
        notifyResume(ctx, Uri.parse(uri), name);
        return "Je relance ton itinéraire vers " + name + " dans Waze ? Touche « Reprendre ».";
    }

    private static void clearStop(Context ctx) {
        prefs(ctx).edit().remove(P_STOP_LAT).remove(P_STOP_LON).remove(P_STOP_TS)
                .remove(P_STOP_REACHED).remove(P_RESUME_URI).remove(P_RESUME_NAME).apply();
    }

    static Intent wazeIntent(Uri u) {
        Intent i = new Intent(Intent.ACTION_VIEW, u);
        i.setPackage(MapsLinks.WAZE);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static void notifyResume(Context ctx, Uri waze, String name) {
        PendingIntent go = PendingIntent.getActivity(ctx, 45, wazeIntent(waze),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent no = PendingIntent.getBroadcast(ctx, 46,
                new Intent(ctx, FuelReceiver.class).setAction(FuelReceiver.ACTION_DISMISS),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        showNotification(ctx, new Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_map)
                .setContentTitle("Reprendre l'itinéraire ?")
                .setContentText("Vers " + name + " (Waze)")
                .setContentIntent(go)
                .addAction(new Notification.Action.Builder(null, "Reprendre", go).build())
                .addAction(new Notification.Action.Builder(null, "Non", no).build())
                .setCategory(Notification.CATEGORY_NAVIGATION)
                .setAutoCancel(true)
                .setTimeoutAfter(10 * 60_000L)
                .build());
    }

    // ------------------------------------------------------------------ sans l'écran d'OttoClaude

    /**
     * Recherche lancée par Home Assistant alors que l'écran d'OttoClaude n'est pas ouvert :
     * annonce vocale + notification, puis {@code done}.
     */
    static void runHeadless(Context ctx, Location here, int pct, Runnable done) {
        Context app = ctx.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Offer o = null;
            try {
                o = search(app, here, pct);
            } catch (Exception e) {
                DiagLog.add("Essence : recherche impossible (" + e.getClass().getSimpleName() + ")");
            }
            final Offer offer = o;
            main.post(() -> {
                if (offer == null) {
                    done.run();
                    return;
                }
                rememberOffer(app, offer);
                notifyOffer(app, offer);
                Speaker speaker = new Speaker(app);
                final boolean[] finished = {false};
                Runnable finish = () -> {
                    synchronized (finished) {
                        if (finished[0]) return;
                        finished[0] = true;
                    }
                    main.post(() -> {
                        speaker.shutdown();
                        done.run();
                    });
                };
                speaker.setOnAllDone(finish);
                speaker.speak(offer.speech());
                main.postDelayed(finish, 40_000);
            });
        }).start();
    }
}
