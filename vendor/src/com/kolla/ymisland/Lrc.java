package com.kolla.ymisland;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Утилиты для LRC: проверка синхронности, нормализация, безопасный размер для Binder. */
public final class Lrc {
    private Lrc() {}

    private static final Pattern TIME_TAG = Pattern.compile("\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?\\]");
    private static final Pattern META_TAG = Pattern.compile("^\\[(ar|ti|al|by|offset|re|ve|length|tool|encoding):.*\\]$");
    public static final int MAX_BYTES = 180_000;

    public static boolean hasTimestamps(String lrc) {
        return lrc != null && TIME_TAG.matcher(lrc).find();
    }

    /** Оставляет только синхронизированный LRC; если таймкодов нет — возвращает "". */
    public static String normalizeSynced(String raw) {
        if (raw == null) return "";
        String s = raw;
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        s = s.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (s.isEmpty() || !hasTimestamps(s)) return "";
        return truncateForBinder(s);
    }

    /** Любой текст (на случай, если карточка умеет plain text); пустой, если текста нет. */
    public static String normalizeAny(String raw) {
        if (raw == null) return "";
        String s = raw;
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        s = s.replace("\r\n", "\n").replace('\r', '\n').trim();
        return s.isEmpty() ? "" : truncateForBinder(s);
    }

    /** Binder не любит огромные Bundle: режем по границе строки до ~180 КБ UTF-8. */
    public static String truncateForBinder(String lrc) {
        if (lrc == null) return "";
        byte[] bytes = lrc.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= MAX_BYTES) return lrc;
        String cut = new String(bytes, 0, MAX_BYTES, StandardCharsets.UTF_8);
        int nl = cut.lastIndexOf('\n');
        if (nl > MAX_BYTES / 2) cut = cut.substring(0, nl);
        return cut;
    }

    /** Убирает теги [ar:], [ti:] и т.п., оставляя только текст (для fallback). */
    public static String stripMetaTags(String lrc) {
        if (lrc == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : lrc.replace("\r\n", "\n").split("\n")) {
            String t = line.trim();
            if (META_TAG.matcher(t).matches()) continue;
            sb.append(line).append('\n');
        }
        return sb.toString().trim();
    }
}
