package net.kianouch.ottoclaude;

import android.content.Intent;
import android.net.Uri;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Transforme un lien de carte (Google Maps, Apple Plans, geo:, Waze) en navigation Waze. */
final class MapsLinks {

    static final String WAZE = "com.waze";
    static final String GOOGLE_MAPS = "com.google.android.apps.maps";
    private static final Pattern AT_LATLNG = Pattern.compile("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)");

    private MapsLinks() {
    }

    /** @return l'intention à lancer, ou null si ce n'est pas un lien de carte. */
    static Intent toNavigation(Uri u) {
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        if (scheme.equals("geo")) return view(u, WAZE);
        if (!scheme.equals("https") && !scheme.equals("http")) return null;

        String host = u.getHost() == null ? "" : u.getHost().toLowerCase();
        String path = u.getPath() == null ? "" : u.getPath();

        if (host.equals("waze.com") || host.endsWith(".waze.com")) return view(u, WAZE);

        boolean google = host.startsWith("maps.google.") || host.equals("maps.app.goo.gl")
                || (host.equals("goo.gl") && path.startsWith("/maps"))
                || ((host.startsWith("google.") || host.startsWith("www.google.")) && path.startsWith("/maps"));
        boolean apple = host.equals("maps.apple.com");
        if (!google && !apple) return null;

        // Lien court Google (maps.app.goo.gl) : illisible sans réseau, on le confie à Google Maps.
        if (host.equals("maps.app.goo.gl") || host.equals("goo.gl")) return view(u, GOOGLE_MAPS);

        String q = firstParam(u, "daddr", "destination", "q", "query", "address");
        if (q == null && google) {
            List<String> seg = u.getPathSegments();
            for (int i = 0; i < seg.size() - 1; i++) {
                if (seg.get(i).equals("place") || seg.get(i).equals("search")) {
                    q = seg.get(i + 1).replace('+', ' ');
                    break;
                }
                if (seg.get(i).equals("dir")) {
                    q = seg.get(seg.size() - 1).startsWith("@") && seg.size() >= 2
                            ? seg.get(seg.size() - 2).replace('+', ' ')
                            : seg.get(seg.size() - 1).replace('+', ' ');
                    break;
                }
            }
        }
        String ll = firstParam(u, "ll", "sll");
        if (q == null && ll == null) {
            Matcher m = AT_LATLNG.matcher(path);
            if (m.find()) ll = m.group(1) + "," + m.group(2);
        }
        Uri waze;
        if (q != null && !q.trim().isEmpty() && !q.matches("^-?\\d+\\.\\d+,\\s*-?\\d+\\.\\d+$")) {
            waze = Uri.parse("https://waze.com/ul?q=" + Uri.encode(q.trim()) + "&navigate=yes");
        } else if (q != null || ll != null) {
            String coords = (q != null ? q : ll).replace(" ", "");
            waze = Uri.parse("https://waze.com/ul?ll=" + Uri.encode(coords, ",") + "&navigate=yes");
        } else {
            return view(u, GOOGLE_MAPS);
        }
        return view(waze, WAZE);
    }

    private static String firstParam(Uri u, String... names) {
        for (String n : names) {
            try {
                String v = u.getQueryParameter(n);
                if (v != null && !v.trim().isEmpty()) return v;
            } catch (UnsupportedOperationException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Intent view(Uri u, String pkg) {
        Intent i = new Intent(Intent.ACTION_VIEW, u);
        i.setPackage(pkg);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }
}
