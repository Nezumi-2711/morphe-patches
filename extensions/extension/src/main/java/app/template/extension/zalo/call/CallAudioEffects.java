package app.template.extension.zalo.call;

import android.media.audiofx.AudioEffect;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;

/** Stands in for {@link AudioEffect#queryEffects()} in Zalo's WebRTC audio code. */
public final class CallAudioEffects {
    private static final String TAG = "CallAudioEffects";

    private CallAudioEffects() { }

    /**
     * Android returns null when its audio service cannot list effects; WebRTC iterates the result
     * unchecked, and the exception makes the native call library abort the process.
     */
    public static AudioEffect.Descriptor[] query() {
        Throwable failure = null;
        try {
            AudioEffect.Descriptor[] effects = AudioEffect.queryEffects();
            if (effects != null) return effects;
        } catch (Throwable thrown) {
            failure = thrown;
        }
        NezumiLog.swallowedOnce(Patch.FIX_CALL_CRASH, TAG, "Android could not list its audio effects", failure);
        return new AudioEffect.Descriptor[0];
    }
}
