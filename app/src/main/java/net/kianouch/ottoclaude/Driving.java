package net.kianouch.ottoclaude;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import java.util.List;
import java.util.Locale;

/**
 * Détecte si la voiture roule (vitesse GPS) et fournit la position pour le « contexte voiture ».
 * - Roule : plus de 15 km/h pendant 5 s.
 * - À l'arrêt : moins de 15 km/h pendant 60 s (on ne repasse pas en mode normal à chaque feu rouge).
 */
final class Driving implements LocationListener {

    interface Listener {
        void onDrivingChanged(boolean driving);

        /** Chaque position GPS (suivi de l'arrêt à la station essence). */
        default void onPosition(Location loc) {
        }
    }

    private static final float MOVING_MS = 15f / 3.6f;
    private static final long START_AFTER_MS = 5_000;
    private static final long STOP_AFTER_MS = 60_000;

    private final Context context;
    private final LocationManager lm;
    private final Listener listener;
    private volatile Location last;
    private boolean driving;
    private long fastSince;
    private long slowSince;
    private boolean started;

    Driving(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        this.listener = listener;
    }

    void start() {
        if (started || lm == null) return;
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 0, this, Looper.getMainLooper());
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10000, 0, this, Looper.getMainLooper());
            }
            Location known = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (known != null) last = known;
            started = true;
        } catch (SecurityException | IllegalArgumentException ignored) {
        }
    }

    void stop() {
        if (lm != null) lm.removeUpdates(this);
        started = false;
    }

    boolean isDriving() {
        return driving;
    }

    /** Dernière position connue (GPS de préférence), ou null. */
    Location lastLocation() {
        return last;
    }

    @Override
    public void onLocationChanged(Location loc) {
        if (last == null || LocationManager.GPS_PROVIDER.equals(loc.getProvider())
                || !LocationManager.GPS_PROVIDER.equals(last.getProvider())) {
            last = loc;
        }
        if (!LocationManager.GPS_PROVIDER.equals(loc.getProvider())) return;
        listener.onPosition(loc);
        long now = System.currentTimeMillis();
        float speed = loc.hasSpeed() ? loc.getSpeed() : 0f;
        if (speed >= MOVING_MS) {
            slowSince = 0;
            if (fastSince == 0) fastSince = now;
            if (!driving && now - fastSince >= START_AFTER_MS) setDriving(true);
        } else {
            fastSince = 0;
            if (slowSince == 0) slowSince = now;
            if (driving && now - slowSince >= STOP_AFTER_MS) setDriving(false);
        }
    }

    private void setDriving(boolean d) {
        driving = d;
        listener.onDrivingChanged(d);
    }

    // Méthodes exigées par les anciennes versions d'Android.
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }

    /**
     * Phrase de contexte (à appeler hors du fil principal : l'adresse passe par le réseau).
     * @param carName nom de la voiture choisi dans l'appli (aucune donnée personnelle dans le code).
     */
    String contextSentence(String carName) {
        Location l = last;
        StringBuilder sb = new StringBuilder("Contexte voiture (OttoClaude) : je suis au volant de ")
                .append(carName == null || carName.trim().isEmpty() ? "ma voiture" : carName.trim());
        if (l != null) {
            String where = null;
            try {
                if (Geocoder.isPresent()) {
                    List<Address> a = new Geocoder(context, Locale.FRANCE).getFromLocation(l.getLatitude(), l.getLongitude(), 1);
                    if (a != null && !a.isEmpty() && a.get(0).getAddressLine(0) != null) where = a.get(0).getAddressLine(0);
                }
            } catch (Exception ignored) {
            }
            sb.append(", position ");
            if (where != null) sb.append(where).append(" (");
            sb.append(String.format(Locale.US, "%.5f, %.5f", l.getLatitude(), l.getLongitude()));
            if (where != null) sb.append(")");
            if (l.hasSpeed()) sb.append(String.format(Locale.FRANCE, ", vitesse %.0f km/h", l.getSpeed() * 3.6f));
        }
        sb.append(". Regarde dans Home Assistant les infos de cette voiture (autonomie, capteurs) et mon trajet Waze si besoin. ");
        sb.append("Réponds court, je conduis.");
        return sb.toString();
    }
}
