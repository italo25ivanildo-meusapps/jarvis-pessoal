package br.dev.italo.jarvis;

import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Lê as notificações do celular (só age com o Modo Pilotagem ligado):
 * - WhatsApp: anuncia "Mensagem de Fulano", juntando várias mensagens seguidas da mesma conversa.
 * - Ligações (WhatsApp ou normais): anuncia quem liga e permite atender/recusar por voz
 *   acionando os próprios botões da notificação.
 * - Google Maps em navegação: guarda o texto da notificação (tempo e distância restantes).
 * O usuário precisa liberar em Ajustes > Acesso a notificações.
 */
public class JarvisNotificacoes extends NotificationListenerService {

    static volatile JarvisNotificacoes ativo;

    private static final String MAPS = "com.google.android.apps.maps";
    private static final Pattern ATENDER = Pattern.compile("(?i)(atend|answer|aceit)");
    private static final Pattern RECUSAR = Pattern.compile("(?i)(recus|decline|rejeit|deslig|ignor)");
    private static final Pattern NUMERO = Pattern.compile("^[+\\d\\s().-]{8,}$");
    private static final long JUNTAR_MS = 4000;

    // estado lido pelo serviço da pilotagem
    static volatile StatusBarNotification chamada;
    static volatile String mapsTexto;
    static volatile long mapsQuando;
    static volatile String ultimaConversa, ultimoRemetente, ultimoTexto;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Map<String, Integer> vistas = new HashMap<>();      // conversa -> mensagens já contadas
    private final Map<String, Integer> pendentes = new HashMap<>();   // conversa -> novas ainda não anunciadas
    private final Map<String, Runnable> timers = new HashMap<>();
    private String chamadaAnunciada;

    @Override public void onListenerConnected() { ativo = this; }
    @Override public void onListenerDisconnected() { if (ativo == this) ativo = null; }

    static boolean eWhatsApp(String pkg) { return "com.whatsapp".equals(pkg) || "com.whatsapp.w4b".equals(pkg); }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        final String pkg = sbn.getPackageName();
        final Notification n = sbn.getNotification();
        if (n == null) return;
        final Bundle ex = n.extras;
        final String titulo = cs(ex.getCharSequence(Notification.EXTRA_TITLE));
        final String texto = cs(ex.getCharSequence(Notification.EXTRA_TEXT));

        // Google Maps navegando: notificação fixa com tempo/distância
        if (MAPS.equals(pkg) && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0) {
            mapsTexto = (titulo + ". " + texto + ". " + cs(ex.getCharSequence(Notification.EXTRA_SUB_TEXT))).trim();
            mapsQuando = System.currentTimeMillis();
            return;
        }

        // Ligação chegando: notificação com botão de atender
        if (acao(n, ATENDER) != null && (Notification.CATEGORY_CALL.equals(n.category) || eWhatsApp(pkg) || n.fullScreenIntent != null)) {
            chamada = sbn;
            if (!sbn.getKey().equals(chamadaAnunciada)) {
                chamadaAnunciada = sbn.getKey();
                String quem = titulo.isEmpty() ? "Alguém" : nome(titulo);
                Pilotagem.chamadaChegou(quem + " ligando" + (eWhatsApp(pkg) ? " no WhatsApp" : "") + ". Atendo?");
            }
            return;
        }

        if (!eWhatsApp(pkg) || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        // Conversa (grupo ou pessoa) e última mensagem, pelo MessagingStyle quando existir
        String conversa = cs(ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        String remetente = titulo;
        String ultima = texto;
        int total = 1;
        Parcelable[] msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (msgs != null && msgs.length > 0) {
            total = msgs.length;
            if (msgs[msgs.length - 1] instanceof Bundle) {
                Bundle b = (Bundle) msgs[msgs.length - 1];
                ultima = cs(b.getCharSequence("text"));
                CharSequence s = b.getCharSequence("sender");
                if (s != null) remetente = s.toString();
            }
        }
        if (conversa.isEmpty()) conversa = remetente;
        if (conversa.isEmpty()) return;

        ultimaConversa = conversa; ultimoRemetente = remetente; ultimoTexto = ultima;
        final String chave = sbn.getKey();
        int ja = vistas.containsKey(chave) ? vistas.get(chave) : 0;
        if (total <= ja && ja > 0) return;          // atualização sem mensagem nova
        int novas = Math.max(1, total - ja);
        vistas.put(chave, total);

        final String nomeConversa = conversa, nomeRemetente = remetente;
        pendentes.put(chave, (pendentes.containsKey(chave) ? pendentes.get(chave) : 0) + novas);
        Runnable antigo = timers.remove(chave);
        if (antigo != null) h.removeCallbacks(antigo);
        Runnable r = () -> {
            timers.remove(chave);
            Integer q = pendentes.remove(chave);
            if (q == null || q == 0) return;
            boolean grupo = !nomeConversa.equals(nomeRemetente) && !nomeRemetente.isEmpty();
            String alvo = grupo ? "no grupo " + nomeConversa : "de " + nome(nomeConversa);
            Pilotagem.anunciar(q == 1 ? "Mensagem " + alvo + "." : extenso(q) + " novas mensagens " + alvo + ".");
        };
        timers.put(chave, r);
        h.postDelayed(r, JUNTAR_MS);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        String chave = sbn.getKey();
        vistas.remove(chave);                       // lida no celular: zera a contagem
        pendentes.remove(chave);
        Runnable r = timers.remove(chave);
        if (r != null) h.removeCallbacks(r);
        StatusBarNotification c = chamada;
        if (c != null && c.getKey().equals(chave)) { chamada = null; chamadaAnunciada = null; }
    }

    /** Aciona "Atender" (true) ou "Recusar" (false) na ligação atual. */
    static boolean responderChamada(boolean atender) {
        StatusBarNotification c = chamada;
        JarvisNotificacoes s = ativo;
        if (c == null || s == null) return false;
        Notification.Action a = acao(c.getNotification(), atender ? ATENDER : RECUSAR);
        if (a == null || a.actionIntent == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                Bundle op = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                        .toBundle();
                a.actionIntent.send(s, 0, null, null, null, null, op);
            } else {
                a.actionIntent.send();
            }
            return true;
        } catch (PendingIntent.CanceledException e) {
            return false;
        }
    }

    /** Texto do Maps se a navegação estiver ativa (atualizado nos últimos 2 minutos). */
    static String mapsAgora() {
        String t = mapsTexto;
        if (t == null || System.currentTimeMillis() - mapsQuando > 120000) return null;
        return t.replace("·", ",").replaceAll("\\bmin\\b", "minutos").replaceAll("\\bkm\\b", "quilômetros")
                .replaceAll("\\bm\\b", "metros").replaceAll("\\bh\\b", "hora").replaceAll("(\\.\\s*)+$", "");
    }

    private static Notification.Action acao(Notification n, Pattern p) {
        if (n == null || n.actions == null) return null;
        for (Notification.Action a : n.actions) if (a.title != null && p.matcher(a.title).find()) return a;
        return null;
    }

    private static String nome(String s) { return NUMERO.matcher(s).matches() ? "número fora da agenda" : s; }
    private static String cs(CharSequence c) { return c == null ? "" : c.toString().trim(); }
    private static String extenso(int q) {
        String[] n = {"", "Uma", "Duas", "Três", "Quatro", "Cinco", "Seis", "Sete", "Oito", "Nove", "Dez"};
        return q < n.length ? n[q] : String.valueOf(q);
    }
}
