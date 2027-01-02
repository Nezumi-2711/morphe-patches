package app.template.patches.zalo

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

// The places where both call screens add their minimise button. Call recording and Conversation notes each
// put a call right after that addView, in either order, so the lookups tolerate the other one's.

private const val GROUP_CALL = "Lzm/voip/ui/incall/GroupCallActivity;"

// ZmInCallActivity.k0() (j0() in 26.11.01): builds the top-left minimise button (id call_minimizeBtn, chevron icon)
// and adds it to the root FrameLayout.
internal object InCallMinimizeButtonFingerprint : Fingerprint(
    definingClass = "Lzm/voip/ui/incall/ZmInCallActivity;",
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET, name = "call_minimizeBtn"),
        fieldAccess(opcode = Opcode.SGET, name = "zds_ic_chevron_left_line_24"),
    ),
)

// GroupCallActivity.onCreate builds the minimise chevron R1 (call_minimizeBtn, chevron icon) and adds it to the root.
internal object GroupCallMinimizeButtonFingerprint : Fingerprint(
    definingClass = GROUP_CALL,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET, name = "call_minimizeBtn"),
        fieldAccess(opcode = Opcode.SGET, name = "zds_ic_chevron_left_line_24"),
    ),
)

private fun MutableMethod.isAddView(index: Int): Boolean {
    val reference = (implementation!!.instructions.toList()[index] as? ReferenceInstruction)?.reference
    return reference is MethodReference && reference.name == "addView" &&
        reference.parameterTypes.map { it.toString() } == listOf("Landroid/view/View;")
}

/** The view register of the `addView` at [index], after checking that code can be put right behind it. */
private fun MutableMethod.minimizeRegister(index: Int): Int {
    val add = implementation!!.instructions.toList()[index] as FiveRegisterInstruction
    check(add.registerCount == 2 && add.registerD < 16) { "$name: unexpected minimise addView" }
    val jumpedTo = implementation!!.instructions.any { instruction ->
        when (instruction) {
            is BuilderOffsetInstruction -> instruction.target.location.index == index + 1
            is BuilderSwitchPayload -> instruction.switchElements.any { it.target.location.index == index + 1 }
            else -> false
        }
    }
    check(!jumpedTo) { "$name: the code after the minimise addView is a branch target" }
    return add.registerD
}

/** Index and view register of `this.F.addView(<minimise button>)`, the last thing k0() does. */
internal fun inCallMinimizeAddView(method: MutableMethod): Pair<Int, Int> {
    val code = method.implementation!!.instructions.toList()
    val index = code.indices.filter { method.isAddView(it) }.let { adds ->
        check(adds.size == 1) { "expected one addView in ${method.name}, found ${adds.size}" }
        adds.single()
    }
    // Only another patch's static hook may stand between it and the return.
    val rest = code.drop(index + 1)
    check(rest.last().opcode == Opcode.RETURN_VOID && rest.dropLast(1).all { it.opcode == Opcode.INVOKE_STATIC }) {
        "${method.name}: the minimise addView is no longer last"
    }
    return index to method.minimizeRegister(index)
}

/**
 * Index and view register of `y1.addView(R1)` in GroupCallActivity.onCreate. Found by its registers in the
 * current instructions, so the AMOLED patch's edit of this method does not shift it.
 */
internal fun groupMinimizeAddView(method: MutableMethod): Pair<Int, Int> {
    val code = method.implementation!!.instructions.toList()
    val adds = code.indices.filter { index ->
        val load = code[index]
        val field = (load as? ReferenceInstruction)?.reference as? FieldReference
        load.opcode == Opcode.IGET_OBJECT && field != null && field.definingClass == GROUP_CALL && field.name == "R1" &&
            index + 1 < code.size && method.isAddView(index + 1) &&
            (code[index + 1] as FiveRegisterInstruction).registerD == (load as OneRegisterInstruction).registerA
    }
    check(adds.size == 1) { "expected one addView of the group call chevron, found ${adds.size}" }
    val index = adds.single() + 1
    check(code[index + 1].opcode != Opcode.RETURN_VOID)
    return index to method.minimizeRegister(index)
}
