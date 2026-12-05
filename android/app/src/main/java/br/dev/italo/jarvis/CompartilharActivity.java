package br.dev.italo.jarvis;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** "Compartilhar → Jarvis" no Instagram, YouTube, TikTok...: baixa o vídeo do link e salva na galeria. */
public class CompartilharActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = getIntent();
        String link = Intent.ACTION_SEND.equals(i.getAction()) ? Baixador.extrairLink(i.getStringExtra(Intent.EXTRA_TEXT)) : null;
        if (link == null) {
            Toast.makeText(this, "Não achei um link de vídeo.", Toast.LENGTH_SHORT).show();
        } else {
            Baixador.baixar(this, link);
            Toast.makeText(this, "Jarvis: baixando o vídeo…", Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
