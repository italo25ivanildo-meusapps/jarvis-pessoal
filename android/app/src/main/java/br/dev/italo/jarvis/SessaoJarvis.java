package br.dev.italo.jarvis;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Login do dono (Supabase Auth) guardado só no app nativo, na área privada do aparelho.
 * No Android, quem renova a sessão é sempre esta classe (a página e o modo pilotagem pedem aqui),
 * para não haver duas renovações ao mesmo tempo, o que derrubaria a sessão.
 */
final class SessaoJarvis {
    private static final String A = "sessao_acesso", R = "sessao_renovar", E = "sessao_expira";

    private SessaoJarvis() { }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences(Pilotagem.PREFS, Context.MODE_PRIVATE); }

    static synchronized void gravar(Context c, String acesso, String renovar, long expira, String url, String chave) {
        SharedPreferences.Editor e = sp(c).edit().putString(A, acesso).putString(R, renovar).putLong(E, expira);
        if (url != null) e.putString("url", url);
        if (chave != null) e.putString("chave", chave);
        e.apply();
    }

    static synchronized void limpar(Context c) { sp(c).edit().remove(A).remove(R).remove(E).apply(); }

    static synchronized boolean logado(Context c) { return sp(c).getString(R, null) != null; }

    /** Token de acesso válido (renova se faltar menos de 1 minuto). null = sem login ou sem rede. */
    static synchronized String acesso(Context c) {
        SharedPreferences s = sp(c);
        String a = s.getString(A, null), r = s.getString(R, null);
        if (a == null || r == null) return null;
        if (s.getLong(E, 0) - 60 > System.currentTimeMillis() / 1000) return a;
        String url = s.getString("url", null), chave = s.getString("chave", null);
        if (url == null || chave == null) return null;
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(url + "/auth/v1/token?grant_type=refresh_token").openConnection();
            h.setConnectTimeout(6000); h.setReadTimeout(8000); h.setDoOutput(true); h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("apikey", chave);
            try (OutputStream o = h.getOutputStream()) {
                o.write(new JSONObject().put("refresh_token", r).toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = h.getResponseCode();
            if (code == 200) {
                StringBuilder sb = new StringBuilder();
                try (InputStream in = h.getInputStream()) {
                    byte[] b = new byte[4096]; int n;
                    while ((n = in.read(b)) > 0) sb.append(new String(b, 0, n, StandardCharsets.UTF_8));
                }
                JSONObject d = new JSONObject(sb.toString());
                long exp = d.optLong("expires_at", System.currentTimeMillis() / 1000 + d.optLong("expires_in", 3600));
                gravar(c, d.getString("access_token"), d.getString("refresh_token"), exp, null, null);
                return d.getString("access_token");
            }
            // Sessão encerrada (ex.: "sair de todos os aparelhos"): pede login de novo.
            if (code == 400 || code == 401 || code == 403) limpar(c);
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
