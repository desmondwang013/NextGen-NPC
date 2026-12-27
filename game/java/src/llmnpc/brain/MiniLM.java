package llmnpc.brain;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import llmnpc.brain.gen.TxtSearch;

/**
 * all-MiniLM-L6-v2 in plain Java (2026-11-08: the meaning model behind loose wording). The
 * same weights fastembed ran in Python (scripts/export_minilm.py), the BERT uncased tokenizer,
 * six encoder layers, mean pooling, unit length. Checked against Python's vectors
 * (tests/data/minilm_vectors.json). Loads in the background; until then search uses words only.
 */
public final class MiniLM implements Search.Embedder {
    public static final String NAME = "sentence-transformers/all-MiniLM-L6-v2";
    static final int LAYERS = 6, HIDDEN = 384, HEADS = 12, FFN = 1536, MAX_TOKENS = 256;
    static final int CLS = 101, SEP = 102, UNK = 100;
    static final double EPS = 1e-12;

    private final Map<String, Integer> vocab = new HashMap<>();
    private float[] word, position, type, embG, embB;
    private final float[][] qW = new float[LAYERS][], qB = new float[LAYERS][], kW = new float[LAYERS][], kB = new float[LAYERS][],
        vW = new float[LAYERS][], vB = new float[LAYERS][], oW = new float[LAYERS][], oB = new float[LAYERS][],
        ln1G = new float[LAYERS][], ln1B = new float[LAYERS][], iW = new float[LAYERS][], iB = new float[LAYERS][],
        fW = new float[LAYERS][], fB = new float[LAYERS][], ln2G = new float[LAYERS][], ln2B = new float[LAYERS][];
    private volatile boolean loaded = false;
    public volatile boolean failed = false;
    private final double[] calibration;
    private final String queryPrefix;
    /** At most this many vectors are kept (about 32 MB); past it the least recently used one goes. */
    static final int CACHE_MAX = 20_000;
    private final Map<String, float[]> cache = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > CACHE_MAX;
        }
    };

    public MiniLM() {
        Object entry = ((Map<?, ?>) TxtSearch.MEANING_MODELS).get(NAME);
        List<?> cal = (List<?>) ((Map<?, ?>) entry).get("calibration");
        calibration = new double[]{Py.toDouble(cal.get(0)), Py.toDouble(cal.get(1)), Py.toDouble(cal.get(2)), Py.toDouble(cal.get(3))};
        Object prefix = ((Map<?, ?>) entry).get("query_prefix");
        queryPrefix = prefix == null ? "" : (String) prefix;
    }

    /** Loads the weights on its own thread; search works with words alone until it is done. */
    public MiniLM loadInBackground(File folder) {
        Thread t = new Thread(() -> {
            try {
                load(folder);
            } catch (Exception exc) {
                failed = true;
                Log.warn("meaning", "meaning model unavailable, matching words only: " + exc);
            }
        }, "llmnpc-minilm-load");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
        return this;
    }

    public void load(File folder) throws IOException {
        long started = System.nanoTime();
        List<String> tokens = Files.readAllLines(new File(folder, "vocab.txt").toPath(), StandardCharsets.UTF_8);
        for (int i = 0; i < tokens.size(); i++) vocab.putIfAbsent(tokens.get(i), i);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(new File(folder, "weights.bin")), 1 << 20))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (!new String(magic, StandardCharsets.US_ASCII).equals("MLM6")) throw new IOException("not a MiniLM weights file");
            int count = Integer.reverseBytes(in.readInt());
            List<float[]> all = new ArrayList<>();
            for (int t = 0; t < count; t++) all.add(readTensor(in));
            int i = 0;
            word = all.get(i++);
            position = all.get(i++);
            type = all.get(i++);
            embG = all.get(i++);
            embB = all.get(i++);
            for (int l = 0; l < LAYERS; l++) {
                qW[l] = all.get(i++); qB[l] = all.get(i++);
                kW[l] = all.get(i++); kB[l] = all.get(i++);
                vW[l] = all.get(i++); vB[l] = all.get(i++);
                oW[l] = all.get(i++); oB[l] = all.get(i++);
                ln1G[l] = all.get(i++); ln1B[l] = all.get(i++);
                iW[l] = all.get(i++); iB[l] = all.get(i++);
                fW[l] = all.get(i++); fB[l] = all.get(i++);
                ln2G[l] = all.get(i++); ln2B[l] = all.get(i++);
            }
        }
        loaded = true;
        Log.info("meaning", "meaning model loaded: " + NAME + " in " + Py.f((System.nanoTime() - started) / 1e9, 1) + " s");
    }

    private static float[] readTensor(DataInputStream in) throws IOException {
        int ndim = Integer.reverseBytes(in.readInt());
        int size = 1;
        for (int d = 0; d < ndim; d++) size *= Integer.reverseBytes(in.readInt());
        byte[] bytes = new byte[size * 4];
        in.readFully(bytes);
        float[] out = new float[size];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out);
        return out;
    }

    public boolean ready() {
        return loaded;
    }

    // ------------------------------------------------------------------ tokenizer (BERT uncased)

    static boolean isPunctuation(int c) {
        if ((c >= 33 && c <= 47) || (c >= 58 && c <= 64) || (c >= 91 && c <= 96) || (c >= 123 && c <= 126)) return true;
        int t = Character.getType(c);
        return t == Character.CONNECTOR_PUNCTUATION || t == Character.DASH_PUNCTUATION || t == Character.START_PUNCTUATION
            || t == Character.END_PUNCTUATION || t == Character.INITIAL_QUOTE_PUNCTUATION || t == Character.FINAL_QUOTE_PUNCTUATION
            || t == Character.OTHER_PUNCTUATION;
    }

    static boolean isChinese(int c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF) || (c >= 0x20000 && c <= 0x2A6DF)
            || (c >= 0x2A700 && c <= 0x2B73F) || (c >= 0x2B740 && c <= 0x2B81F) || (c >= 0x2B820 && c <= 0x2CEAF)
            || (c >= 0xF900 && c <= 0xFAFF) || (c >= 0x2F800 && c <= 0x2FA1F);
    }

    static boolean isWhitespace(int c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || Character.getType(c) == Character.SPACE_SEPARATOR;
    }

    static boolean isControl(int c) {
        if (c == '\t' || c == '\n' || c == '\r') return false;
        int t = Character.getType(c);
        return t == Character.CONTROL || t == Character.FORMAT || t == Character.PRIVATE_USE || t == Character.SURROGATE
            || t == Character.UNASSIGNED;
    }

    /** BertNormalizer (clean text, Chinese characters spaced, accents stripped, lower case), then words. */
    static List<String> preTokenize(String text) {
        StringBuilder clean = new StringBuilder();
        text.codePoints().forEach(c -> {
            if (c == 0 || c == 0xFFFD || isControl(c)) return;
            if (isWhitespace(c)) clean.append(' ');
            else if (isChinese(c)) clean.append(' ').appendCodePoint(c).append(' ');
            else clean.appendCodePoint(c);
        });
        String lowered = clean.toString().toLowerCase(java.util.Locale.ROOT);
        String nfd = Normalizer.normalize(lowered, Normalizer.Form.NFD);
        StringBuilder stripped = new StringBuilder();
        nfd.codePoints().forEach(c -> {
            if (Character.getType(c) != Character.NON_SPACING_MARK) stripped.appendCodePoint(c);
        });
        List<String> words = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        stripped.toString().codePoints().forEach(c -> {
            if (isWhitespace(c)) {
                if (current.length() > 0) {
                    words.add(current.toString());
                    current.setLength(0);
                }
            } else if (isPunctuation(c)) {
                if (current.length() > 0) {
                    words.add(current.toString());
                    current.setLength(0);
                }
                words.add(new String(Character.toChars(c)));
            } else {
                current.appendCodePoint(c);
            }
        });
        if (current.length() > 0) words.add(current.toString());
        return words;
    }

    public List<Integer> tokenize(String text) {
        List<Integer> ids = new ArrayList<>();
        ids.add(CLS);
        for (String w : preTokenize(text)) {
            if (w.codePointCount(0, w.length()) > 100) {
                ids.add(UNK);
                continue;
            }
            List<Integer> pieces = new ArrayList<>();
            int start = 0;
            boolean bad = false;
            while (start < w.length()) {
                int end = w.length();
                Integer found = null;
                while (start < end) {
                    String sub = (start > 0 ? "##" : "") + w.substring(start, end);
                    Integer id = vocab.get(sub);
                    if (id != null) {
                        found = id;
                        break;
                    }
                    end = w.offsetByCodePoints(end, -1);
                }
                if (found == null) {
                    bad = true;
                    break;
                }
                pieces.add(found);
                start = end;
            }
            if (bad) ids.add(UNK);
            else ids.addAll(pieces);
        }
        if (ids.size() > MAX_TOKENS - 1) ids = new ArrayList<>(ids.subList(0, MAX_TOKENS - 1));
        ids.add(SEP);
        return ids;
    }

    // ------------------------------------------------------------------ the model

    /** out[n][cols] = x[n][rows] * W[rows][cols] + b, row-major; the inner loop runs along W's row. */
    static float[] linear(float[] x, int n, int rows, float[] w, float[] b, int cols) {
        float[] out = new float[n * cols];
        for (int t = 0; t < n; t++) {
            int o = t * cols;
            System.arraycopy(b, 0, out, o, cols);
            for (int i = 0; i < rows; i++) {
                float xi = x[t * rows + i];
                if (xi == 0f) continue;
                int wr = i * cols;
                for (int j = 0; j < cols; j++) out[o + j] += xi * w[wr + j];
            }
        }
        return out;
    }

    static void layerNorm(float[] x, int n, float[] g, float[] b) {
        for (int t = 0; t < n; t++) {
            int o = t * HIDDEN;
            double mean = 0;
            for (int j = 0; j < HIDDEN; j++) mean += x[o + j];
            mean /= HIDDEN;
            double var = 0;
            for (int j = 0; j < HIDDEN; j++) {
                double d = x[o + j] - mean;
                var += d * d;
            }
            var /= HIDDEN;
            double inv = 1.0 / Math.sqrt(var + EPS);
            for (int j = 0; j < HIDDEN; j++) x[o + j] = (float) ((x[o + j] - mean) * inv * g[j] + b[j]);
        }
    }

    /** erf, with error under 1.2e-7 (Numerical Recipes' erfc by Chebyshev fitting). */
    static double erf(double x) {
        double z = Math.abs(x);
        double t = 1.0 / (1.0 + 0.5 * z);
        double ans = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418
            + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587
            + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? 1.0 - ans : ans - 1.0;
    }

    public float[] embed(String text) {
        List<Integer> ids = tokenize(text);
        int n = ids.size();
        float[] x = new float[n * HIDDEN];
        for (int t = 0; t < n; t++) {
            int id = ids.get(t);
            for (int j = 0; j < HIDDEN; j++) {
                x[t * HIDDEN + j] = word[id * HIDDEN + j] + type[j] + position[t * HIDDEN + j];
            }
        }
        layerNorm(x, n, embG, embB);
        int d = HIDDEN / HEADS;
        double scale = 1.0 / Math.sqrt(d);
        float[] scores = new float[n];
        for (int l = 0; l < LAYERS; l++) {
            float[] q = linear(x, n, HIDDEN, qW[l], qB[l], HIDDEN);
            float[] k = linear(x, n, HIDDEN, kW[l], kB[l], HIDDEN);
            float[] v = linear(x, n, HIDDEN, vW[l], vB[l], HIDDEN);
            float[] context = new float[n * HIDDEN];
            for (int h = 0; h < HEADS; h++) {
                int ho = h * d;
                for (int a = 0; a < n; a++) {
                    double max = Double.NEGATIVE_INFINITY;
                    for (int b = 0; b < n; b++) {
                        float s = 0;
                        for (int j = 0; j < d; j++) s += q[a * HIDDEN + ho + j] * k[b * HIDDEN + ho + j];
                        scores[b] = (float) (s * scale);
                        max = Math.max(max, scores[b]);
                    }
                    double sum = 0;
                    for (int b = 0; b < n; b++) {
                        scores[b] = (float) Math.exp(scores[b] - max);
                        sum += scores[b];
                    }
                    for (int b = 0; b < n; b++) {
                        float p = (float) (scores[b] / sum);
                        for (int j = 0; j < d; j++) context[a * HIDDEN + ho + j] += p * v[b * HIDDEN + ho + j];
                    }
                }
            }
            float[] attended = linear(context, n, HIDDEN, oW[l], oB[l], HIDDEN);
            for (int i = 0; i < attended.length; i++) attended[i] += x[i];
            layerNorm(attended, n, ln1G[l], ln1B[l]);
            x = attended;
            float[] hidden = linear(x, n, HIDDEN, iW[l], iB[l], FFN);
            for (int i = 0; i < hidden.length; i++) {
                double hv = hidden[i];
                hidden[i] = (float) (hv * 0.5 * (1.0 + erf(hv / Math.sqrt(2.0))));
            }
            float[] out = linear(hidden, n, FFN, fW[l], fB[l], HIDDEN);
            for (int i = 0; i < out.length; i++) out[i] += x[i];
            layerNorm(out, n, ln2G[l], ln2B[l]);
            x = out;
        }
        double[] mean = new double[HIDDEN];
        for (int t = 0; t < n; t++) for (int j = 0; j < HIDDEN; j++) mean[j] += x[t * HIDDEN + j];
        double norm = 0;
        for (int j = 0; j < HIDDEN; j++) {
            mean[j] /= n;
            norm += mean[j] * mean[j];
        }
        norm = Math.sqrt(norm);
        if (norm == 0) norm = 1;
        float[] vec = new float[HIDDEN];
        for (int j = 0; j < HIDDEN; j++) vec[j] = (float) (mean[j] / norm);
        return vec;
    }

    private final java.util.concurrent.LinkedBlockingDeque<String> pending = new java.util.concurrent.LinkedBlockingDeque<>();
    private final java.util.Set<String> queued = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private Thread worker;

    /**
     * Texts worth having ready (her library's entries): embedded on a low-priority thread, so a
     * search finds them cached instead of embedding a hundred new things while the player waits.
     */
    public void prefetch(java.util.Collection<String> texts) {
        if (!loaded) return;
        for (String t : texts) {
            boolean cached;
            synchronized (cache) {
                cached = cache.containsKey(t);
            }
            if (!cached && queued.add(t)) pending.addLast(t);
        }
        synchronized (this) {
            if (worker == null) {
                worker = new Thread(() -> {
                    while (true) {
                        try {
                            String t = pending.takeFirst();
                            vector(t);
                            queued.remove(t);
                        } catch (InterruptedException e) {
                            return;
                        } catch (RuntimeException e) {
                            Log.warn("meaning", "prefetch failed: " + e);
                        }
                    }
                }, "llmnpc-minilm-prefetch");
                worker.setDaemon(true);
                worker.setPriority(Thread.MIN_PRIORITY);
                worker.start();
            }
        }
    }

    /** The vector of a text already embedded, or null: never embeds, so never makes the caller wait. */
    public float[] cached(String text) {
        synchronized (cache) {
            return cache.get(text);
        }
    }

    /** The cached unit vector of a text, or null while the model loads. */
    public float[] vector(String text) {
        if (!loaded) return null;
        synchronized (cache) {
            float[] v = cache.get(text);
            if (v != null) return v;
        }
        float[] v = embed(text);
        synchronized (cache) {
            cache.put(text, v);
        }
        return v;
    }

    @Override
    public Double similarity(String a, String b) {
        float[] va = vector(queryPrefix + a), vb = vector(b);
        if (va == null || vb == null) return null;
        double s = 0;
        for (int j = 0; j < HIDDEN; j++) s += va[j] * vb[j];
        return s;
    }

    /**
     * For a search across a whole library: a passage not embedded yet is queued for the background
     * thread and counts as unknown this time, so the search never embeds hundreds of texts while
     * the player waits (2026-12-27).
     */
    @Override
    public Double similarityIfReady(String a, String b) {
        float[] vb = cached(b);
        if (vb == null) {
            prefetch(List.of(b));
            return null;
        }
        float[] va = vector(queryPrefix + a);
        if (va == null) return null;
        double s = 0;
        for (int j = 0; j < HIDDEN; j++) s += va[j] * vb[j];
        return s;
    }

    @Override
    public double[] calibration() {
        return calibration;
    }

    /** Self-check: java -cp ... llmnpc.brain.MiniLM <model folder> <tests/data/minilm_vectors.json> */
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        MiniLM m = new MiniLM();
        m.load(new File(args[0]));
        List<Object> cases = (List<Object>) Py.loads(Files.readString(new File(args[1]).toPath(), StandardCharsets.UTF_8));
        double worst = 0;
        int idMismatch = 0;
        long started = System.nanoTime();
        for (Object c : cases) {
            Map<String, Object> row = (Map<String, Object>) c;
            String text = (String) row.get("text");
            List<Integer> ids = m.tokenize(text);
            List<Object> want = (List<Object>) row.get("ids");
            List<Long> got = new ArrayList<>();
            for (int id : ids) got.add((long) id);
            if (!got.equals(want)) {
                idMismatch++;
                System.out.println("tokens differ for " + Py.repr(text) + ": " + got + " vs " + want);
            }
            float[] v = m.embed(text);
            List<Object> ref = (List<Object>) row.get("vector");
            for (int j = 0; j < HIDDEN; j++) worst = Math.max(worst, Math.abs(v[j] - Py.toDouble(ref.get(j))));
        }
        double ms = (System.nanoTime() - started) / 1e6 / cases.size();
        System.out.println("MiniLM check: " + cases.size() + " texts, token mismatches " + idMismatch + ", worst vector difference "
            + String.format("%.2e", worst) + ", " + Py.f(ms, 1) + " ms per text (cold)");
        started = System.nanoTime();
        for (int r = 0; r < 5; r++) for (Object c : cases) m.embed((String) ((Map<String, Object>) c).get("text"));
        System.out.println("warm: " + Py.f((System.nanoTime() - started) / 1e6 / (5 * cases.size()), 1) + " ms per text");
        System.exit(idMismatch == 0 && worst < 1e-4 ? 0 : 1);
    }

}
