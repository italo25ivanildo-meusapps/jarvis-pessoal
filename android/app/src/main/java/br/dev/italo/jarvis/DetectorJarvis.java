package br.dev.italo.jarvis;

import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Iterator;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/**
 * Detector offline da frase "Ei, Járvis" (modelo "hey jarvis" do openWakeWord, licença Apache 2.0).
 * Reproduz o pipeline de streaming da biblioteca original: áudio 16 kHz em blocos de 1280 amostras (80 ms)
 * -> espectrograma mel (ONNX) -> embeddings de 96 valores a cada bloco -> modelo da frase com os últimos 16.
 * Sem Android aqui dentro: a mesma classe roda no teste do computador e no celular.
 */
public class DetectorJarvis implements AutoCloseable {

    public static final int BLOCO = 1280;          // 80 ms a 16 kHz
    private static final int CONTEXTO = 480;       // 3 quadros de 10 ms antes do bloco
    private static final int JANELA_MEL = 76, PASSO_MEL = 8, MEL = 32, EMB = 96, N_EMB = 16;
    private static final int MAX_MEL = 970, MAX_EMB = 120;

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession sMel, sEmb, sFrase;
    private final String inMel, inEmb, inFrase;
    private final short[] historico = new short[BLOCO + CONTEXTO];
    private int amostras = 0;
    private final ArrayDeque<float[]> mel = new ArrayDeque<>();
    private final ArrayDeque<float[]> emb = new ArrayDeque<>();
    private int predicoes = 0;

    public DetectorJarvis(byte[] modeloMel, byte[] modeloEmb, byte[] modeloFrase) throws OrtException {
        OrtSession.SessionOptions op = new OrtSession.SessionOptions();
        op.setIntraOpNumThreads(1);
        sMel = env.createSession(modeloMel, op);
        sEmb = env.createSession(modeloEmb, op);
        sFrase = env.createSession(modeloFrase, op);
        inMel = sMel.getInputNames().iterator().next();
        inEmb = sEmb.getInputNames().iterator().next();
        inFrase = sFrase.getInputNames().iterator().next();
        reiniciar();
    }

    /** Volta ao estado inicial (como a biblioteca original: mel com uns, embeddings de 10 s de silêncio). */
    public void reiniciar() throws OrtException {
        mel.clear(); emb.clear(); amostras = 0; predicoes = 0;
        for (int i = 0; i < JANELA_MEL; i++) { float[] r = new float[MEL]; java.util.Arrays.fill(r, 1f); mel.add(r); }
        float[][] m = espectrograma(new float[160000]);
        int n = (m.length - JANELA_MEL) / PASSO_MEL + 1;
        float[] lote = new float[n * JANELA_MEL * MEL];
        for (int k = 0; k < n; k++)
            for (int i = 0; i < JANELA_MEL; i++)
                System.arraycopy(m[k * PASSO_MEL + i], 0, lote, (k * JANELA_MEL + i) * MEL, MEL);
        float[][] e = embeddings(lote, n);
        for (float[] r : e) { emb.add(r); if (emb.size() > MAX_EMB) emb.poll(); }
    }

    /** Recebe exatamente 1280 amostras PCM 16 bits e devolve a confiança (0 a 1) de que ouviu "Ei, Járvis". */
    public float processar(short[] bloco) throws OrtException {
        if (bloco.length != BLOCO) throw new IllegalArgumentException("use blocos de 1280 amostras");
        // histórico: até 480 amostras anteriores + o bloco atual
        int antes = Math.min(amostras, CONTEXTO);
        float[] entrada = new float[antes + BLOCO];
        for (int i = 0; i < antes; i++) entrada[i] = historico[BLOCO + CONTEXTO - antes + i];
        for (int i = 0; i < BLOCO; i++) entrada[antes + i] = bloco[i];
        System.arraycopy(historico, BLOCO, historico, 0, CONTEXTO);
        System.arraycopy(bloco, 0, historico, CONTEXTO, BLOCO);
        amostras += BLOCO;

        for (float[] r : espectrograma(entrada)) { mel.add(r); if (mel.size() > MAX_MEL) mel.poll(); }

        float[] janela = new float[JANELA_MEL * MEL];
        Iterator<float[]> it = mel.descendingIterator();
        for (int i = JANELA_MEL - 1; i >= 0; i--) System.arraycopy(it.next(), 0, janela, i * MEL, MEL);
        emb.add(embeddings(janela, 1)[0]);
        if (emb.size() > MAX_EMB) emb.poll();

        float[] ultimos = new float[N_EMB * EMB];
        Iterator<float[]> ie = emb.descendingIterator();
        for (int i = N_EMB - 1; i >= 0; i--) System.arraycopy(ie.next(), 0, ultimos, i * EMB, EMB);
        float conf;
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(ultimos), new long[]{1, N_EMB, EMB});
             OrtSession.Result r = sFrase.run(Collections.singletonMap(inFrase, t))) {
            conf = ((float[][]) r.get(0).getValue())[0][0];
        }
        return predicoes++ < 5 ? 0f : conf;   // a biblioteca original ignora as 5 primeiras previsões
    }

    private float[][] espectrograma(float[] audio) throws OrtException {
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), new long[]{1, audio.length});
             OrtSession.Result r = sMel.run(Collections.singletonMap(inMel, t))) {
            float[][] q = ((float[][][][]) r.get(0).getValue())[0][0];
            for (float[] l : q) for (int j = 0; j < l.length; j++) l[j] = l[j] / 10f + 2f;
            return q;
        }
    }

    private float[][] embeddings(float[] janelas, int n) throws OrtException {
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(janelas), new long[]{n, JANELA_MEL, MEL, 1});
             OrtSession.Result r = sEmb.run(Collections.singletonMap(inEmb, t))) {
            float[][][][] o = (float[][][][]) r.get(0).getValue();
            float[][] s = new float[n][];
            for (int k = 0; k < n; k++) s[k] = o[k][0][0];
            return s;
        }
    }

    @Override
    public void close() {
        try { sMel.close(); sEmb.close(); sFrase.close(); } catch (OrtException ignored) { }
    }

}
