package net.kianouch.ottoclaude;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;

/**
 * Niveau d'essence envoyé par Home Assistant (via son appli compagnon sur la box) :
 *   action  net.kianouch.ottoclaude.FUEL
 *   extras  low (true/false), pct (pourcentage), moving (la voiture roule), ts (heure d'envoi, s)
 *           lat, lon, course, speed : position de la box vue par Home Assistant (secours si pas de GPS)
 *           dest_lat, dest_lon, dest_name : destination connue de Home Assistant (facultatif)
 *
 * Sert aussi au bouton « Non merci » des notifications de station.
 */
public class FuelReceiver extends BroadcastReceiver {

    static final String ACTION = "net.kianouch.ottoclaude.FUEL";
    static final String ACTION_DISMISS = "net.kianouch.ottoclaude.FUEL_DISMISS";
    private static final long MAX_AGE_S = 600;
    private static final long MAX_FIX_AGE_MS = 15 * 60_000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (ACTION_DISMISS.equals(action)) {
            FuelStop.cancelNotification(context);
            return;
        }
        if (!ACTION.equals(action)) return;
        DiagLog.init(context.getApplicationContext());
        Bundle x = intent.getExtras();
        if (x == null) return;

        long ts = num(x, "ts", 0);
        long age = System.currentTimeMillis() / 1000 - ts;
        boolean fresh = ts == 0 || (age <= MAX_AGE_S && age >= -MAX_AGE_S);

        boolean low = bool(x, "low");
        int pct = (int) num(x, "pct", -1);
        FuelStop.setFuel(context, low, pct);
        DiagLog.add("Essence (Home Assistant) : " + (low ? "sous 10 %" : "plus de 10 %, alerte levée"));
        if (!low || !fresh || !Features.on(context, Features.FUEL)) return;

        double dlat = dbl(x, "dest_lat"), dlon = dbl(x, "dest_lon");
        if (!Double.isNaN(dlat) && !Double.isNaN(dlon)) {
            Object n = x.get("dest_name");
            FuelStop.rememberDestination(context, dlat, dlon, n == null ? null : n.toString());
        }

        MainActivity screen = MainActivity.current;
        if (screen != null && !screen.isFinishing()) {
            // L'appli tourne : elle s'en charge (tout de suite si la voiture roule, sinon au départ).
            boolean moving = bool(x, "moving");
            Location ha = haLocation(x);
            screen.runOnUiThread(() -> screen.onFuelLow(moving, ha));
            return;
        }

        // OttoClaude n'est pas ouvert : on cherche quand même si la voiture roule.
        if (!bool(x, "moving") || !FuelStop.autoAllowed(context)) return;
        Location here = position(context, x);
        if (here == null) return;
        FuelStop.markAutoRun(context);
        PendingResult pending = goAsync();
        FuelStop.runHeadless(context, here, pct, pending::finish);
    }

    /** Position GPS récente de la box, sinon celle envoyée par Home Assistant. */
    private static Location position(Context ctx, Bundle x) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try {
                LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
                Location l = lm == null ? null : lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (l != null && System.currentTimeMillis() - l.getTime() < MAX_FIX_AGE_MS) return l;
            } catch (SecurityException | IllegalArgumentException ignored) {
            }
        }
        return haLocation(x);
    }

    /** Position de la box telle que Home Assistant la connaît (appli compagnon), ou null. */
    private static Location haLocation(Bundle x) {
        double lat = dbl(x, "lat"), lon = dbl(x, "lon");
        if (Double.isNaN(lat) || Double.isNaN(lon)) return null;
        Location l = new Location("homeassistant");
        l.setLatitude(lat);
        l.setLongitude(lon);
        double course = dbl(x, "course"), speed = dbl(x, "speed");
        if (!Double.isNaN(course)) l.setBearing((float) course);
        if (!Double.isNaN(speed)) l.setSpeed((float) speed);
        l.setTime(System.currentTimeMillis());
        return l;
    }

    private static boolean bool(Bundle x, String k) {
        Object v = x.get(k);
        return v != null && (v instanceof Boolean ? (Boolean) v : "true".equalsIgnoreCase(v.toString().trim()));
    }

    private static long num(Bundle x, String k, long def) {
        Object v = x.get(k);
        if (v == null) return def;
        try {
            return Math.round(Double.parseDouble(v.toString().trim()));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static double dbl(Bundle x, String k) {
        Object v = x.get(k);
        if (v == null) return Double.NaN;
        try {
            return Double.parseDouble(v.toString().trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
