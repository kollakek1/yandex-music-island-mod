package com.kolla.ymisland;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Мини-парсер JSON (Obj/Arr/Number/String/Boolean/null), терпимый к дублирующимся ключам.
 * Заменяет org.json: в ответах api.music.yandex.net/search встречаются повторяющиеся ключи
 * ("albums" в объекте трека), на которых строгий org.json бросает JSONException.
 * Никаких Android-зависимостей — работает и на JVM.
 */
final class Json {
    private Json() {}

    static final class Obj {
        final Map<String, Object> map = new LinkedHashMap<String, Object>();

        boolean has(String k) {
            return map.containsKey(k);
        }

        boolean isNull(String k) {
            return map.get(k) == null;
        }

        Object opt(String k) {
            return map.get(k);
        }

        Obj optObj(String k) {
            Object v = map.get(k);
            return v instanceof Obj ? (Obj) v : null;
        }

        Arr optArr(String k) {
            Object v = map.get(k);
            return v instanceof Arr ? (Arr) v : null;
        }

        String optString(String k, String def) {
            Object v = map.get(k);
            if (v == null) return def;
            return v instanceof String ? (String) v : String.valueOf(v);
        }

        String optString(String k) {
            return optString(k, "");
        }

        int optInt(String k, int def) {
            Object v = map.get(k);
            if (v instanceof Number) return ((Number) v).intValue();
            if (v instanceof String) {
                try { return (int) Double.parseDouble((String) v); } catch (Exception ignored) {}
            }
            return def;
        }

        long optLong(String k, long def) {
            Object v = map.get(k);
            if (v instanceof Number) return ((Number) v).longValue();
            if (v instanceof String) {
                try { return (long) Double.parseDouble((String) v); } catch (Exception ignored) {}
            }
            return def;
        }

        double optDouble(String k, double def) {
            Object v = map.get(k);
            if (v instanceof Number) return ((Number) v).doubleValue();
            if (v instanceof String) {
                try { return Double.parseDouble((String) v); } catch (Exception ignored) {}
            }
            return def;
        }

        boolean optBoolean(String k, boolean def) {
            Object v = map.get(k);
            if (v instanceof Boolean) return ((Boolean) v).booleanValue();
            if (v instanceof String) return Boolean.parseBoolean((String) v);
            if (v instanceof Number) return ((Number) v).intValue() != 0;
            return def;
        }
    }

    static final class Arr {
        final List<Object> list = new ArrayList<Object>();

        int length() {
            return list.size();
        }

        Object opt(int i) {
            return (i >= 0 && i < list.size()) ? list.get(i) : null;
        }

        Obj optObj(int i) {
            Object v = opt(i);
            return v instanceof Obj ? (Obj) v : null;
        }

        Arr optArr(int i) {
            Object v = opt(i);
            return v instanceof Arr ? (Arr) v : null;
        }

        String optString(int i, String def) {
            Object v = opt(i);
            if (v == null) return def;
            return v instanceof String ? (String) v : String.valueOf(v);
        }
    }

    static Obj parseObj(String s) {
        try {
            Object v = new Parser(s).parseTop();
            return v instanceof Obj ? (Obj) v : null;
        } catch (Exception e) {
            return null;
        }
    }

    static Arr parseArr(String s) {
        try {
            Object v = new Parser(s).parseTop();
            return v instanceof Arr ? (Arr) v : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static final class Parser {
        private final String s;
        private final int n;
        private int pos = 0;

        Parser(String s) {
            this.s = s == null ? "" : s;
            this.n = this.s.length();
        }

        Object parseTop() {
            Object v = parseValue();
            skipWs();
            if (pos != n) throw err();
            return v;
        }

        private void skipWs() {
            while (pos < n) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\uFEFF') pos++;
                else break;
            }
        }

        private boolean peek(char c) {
            return pos < n && s.charAt(pos) == c;
        }

        private RuntimeException err() {
            return new RuntimeException("JSON parse error at " + pos);
        }

        private void expect(String lit) {
            if (!s.startsWith(lit, pos)) throw err();
            pos += lit.length();
        }

        private Object parseValue() {
            skipWs();
            if (pos >= n) throw err();
            char c = s.charAt(pos);
            switch (c) {
                case '{': return parseObject();
                case '[': return parseArray();
                case '"': return parseString();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
                    throw err();
            }
        }

        private Obj parseObject() {
            pos++; // '{'
            Obj o = new Obj();
            skipWs();
            if (peek('}')) {
                pos++;
                return o;
            }
            while (true) {
                skipWs();
                if (pos >= n || s.charAt(pos) != '"') throw err();
                String key = parseString();
                skipWs();
                if (!peek(':')) throw err();
                pos++;
                Object val = parseValue();
                o.map.put(key, val); // дубликаты ключей: побеждает последний
                skipWs();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                if (peek('}')) {
                    pos++;
                    return o;
                }
                throw err();
            }
        }

        private Arr parseArray() {
            pos++; // '['
            Arr a = new Arr();
            skipWs();
            if (peek(']')) {
                pos++;
                return a;
            }
            while (true) {
                a.list.add(parseValue());
                skipWs();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                if (peek(']')) {
                    pos++;
                    return a;
                }
                throw err();
            }
        }

        private String parseString() {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (pos < n) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= n) throw err();
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > n) throw err();
                            String hex = s.substring(pos, pos + 4);
                            pos += 4;
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException ex) {
                                throw err();
                            }
                            break;
                        default:
                            throw err();
                    }
                } else {
                    sb.append(c);
                }
            }
            throw err();
        }

        private Number parseNumber() {
            int start = pos;
            if (peek('-')) pos++;
            int intStart = pos;
            while (pos < n && Character.isDigit(s.charAt(pos))) pos++;
            if (pos == intStart) throw err();
            boolean integral = true;
            if (peek('.')) {
                integral = false;
                pos++;
                while (pos < n && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos < n && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                integral = false;
                pos++;
                if (peek('+') || peek('-')) pos++;
                while (pos < n && Character.isDigit(s.charAt(pos))) pos++;
            }
            String num = s.substring(start, pos);
            if (integral) {
                try {
                    return Long.valueOf(Long.parseLong(num));
                } catch (NumberFormatException ignored) {}
            }
            try {
                return Double.valueOf(Double.parseDouble(num));
            } catch (NumberFormatException e) {
                throw err();
            }
        }
    }
}
