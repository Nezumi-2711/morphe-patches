package app.template.extension.zalo.call;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.shared.ZaloEnv;

/**
 * Process-wide group call recorder (audio only).
 *
 * <p>Zalo's native recorder (PeerJNI.zrtc_peer_start_record_audio) only exists for 1-1 calls, and the
 * group handle must never be passed to it (it is a GroupCallPeer, not a zrtc Peer: memory corruption).
 * Instead the patch makes WebRTC use its Java audio path during group calls ({@link #forceJavaAudio})
 * and taps the two Java buffers: the playout buffer (remote voices, mixed) and the mic buffer (own
 * voice). A writer thread mixes them with {@link GroupAudioMixer} into a WAV in the cache, which then
 * goes through the same {@link RecordingSaver} pipeline as 1-1 recordings (folder, codec, progress popup).
 *
 * <p>The audio taps run on WebRTC's audio threads every 10 ms: while nothing records they return after
 * one volatile read; while recording they only copy the buffer into a lock-free queue. They never throw
 * or block.
 *
 * <p>Every path here checks the group flag first and never touches the 1-1 helpers of
 * {@link CallRecorder} (dx2 peer handle, ums call model): during a group call those still hold the last
 * 1-1 call.
 */
public final class GroupCallRecorder {
    private GroupCallRecorder() { }

    private static final String TAG = "GroupCallRecorder";
    private static final long MIN_DURATION_MS = 2000;

    // Obfuscated Zalo 26.11.01 names, kept in one place (checked by CallRecordingPatch at patch time).
    private static final String GROUP_FLAG_CLASS = "ens";   // static boolean B: the current call is a group call
    private static final String GROUP_FLAG = "B";
    private static final String GROUP_CALLBACK_HOLDER = "bfv"; // static final cfv a
    private static final String GROUP_CALLBACK_FIELD = "a";
    private static final String GROUP_MODEL = "a";           // cfv.a() -> cvb (synchronized)
    private static final String GROUP_MODEL_STATE = "H";     // int, 5 = connected
    private static final String GROUP_MODEL_NAME = "j";      // String group name
    private static final String GROUP_MODEL_OUTGOING = "J";  // boolean
    private static final String GROUP_PEER_HOLDER = "dvb";   // static a() -> dvb, b() -> in call
    private static final String GROUP_INFO_HOLDER = "dos";   // static final fos a
    private static final String GROUP_INFO_NAME = "h";       // fos.h String group name
    private static final int STATE_CONNECTED = 5;

    /** Default when no initPlayout was seen yet; what Zalo used in every observed group call. */
    private static final int DEFAULT_RATE = 48000;
    /** Queued chunks (10 ms each) before new ones are dropped: the writer thread is stuck. */
    private static final int MAX_PENDING_CHUNKS = 500;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // Format of the WebRTC Java audio buffers, from the init hooks (also while not recording).
    private static volatile int playoutRate = DEFAULT_RATE;
    private static volatile int playoutChannels = 1;
    private static volatile int recordRate = DEFAULT_RATE;
    private static volatile int recordChannels = 1;

    /** The running recording, or null. The only field the audio taps read. */
    private static volatile Session session;
    /** The current group call already had its one auto-start chance (or was recorded by hand). */
    private static boolean autoHandled;
    private static int autoAttempts;
    private static final long AUTO_START_DELAY_MS = 300;
    private static final long AUTO_RETRY_MS = 500;
    private static final int AUTO_MAX_ATTEMPTS = 10;
    private static final Runnable AUTO_START = GroupCallRecorder::maybeAutoStart;

    private static volatile Field groupFlagField;

    // ---- Java audio switch (WebRtcAudioManager / WebRtcAudioUtils hooks) ----

    /**
     * Hook in WebRtcAudioManager.isLowLatencyOutputSupported() and
     * WebRtcAudioUtils.deviceIsBlacklistedForOpenSLESUsage(), with the group flag read by the hook.
     * True makes WebRTC build its audio module on the Java AudioTrack/AudioRecord path, which the
     * recorder can tap. Only for group calls; 1-1 calls keep OpenSL ES and the native recorder.
     * Skipped when call recording is fully off (no button and no group auto-record).
     */
    public static boolean forceJavaAudio(boolean groupCall) {
        if (!groupCall) return false;
        try {
            Context context = ZaloEnv.appContext(Patch.CALL_RECORDING);
            if (context == null) return true;
            return NezumiPrefs.bool(context, NezumiPrefs.CALL_RECORDING, true) || autoRecordsGroups(context);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "java audio check failed, forcing it", failure);
            return true;
        }
    }

    // ---- audio taps (WebRTC audio threads) ----

    /** WebRtcAudioTrack.initPlayout(sampleRate, channels). */
    public static void onPlayoutInit(int sampleRate, int channels) {
        if (sampleRate >= 8000) playoutRate = sampleRate;
        if (channels >= 1) playoutChannels = channels;
        if (session != null) {
            NezumiLog.i(Patch.CALL_RECORDING, TAG, "playout re-init " + sampleRate + "Hz " + channels + "ch");
        }
    }

    /** WebRtcAudioRecord.initRecording(sampleRate, channels, source). */
    public static void onRecordInit(int sampleRate, int channels) {
        if (sampleRate >= 8000) recordRate = sampleRate;
        if (channels >= 1) recordChannels = channels;
        if (session != null) {
            NezumiLog.i(Patch.CALL_RECORDING, TAG, "mic re-init " + sampleRate + "Hz " + channels + "ch");
        }
    }

    /** WebRtcAudioTrack.stopPlayout(): the audio module is torn down (also between re-inits). */
    public static void onPlayoutStop() {
        Session current = session;
        if (current != null) current.offerMarker(Chunk.PLAYOUT_STOP);
    }

    /** WebRtcAudioRecord.stopRecording(): drop queued mic audio so a re-init does not mix stale audio. */
    public static void onRecordStop() {
        Session current = session;
        if (current != null) current.offerMarker(Chunk.MIC_STOP);
    }

    /** AudioTrackThread.run, right after nativeGetPlayoutData filled {@code buffer} with {@code bytes}. */
    public static void onPlayout(ByteBuffer buffer, int bytes) {
        Session current = session;
        if (current == null) return;
        current.offer(Chunk.PLAYOUT, buffer, bytes, playoutRate, playoutChannels);
    }

    /** AudioRecordThread.run, right before nativeDataIsRecorded gets the {@code bytes} read into {@code buffer}. */
    public static void onRecorded(ByteBuffer buffer, int bytes) {
        Session current = session;
        if (current == null) return;
        current.offer(Chunk.MIC, buffer, bytes, recordRate, recordChannels);
    }

    // ---- group call lifecycle (cfv hooks) ----

    /** cfv.onCallConfirmed / onCallJoinMeetingSuccess: the group call is (about to be) connected. */
    public static void onGroupConnected() {
        try {
            trackCallScreen();
            synchronized (GroupCallRecorder.class) {
                autoAttempts = 0;
            }
            MAIN.removeCallbacks(AUTO_START);
            MAIN.postDelayed(AUTO_START, AUTO_START_DELAY_MS);
        } catch (Throwable failure) {
            NezumiLog.e(Patch.CALL_RECORDING, TAG, "connected hook failed", failure);
        }
    }

    /** cfv.onCallEnd: stop and save. */
    public static void onGroupCallEnd() {
        try {
            stop();
            resetAuto();
            RecordingProgressUi.onCallEnded();
        } catch (Throwable failure) {
            NezumiLog.e(Patch.CALL_RECORDING, TAG, "end hook failed", failure);
        }
    }

    /** Safety net from CallService.onDestroy (through {@link CallRecorder#onCallEnded()}). */
    static void onCallEnded() {
        stop();
        resetAuto();
    }

    private static synchronized void resetAuto() {
        autoHandled = false;
        autoAttempts = 0;
        MAIN.removeCallbacks(AUTO_START);
    }

    private static void trackCallScreen() {
        try {
            Context context = ZaloEnv.appContext(Patch.CALL_RECORDING);
            CallScreen.ensureRegistered(context);
            RecordingProgressUi.ensureStarted(context);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "call screen tracking unavailable", failure);
        }
    }

    private static boolean autoRecordsGroups(Context context) {
        return NezumiPrefs.bool(context, NezumiPrefs.CALL_RECORDING_AUTO, false)
            && NezumiPrefs.bool(context, NezumiPrefs.CALL_RECORDING_AUTO_GROUP, false);
    }

    /** Auto-record: start once per group call, once it is connected, if "Group calls" is on. */
    private static void maybeAutoStart() {
        try {
            synchronized (GroupCallRecorder.class) {
                if (autoHandled || session != null) return;
            }
            Context context = ZaloEnv.appContext(Patch.CALL_RECORDING);
            if (context == null || !autoRecordsGroups(context)) return;
            if (!isGroupFlag()) return;
            if (!connected()) {
                boolean retry;
                synchronized (GroupCallRecorder.class) {
                    retry = ++autoAttempts < AUTO_MAX_ATTEMPTS;
                }
                if (retry) MAIN.postDelayed(AUTO_START, AUTO_RETRY_MS);
                else NezumiLog.w(Patch.CALL_RECORDING, TAG, "group call not connected, auto-record skipped");
                return;
            }
            synchronized (GroupCallRecorder.class) {
                if (autoHandled || session != null) return;
                autoHandled = true;
            }
            NezumiLog.i(Patch.CALL_RECORDING, TAG, "auto-record start");
            start(context);
        } catch (Throwable failure) {
            NezumiLog.e(Patch.CALL_RECORDING, TAG, "auto-record failed", failure);
        }
    }

    // ---- state for the in-call button ----

    public static boolean isRecording() {
        return session != null;
    }

    public static long elapsedMs() {
        Session current = session;
        return current == null ? 0 : System.currentTimeMillis() - current.startedAt;
    }

    /** Tap handler of the record button on GroupCallActivity. */
    static void toggle(Context context) {
        try {
            if (isRecording()) {
                stop();
            } else {
                start(context);
            }
        } catch (Throwable failure) {
            NezumiLog.e(Patch.CALL_RECORDING, TAG, "toggle failed", failure);
            CallRecorder.toast("Không thể ghi âm cuộc gọi");
        }
    }

    private static synchronized void start(Context context) {
        if (session != null) return;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        if (!isGroupFlag()) {
            CallRecorder.toast("Không có cuộc gọi nhóm");
            return;
        }
        if (!connected()) {
            CallRecorder.toast("Cuộc gọi chưa kết nối");
            return;
        }
        try {
            File dir = new File(app.getCacheDir(), "nezumi_call_rec");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cache dir");
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File file = new File(dir, "group_" + stamp + ".wav");
            for (int suffix = 2; file.exists(); suffix++) file = new File(dir, "group_" + stamp + "_" + suffix + ".wav");
            CallScreen.ensureRegistered(app);
            Session started = new Session(file, playoutRate, groupName(), groupOutgoing());
            started.begin();
            session = started;
            // A manual stop later in this call must not be undone by auto-record.
            autoHandled = true;
            NezumiLog.i(Patch.CALL_RECORDING, TAG, "start " + file + " at " + started.mixer.outRate() + "Hz");
        } catch (Throwable failure) {
            NezumiLog.e(Patch.CALL_RECORDING, TAG, "start failed", failure);
            CallRecorder.toast("Không thể bắt đầu ghi âm");
        }
    }

    private static void stop() {
        Session stopped;
        synchronized (GroupCallRecorder.class) {
            stopped = session;
            if (stopped == null) return;
            session = null;
        }
        long duration = System.currentTimeMillis() - stopped.startedAt;
        NezumiLog.i(Patch.CALL_RECORDING, TAG, "stop after " + duration + " ms");
        RecordingSaver.Job job = new RecordingSaver.Job();
        job.wav = stopped.file;
        job.peerName = stopped.name;
        job.group = true;
        job.outgoing = stopped.outgoing;
        job.when = System.currentTimeMillis();
        job.minDurationMs = MIN_DURATION_MS;
        Context context = ZaloEnv.appContext(Patch.CALL_RECORDING);
        RecordingProgressUi.ensureStarted(context);
        // Group recordings are not auto-sent (yet), so the popup does not announce a send step.
        RecordingProgress.Job progress = RecordingProgress.INSTANCE.begin(false, stopped.name, duration, false);
        progress.start(RecordingProgress.Step.FINISH_AUDIO);
        job.progress = progress;
        stopped.finish(job);
    }

    // ---- Zalo bridge (reflection) ----

    /** ens.B: Zalo's "current call is a group call" flag. */
    static boolean isGroupFlag() {
        try {
            Field field = groupFlagField;
            if (field == null) {
                field = Class.forName(GROUP_FLAG_CLASS).getField(GROUP_FLAG);
                groupFlagField = field;
            }
            return field.getBoolean(null);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "group flag unavailable", failure);
            return false;
        }
    }

    /** A group call is in progress: the group flag and the native group peer agree. */
    static boolean inGroupCall() {
        return isGroupFlag() && groupPeerInCall();
    }

    /** dvb.a().b(): GroupCallPeerJNI.group_call_peer_is_in_call on the current group handle (read only). */
    private static boolean groupPeerInCall() {
        try {
            Class<?> holder = Class.forName(GROUP_PEER_HOLDER);
            Object peer = holder.getMethod("a").invoke(null);
            return peer != null && Boolean.TRUE.equals(holder.getMethod("b").invoke(peer));
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "group in-call check failed", failure);
            return false;
        }
    }

    /** cfv.a(): the group call model (cvb), or null. */
    private static Object groupModel() {
        try {
            Object callback = Class.forName(GROUP_CALLBACK_HOLDER).getField(GROUP_CALLBACK_FIELD).get(null);
            return callback == null ? null : callback.getClass().getMethod(GROUP_MODEL).invoke(callback);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "group call model unavailable", failure);
            return null;
        }
    }

    /** cvb.H == 5 (connected), else the native group peer's in-call state. */
    private static boolean connected() {
        Object model = groupModel();
        if (model != null) {
            try {
                if (model.getClass().getField(GROUP_MODEL_STATE).getInt(model) == STATE_CONNECTED) return true;
            } catch (Throwable failure) {
                NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "group call state unavailable", failure);
            }
        }
        return groupPeerInCall();
    }

    private static boolean groupOutgoing() {
        try {
            Object model = groupModel();
            return model != null && model.getClass().getField(GROUP_MODEL_OUTGOING).getBoolean(model);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "group call direction unavailable", failure);
            return false;
        }
    }

    /** The group's name: cvb.j, else dos.a.h; empty when neither is known. */
    private static String groupName() {
        try {
            Object model = groupModel();
            if (model != null) {
                Object value = model.getClass().getField(GROUP_MODEL_NAME).get(model);
                if (value instanceof String && !((String) value).trim().isEmpty()) return (String) value;
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "group name unavailable, trying group info", failure);
        }
        try {
            Object info = Class.forName(GROUP_INFO_HOLDER).getField("a").get(null);
            Object value = info == null ? null : info.getClass().getField(GROUP_INFO_NAME).get(info);
            return value instanceof String ? (String) value : "";
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "group info name unavailable, recording unnamed", failure);
            return "";
        }
    }

    // ---- recording session ----

    /** One 10 ms buffer (or marker) handed from an audio thread to the writer thread. */
    private static final class Chunk {
        static final int PLAYOUT = 0;
        static final int MIC = 1;
        static final int PLAYOUT_STOP = 2;
        static final int MIC_STOP = 3;

        final int kind;
        final byte[] data;
        final int rate;
        final int channels;

        Chunk(int kind, byte[] data, int rate, int channels) {
            this.kind = kind;
            this.data = data;
            this.rate = rate;
            this.channels = channels;
        }
    }

    /**
     * One continuous recording. It outlives WebRTC's audio-module re-inits (2-3 per call): stop/init only
     * pause the buffers, the gap is joined, and a changed rate is converted to the rate chosen at start.
     */
    private static final class Session implements Runnable {
        final File file;
        final String name;
        final boolean outgoing;
        final long startedAt = System.currentTimeMillis();
        final GroupAudioMixer mixer;
        private final ConcurrentLinkedQueue<Chunk> queue = new ConcurrentLinkedQueue<>();
        private final AtomicInteger pending = new AtomicInteger();
        private final AtomicInteger dropped = new AtomicInteger();
        private volatile Thread writer;
        private volatile RecordingSaver.Job finishJob;

        Session(File file, int rate, String name, boolean outgoing) {
            this.file = file;
            this.name = name;
            this.outgoing = outgoing;
            this.mixer = new GroupAudioMixer(rate >= 8000 && rate <= 192000 ? rate : DEFAULT_RATE);
        }

        /** Creates the WAV (header patched at the end) and starts the writer. */
        void begin() throws IOException {
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(GroupAudioMixer.wavHeader(mixer.outRate(), 0));
            }
            Thread thread = new Thread(this, "NezumiGroupCallRec");
            writer = thread;
            thread.start();
        }

        /** Audio thread: copy and queue; never throws or blocks. */
        void offer(int kind, ByteBuffer buffer, int bytes, int rate, int channels) {
            try {
                if (buffer == null || bytes <= 0 || finishJob != null) return;
                if (pending.get() >= MAX_PENDING_CHUNKS) {
                    dropped.incrementAndGet();
                    return;
                }
                int length = Math.min(bytes, buffer.capacity());
                byte[] copy = new byte[length];
                // A duplicate, so the position WebRTC passes to AudioTrack.write stays untouched.
                ByteBuffer view = buffer.duplicate();
                view.clear();
                view.get(copy, 0, length);
                queue.offer(new Chunk(kind, copy, rate, channels));
                pending.incrementAndGet();
                Thread thread = writer;
                if (thread != null) LockSupport.unpark(thread);
            } catch (Throwable failure) {
                NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "audio tap failed", failure);
            }
        }

        void offerMarker(int kind) {
            try {
                if (finishJob != null) return;
                queue.offer(new Chunk(kind, null, 0, 0));
                pending.incrementAndGet();
            } catch (Throwable failure) {
                NezumiLog.swallowedOnce(Patch.CALL_RECORDING, TAG, "audio marker failed", failure);
            }
        }

        /** Stops taking audio; the writer drains the queue, closes the WAV and saves it with {@code job}. */
        void finish(RecordingSaver.Job job) {
            finishJob = job;
            Thread thread = writer;
            if (thread != null) LockSupport.unpark(thread);
        }

        @Override public void run() {
            long data = 0;
            long playoutChunks = 0;
            long micChunks = 0;
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file, true), 64 * 1024)) {
                while (true) {
                    Chunk chunk = queue.poll();
                    if (chunk == null) {
                        if (finishJob != null && queue.isEmpty()) break;
                        LockSupport.parkNanos(20_000_000L);
                        continue;
                    }
                    pending.decrementAndGet();
                    switch (chunk.kind) {
                        case Chunk.PLAYOUT: {
                            int length = mixer.mixPlayout(chunk.data, chunk.data.length, chunk.rate, chunk.channels);
                            out.write(mixer.output(), 0, length);
                            data += length;
                            playoutChunks++;
                            break;
                        }
                        case Chunk.MIC:
                            mixer.pushMic(chunk.data, chunk.data.length, chunk.rate, chunk.channels);
                            micChunks++;
                            break;
                        case Chunk.MIC_STOP:
                            mixer.clearMic();
                            break;
                        default:
                            break;
                    }
                }
            } catch (Throwable failure) {
                NezumiLog.e(Patch.CALL_RECORDING, TAG, "writing the group recording failed", failure);
            }
            NezumiLog.i(Patch.CALL_RECORDING, TAG, "wrote " + data + " bytes (" + playoutChunks + " playout, "
                + micChunks + " mic chunks, " + mixer.micDropped() + " mic samples and " + dropped.get()
                + " chunks dropped)");
            try (RandomAccessFile wav = new RandomAccessFile(file, "rw")) {
                wav.seek(0);
                wav.write(GroupAudioMixer.wavHeader(mixer.outRate(), data));
            } catch (Throwable failure) {
                NezumiLog.e(Patch.CALL_RECORDING, TAG, "finishing the WAV header failed", failure);
            }
            RecordingSaver.Job job = finishJob;
            try {
                if (data == 0) NezumiLog.w(Patch.CALL_RECORDING, TAG, "no group call audio arrived (Java audio not active?)");
                RecordingSaver.save(job);
            } catch (Throwable failure) {
                NezumiLog.e(Patch.CALL_RECORDING, TAG, "save failed", failure);
                job.progress.saveFailed(null);
                RecordingProgressUi.toastIfHidden("Lưu bản ghi thất bại");
            }
        }
    }
}
