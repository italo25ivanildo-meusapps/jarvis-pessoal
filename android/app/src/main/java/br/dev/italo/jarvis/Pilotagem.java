package br.dev.italo.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Modo Pilotagem: serviço em primeiro plano que continua vivo com o Maps na frente ou a tela apagada.
 * Fala (voz Jarvis do Supabase com cache local; sem internet, a voz do Android) e ouve pelo
 * microfone do capacete Bluetooth quando houver. Comandos de pilotagem são resolvidos aqui;
 * o resto vai para a página (app.js) pelo plugin.
 */
public class Pilotagem extends Service implements TextToSpeech.OnInitListener {

    static final String INICIAR = "jv.INICIAR", PARAR = "jv.PARAR", OUVIR = "jv.OUVIR";
    static final String PREFS = "jarvis";
    private static final String CANAL = "pilotagem";

    static volatile Pilotagem ativa;
    static volatile JarvisNativePlugin plugin;
    static WeakReference<Activity> tela = new WeakReference<>(null);

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService rede = Executors.newSingleThreadExecutor();
    private final ArrayDeque<Object[]> fila = new ArrayDeque<>();
    private AudioManager am;
    private AudioFocusRequest foco;
    private TextToSpeech tts;
    private boolean ttsOk, ouvindo, chamadaAberta;
    private volatile boolean falando;
    private MediaPlayer mp;
    private SpeechRecognizer rec;
    private String ultimaFala = "";
    private boolean ultimaFalaLocal;

    static boolean ligada() { return ativa != null; }

    /* palavra "Ei, Járvis" (offline) */
    private static final float LIMIAR_FORTE = 0.5f, LIMIAR_DUPLO = 0.35f;
    private DetectorJarvis detector;
    private volatile boolean palavraRodando;
    private Thread palavraThread;
    private long ultimaPalavra;

    static boolean palavraLigada(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("palavra", true); }

    /* ------------------------------------------------ ciclo de vida */

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String acao = intent == null ? INICIAR : String.valueOf(intent.getAction());
        if (PARAR.equals(acao)) { parar(); return START_NOT_STICKY; }
        if (ativa == null) {
            ativa = this;
            am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            tts = new TextToSpeech(this, this);
            primeiroPlano();
            falar("Modo pilotagem ativo, senhor.", null);
            iniciarPalavra();
        }
        if (OUVIR.equals(acao)) ouvir(false);
        return START_STICKY;
    }

    private void primeiroPlano() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CANAL, "Modo pilotagem", NotificationManager.IMPORTANCE_LOW);
            c.setShowBadge(false);
            nm.createNotificationChannel(c);
        }
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent abrir = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), fl);
        PendingIntent ouvir = PendingIntent.getService(this, 1, new Intent(this, Pilotagem.class).setAction(OUVIR), fl);
        PendingIntent sair = PendingIntent.getService(this, 2, new Intent(this, Pilotagem.class).setAction(PARAR), fl);
        Notification n = new Notification.Builder(this, CANAL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("J.A.R.V.I.S · Modo pilotagem")
                .setContentText("Ouvindo avisos. Diga \"Ei, Járvis\" ou use o botão do capacete.")
                .setOngoing(true)
                .setContentIntent(abrir)
                .addAction(new Notification.Action.Builder(null, "Falar", ouvir).build())
                .addAction(new Notification.Action.Builder(null, "Sair", sair).build())
                .build();
        int tipos = 0;
        if (Build.VERSION.SDK_INT >= 34) {
            tipos = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                tipos |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, tipos); else startForeground(7, n);
    }

    private void parar() {
        if (ativa == this) ativa = null;
        pararPalavra();
        if (detector != null) { detector.close(); detector = null; }
        cancelarEscuta();
        try { if (mp != null) mp.release(); } catch (Exception ignored) { }
        try { if (tts != null) tts.shutdown(); } catch (Exception ignored) { }
        soltarFoco();
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
        stopSelf();
        JarvisNativePlugin p = plugin;
        if (p != null) p.emitir("pilotagem", "desligada");
    }

    @Override public void onDestroy() { if (ativa == this) parar(); rede.shutdownNow(); super.onDestroy(); }

    @Override
    public void onInit(int status) {
        ttsOk = status == TextToSpeech.SUCCESS;
        if (ttsOk) tts.setLanguage(new Locale("pt", "BR"));
    }

    /* ------------------------------------------------ avisos vindos do leitor de notificações */

    static void anunciar(String texto) {
        Pilotagem p = ativa;
        if (p != null) p.h.post(() -> p.falar(texto, null));
    }

    static void chamadaChegou(String texto) {
        Pilotagem p = ativa;
        if (p == null) return;
        p.h.post(() -> {
            p.fila.clear();
            p.chamadaAberta = true;
            p.falar(texto, () -> p.ouvir(true));
        });
    }

    /* ------------------------------------------------ falar */

    void falar(String texto, Runnable depois) { falar(texto, depois, false); }

    /**
     * local = true: fala só com a voz do próprio Android, sem passar pela ElevenLabs e sem cache.
     * Usado para o conteúdo de mensagens (WhatsApp), que não deve sair do celular.
     */
    void falar(String texto, Runnable depois, boolean local) {
        if (texto == null || texto.trim().isEmpty()) { if (depois != null) depois.run(); return; }
        fila.add(new Object[]{texto.trim(), depois, local});
        if (!falando && !ouvindo) proxima();
    }

    private void proxima() {
        Object[] item = fila.poll();
        if (item == null) { falando = false; soltarFoco(); return; }
        falando = true;
        final String texto = (String) item[0];
        final Runnable depois = (Runnable) item[1];
        final boolean local = item.length > 2 && Boolean.TRUE.equals(item[2]);
        ultimaFala = texto;
        ultimaFalaLocal = local;
        pegarFoco();
        final Runnable fim = () -> h.post(() -> { if (depois != null) depois.run(); if (!ouvindo) proxima(); else falando = false; });
        if (local) { vozAndroid(texto, fim); return; }
        rede.execute(() -> {
            File mp3 = vozJarvis(texto);
            h.post(() -> { if (mp3 == null || !tocar(mp3, fim)) vozAndroid(texto, fim); });
        });
    }

    /** Busca a voz Jarvis no Supabase; guarda o MP3 no aparelho para não gastar crédito de novo. */
    private File vozJarvis(String texto) {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String url = sp.getString("url", null), chave = sp.getString("chave", null), token = sp.getString("token", null);
        try {
            File dir = new File(getCacheDir(), "falas");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File f = new File(dir, sha(texto) + ".mp3");
            if (f.length() > 0) return f;
            if (url == null || token == null) return null;
            HttpURLConnection c = (HttpURLConnection) new URL(url + "/functions/v1/falar").openConnection();
            c.setConnectTimeout(5000); c.setReadTimeout(12000); c.setDoOutput(true); c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            if (chave != null) c.setRequestProperty("apikey", chave);
            String login = SessaoJarvis.acesso(this);
            if (login == null) return null;           // sem login: usa a voz do Android
            c.setRequestProperty("Authorization", "Bearer " + login);
            JSONObject corpo = new JSONObject().put("token", token).put("texto", texto);
            try (OutputStream o = c.getOutputStream()) { o.write(corpo.toString().getBytes(StandardCharsets.UTF_8)); }
            if (c.getResponseCode() != 200) return null;
            File tmp = new File(dir, f.getName() + ".tmp");
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            return tmp.renameTo(f) ? f : null;
        } catch (Exception e) {
            return null;
        }
    }

    private boolean tocar(File f, Runnable fim) {
        try {
            if (mp != null) mp.release();
            mp = new MediaPlayer();
            mp.setAudioAttributes(atributos());
            mp.setDataSource(f.getAbsolutePath());
            mp.setOnCompletionListener(m -> fim.run());
            mp.setOnErrorListener((m, a, b) -> { fim.run(); return true; });
            mp.prepare();
            mp.start();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void vozAndroid(String texto, Runnable fim) {
        if (!ttsOk) { h.postDelayed(fim, 300); return; }
        tts.setAudioAttributes(atributos());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { fim.run(); }
            @Override public void onError(String id) { fim.run(); }
        });
        tts.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "jv" + System.nanoTime());
    }

    private AudioAttributes atributos() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    private void pegarFoco() {
        if (am == null || foco != null || Build.VERSION.SDK_INT < 26) return;
        foco = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(atributos()).build();
        am.requestAudioFocus(foco);
    }

    private void soltarFoco() {
        if (am != null && foco != null && Build.VERSION.SDK_INT >= 26) am.abandonAudioFocusRequest(foco);
        foco = null;
    }

    /* ------------------------------------------------ ouvir */

    /** Abre o microfone (do capacete, se conectado). paraChamada: só espera "atende" / "recusa". */
    void ouvir(boolean paraChamada) {
        if (ouvindo) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { falar("Reconhecimento de voz indisponível neste celular.", null); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            falar("Preciso da permissão do microfone. Abra o app uma vez.", null); return;
        }
        ouvindo = true;
        pararPalavra();
        fila.clear();
        if (mp != null && mp.isPlaying()) mp.stop();
        if (tts != null) tts.stop();
        pegarFoco();
        boolean capacete = !paraChamada && usarMicCapacete(true);
        bip();
        h.postDelayed(() -> iniciarEscuta(paraChamada), capacete ? 900 : 350);
    }

    private void iniciarEscuta(boolean paraChamada) {
        try {
            rec = SpeechRecognizer.createSpeechRecognizer(this);
        } catch (Exception e) { terminarEscuta(); return; }
        rec.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float v) { }
            @Override public void onBufferReceived(byte[] b) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle b) { }
            @Override public void onEvent(int t, Bundle b) { }
            @Override public void onError(int erro) {
                terminarEscuta();
                if (paraChamada) { chamadaAberta = false; return; }
                if (erro == SpeechRecognizer.ERROR_NO_MATCH || erro == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) falar("Não ouvi, senhor.", null);
                else proxima();
            }
            @Override public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                terminarEscuta();
                String t = r == null || r.isEmpty() ? "" : r.get(0);
                if (paraChamada) tratarChamada(t); else tratar(t);
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L);
        rec.startListening(i);
        JarvisNativePlugin p = plugin;
        if (p != null) p.emitir("escutando", "sim");
    }

    private void terminarEscuta() {
        cancelarEscuta();
        usarMicCapacete(false);
        ouvindo = false;
        h.postDelayed(this::iniciarPalavra, 700);
        Activity a = tela.get();
        if (a != null) { a.finish(); tela = new WeakReference<>(null); }
    }

    private void cancelarEscuta() {
        try { if (rec != null) { rec.cancel(); rec.destroy(); } } catch (Exception ignored) { }
        rec = null;
    }

    /** Liga/desliga o microfone do capacete Bluetooth. Devolve true se havia capacete. */
    private boolean usarMicCapacete(boolean ligar) {
        if (am == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (!ligar) { am.clearCommunicationDevice(); am.setMode(AudioManager.MODE_NORMAL); return false; }
                for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) {
                    if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                        am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                        return am.setCommunicationDevice(d);
                    }
                }
                return false;
            }
            if (!ligar) { am.stopBluetoothSco(); am.setBluetoothScoOn(false); return false; }
            if (!am.isBluetoothScoAvailableOffCall()) return false;
            am.startBluetoothSco(); am.setBluetoothScoOn(true);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void bip() {
        try { new ToneGenerator(AudioManager.STREAM_MUSIC, 70).startTone(ToneGenerator.TONE_PROP_BEEP, 140); } catch (Exception ignored) { }
    }

    /* ------------------------------------------------ palavra "Ei, Járvis" */

    /** Liga/desliga a escuta da palavra (preferência salva; padrão ligada). */
    static void configurarPalavra(Context c, boolean ligar) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("palavra", ligar).apply();
        Pilotagem p = ativa;
        if (p != null) p.h.post(() -> { if (ligar) p.iniciarPalavra(); else p.pararPalavra(); });
    }

    private void iniciarPalavra() {
        if (palavraRodando || ouvindo || ativa != this || !palavraLigada(this)) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        palavraRodando = true;
        palavraThread = new Thread(this::lacoPalavra, "palavra-jarvis");
        palavraThread.start();
    }

    private void pararPalavra() {
        palavraRodando = false;
        Thread t = palavraThread;
        palavraThread = null;
        if (t != null) { t.interrupt(); try { t.join(1500); } catch (InterruptedException ignored) { } }
    }

    private void lacoPalavra() {
        AudioRecord mic = null;
        try {
            if (detector == null) detector = new DetectorJarvis(asset("jarvis/melspectrogram.onnx"), asset("jarvis/embedding_model.onnx"), asset("jarvis/hey_jarvis.onnx"));
            else detector.reiniciar();
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, DetectorJarvis.BLOCO * 2 * 4));
            if (mic.getState() != AudioRecord.STATE_INITIALIZED) return;
            mic.startRecording();
            short[] bloco = new short[DetectorJarvis.BLOCO];
            float anterior = 0;
            while (palavraRodando && !Thread.currentThread().isInterrupted()) {
                int lidos = 0;
                while (lidos < bloco.length && palavraRodando) {
                    int n = mic.read(bloco, lidos, bloco.length - lidos);
                    if (n <= 0) break;
                    lidos += n;
                }
                if (lidos < bloco.length) continue;
                float c = detector.processar(bloco);
                boolean ouviu = c >= LIMIAR_FORTE || (c >= LIMIAR_DUPLO && anterior >= LIMIAR_DUPLO);
                anterior = c;
                long agora = System.currentTimeMillis();
                if (ouviu && agora - ultimaPalavra > 2500 && !falando) {
                    ultimaPalavra = agora;
                    palavraRodando = false;
                    h.post(() -> ouvir(false));
                }
            }
        } catch (Exception e) {
            palavraRodando = false;
        } finally {
            if (mic != null) { try { mic.stop(); } catch (Exception ignored) { } mic.release(); }
        }
    }

    private byte[] asset(String nome) throws Exception {
        try (InputStream in = getAssets().open(nome); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    /* ------------------------------------------------ comandos */

    private void tratarChamada(String fala) {
        chamadaAberta = false;
        String t = norm(fala);
        if (t.matches(".*\\b(atend|pode atender|sim|aceita|manda).*")) {
            if (!JarvisNotificacoes.responderChamada(true)) falar("Não consegui atender, senhor. Use o botão do capacete.", null);
        } else if (t.matches(".*\\b(recus|nao|rejeit|deslig|depois|ignora).*")) {
            falar(JarvisNotificacoes.responderChamada(false) ? "Recusada." : "Não consegui recusar.", null);
        }
    }

    private void tratar(String fala) {
        String t = norm(fala).replaceFirst("^(ei )?jarvis[ ,]*", "");
        if (t.isEmpty()) { proxima(); return; }
        if (t.matches("^(atend|atende).*") && JarvisNotificacoes.chamada != null) { tratarChamada(t); return; }
        if (t.matches("^(recus|rejeit|deslig).*") && JarvisNotificacoes.chamada != null) { tratarChamada(t); return; }
        if (t.matches("^(pode )?repet.*|^o que (voce|vc) (disse|falou).*")) { falar(ultimaFala.isEmpty() ? "Ainda não disse nada, senhor." : ultimaFala, null, ultimaFalaLocal); return; }
        if (t.matches("^(le|leia|ler|qual)( a| as)?( ultima)? ?(mensage|o que .*disse|ela|ele).*|^le$|^leia$")) { lerMensagem(); return; }
        if (t.matches(".*(sair|desativ|deslig).*(pilotagem).*|^(encerra|desliga) (o )?modo.*")) { falar("Saindo do modo pilotagem.", this::parar); return; }
        java.util.regex.Matcher nav = java.util.regex.Pattern
                .compile("^(me )?(leva|levar|navega|navegar|rota|ir|vamos|bora)( me)? (pra|para|ate|ao|a|pro) (.+)$").matcher(t);
        if (nav.find()) { navegar(nav.group(5)); return; }
        if (t.matches(".*(quanto falta|quanto tempo|que horas (eu )?chego|tempo de chegada|falta muito|distancia).*")) {
            String m = JarvisNotificacoes.mapsAgora();
            if (m != null) { falar(m + ".", null); return; }
        }
        // Os demais comandos ficam na página (placar, tema, cérebro, música, volume...)
        JarvisNativePlugin p = plugin;
        if (p != null && p.emitir("comando", fala)) { proxima(); return; }
        falar("Esse comando precisa do app aberto, senhor.", null);
    }

    private void lerMensagem() {
        String de = JarvisNotificacoes.ultimoRemetente, txt = JarvisNotificacoes.ultimoTexto;
        if (txt == null || txt.isEmpty()) { falar("Não há mensagem nova, senhor.", null); return; }
        if (txt.length() > 220) txt = txt.substring(0, 220) + ". A mensagem continua.";
        // conteúdo da mensagem: só voz do Android (não vai para a ElevenLabs nem fica guardado)
        falar((de == null || de.isEmpty() ? "" : de + " disse: ") + txt, null, true);
    }

    /** "Me leva pra casa": procura o lugar salvo no Supabase e abre a navegação do Google Maps. */
    private void navegar(String destino) {
        final String alvo = norm(destino).replaceFirst("^(minha|meu|a|o) ", "").trim();
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final String url = sp.getString("url", null), chave = sp.getString("chave", null), token = sp.getString("token", null);
        rede.execute(() -> {
            String q = null, nome = destino;
            try {
                if (url != null && token != null) {
                    HttpURLConnection c = (HttpURLConnection) new URL(url + "/rest/v1/rpc/jarvis_lugares").openConnection();
                    c.setConnectTimeout(5000); c.setReadTimeout(8000); c.setDoOutput(true); c.setRequestMethod("POST");
                    c.setRequestProperty("Content-Type", "application/json");
                    if (chave != null) c.setRequestProperty("apikey", chave);
                    String login = SessaoJarvis.acesso(Pilotagem.this);
                    if (login != null) c.setRequestProperty("Authorization", "Bearer " + login);
                    try (OutputStream o = c.getOutputStream()) { o.write(new JSONObject().put("p_token", token).toString().getBytes(StandardCharsets.UTF_8)); }
                    if (c.getResponseCode() == 200) {
                        StringBuilder sb = new StringBuilder();
                        try (InputStream in = c.getInputStream()) { byte[] b = new byte[4096]; int n; while ((n = in.read(b)) > 0) sb.append(new String(b, 0, n, StandardCharsets.UTF_8)); }
                        JSONArray arr = new JSONArray(sb.toString());
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject l = arr.getJSONObject(i);
                            String n = norm(l.getString("nome"));
                            if (n.equals(alvo) || alvo.contains(n) || n.contains(alvo)) {
                                q = l.getDouble("lat") + "," + l.getDouble("lng"); nome = l.getString("nome"); break;
                            }
                        }
                    }
                }
            } catch (Exception ignored) { }
            final String destinoMaps = q != null ? q : Uri.encode(destino);
            final String falado = nome;
            h.post(() -> {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + destinoMaps))
                        .setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                Activity a = tela.get();
                try {
                    if (a != null) a.startActivity(i);
                    else if (Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this)) startActivity(i);
                    else { falar("Para abrir o Maps sozinho, libere a sobreposição a outros apps no Jarvis.", null); return; }
                    falar("Rota para " + falado + ".", null);
                } catch (Exception e) {
                    falar("Não encontrei o Google Maps, senhor.", null);
                }
            });
        });
    }

    /* ------------------------------------------------ util */

    static String norm(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    private static String sha(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
