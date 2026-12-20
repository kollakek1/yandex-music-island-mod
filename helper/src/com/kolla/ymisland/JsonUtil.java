package com.kolla.ymisland;

import java.util.Locale;

/** Мелкие помощники для разбора JSON на основе собственного терпимого парсера {@link Json}. */
final class JsonUtil {
    private JsonUtil() {}

    static Json.Obj parseObj(String s) {
        if (s == null || s.isEmpty()) return null;
        return Json.parseObj(s);
    }

    static Json.Arr parseArr(String s) {
        if (s == null || s.isEmpty()) return null;
        return Json.parseArr(s);
    }

    static String optStr(Json.Obj o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            if (!o.has(k) || o.isNull(k)) continue;
            Object v = o.opt(k);
            if (v != null) {
                String s = String.valueOf(v);
                if (!s.isEmpty() && !"null".equals(s)) return s;
            }
        }
        return "";
    }

    static Json.Obj optObj(Json.Obj o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            Json.Obj x = o.optObj(k);
            if (x != null) return x;
        }
        return null;
    }

    static int optInt(Json.Obj o, int def, String... keys) {
        if (o == null) return def;
        for (String k : keys) {
            if (!o.has(k) || o.isNull(k)) continue;
            Object v = o.opt(k);
            if (v instanceof Number) return ((Number) v).intValue();
            try {
                return (int) Double.parseDouble(String.valueOf(v));
            } catch (Exception ignored) {}
        }
        return def;
    }

    static long optLong(Json.Obj o, long def, String... keys) {
        if (o == null) return def;
        for (String k : keys) {
            if (!o.has(k) || o.isNull(k)) continue;
            Object v = o.opt(k);
            if (v instanceof Number) return ((Number) v).longValue();
            try {
                return (long) Double.parseDouble(String.valueOf(v));
            } catch (Exception ignored) {}
        }
        return def;
    }

    static String firstDigits(String s) {
        if (s == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(s);
        return m.find() ? m.group(1) : "";
    }

    /** Нормализация для сравнения названий (с пробелами). */
    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
}
