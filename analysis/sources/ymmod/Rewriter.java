package com.egorcek.ymmod.net;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.Iterator;

import com.egorcek.ymmod.Config;
import com.egorcek.ymmod.Log;
import com.egorcek.ymmod.api.Api;

/** Правила: что подменяем в запросах и ответах. Порт логики десктопного мода. */
public final class Rewriter {

    private Rewriter() {
    }

    // ---------------------------------------------------------------- requests

    public static String rewritePath(String path, String auth) {
        try {
            int q = path.indexOf('?');
            String base = q < 0 ? path : path.substring(0, q);
            String query = q < 0 ? "" : path.substring(q + 1);

            if (Config.get(Config.BEST_QUALITY, true) && base.endsWith("/get-file-info")) {
                query = setParam(query, "quality", Api.Q_LOSSLESS);
            }

            if (base.startsWith("/lyrics")) {
                String[] seg = base.split("/");
                String trackId = seg.length > 2 ? seg[2] : "";
                String ts = getParam(query, "timeStamp");
                if (!trackId.isEmpty() && ts != null) {
                    query = setParam(query, "sign", Api.signLyrics(trackId + ts));
                }
            }

            return q < 0 ? base : base + "?" + query;
        } catch (Throwable t) {
            Log.e("rewrite path", t);
            return path;
        }
    }

    // --------------------------------------------------------------- responses

    public static String rewriteResponse(String host, String path, String json, String auth) {
        try {
            int q = path.indexOf('?');
            String base = q < 0 ? path : path.substring(0, q);
            String query = q < 0 ? "" : path.substring(q + 1);

            if (base.startsWith("/account/about")) {
                if (!Config.get(Config.PLUS, true)) return null;
                JSONObject o = new JSONObject(json);
                forcePlus(o);
                o.put("hasPlus", true);
                JSONObject result = o.optJSONObject("result");
                if (result != null) result.put("hasPlus", true);
                return o.toString();
            }

            if (base.contains("editorial-promotion")) {
                if (!Config.get(Config.NO_ADS, true)) return null;
                return "{\"promotions\":[]}";
            }

            if (base.contains("plus-red-alert")) {
                if (!Config.get(Config.NO_ADS, true)) return null;
                return "{\"alerts\":[]}";
            }

            if (base.endsWith("/get-file-info")) {
                if (!Config.get(Config.NO_ADS, true)) return null;
                return fixAdTrack(json, query, auth);
            }

            return null;
        } catch (Throwable t) {
            Log.e("rewrite response " + path, t);
            return null;
        }
    }

    /**
     * Если сервер вместо трека отдал рекламную вставку (trackId не совпадает),
     * подтягиваем настоящий трек отдельным запросом.
     */
    private static String fixAdTrack(String json, String query, String auth) {
        try {
            String wanted = getParam(query, "trackId");
            if (wanted == null) return null;

            JSONObject o = new JSONObject(json);
            JSONObject di = o.optJSONObject("downloadInfo");
            if (di == null) return null;
            if (wanted.equals(di.optString("trackId"))) return null;

            String quality = di.optString("quality", Api.Q_LOSSLESS);
            JSONObject real = Api.fileInfo(wanted, quality, Api.CODECS_ALL, auth);
            if (real == null) return null;

            o.put("downloadInfo", real);
            Log.d("ad in stream replaced for " + wanted);
            return o.toString();
        } catch (Throwable t) {
            Log.e("ad fix", t);
            return null;
        }
    }

    private static void forcePlus(Object node) {
        try {
            if (node instanceof JSONObject) {
                JSONObject o = (JSONObject) node;
                if (o.has("hasPlus")) o.put("hasPlus", true);
                Iterator<String> it = o.keys();
                while (it.hasNext()) forcePlus(o.opt(it.next()));
            } else if (node instanceof JSONArray) {
                JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) forcePlus(a.opt(i));
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ query

    public static String getParam(String query, String name) {
        if (query == null) return null;
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            if (k.equals(name)) {
                try {
                    return URLDecoder.decode(eq < 0 ? "" : part.substring(eq + 1), "UTF-8");
                } catch (Throwable t) {
                    return eq < 0 ? "" : part.substring(eq + 1);
                }
            }
        }
        return null;
    }

    public static String setParam(String query, String name, String value) {
        String enc;
        try {
            enc = URLEncoder.encode(value, "UTF-8");
        } catch (Throwable t) {
            enc = value;
        }
        StringBuilder sb = new StringBuilder();
        boolean found = false;
        if (query != null && !query.isEmpty()) {
            for (String part : query.split("&")) {
                int eq = part.indexOf('=');
                String k = eq < 0 ? part : part.substring(0, eq);
                String out;
                if (k.equals(name)) {
                    if (found) continue;
                    found = true;
                    out = k + "=" + enc;
                } else {
                    out = part;
                }
                if (sb.length() > 0) sb.append('&');
                sb.append(out);
            }
        }
        if (!found) {
            if (sb.length() > 0) sb.append('&');
            sb.append(name).append('=').append(enc);
        }
        return sb.toString();
    }
}
