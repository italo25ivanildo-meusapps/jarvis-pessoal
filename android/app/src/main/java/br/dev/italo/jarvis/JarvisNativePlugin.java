package br.dev.italo.jarvis;

import android.Manifest;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.WindowManager;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.PermissionState;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

/**
 * Funções do celular que a página sozinha não consegue fazer:
 * volume do sistema, teclas de mídia (controlam Spotify, YouTube Music etc.),
 * manter a tela ligada e abrir os ajustes de bateria do app.
 */
@CapacitorPlugin(name = "JarvisNative", permissions = {
        @Permission(alias = "microfone", strings = { Manifest.permission.RECORD_AUDIO }),
        @Permission(alias = "notificacoes", strings = { "android.permission.POST_NOTIFICATIONS" })
})
public class JarvisNativePlugin extends Plugin {

    @Override
    public void load() { Pilotagem.plugin = this; }

    /** Envia um evento para a página. Devolve false se a página não está escutando. */
    boolean emitir(String evento, String valor) {
        if (!hasListeners(evento)) return false;
        JSObject d = new JSObject();
        d.put("valor", valor);
        d.put("texto", valor);
        notifyListeners(evento, d, true);
        return true;
    }

    /* ---------------- Login ---------------- */

    /**
     * Sessão do login (fica só no app nativo).
     * {gravar: {a, r, exp}, url, chave} guarda; {limpar: true} apaga; {} devolve {acesso, logado}, renovando se preciso.
     */
    @PluginMethod
    public void sessao(PluginCall call) {
        final Context c = getContext();
        new Thread(() -> {
            try {
                JSObject g = call.getObject("gravar");
                if (g != null) {
                    SessaoJarvis.gravar(c, g.getString("a"), g.getString("r"), g.getLong("exp"), call.getString("url"), call.getString("chave"));
                } else if (Boolean.TRUE.equals(call.getBoolean("limpar", false))) {
                    SessaoJarvis.limpar(c);
                }
                JSObject r = new JSObject();
                String a = g == null && !Boolean.TRUE.equals(call.getBoolean("limpar", false)) ? SessaoJarvis.acesso(c) : null;
                r.put("acesso", a);
                r.put("logado", SessaoJarvis.logado(c));
                call.resolve(r);
            } catch (Exception e) {
                call.reject("sessão: " + e.getMessage());
            }
        }).start();
    }

    /* ---------------- Modo pilotagem ---------------- */

    /** ligar: true/false. token, url e chave: para o serviço falar com a voz Jarvis e achar os lugares salvos. */
    @PluginMethod
    public void pilotagem(PluginCall call) {
        boolean ligar = Boolean.TRUE.equals(call.getBoolean("ligar", true));
        Context c = getContext();
        if (ligar) {
            SharedPreferences.Editor e = c.getSharedPreferences(Pilotagem.PREFS, Context.MODE_PRIVATE).edit();
            if (call.getString("token") != null) e.putString("token", call.getString("token"));
            if (call.getString("url") != null) e.putString("url", call.getString("url"));
            if (call.getString("chave") != null) e.putString("chave", call.getString("chave"));
            e.apply();
            Intent i = new Intent(c, Pilotagem.class).setAction(Pilotagem.INICIAR);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } else {
            c.startService(new Intent(c, Pilotagem.class).setAction(Pilotagem.PARAR));
        }
        JSObject r = new JSObject();
        r.put("ligada", ligar);
        call.resolve(r);
    }

    /** Fala pela voz nativa da pilotagem (funciona com o app em segundo plano). */
    @PluginMethod
    public void falar(PluginCall call) {
        String t = call.getString("texto", "");
        Pilotagem.anunciar(t);
        call.resolve();
    }

    /** Abre o microfone da pilotagem (mesmo efeito do botão do capacete). */
    @PluginMethod
    public void ouvir(PluginCall call) {
        Pilotagem p = Pilotagem.ativa;
        if (p == null) { call.reject("pilotagem desligada"); return; }
        p.ouvir(false);
        call.resolve();
    }

    /** Liga/desliga a palavra "Ei, Járvis" (escuta offline enquanto a pilotagem está ligada). */
    @PluginMethod
    public void palavra(PluginCall call) {
        boolean ligar = Boolean.TRUE.equals(call.getBoolean("ligar", true));
        Pilotagem.configurarPalavra(getContext(), ligar);
        JSObject r = new JSObject();
        r.put("palavra", ligar);
        call.resolve(r);
    }

    /** O que falta liberar para a pilotagem funcionar por voz. */
    @PluginMethod
    public void permissoes(PluginCall call) {
        Context c = getContext();
        JSObject r = new JSObject();
        r.put("microfone", c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED);
        r.put("notificacoes", Build.VERSION.SDK_INT < 33 || c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED);
        String lista = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        r.put("leitor", lista != null && lista.contains(c.getPackageName()));
        r.put("sobreposicao", Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(c));
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        r.put("bateria", pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName()));
        long em = c.getSharedPreferences(Pilotagem.PREFS, Context.MODE_PRIVATE).getLong("capacete_em", 0);
        r.put("capacete", em);
        r.put("ligada", Pilotagem.ligada());
        r.put("palavra", Pilotagem.palavraLigada(c));
        call.resolve(r);
    }

    @PluginMethod
    public void pedirPermissoes(PluginCall call) {
        if (getPermissionState("microfone") != PermissionState.GRANTED || getPermissionState("notificacoes") != PermissionState.GRANTED) {
            requestAllPermissions(call, "aposPermissoes");
        } else permissoes(call);
    }

    @PermissionCallback
    private void aposPermissoes(PluginCall call) { permissoes(call); }

    /** qual: "leitor" | "sobreposicao" | "bateria" | "assistente" */
    @PluginMethod
    public void abrirAjuste(PluginCall call) {
        Context c = getContext();
        String qual = call.getString("qual", "");
        Intent i;
        switch (qual) {
            case "leitor":
                i = Build.VERSION.SDK_INT >= 30
                        ? new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, new ComponentName(c, JarvisNotificacoes.class).flattenToString())
                        : new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
                break;
            case "sobreposicao":
                i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName()));
                break;
            case "bateria":
                i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.getPackageName()));
                break;
            case "assistente":
                i = new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS);
                break;
            default:
                i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.getPackageName()));
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { c.startActivity(i); }
        catch (Exception e) {
            c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        call.resolve();
    }

    /* ---------------- downloads ---------------- */

    /** url: opcional. Sem url, usa o link copiado (área de transferência). */
    @PluginMethod
    public void baixar(PluginCall call) {
        String url = Baixador.extrairLink(call.getString("url"));
        if (url == null) {
            android.content.ClipboardManager cb = (android.content.ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null && cb.hasPrimaryClip() && cb.getPrimaryClip().getItemCount() > 0)
                url = Baixador.extrairLink(cb.getPrimaryClip().getItemAt(0).coerceToText(getContext()));
        }
        if (url == null) { call.reject("sem link"); return; }
        Baixador.baixar(getContext(), url);
        JSObject r = new JSObject();
        r.put("url", url);
        call.resolve(r);
    }

    /** acao: "conectar" (abre o login da conta secundária) | "desconectar" | "estado". */
    @PluginMethod
    public void instagram(PluginCall call) {
        Context c = getContext();
        String acao = call.getString("acao", "estado");
        if ("conectar".equals(acao)) {
            c.startActivity(new Intent(c, InstagramLoginActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if ("desconectar".equals(acao)) {
            InstagramLoginActivity.desconectar(c);
        }
        JSObject r = new JSObject();
        r.put("conectado", InstagramLoginActivity.conectado(c));
        call.resolve(r);
    }

    /* ---------------- volume, mídia e tela ---------------- */

    private AudioManager audio() {
        return (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
    }

    private JSObject estadoVolume() {
        AudioManager a = audio();
        int atual = a.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        JSObject r = new JSObject();
        r.put("volume", atual);
        r.put("max", max);
        r.put("percentual", max > 0 ? Math.round(atual * 100f / max) : 0);
        return r;
    }

    /** acao: "subir" | "descer" | "definir" (com percentual 0-100) | "ler". passos: quantos degraus (padrão 2). */
    @PluginMethod
    public void volume(PluginCall call) {
        String acao = call.getString("acao", "ler");
        AudioManager a = audio();
        int passos = Math.max(1, Math.min(10, call.getInt("passos", 2)));
        int flags = AudioManager.FLAG_SHOW_UI;
        switch (acao) {
            case "subir":
                for (int i = 0; i < passos; i++) a.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, i == 0 ? flags : 0);
                break;
            case "descer":
                for (int i = 0; i < passos; i++) a.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, i == 0 ? flags : 0);
                break;
            case "definir": {
                Integer p = call.getInt("percentual");
                if (p == null) { call.reject("informe o percentual"); return; }
                int max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int alvo = Math.round(Math.max(0, Math.min(100, p)) * max / 100f);
                a.setStreamVolume(AudioManager.STREAM_MUSIC, alvo, flags);
                break;
            }
            case "ler":
                break;
            default:
                call.reject("ação de volume desconhecida: " + acao);
                return;
        }
        call.resolve(estadoVolume());
    }

    /** acao: "proxima" | "anterior" | "pausar" | "tocar" | "alternar". Vai para o app de música que estiver ativo. */
    @PluginMethod
    public void midia(PluginCall call) {
        String acao = call.getString("acao", "alternar");
        int codigo;
        switch (acao) {
            case "proxima": codigo = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "anterior": codigo = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "pausar": codigo = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "tocar": codigo = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "alternar": codigo = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
            default:
                call.reject("ação de mídia desconhecida: " + acao);
                return;
        }
        AudioManager a = audio();
        long t = SystemClock.uptimeMillis();
        a.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, codigo, 0));
        a.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, codigo, 0));
        JSObject r = new JSObject();
        r.put("acao", acao);
        r.put("tocandoAlgo", a.isMusicActive());
        call.resolve(r);
    }

    /** Mantém a tela ligada (modo pilotagem com o celular no suporte). */
    @PluginMethod
    public void telaLigada(PluginCall call) {
        final boolean ligar = Boolean.TRUE.equals(call.getBoolean("ligar", true));
        getActivity().runOnUiThread(() -> {
            if (ligar) getActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getActivity().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            JSObject r = new JSObject();
            r.put("ligada", ligar);
            call.resolve(r);
        });
    }

    /** Abre a tela de detalhes do app (bateria, inicialização automática em Xiaomi/POCO). */
    @PluginMethod
    public void abrirAjustesDoApp(PluginCall call) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
        call.resolve();
    }
}
