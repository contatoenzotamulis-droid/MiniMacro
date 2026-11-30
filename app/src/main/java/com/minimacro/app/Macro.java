package com.minimacro.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Um macro gravado: uma lista de gestos, cada um com o instante em que começa
 * (em milissegundos desde o início da gravação).
 */
public final class Macro {

    /** O caminho de um dedo dentro de um gesto. */
    public static final class Stroke {
        /** Quando o dedo encosta, em ms desde o início do gesto. */
        public long start;
        /** Quanto tempo o dedo fica na tela, em ms. */
        public long duration;
        public float[] xs;
        public float[] ys;
    }

    /** Um gesto: do primeiro dedo que encosta até o último que solta. */
    public static final class Event {
        /** Quando o gesto começa, em ms desde o início da gravação. */
        public long at;
        public final List<Stroke> strokes = new ArrayList<>();

        public long length() {
            long max = 0;
            for (Stroke s : strokes) {
                max = Math.max(max, s.start + s.duration);
            }
            return max;
        }
    }

    public String name = "";
    /** Duração total da gravação (inclui a espera depois do último toque). */
    public long duration;
    public final List<Event> events = new ArrayList<>();

    public long totalLength() {
        long end = duration;
        for (Event e : events) {
            end = Math.max(end, e.at + e.length());
        }
        return end;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("v", 1);
        o.put("duration", duration);
        JSONArray evs = new JSONArray();
        for (Event e : events) {
            JSONObject je = new JSONObject();
            je.put("at", e.at);
            JSONArray strokes = new JSONArray();
            for (Stroke s : e.strokes) {
                JSONObject js = new JSONObject();
                js.put("s", s.start);
                js.put("d", s.duration);
                JSONArray pts = new JSONArray();
                for (int i = 0; i < s.xs.length; i++) {
                    pts.put(Math.round(s.xs[i] * 10f) / 10.0);
                    pts.put(Math.round(s.ys[i] * 10f) / 10.0);
                }
                js.put("p", pts);
                strokes.put(js);
            }
            je.put("strokes", strokes);
            evs.put(je);
        }
        o.put("events", evs);
        return o;
    }

    public static Macro fromJson(JSONObject o) throws JSONException {
        Macro m = new Macro();
        m.duration = o.optLong("duration", 0);
        JSONArray evs = o.getJSONArray("events");
        for (int i = 0; i < evs.length(); i++) {
            JSONObject je = evs.getJSONObject(i);
            Event e = new Event();
            e.at = je.getLong("at");
            JSONArray strokes = je.getJSONArray("strokes");
            for (int j = 0; j < strokes.length(); j++) {
                JSONObject js = strokes.getJSONObject(j);
                JSONArray pts = js.getJSONArray("p");
                int n = pts.length() / 2;
                if (n == 0) {
                    continue;
                }
                Stroke s = new Stroke();
                s.start = Math.max(0, js.getLong("s"));
                s.duration = Math.max(1, js.getLong("d"));
                s.xs = new float[n];
                s.ys = new float[n];
                for (int k = 0; k < n; k++) {
                    s.xs[k] = (float) pts.getDouble(k * 2);
                    s.ys[k] = (float) pts.getDouble(k * 2 + 1);
                }
                e.strokes.add(s);
            }
            if (!e.strokes.isEmpty()) {
                m.events.add(e);
            }
        }
        return m;
    }
}
