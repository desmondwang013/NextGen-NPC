package llmnpc;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.TargetDataLine;
import llmnpc.brain.Llm;
import llmnpc.brain.Log;
import llmnpc.brain.NativeBody;
import llmnpc.brain.Py;
import me.zed_0xff.zombie_buddy.Exposer;

/**
 * Talking to her instead of typing (2026-11-08): the player holds a key, speaks, lets go; the
 * clip is written down by a model and sent as a typed line. Recorded here with javax.sound (the
 * game's own Java has it), written down by the same endpoint and key as her brain (the model hears
 * the clip), or by an OpenAI-style transcription endpoint when one is set (a local Whisper server,
 * Groq...). Lua polls status() and take(); nothing here touches game objects. Keys are never logged.
 */
@Exposer.LuaClass
public final class VoiceInput {
    private VoiceInput() {}

    static final AudioFormat FORMAT = new AudioFormat(16000f, 16, 1, true, false);
    static final int BYTES_PER_SECOND = 32000;
    static final int MAX_SECONDS = 30;
    static final double MIN_SECONDS = 0.35;
    // Models asked to write down unclear audio make up fluent speech (seen 2026-11-08: 275 invented
    // characters from a quiet clip). So a quiet clip is never sent, and the model may say it heard nothing.
    // A model given a clip it could not hear answered as an assistant ("Please provide the recording you are
    // referring to...", 2026-11-14) and she replied to that. So the reply must start with HEARD:, and
    // anything else, or more text than the clip could hold, counts as nothing heard.
    static final String WRITE_DOWN = "Write down exactly what the speaker in this recording says, in the language spoken. "
        + "Reply with one line: HEARD: followed by the words, as plain text. No quotes, no notes, no description of the "
        + "sound. Never guess or fill in: if there is no recording or you cannot make out clear speech, reply with exactly "
        + "HEARD: [none]";
    static final String HEARD = "HEARD:";
    static final double MOST_CHARACTERS_PER_SECOND = 25;   // fast English is about 15
    static final int CHARACTERS_SLACK = 20;
    static final double SPEECH_LEVEL = 0.06;   // loudest tenth of a second below this: no speech (about -40 dBFS)

    private static volatile String status = "idle";   // idle, listening, working, heard, error
    private static volatile String heard = "";
    private static volatile String why = "";
    private static volatile double level;
    private static TargetDataLine line;
    private static Thread reader;
    private static final ByteArrayOutputStream pcm = new ByteArrayOutputStream();

    private static volatile String baseUrl = "https://openrouter.ai/api/v1";
    private static volatile String model = "google/gemini-3-flash-preview";
    private static volatile String key = "";
    private static volatile String speechUrl = "";
    private static volatile String speechModel = "";
    private static volatile String speechKey = "";
    private static volatile String reasoning = "minimal";
    private static volatile Llm.OpenAICompatible listener;   // the brain's model as a listener, with what it learned
    private static volatile java.io.File keepClipIn;
    // "" is Windows' default recording device. On the author's laptop that gave pure zeros while both real
    // microphones were live (2026-11-08), so a clip of exact silence moves on to a real microphone.
    private static volatile String microphone = "";   // "Record sessions" on: the last clip is kept here
    private static volatile int session = 0;          // raised by cancel(): results of an older recording are dropped
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** The endpoints and keys, from the options (the same "name=value" text the brain gets). */
    public static synchronized void configure(String apiKey, String speechApiKey, String settings) {
        Map<String, String> s = NativeBody.parseState(settings == null ? "" : settings);
        baseUrl = s.getOrDefault("endpoint", "https://openrouter.ai/api/v1").trim();
        model = s.getOrDefault("model", "google/gemini-3-flash-preview").trim();
        reasoning = s.getOrDefault("reasoning", "minimal").trim();
        speechUrl = s.getOrDefault("speech_endpoint", "").trim();
        speechModel = s.getOrDefault("speech_model", "").trim();
        key = apiKey == null ? "" : apiKey.trim();
        speechKey = speechApiKey == null ? "" : speechApiKey.trim();
        listener = null;
        // These two write speech down at the same address with the same key, but their chat models take no recordings.
        if (speechUrl.isEmpty() && baseUrl.contains("api.openai.com")) {
            speechUrl = baseUrl;
            if (speechModel.isEmpty()) speechModel = "gpt-4o-mini-transcribe";
        } else if (speechUrl.isEmpty() && baseUrl.contains("api.mistral.ai")) {
            speechUrl = baseUrl;
            if (speechModel.isEmpty()) speechModel = "voxtral-mini-latest";
        }
        keepClipIn = "true".equals(s.get("record"))
            ? new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir() + java.io.File.separator + "Lua", "llmnpc") : null;
    }

    /** Starts listening. "" when the microphone is open, else why not. */
    public static synchronized String start() {
        if ("listening".equals(status)) return "";
        if ("working".equals(status)) return "still writing down the last one";
        try {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
            javax.sound.sampled.Mixer.Info chosen = null;
            for (javax.sound.sampled.Mixer.Info m : AudioSystem.getMixerInfo()) {
                if (m.getName().equals(microphone)) chosen = m;
            }
            if (chosen != null) {
                line = (TargetDataLine) AudioSystem.getMixer(chosen).getLine(info);
            } else {
                if (!AudioSystem.isLineSupported(info)) return fail("no microphone found");
                line = (TargetDataLine) AudioSystem.getLine(info);
            }
            line.open(FORMAT);
            line.start();
        } catch (Exception exc) {
            return fail("the microphone could not be opened: " + exc.getMessage());
        }
        synchronized (pcm) {
            pcm.reset();
        }
        heard = "";
        why = "";
        level = 0;
        status = "listening";
        TargetDataLine open = line;
        reader = new Thread(() -> {
            byte[] buffer = new byte[BYTES_PER_SECOND / 10];
            while (open.isOpen()) {
                int n = open.read(buffer, 0, buffer.length);
                if (n <= 0) break;
                boolean full;
                synchronized (pcm) {
                    if (pcm.size() < MAX_SECONDS * BYTES_PER_SECOND) pcm.write(buffer, 0, n);
                    full = pcm.size() >= MAX_SECONDS * BYTES_PER_SECOND;
                }
                level = loudness(buffer, n);
                if (full) {   // the most she listens to: the microphone is closed and what was said is written down
                    Thread end = new Thread(VoiceInput::stop, "llmnpc-voice-cap");
                    end.setDaemon(true);
                    end.start();
                    break;
                }
            }
        }, "llmnpc-voice-in");
        reader.setDaemon(true);
        reader.start();
        return "";
    }

    /** Stops listening and writes down what was said, on its own thread. */
    public static synchronized void stop() {
        if (!"listening".equals(status)) return;
        closeLine();
        byte[] clip;
        synchronized (pcm) {
            clip = pcm.toByteArray();
        }
        double seconds = clip.length / (double) BYTES_PER_SECOND;
        if (seconds < MIN_SECONDS) {
            status = "idle";
            return;
        }
        if (allZero(clip)) {
            String next = nextMicrophone();
            Log.info("voice", "pure silence from " + (microphone.isEmpty() ? "the default microphone" : microphone)
                + (next == null ? "; no other microphone" : "; switching to " + next));
            if (next != null) {
                microphone = next;
                why = "Switched to another microphone: try again.";
            } else {
                why = "The microphone gives only silence: is it muted?";
            }
            status = "error";
            return;
        }
        double loudest = loudest(clip);
        if (loudest < SPEECH_LEVEL) {
            Log.info("voice", String.format("%.1f s recorded, loudest %.3f: no speech, not sent", seconds, loudest));
            keep(clip);
            why = "nothing heard";
            status = "error";
            return;
        }
        status = "working";
        int mine = session;
        Thread worker = new Thread(() -> writeDown(clip, seconds, mine), "llmnpc-voice-out");
        worker.setDaemon(true);
        worker.start();
    }

    /** Drops what is being recorded. */
    public static synchronized void cancel() {
        session++;
        if ("listening".equals(status)) closeLine();
        heard = "";
        status = "idle";
    }

    /** idle, listening, working, heard or error. */
    public static String status() {
        return status;
    }

    /** What was heard, once: the status goes back to idle. */
    public static synchronized String take() {
        String text = heard;
        heard = "";
        if ("heard".equals(status) || "error".equals(status)) status = "idle";
        return text;
    }

    /** Why the last try failed. */
    public static String why() {
        return why;
    }

    /** How loud the microphone is now, 0 to 1, for a small meter. */
    public static double level() {
        return "listening".equals(status) ? level : 0;
    }

    private static String fail(String reason) {
        why = reason;
        status = "error";
        Log.warn("voice", reason);
        return reason;
    }

    private static void closeLine() {
        TargetDataLine open = line;
        line = null;
        if (open != null) {
            open.stop();
            open.close();
        }
        Thread r = reader;
        if (r != null) {
            try {
                r.join(300);
            } catch (InterruptedException exc) {
                Thread.currentThread().interrupt();
            }
        }
        level = 0;
    }

    static double loudness(byte[] buffer, int n) {
        double sum = 0;
        int samples = n / 2;
        for (int i = 0; i + 1 < n; i += 2) {
            int sample = (short) ((buffer[i] & 0xFF) | (buffer[i + 1] << 8));
            sum += (double) sample * sample;
        }
        if (samples == 0) return 0;
        double rms = Math.sqrt(sum / samples) / 32768.0;
        return Math.min(1.0, rms * 6);
    }

    /** The microphone in use: "" for Windows' default. */
    public static String microphone() {
        return microphone;
    }

    static boolean allZero(byte[] clip) {
        for (byte b : clip) if (b != 0) return false;
        return true;
    }

    /** The real microphones (not the default-device stand-in), a built-in array first; the one after the current. */
    static String nextMicrophone() {
        List<String> names = new java.util.ArrayList<>();
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
        for (javax.sound.sampled.Mixer.Info m : AudioSystem.getMixerInfo()) {
            String name = m.getName();
            if (name.startsWith("Primary Sound Capture") || !AudioSystem.getMixer(m).isLineSupported(info)) continue;
            if (name.toLowerCase().contains("array")) names.add(0, name); else names.add(name);
        }
        int at = names.indexOf(microphone);
        return at + 1 < names.size() ? names.get(at + 1) : null;
    }

    /** The loudness of the loudest tenth of a second. */
    static double loudest(byte[] clip) {
        int step = BYTES_PER_SECOND / 10;
        double most = 0;
        for (int at = 0; at + step <= clip.length; at += step) {
            most = Math.max(most, loudness(java.util.Arrays.copyOfRange(clip, at, at + step), step));
        }
        return most;
    }

    private static void keep(byte[] clip) {
        java.io.File dir = keepClipIn;
        if (dir == null) return;
        try {
            dir.mkdirs();
            java.nio.file.Files.write(new java.io.File(dir, "voice_last.wav").toPath(), wav(clip));
        } catch (Exception exc) {
            Log.warn("voice", "could not keep the clip: " + exc.getMessage());
        }
    }

    private static void writeDown(byte[] clip, double seconds, int mine) {
        double began = System.nanoTime() / 1e9;
        keep(clip);
        try {
            byte[] wav = wav(clip);
            boolean model = speechUrl.isEmpty();
            String raw = model ? byModel(wav) : byTranscription(wav);
            String text = model ? afterHeard(raw) : clean(raw);
            if (!text.isEmpty() && text.length() > seconds * MOST_CHARACTERS_PER_SECOND + CHARACTERS_SLACK) {
                Log.warn("voice", String.format("%d characters from %.1f s cannot be what was said: dropped", text.length(), seconds));
                text = "";
            } else if (model && text.isEmpty() && !raw.strip().toUpperCase().startsWith(HEARD)) {
                Log.warn("voice", "the model did not write down speech (" + raw.strip().length() + " characters of something else): dropped");
            }
            double took = System.nanoTime() / 1e9 - began;
            Log.info("voice", String.format("%.1f s of speech (loudest %.2f) written down in %.2f s (%d characters)",
                seconds, loudest(clip), took, text.length()));
            if (mine != session) return;   // cancelled meanwhile (chat closed, death, another save): never sent
            if (text.isEmpty()) {
                why = "nothing heard";
                status = "error";
                return;
            }
            heard = text;
            status = "heard";
        } catch (Exception exc) {
            if (mine != session) return;
            fail("could not write down what you said: " + exc.getMessage());
        }
    }

    /** The brain's model hears the clip (OpenRouter and other chat endpoints that take audio). */
    static String byModel(byte[] wav) throws Exception {
        Map<String, Object> audio = Py.dict("type", "input_audio",
            "input_audio", Py.dict("data", Base64.getEncoder().encodeToString(wav), "format", "wav"));
        Map<String, Object> prompt = Py.dict("type", "text", "text", WRITE_DOWN);
        Llm.OpenAICompatible client = listener;
        if (client == null) {
            client = Llm.client(baseUrl, model, key, 30, 400, 0, reasoning, false);
            listener = client;
        }
        try {
            return client.ask(() -> List.of(Py.dict("role", "user", "content", List.of(prompt, audio))), 30.0, true, null).text();
        } catch (Llm.LLMError exc) {
            String m = String.valueOf(exc.getMessage());
            if (!m.startsWith("HTTP 400") && !m.startsWith("HTTP 404") && !m.startsWith("HTTP 422")) throw exc;
            Log.warn("voice", model + " did not take the recording: " + m);
            throw new IllegalStateException("this model cannot listen; set a speech endpoint in the options");
        }
    }

    /** Same scheme, host and port: the only case in which one key serves both addresses. */
    static boolean sameServer(String a, String b) {
        try {
            URI x = URI.create(a.trim()), y = URI.create(b.trim());
            if (x.getScheme() == null || x.getHost() == null || y.getScheme() == null || y.getHost() == null) return false;
            return x.getScheme().equalsIgnoreCase(y.getScheme()) && x.getHost().equalsIgnoreCase(y.getHost()) && port(x) == port(y);
        } catch (RuntimeException exc) {
            return false;
        }
    }

    private static int port(URI u) {
        return u.getPort() >= 0 ? u.getPort() : "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80;
    }

    /** An OpenAI-style /audio/transcriptions endpoint (OpenAI, Groq, a local Whisper server). */
    static String byTranscription(byte[] wav) throws Exception {
        String url = trimSlash(speechUrl);
        if (!url.endsWith("/audio/transcriptions")) url += "/audio/transcriptions";
        String boundary = "llmnpc" + Long.toHexString(System.nanoTime());
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String name = speechModel.isEmpty() ? "whisper-1" : speechModel;
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n" + name + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"response_format\"\r\n\r\njson\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(wav);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        // The main key is sent on only to the same server: another service gets the speech key or none.
        String useKey = speechKey.isEmpty() ? (sameServer(speechUrl, baseUrl) ? key : "") : speechKey;
        if (!useKey.isEmpty()) request.header("Authorization", "Bearer " + useKey);
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 400) throw new IllegalStateException("HTTP " + response.statusCode() + " " + Py.cut(response.body(), 300));
        Map<String, Object> reply = Py.map(Py.loads(response.body()));
        Object text = reply == null ? null : reply.get("text");
        return text == null ? "" : text.toString();
    }

    /** The words after HEARD: in a model's reply; "" when the reply is anything else. */
    static String afterHeard(String reply) {
        String t = reply == null ? "" : reply.strip();
        if (!t.toUpperCase().startsWith(HEARD)) return "";
        String rest = t.substring(HEARD.length());
        int end = rest.indexOf(10);      // the first line only
        return clean(end >= 0 ? rest.substring(0, end) : rest);
    }

    static String clean(String text) {
        String t = text == null ? "" : text.strip();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) t = t.substring(1, t.length() - 1).strip();
        // "[silence]", "(no speech)" and the like mean nothing was said.
        if (t.matches("^[\\[(].*[\\])]$") && t.length() < 40) return "";
        return t.replaceAll("\\s+", " ");
    }

    static String trimSlash(String url) {
        String u = url.strip();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    static byte[] wav(byte[] pcmData) {
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcmData.length)
            .put("WAVE".getBytes(StandardCharsets.US_ASCII))
            .put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
            .putInt(16000).putInt(BYTES_PER_SECOND).putShort((short) 2).putShort((short) 16)
            .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcmData.length);
        byte[] out = new byte[44 + pcmData.length];
        System.arraycopy(header.array(), 0, out, 0, 44);
        System.arraycopy(pcmData, 0, out, 44, pcmData.length);
        return out;
    }
}
