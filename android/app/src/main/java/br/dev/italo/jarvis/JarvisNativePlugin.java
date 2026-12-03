package br.dev.italo.jarvis;

import android.content.Context;
import android.content.Intent;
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
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Funções do celular que a página sozinha não consegue fazer:
 * volume do sistema, teclas de mídia (controlam Spotify, YouTube Music etc.),
 * manter a tela ligada e abrir os ajustes de bateria do app.
 */
@CapacitorPlugin(name = "JarvisNative")
public class JarvisNativePlugin extends Plugin {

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
