package app.template.patches.zalo

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

// Config key that holds the per-send photo limit (server value, default 50). Zalo reads it as a const-string
// and passes it to a helper that returns the value, which is then clamped to 1..1000. 1000 is that same clamp,
// so the patch only replaces the value the helper returns. Every chat send path reads this one value. Posts to
// the feed use the separate LIMIT_MAX_PHOTO_POST_FEED key, so they are not changed here.
// The reader is one lambda method in a large shared packed-switch, so it is marked as touched, not as a hook:
// a breadcrumb there would also report unrelated lambdas that share the method.
private const val MAX_PHOTO_CHAT_SEND_KEY = "features@gallery.max_photo_chat_send"

private const val PHOTO_SEND_LIMIT = "0x3e8"

@Suppress("unused")
val increasePhotoSendLimitPatch = patch(
    name = "Increase photo send limit",
    description = "Raises the limit for sending photos in a chat from 50 to 1000 at a time. Sending very large batches may be throttled or flagged by Zalo.",
    default = true,
) {
    category("Chat")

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
        registerApplied(PatchId.INCREASE_PHOTO_SEND_LIMIT)

        // Find the single read of the config key, then the limit call that follows it, then its move-result.
        // Matching is done by the key string only, so obfuscated class and method names do not matter.
        val sites = mutableListOf<Triple<MutableMethod, Int, Int>>()
        classDefForEach { classDef ->
            if (classDef.isExtensionClass()) return@classDefForEach
            classDef.methods.forEach { original ->
                val instructions = original.implementation?.instructions?.toList() ?: return@forEach
                instructions.forEachIndexed { index, instruction ->
                    if (instruction.opcode != Opcode.CONST_STRING) return@forEachIndexed
                    val key = (instruction as? ReferenceInstruction)?.reference.toString()
                    if (key != MAX_PHOTO_CHAT_SEND_KEY) return@forEachIndexed

                    val call = instructions.getOrNull(index + 1)
                    val ref = (call as? ReferenceInstruction)?.reference as? MethodReference
                    check(
                        call?.opcode == Opcode.INVOKE_STATIC && ref != null &&
                            ref.parameterTypes == listOf("Ljava/lang/String;", "I") &&
                            ref.returnType == "I",
                    ) { "Increase photo send limit: unexpected call after the config key in $original" }

                    val moveResult = instructions.getOrNull(index + 2)
                    check(moveResult?.opcode == Opcode.MOVE_RESULT) {
                        "Increase photo send limit: expected move-result after the limit call in $original"
                    }

                    val mutable = mutableClassDefBy(classDef).methods.single {
                        it.name == original.name &&
                            it.parameterTypes == original.parameterTypes &&
                            it.returnType == original.returnType
                    }
                    sites.add(Triple(mutable, index + 2, (moveResult as OneRegisterInstruction).registerA))
                }
            }
        }

        check(sites.size == 1) { "Increase photo send limit: expected 1 site, found ${sites.size}" }

        // Replace only the move-result: the call still runs, and its result is overwritten with the fixed limit.
        sites.forEach { (method, moveResultIndex, register) ->
            method.replaceInstruction(moveResultIndex, "const/16 v$register, $PHOTO_SEND_LIMIT")
        }

        sites.forEach { (method, _, _) -> registerTouched(PatchId.INCREASE_PHOTO_SEND_LIMIT, method) }
    }
}
