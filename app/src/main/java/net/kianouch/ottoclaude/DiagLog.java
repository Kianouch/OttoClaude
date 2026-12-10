package net.kianouch.ottoclaude;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Journal de diagnostic (200 dernières lignes), affiché dans Raccourcis > Audio.
 * Depuis la 0.18, il est aussi enregistré dans un fichier de l'appli, ligne par ligne :
 * il survit à un plantage de l'appli ou à un redémarrage de la box.
 */
final class DiagLog {
    private static final int MAX = 200;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static File file;
    private static int appended;
    /** Dernière ligne du journal avant ce démarrage (null s'il était vide). */
    static String previousLastLine;

    private DiagLog() {
    }

    /** À appeler au démarrage : recharge le journal précédent depuis le fichier. */
    static synchronized void init(Context ctx) {
        if (file != null) return;
        file = new File(ctx.getFilesDir(), "journal.txt");
        List<String> old = new ArrayList<>();
        if (file.exists()) {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) old.add(l);
            } catch (Exception ignored) {
            }
        }
        previousLastLine = old.isEmpty() ? null : old.get(old.size() - 1);
        List<String> current = new ArrayList<>(LINES);   // lignes déjà notées avant l'appel
        LINES.clear();
        for (int i = Math.max(0, old.size() - MAX); i < old.size(); i++) LINES.addLast(old.get(i));
        for (String l : current) LINES.addLast(l);
        while (LINES.size() > MAX) LINES.removeFirst();
        rewrite();
        if (!LINES.isEmpty()) addLine("—— au-dessus : avant le dernier démarrage de l'appli ——");
    }

    static synchronized void add(String text) {
        if (text == null || text.isEmpty()) return;
        String t = new SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(new Date());
        addLine(t + "  " + (text.length() > 220 ? text.substring(0, 220) + "…" : text));
    }

    private static void addLine(String line) {
        LINES.addLast(line);
        while (LINES.size() > MAX) LINES.removeFirst();
        if (file == null) return;
        if (++appended > MAX) {        // de temps en temps, on réécrit le fichier pour qu'il reste court
            appended = 0;
            rewrite();
            return;
        }
        write((line + "\n").getBytes(StandardCharsets.UTF_8), true);
    }

    private static void rewrite() {
        if (file == null) return;
        StringBuilder sb = new StringBuilder();
        for (String l : LINES) sb.append(l).append('\n');
        write(sb.toString().getBytes(StandardCharsets.UTF_8), false);
    }

    /** Écrit et force l'enregistrement sur la mémoire de la box (utile si elle redémarre juste après). */
    private static void write(byte[] data, boolean append) {
        try (FileOutputStream o = new FileOutputStream(file, append)) {
            o.write(data);
            o.getFD().sync();
        } catch (Exception ignored) {
        }
    }

    static synchronized String lastLine() {
        return LINES.isEmpty() ? null : LINES.peekLast();
    }

    static synchronized String dump() {
        if (LINES.isEmpty()) return "(vide : lance le mode vocal ou la dictée, puis reviens ici)";
        return String.join("\n", LINES);
    }

    static synchronized void clear() {
        LINES.clear();
        appended = 0;
        rewrite();
    }
}
