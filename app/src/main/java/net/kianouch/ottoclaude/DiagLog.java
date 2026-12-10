package net.kianouch.ottoclaude;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Journal de diagnostic en mémoire (200 dernières lignes), affiché dans Raccourcis > Audio. */
final class DiagLog {
    private static final int MAX = 200;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();

    private DiagLog() {
    }

    static synchronized void add(String text) {
        if (text == null || text.isEmpty()) return;
        String t = new SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(new Date());
        LINES.addLast(t + "  " + (text.length() > 220 ? text.substring(0, 220) + "…" : text));
        while (LINES.size() > MAX) LINES.removeFirst();
    }

    static synchronized String dump() {
        if (LINES.isEmpty()) return "(vide : lance le mode vocal ou la dictée, puis reviens ici)";
        return String.join("\n", LINES);
    }

    static synchronized void clear() {
        LINES.clear();
    }
}
