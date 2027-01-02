package app.template.patches.zalo

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val CHAT_ROW = "Lcom/zing/zalo/ui/chat/chatrow/ChatRow;"
private const val CHAT_ROW_FILE = "Lcom/zing/zalo/ui/chat/chatrow/ChatRowFile;"

/**
 * `ChatRow.c0(canvas, inBubble)` draws the time of a text message inside its bubble with the shared paint
 * `T6`, whose colour it sets just before. The extension gets the paint between the two, right before the
 * `drawText` (no branch targets it; `p0` is still the row there).
 */
private fun hookBubbleTime(row: List<MutableMethod>): MutableMethod {
    val method = row.one("c0", listOf(CANVAS, "Z"), "V")
    val instructions = method.instructionList()
    val draws = instructions.indices.filter { index ->
        val call = methodOf(instructions[index])
        if (index == 0 || call?.definingClass != CANVAS || call.name != "drawText") return@filter false
        val paint = (instructions[index] as FiveRegisterInstruction).registerG
        val load = instructions[index - 1]
        load.opcode == Opcode.SGET_OBJECT && (load as OneRegisterInstruction).registerA == paint &&
            fieldOf(load)?.let { it.definingClass == CHAT_ROW && it.name == "T6" } == true
    }
    check(draws.size == 1) { "ChatRow.c0: expected one drawText with T6, found ${draws.size}" }
    val index = draws.single()
    val paint = (instructions[index] as FiveRegisterInstruction).registerG
    method.addInstruction(index, "invoke-static {p0, v$paint}, $GLASS_BUBBLES->timePaint(Landroid/view/View;Landroid/graphics/Paint;)V")
    return method
}

/**
 * `ChatRowFile.O2()` returns the status line under a file's name, coloured with spans. It ends with
 * `p0 = a84.d(...)`, `p0 = p0.a` (the text), `return p0`; the text goes through v0 instead, which is free
 * there, so the extension can also be given the row.
 */
private fun hookFileStatus(row: List<MutableMethod>): MutableMethod {
    val method = row.one("O2", emptyList(), "Ljava/lang/CharSequence;")
    val instructions = method.instructionList()
    val last = instructions.lastIndex
    val text = fieldOf(instructions[last - 1])
    val self = method.implementation!!.registerCount - 1
    check(
        instructions[last].opcode == Opcode.RETURN_OBJECT &&
            instructions[last - 1].opcode == Opcode.IGET_OBJECT && text?.type == "Ljava/lang/CharSequence;" &&
            instructions[last - 2].opcode == Opcode.MOVE_RESULT_OBJECT &&
            (last - 2..last).all { (instructions[it] as OneRegisterInstruction).registerA == self },
    ) { "ChatRowFile.O2: unexpected end" }
    method.replaceInstruction(last - 2, "move-result-object v0")
    method.replaceInstruction(last - 1, "iget-object v0, v0, ${text!!.definingClass}->${text.name}:${text.type}")
    method.addInstruction(last, "invoke-static {p0, v0}, $GLASS_BUBBLES->fileStatus(Landroid/view/View;Ljava/lang/CharSequence;)Ljava/lang/CharSequence;")
    method.addInstruction(last + 1, "move-result-object p0")
    return method
}

@Suppress("unused")
val frostedGlassBubblesPatch = patch(
    name = "Frosted glass chat bubbles",
    description = "Adds an option for see-through chat bubbles that show the wallpaper, blurred, behind them, " +
        "with its own style and colours. Off until turned on in Nezumi's Settings.",
    default = true,
) {
    category("Appearance")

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
        registerApplied(PatchId.FROSTED_GLASS_CHAT_BUBBLES)

        val row = mutableClassDefBy(CHAT_ROW).methods.toList()
        registerHooks(
            PatchId.FROSTED_GLASS_CHAT_BUBBLES,
            // Both shared with Modern UI; ModernChat asks the glass first.
            installBubbleDrawHook(row),
            installReplyCardBackgroundHook(row),
            hookBubbleTime(row),
            hookFileStatus(mutableClassDefBy(CHAT_ROW_FILE).methods.toList()),
        )

        attachNezumiSettings("attachFrostedBubbles")
    }
}
