package app.template.patches.zalo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val IN_CALL_ACTIVITY = "Lzm/voip/ui/incall/ZmInCallActivity;"
private const val GROUP_CALL_ACTIVITY = "Lzm/voip/ui/incall/GroupCallActivity;"

// Runnable that sets the name on all three 1-1 name views (26.12.01).
private const val CALL_NAME_UPDATE = "Lmwn;"

// u8t.g(Context, int) and jfo.Y(int) cut the name at the int and append "...".
private const val INCOMING_NAME = "Lu8t;->g(Landroid/content/Context;I)Ljava/lang/String;"
private const val UPDATED_NAME = "Ljfo;->Y(I)Ljava/lang/String;"
private const val ZALO_NAME_LIMIT = 20

private const val ADD_VIEW = "Landroid/view/ViewGroup;->addView(Landroid/view/View;)V"
private const val MARQUEE_VIEW = "Lzm/voip/widgets/MarqueeTextView;"
private const val ROBOTO_VIEW = "Lcom/zing/zalo/ui/widget/RobotoTextView;"

private class NameView(val activity: String, val field: String, val type: String)

// call_remoteName, call_vidRemoteName (incoming), the OA name in call_vidInfoLayout, and the group name.
private val NAME_VIEWS = listOf(
    NameView(IN_CALL_ACTIVITY, "T1", MARQUEE_VIEW),
    NameView(IN_CALL_ACTIVITY, "Q2", MARQUEE_VIEW),
    NameView(IN_CALL_ACTIVITY, "w1", MARQUEE_VIEW),
    NameView(GROUP_CALL_ACTIVITY, "b2", ROBOTO_VIEW),
)

private fun MutableMethod.isNameBranchTarget(index: Int) = implementation!!.instructions.any { instruction ->
    when (instruction) {
        is BuilderOffsetInstruction -> instruction.target.location.index == index
        is BuilderSwitchPayload -> instruction.switchElements.any { it.target.location.index == index }
        else -> false
    }
}

/**
 * Raises the limit of the one `[call](…, 20)` in [owner] so no name reaches it. The number is loaded
 * right before the call; unless the result overwrites that register, 20 is put back afterwards.
 */
private fun liftNameLimit(owner: Iterable<MutableMethod>, call: String): MutableMethod {
    val sites = owner.flatMap { method ->
        val code = method.implementation?.instructions?.toList().orEmpty()
        code.indices.filter { index ->
            val invoke = code[index]
            if (index == 0 || invoke !is FiveRegisterInstruction ||
                (invoke as? ReferenceInstruction)?.reference.toString() != call
            ) {
                return@filter false
            }
            val limit = code[index - 1]
            val argument = listOf(invoke.registerC, invoke.registerD, invoke.registerE)[invoke.registerCount - 1]
            limit is NarrowLiteralInstruction && limit.narrowLiteral == ZALO_NAME_LIMIT &&
                (limit as OneRegisterInstruction).registerA == argument
        }.map { method to it }
    }
    check(sites.size == 1) { "Full call names: expected one $call with $ZALO_NAME_LIMIT, found ${sites.size}" }
    val (method, index) = sites.single()
    check(!method.isNameBranchTarget(index)) { "Full call names: ${method.name} jumps past the name limit" }

    val code = method.implementation!!.instructions.toList()
    val register = (code[index - 1] as OneRegisterInstruction).registerA
    val result = code[index + 1]
    check(result.opcode == Opcode.MOVE_RESULT_OBJECT) { "Full call names: ${method.name} drops the name" }
    // Restore first: it is below the replaced instruction, so its index does not move the other one.
    if ((result as OneRegisterInstruction).registerA != register) {
        method.addInstructions(index + 2, "const/16 v$register, $ZALO_NAME_LIMIT")
    }
    method.replaceInstruction(index - 1, "const/high16 v$register, 0x7fff0000")
    return method
}

/** Calls the wrap helper right after [view] is added to its parent, once Zalo has finished setting it up. */
private fun wrapNameView(owner: Iterable<MutableMethod>, view: NameView): MutableMethod {
    val sites = owner.flatMap { method ->
        val code = method.implementation?.instructions?.toList().orEmpty()
        code.indices.filter { index ->
            val add = code[index]
            if (index == 0 || add.opcode != Opcode.INVOKE_VIRTUAL ||
                (add as ReferenceInstruction).reference.toString() != ADD_VIEW
            ) {
                return@filter false
            }
            val load = code[index - 1]
            val field = (load as? ReferenceInstruction)?.reference as? FieldReference
            load.opcode == Opcode.IGET_OBJECT && field != null && field.definingClass == view.activity &&
                field.name == view.field && field.type == view.type &&
                (load as TwoRegisterInstruction).registerA == (add as FiveRegisterInstruction).registerD
        }.map { method to it }
    }
    check(sites.size == 1) { "Full call names: expected one addView of ${view.field}, found ${sites.size}" }
    val (method, index) = sites.single()
    val register = (method.implementation!!.instructions.toList()[index] as FiveRegisterInstruction).registerD
    method.addInstructions(
        index + 1,
        "invoke-static/range {v$register .. v$register}, $CALL_NAMES->wrap(Landroid/widget/TextView;)V",
    )
    return method
}

@Suppress("unused")
val showFullNamesOnCallScreenPatch = patch(
    name = "Show full names on call screen",
    description = "Shows the whole name on 1-1 and group call screens, on up to three lines, instead of cutting or scrolling it.",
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
        registerApplied(PatchId.SHOW_FULL_NAMES_ON_CALL_SCREEN)
        val inCall = mutableClassDefBy(IN_CALL_ACTIVITY).methods
        val hooked = listOf(
            liftNameLimit(inCall, INCOMING_NAME),
            liftNameLimit(mutableClassDefBy(CALL_NAME_UPDATE).methods, UPDATED_NAME),
        ) + NAME_VIEWS.map { wrapNameView(mutableClassDefBy(it.activity).methods, it) }
        registerHooks(PatchId.SHOW_FULL_NAMES_ON_CALL_SCREEN, *hooked.distinct().toTypedArray())
    }
}
