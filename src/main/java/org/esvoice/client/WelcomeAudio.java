package org.esvoice.client;

import com.mojang.logging.LogUtils;
import de.maxhenkel.voicechat.VoicechatClient;
import de.maxhenkel.voicechat.voice.client.SoundManager;
import de.maxhenkel.voicechat.voice.client.microphone.Microphone;
import de.maxhenkel.voicechat.voice.client.microphone.MicrophoneManager;
import net.minecraft.Util;
import javax.sound.sampled.*;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET;

/** Local audio only. All OpenAL calls and capture handles belong to one worker. */
final class WelcomeAudio {
    enum Mode { SAMPLE, STEREO, MIC }
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "EsVoice setup audio");
        thread.setDaemon(true);
        return thread;
    });
    private volatile Session current;
    volatile String error = "";
    volatile boolean monitor;

    private static final class Session {
        final Mode mode;
        volatile int channel;
        volatile double level = -60, peak = -60;
        Session(Mode mode) { this.mode = mode; }
    }

    boolean active(Mode mode) { Session s = current; return s != null && s.mode == mode; }
    int channel() { Session s = current; return s == null ? -1 : s.channel; }
    double level() { Session s = current; return s == null ? -60 : s.level; }
    double peak() { Session s = current; return s == null ? -60 : s.peak; }
    synchronized void stop() { current = null; }
    synchronized void toggle(Mode mode) {
        boolean running = active(mode);
        stop();
        error = "";
        if (running) return;
        Session session = new Session(mode);
        current = session;
        WORKER.execute(() -> run(session));
    }

    private void run(Session s) {
        if (current != s) return;
        try {
            if (s.mode == Mode.MIC) capture(s);
            else playback(s);
        } catch (Exception e) {
            synchronized (this) {
                if (current == s) error = "无法打开音频：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            LogUtils.getLogger().warn("EsVoice setup audio failed", e);
        } finally {
            synchronized (this) { if (current == s) current = null; }
        }
    }

    private static final class Output implements AutoCloseable {
        final SoundManager manager;
        final int source;
        Output() throws Exception {
            manager = SoundManager.create();
            if (!manager.openContext()) {
                manager.close();
                throw new IllegalStateException("无法打开播放设备");
            }
            source = alGenSources();
            alSourcei(source, AL_SOURCE_RELATIVE, AL_TRUE);
            alSourcef(source, AL_ROLLOFF_FACTOR, 0);
            alSourcef(source, AL_MAX_GAIN, manager.getMaxGain());
        }
        void volume() {
            alSourcef(source, AL_GAIN, VoicechatClient.CLIENT_CONFIG.voiceChatVolume.get().floatValue());
        }
        void reap() {
            while (alGetSourcei(source, AL_BUFFERS_PROCESSED) > 0) alDeleteBuffers(alSourceUnqueueBuffers(source));
        }
        void queue(short[] pcm, int format, int rate) {
            int buffer = alGenBuffers();
            alBufferData(buffer, format, pcm, rate);
            alSourceQueueBuffers(source, buffer);
            if (alGetSourcei(source, AL_SOURCE_STATE) != AL_PLAYING) alSourcePlay(source);
        }
        public void close() {
            alSourceStop(source);
            reap();
            alDeleteSources(source);
            manager.closeContext();
            manager.close();
        }
    }

    private void playback(Session s) throws Exception {
        String path = s.mode == Mode.STEREO ? "/assets/esvoice/welcome/stereo.wav" : "/assets/voicechat/raw_sounds/test.wav";
        // Forge exposes each mod's assets through the resource manager, including the voice-chat sample.
        String[] id = path.substring("/assets/".length()).split("/", 2);
        try (InputStream stream = net.minecraft.client.Minecraft.getInstance().getResourceManager()
                .open(new net.minecraft.resources.ResourceLocation(id[0], id[1]));
             AudioInputStream wav = AudioSystem.getAudioInputStream(new BufferedInputStream(stream))) {
            int channels = wav.getFormat().getChannels();
            int rate = (int) wav.getFormat().getSampleRate();
            AudioFormat format = new AudioFormat(rate, 16, channels, true, false);
            try (AudioInputStream decoded = AudioSystem.getAudioInputStream(format, wav);
                 Output out = new Output()) {
                var data = ByteBuffer.wrap(decoded.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                short[] pcm = new short[data.remaining()];
                data.get(pcm);
                if (current != s) return;
                out.volume();
                out.queue(pcm, channels == 2 ? AL_FORMAT_STEREO16 : AL_FORMAT_MONO16, rate);
                while (current == s && alGetSourcei(out.source, AL_SOURCE_STATE) == AL_PLAYING) {
                    out.volume();
                    s.channel = alGetSourcei(out.source, AL_SAMPLE_OFFSET) < pcm.length / (2 * channels) ? 0 : 1;
                    Thread.sleep(10);
                }
            }
        }
    }

    private void capture(Session s) throws Exception {
        Microphone mic = MicrophoneManager.createMicrophone();
        Output echo = null;
        try {
            mic.start();
            long peakUntil = 0;
            while (current == s) {
                if (!monitor && echo != null) { echo.close(); echo = null; }
                if (mic.available() < 960) { Thread.sleep(5); continue; }
                short[] samples = mic.read();
                double gain = Math.pow(10, VoicechatClient.CLIENT_CONFIG.microphoneGain.get() / 20.0);
                double squares = 0;
                for (int i = 0; i < samples.length; i++) {
                    samples[i] = (short)Math.max(-32768, Math.min(32767, Math.round(samples[i] * gain)));
                    squares += (double)samples[i] * samples[i];
                }
                s.level = Math.max(-60, 10 * Math.log10(Math.max(1, squares / samples.length) / (32768D * 32768)));
                if (s.level >= s.peak || Util.getMillis() > peakUntil) {
                    s.peak = s.level;
                    peakUntil = Util.getMillis() + 400;
                }
                if (monitor) {
                    if (echo == null) echo = new Output();
                    echo.reap();
                    echo.volume();
                    if (alGetSourcei(echo.source, AL_BUFFERS_QUEUED) < 6) echo.queue(samples, AL_FORMAT_MONO16, 48000);
                }
            }
        } finally {
            if (echo != null) echo.close();
            try { mic.stop(); } finally { mic.close(); }
        }
    }
}
