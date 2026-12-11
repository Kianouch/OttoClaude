package net.kianouch.ottoclaude;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Itinéraire envoyé par Claude via Home Assistant (script « Envoyer une navigation ») :
 *   action  net.kianouch.ottoclaude.NAVIGATE
 *   extras  q : destination en texte (adresse, ville…)  — ou —  lat, lon (+ name facultatif)
 *
 * L'appli compagnon Home Assistant tourne en arrière-plan : Android lui interdit d'ouvrir Waze
 * elle-même (et sa notification n'apparaît pas toujours sur la box). OttoClaude est à l'écran
 * pendant qu'on parle à Claude : c'est lui qui ouvre Waze, directement en navigation.
 * Si OttoClaude n'est pas à l'écran : notification « Y aller avec Waze ».
 */
public class NavReceiver extends BroadcastReceiver {

    static final String ACTION = "net.kianouch.ottoclaude.NAVIGATE";
    private static final String CHANNEL = "navigation";
    private static final int NOTIF_ID = 77;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION.equals(intent.getAction())) return;
        DiagLog.init(context.getApplicationContext());
        if (!Features.on(context, Features.NAV_FROM_HA)) {
            DiagLog.add("Itinéraire reçu de Home Assistant : ignoré (fonction coupée)");
            return;
        }
        Bundle x = intent.getExtras();
        if (x == null) return;

        String q = text(x, "q");
        String name = text(x, "name");
        double lat = dbl(x, "lat"), lon = dbl(x, "lon");
        Uri waze;
        if (!Double.isNaN(lat) && !Double.isNaN(lon)) {
            waze = Uri.parse("https://waze.com/ul?ll=" + lat + "," + lon + "&navigate=yes");
            if (name == null) name = q;
        } else if (q != null) {
            waze = Uri.parse("https://waze.com/ul?q=" + Uri.encode(q) + "&navigate=yes");
            if (name == null) name = q;
        } else {
            DiagLog.add("Itinéraire reçu de Home Assistant : sans destination");
            return;
        }
        // Jamais l'adresse dans le journal (il est publié sur GitHub).
        DiagLog.add("Itinéraire reçu de Home Assistant (OttoClaude " + (MainActivity.visible ? "à l'écran" : "en arrière-plan") + ")");

        // Retenue pour le détour vers une station essence.
        if (!Double.isNaN(lat) && !Double.isNaN(lon)) FuelStop.rememberDestination(context, lat, lon, name);
        else FuelStop.rememberDestination(context, waze);

        Intent nav = wazeIntent(context, waze);
        MainActivity screen = MainActivity.current;
        if (MainActivity.visible && screen != null && !screen.isFinishing()) {
            final String label = name;
            screen.runOnUiThread(() -> {
                try {
                    screen.startActivity(nav);
                    screen.showNavigationStarted(label);
                    DiagLog.add("Waze ouvert en navigation");
                } catch (ActivityNotFoundException e) {
                    DiagLog.add("Waze introuvable sur la box");
                    notifyNavigation(context, nav, label);
                }
            });
        } else {
            notifyNavigation(context, nav, name);
        }
    }

    static Intent wazeIntent(Context ctx, Uri waze) {
        Intent i = new Intent(Intent.ACTION_VIEW, waze);
        if (ctx.getPackageManager().getLaunchIntentForPackage(MapsLinks.WAZE) != null) i.setPackage(MapsLinks.WAZE);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static void notifyNavigation(Context ctx, Intent nav, String name) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Itinéraires de Claude",
                NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(ch);
        PendingIntent go = PendingIntent.getActivity(ctx, 77, nav,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = "Itinéraire : " + (name == null ? "destination" : name);
        try {
            nm.notify(NOTIF_ID, new Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_map)
                    .setContentTitle(title)
                    .setContentText("Toucher pour y aller avec Waze")
                    .setContentIntent(go)
                    .addAction(new Notification.Action.Builder(null, "Y aller avec Waze", go).build())
                    .setCategory(Notification.CATEGORY_NAVIGATION)
                    .setAutoCancel(true)
                    .setTimeoutAfter(30 * 60_000L)
                    .build());
            DiagLog.add("Itinéraire : notification « Y aller avec Waze » affichée");
        } catch (SecurityException e) {
            DiagLog.add("Itinéraire : notifications refusées");
        }
    }

    private static String text(Bundle x, String key) {
        Object o = x.get(key);
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static double dbl(Bundle x, String key) {
        Object o = x.get(key);
        if (o instanceof Number) return ((Number) o).doubleValue();
        if (o != null) {
            try {
                return Double.parseDouble(o.toString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return Double.NaN;
    }
}
