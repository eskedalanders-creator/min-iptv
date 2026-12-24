package no.minitv.app;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** Maskinell oversettelse til norsk, mange replikker om gangen. Samme tjeneste som appen bruker for tekst fra nett. */
final class Oversetter {
    private Oversetter() { }

    /** Tekst for hørselshemmede: fjerner [lyder], (lyder), musikknoter og NAVN: foran replikken. */
    static String rens(String t) {
        StringBuilder b = new StringBuilder();
        for (String l : t.replaceAll("<[^>]+>", "").replaceAll("\\{\\\\[^}]*\\}", "").replaceAll("(?s)\\[[^\\]]*\\]|\\([^)]*\\)", "").split("\n")) {
            l = l.replaceAll("[♪♫#]+", "").replaceFirst("^(\\s*[-–]?\\s*)[A-ZÆØÅ][A-ZÆØÅ .'0-9]{1,24}:\\s*", "$1").replaceAll("\\s+", " ").trim();
            if (l.isEmpty() || l.matches("[-–.\\s]*")) continue;
            /* én setning delt på to linjer settes sammen; ny replikk (- ) får egen linje */
            boolean ny = l.startsWith("-") || l.startsWith("–");
            if (b.length() > 0) b.append(ny ? "\n" : " ");
            b.append(l);
        }
        return b.toString();
    }

    /** Oversetter alle replikkene. Gir null hvis tjenesten ikke svarer. */
    static List<String> til(String fra, List<String> inn) throws Exception {
        List<String> linjer = new ArrayList<>(); int[] ant = new int[inn.size()];
        for (int i = 0; i < inn.size(); i++) { String[] d = inn.get(i).split("\n"); ant[i] = d.length; for (String x : d) linjer.add(x); }
        List<String> o = linjer(fra, linjer);
        List<String> ut = new ArrayList<>(); int p = 0;
        for (int n : ant) { StringBuilder b = new StringBuilder(); for (int j = 0; j < n; j++) b.append(j > 0 ? "\n" : "").append(o.get(p++)); ut.add(del(b.toString())); }
        return ut;
    }

    private static List<String> linjer(String fra, List<String> l) throws Exception {
        String[] r = kall(fra, String.join("\n", l)).split("\n", -1);
        if (r.length == l.size()) { List<String> u = new ArrayList<>(); for (int i = 0; i < r.length; i++) u.add(r[i].trim().isEmpty() ? l.get(i) : r[i].trim()); return u; }
        /* tjenesten slo sammen linjer: del opp og prøv igjen, så replikkene ikke forskyves */
        if (l.size() == 1) { List<String> u = new ArrayList<>(); u.add(String.join(" ", r).trim()); return u; }
        int m = l.size() / 2; List<String> u = linjer(fra, l.subList(0, m)); u.addAll(linjer(fra, l.subList(m, l.size()))); return u;
    }

    private static String kall(String fra, String tekst) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=" + fra + "&tl=no&dt=t").openConnection();
        try {
            c.setConnectTimeout(6000); c.setReadTimeout(8000); c.setDoOutput(true); c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=utf-8");
            try (OutputStream o = c.getOutputStream()) { o.write(("q=" + URLEncoder.encode(tekst, "UTF-8")).getBytes("UTF-8")); }
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            StringBuilder b = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) { char[] q = new char[4096]; int n; while ((n = r.read(q)) > 0) b.append(q, 0, n); }
            JSONArray a = new JSONArray(b.toString()).getJSONArray(0); StringBuilder u = new StringBuilder();
            for (int i = 0; i < a.length(); i++) { JSONArray x = a.optJSONArray(i); if (x != null && !x.isNull(0)) u.append(x.optString(0)); }
            return u.toString();
        } finally { c.disconnect(); }
    }

    /** Deler lange linjer omtrent på midten, slik undertekster pleier å se ut. */
    static String del(String s) {
        if (s.indexOf('\n') >= 0 || s.length() <= 42) return s;
        int m = s.length() / 2, best = -1;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == ' ' && (best < 0 || Math.abs(i - m) < Math.abs(best - m))) best = i;
        return best < 0 ? s : s.substring(0, best) + "\n" + s.substring(best + 1);
    }
}
