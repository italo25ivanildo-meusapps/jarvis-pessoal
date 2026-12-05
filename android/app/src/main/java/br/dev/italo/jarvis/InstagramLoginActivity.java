package br.dev.italo.jarvis;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Login único da conta SECUNDÁRIA do Instagram para o baixador.
 * Quando o Instagram cria a sessão (cookie "sessionid"), grava os cookies no formato que o yt-dlp lê
 * (arquivo privado do app) e fecha. A senha é digitada na página do próprio Instagram; o app não a vê nem guarda.
 */
public class InstagramLoginActivity extends Activity {

    private static final String SITE = "https://www.instagram.com";

    static File arquivoCookies(Context c) { return new File(c.getFilesDir(), "instagram_cookies.txt"); }

    static boolean conectado(Context c) { return arquivoCookies(c).length() > 0; }

    static void desconectar(Context c) {
        //noinspection ResultOfMethodCallIgnored
        arquivoCookies(c).delete();
        CookieManager cm = CookieManager.getInstance();
        String atuais = cm.getCookie(SITE);
        if (atuais != null) for (String par : atuais.split(";")) {
            String nome = par.split("=", 2)[0].trim();
            cm.setCookie(SITE, nome + "=; Max-Age=0; Domain=.instagram.com; Path=/");
        }
        cm.flush();
    }

    private boolean salvo;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        WebView w = new WebView(this);
        setContentView(w);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // Navegador comum (sem a marca de WebView), para o Instagram não recusar o login
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) { tentarSalvar(); }
        });
        Toast.makeText(this, "Entre com a conta SECUNDÁRIA do Instagram.", Toast.LENGTH_LONG).show();
        w.loadUrl(SITE + "/accounts/login/");
    }

    private void tentarSalvar() {
        if (salvo) return;
        String cookies = CookieManager.getInstance().getCookie(SITE);
        if (cookies == null || !cookies.contains("sessionid=")) return;
        long expira = System.currentTimeMillis() / 1000 + 60L * 24 * 3600;
        StringBuilder sb = new StringBuilder("# Netscape HTTP Cookie File\n");
        for (String par : cookies.split(";")) {
            String[] nv = par.trim().split("=", 2);
            if (nv.length < 2 || nv[0].isEmpty()) continue;
            sb.append(".instagram.com\tTRUE\t/\tTRUE\t").append(expira).append('\t')
              .append(nv[0]).append('\t').append(nv[1]).append('\n');
        }
        try (FileOutputStream f = new FileOutputStream(arquivoCookies(this))) {
            f.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            salvo = true;
        } catch (Exception e) {
            Toast.makeText(this, "Não consegui salvar a sessão.", Toast.LENGTH_LONG).show();
            return;
        }
        JarvisNativePlugin p = Pilotagem.plugin;
        if (p != null) p.emitir("instagram", "conectado");
        Toast.makeText(this, "Instagram conectado ao Jarvis.", Toast.LENGTH_LONG).show();
        finish();
    }
}
