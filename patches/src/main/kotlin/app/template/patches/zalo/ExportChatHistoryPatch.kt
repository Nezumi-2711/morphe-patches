package app.template.patches.zalo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.Opcode

// Export chat history (issue 85, part C). Everything runs in the extension: a "Export chat" row in the ChatInfo
// list (shared rows hook) starts the system "save as" picker and streams the chat's locally stored messages,
// read with reflection from Zalo's message DAO (`wv6.b()` -> `yv6.T(fromIndex, loadSize, fromLast, threadId)`),
// to a .txt file. The only own hook tracks the foreground activity, which the picker needs.
// Evidence: analysis/zalo-26.11.01/notes/issue-85-spec.md, yv6.T / vv3.p (Zalo 26.11.01).
@Suppress("unused")
val exportChatHistoryPatch = patch(
    name = "Export chat history",
    description = "Adds an Export chat row to chat info that saves the messages stored on this device " +
        "as a text file you choose.",
    default = true,
) {
    compatibleWith(Compatibility(
        name = "Zalo",
        packageName = "com.zing.zalo",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0x0068FF,
        targets = listOf(AppTarget(version = "26.11.01")),
    ))

    dependsOn(chatInfoRowsPatch)
    extendWith("extensions/extension.mpe")

    execute {
        registerApplied(PatchId.EXPORT_CHAT_HISTORY)

        // Foreground activity tracking, after everything else in attachBaseContext (runs in every process).
        val attach = mainApplicationAttachBaseContext()
        val attachReturn = attach.implementation!!.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        check(attachReturn > attachBaseContextSuperIndex(attach))
        attach.addInstructions(attachReturn, "invoke-static {p0}, $EXPORT_CHAT_HOOKS->install(Landroid/content/Context;)V")
        registerTouched(PatchId.EXPORT_CHAT_HISTORY, attach)

        // "Export chat" row in the conversation's ChatInfo list (shared rows hook).
        registerChatInfoRowFeature(PatchId.EXPORT_CHAT_HISTORY, EXPORT_CHAT_ROW)
    }
}
