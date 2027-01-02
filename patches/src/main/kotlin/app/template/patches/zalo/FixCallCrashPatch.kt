package app.template.patches.zalo

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

private const val WEBRTC_AUDIO_EFFECTS = "Lorg/webrtc/voiceengine/WebRtcAudioEffects;"
private const val DESCRIPTORS = "[Landroid/media/audiofx/AudioEffect${'$'}Descriptor;"
private const val QUERY_EFFECTS = "Landroid/media/audiofx/AudioEffect;->queryEffects()$DESCRIPTORS"

// queryEffects() returns null when Android's audio service cannot list effects. The constructor of
// WebRtcAudioEffects iterates it unchecked, and the NPE makes libzrtc abort as a 1-1 call starts.
// Evidence: WebRtcAudioEffects.<init> and the three is*ExcludedByUUID methods (26.12.01).
@Suppress("unused")
val fixCallCrashPatch = patch(
    name = "Fix call crash",
    description = "Keeps Zalo from crashing when a call starts on devices where Android cannot list its audio effects.",
    default = true,
) {
    category("Calls")

    compatibleWith(Compatibility(
        name = "Zalo",
        packageName = "com.zing.zalo",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0x0068FF,
        targets = listOf(AppTarget(version = "26.12.01")),
    ))

    dependsOn(nativeSignaturePatch)
    extendWith("extensions/extension.mpe")

    execute {
        registerApplied(PatchId.FIX_CALL_CRASH)
        val sites = mutableClassDefBy(WEBRTC_AUDIO_EFFECTS).methods.flatMap { method ->
            method.implementation?.instructions?.withIndex()?.filter { (_, instruction) ->
                instruction.opcode == Opcode.INVOKE_STATIC &&
                    (instruction as ReferenceInstruction).reference.toString() == QUERY_EFFECTS
            }?.map { method to it.index }.orEmpty()
        }
        check(sites.size == 4) { "Fix call crash: expected 4 queryEffects() calls, found ${sites.size}" }
        sites.forEach { (method, index) ->
            method.replaceInstruction(index, "invoke-static {}, $CALL_AUDIO_EFFECTS->query()$DESCRIPTORS")
        }
        registerHooks(PatchId.FIX_CALL_CRASH, *sites.map { it.first }.distinct().toTypedArray())
    }
}
