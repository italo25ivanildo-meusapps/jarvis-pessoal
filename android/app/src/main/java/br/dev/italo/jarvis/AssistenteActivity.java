package br.dev.italo.jarvis;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import java.lang.ref.WeakReference;

/**
 * Tela invisível aberta pelo botão do capacete (segurar o botão principal = "assistente de voz").
 * Com o Modo Pilotagem ligado, abre o microfone; fica aberta só enquanto ouve
 * (assim o Jarvis pode abrir o Maps). Sem a pilotagem, abre o app normal.
 */
public class AssistenteActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getSharedPreferences(Pilotagem.PREFS, MODE_PRIVATE).edit()
                .putLong("capacete_em", System.currentTimeMillis())
                .putString("capacete_via", String.valueOf(getIntent().getAction())).apply();
        JarvisNativePlugin p = Pilotagem.plugin;
        if (p != null) p.emitir("capacete", String.valueOf(getIntent().getAction()));

        Pilotagem s = Pilotagem.ativa;
        if (s == null) {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }
        Pilotagem.tela = new WeakReference<>(this);
        s.ouvir(false);
        // segurança: nunca fica presa na frente
        getWindow().getDecorView().postDelayed(() -> { if (!isFinishing()) finish(); }, 15000);
    }
}
