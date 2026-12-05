package br.dev.italo.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;

/**
 * Baixa vídeos (Instagram, YouTube, TikTok...) direto no celular, sem servidor, e salva na galeria
 * em Filmes/Jarvis. Usa o yt-dlp empacotado (youtubedl-android) e o ffmpeg para juntar vídeo e áudio.
 * Entrada: link pelo menu Compartilhar, pelo comando de voz (link copiado) ou pela página.
 */
public class Baixador extends Service {

    static final String EXTRA_URL = "url";
    private static final String CANAL = "downloads";
    private static final Pattern LINK = Pattern.compile("https?://\\S+");
    private static final ExecutorService fila = Executors.newSingleThreadExecutor();
    private static volatile boolean pronto;
    private static volatile long atualizadoEm;
    private int ativos;

    /** Pega o primeiro link de um texto (o Instagram compartilha "texto + link"). */
    static String extrairLink(CharSequence texto) {
        if (texto == null) return null;
        Matcher m = LINK.matcher(texto);
        return m.find() ? m.group().replaceAll("[)\\].,]+$", "") : null;
    }

    static void baixar(Context c, String url) {
        Intent i = new Intent(c, Baixador.class).putExtra(EXTRA_URL, url);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        primeiroPlano("Preparando o download…", 0);
        final String url = intent == null ? null : intent.getStringExtra(EXTRA_URL);
        if (url == null) { encerrarSeLivre(); return START_NOT_STICKY; }
        ativos++;
        avisar("Baixando o vídeo, senhor.", "inicio", url);
        fila.execute(() -> {
            String erro = null;
            try {
                preparar();
                File pasta = new File(getCacheDir(), "baixando");
                if (!pasta.exists() && !pasta.mkdirs()) throw new Exception("sem espaço");
                for (File f : pasta.listFiles()) f.delete();
                YoutubeDLRequest req = new YoutubeDLRequest(url)
                        .addOption("--no-playlist")
                        .addOption("--restrict-filenames")
                        .addOption("-f", "bv*[height<=1080][ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                        .addOption("--merge-output-format", "mp4")
                        .addOption("-o", pasta.getAbsolutePath() + "/%(title).60B.%(ext)s");
                // Instagram: usa a sessão da conta secundária conectada no app (se houver)
                boolean insta = url.contains("instagram.com");
                if (insta && InstagramLoginActivity.conectado(Baixador.this))
                    req.addOption("--cookies", InstagramLoginActivity.arquivoCookies(Baixador.this).getAbsolutePath());
                final int[] ultimo = {-1};
                YoutubeDL.getInstance().execute(req, "jv" + System.currentTimeMillis(), (prog, eta, linha) -> {
                    int pct = Math.max(0, Math.round(prog));
                    if (pct != ultimo[0]) { ultimo[0] = pct; primeiroPlano("Baixando… " + pct + "%", pct); }
                    return Unit.INSTANCE;
                });
                File[] saida = pasta.listFiles((d, n) -> !n.endsWith(".part") && !n.endsWith(".ytdl"));
                if (saida == null || saida.length == 0) throw new Exception("nenhum arquivo gerado");
                File maior = saida[0];
                for (File f : saida) if (f.length() > maior.length()) maior = f;
                salvarNaGaleria(maior);
                for (File f : pasta.listFiles()) f.delete();
                avisar("Vídeo salvo na galeria.", "ok", maior.getName());
            } catch (Exception e) {
                erro = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                boolean login = erro.toLowerCase().contains("login") || erro.toLowerCase().contains("cookies");
                boolean conectado = InstagramLoginActivity.conectado(Baixador.this);
                avisar(!login ? "Não consegui baixar esse vídeo, senhor."
                        : conectado ? "O Instagram recusou a sessão, senhor. Conecte a conta secundária de novo."
                        : "Esse vídeo exige login, senhor. Diga: conectar Instagram.", "erro", erro);
            } finally {
                ativos--;
                encerrarSeLivre();
            }
        });
        return START_NOT_STICKY;
    }

    /** Inicia o yt-dlp/ffmpeg uma vez e atualiza o yt-dlp no máximo uma vez por dia (é o que quebra quando os sites mudam). */
    private void preparar() throws Exception {
        if (!pronto) {
            YoutubeDL.getInstance().init(getApplicationContext());
            FFmpeg.getInstance().init(getApplicationContext());
            pronto = true;
        }
        long agora = System.currentTimeMillis();
        long ultimo = getSharedPreferences(Pilotagem.PREFS, MODE_PRIVATE).getLong("ytdlp_atualizado", 0);
        if (agora - Math.max(ultimo, atualizadoEm) > 24L * 3600 * 1000) {
            try {
                primeiroPlano("Atualizando o baixador…", 0);
                YoutubeDL.getInstance().updateYoutubeDL(getApplicationContext(), YoutubeDL.UpdateChannel._STABLE);
            } catch (Exception ignored) { /* segue com a versão atual */ }
            atualizadoEm = agora;
            getSharedPreferences(Pilotagem.PREFS, MODE_PRIVATE).edit().putLong("ytdlp_atualizado", agora).apply();
        }
    }

    private void salvarNaGaleria(File f) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DISPLAY_NAME, f.getName());
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            v.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Jarvis");
            v.put(MediaStore.Video.Media.IS_PENDING, 1);
            ContentResolver cr = getContentResolver();
            Uri uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new Exception("galeria indisponível");
            try (InputStream in = new FileInputStream(f); OutputStream out = cr.openOutputStream(uri)) {
                byte[] b = new byte[65536]; int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            v.clear();
            v.put(MediaStore.Video.Media.IS_PENDING, 0);
            cr.update(uri, v, null, null);
        } else {
            File dir = new File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Jarvis");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("sem pasta");
            File dest = new File(dir, f.getName());
            if (!f.renameTo(dest)) throw new Exception("não consegui mover o arquivo");
            MediaScannerConnection.scanFile(this, new String[]{dest.getAbsolutePath()}, null, null);
        }
    }

    /** Fala pela pilotagem (se ligada) e avisa a página. */
    private void avisar(String fala, String estado, String detalhe) {
        if (Pilotagem.ligada()) Pilotagem.anunciar(fala);
        JarvisNativePlugin p = Pilotagem.plugin;
        if (p != null) p.emitir("download", estado + "|" + fala + "|" + (detalhe == null ? "" : detalhe));
    }

    private void primeiroPlano(String texto, int progresso) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel(CANAL, "Downloads", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("J.A.R.V.I.S · Download")
                .setContentText(texto)
                .setProgress(100, progresso, progresso <= 0)
                .setOngoing(true).setOnlyAlertOnce(true).build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(8, n, Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0);
        else startForeground(8, n);
    }

    private void encerrarSeLivre() {
        if (ativos > 0) return;
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
        stopSelf();
    }
}
