package app.template.patches.zalo

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

// Conversation notes (issue 100): one private, local note per conversation, in a "Private note" row of the
// ChatInfo list (shared rows hook) and a header button of the chat screen that shows only while the
// conversation has a note. The editor reuses the Rich text formatting toolbar, so that patch is a dependency.
// Header hooks, both in ChatView (Zalo 26.12.01): the end of onResume (A5, same method Lock chats hooks after
// its super call) and the end of A7, which removes the trailing header buttons before rd4.C1 adds them again
// for a one-to-one chat (a group chat only adds them once). The extension finds the header's ZdsActionBar
// and the chat uid by type, so no obfuscated field name is baked in.
// Call screens (issue 129): a note button next to the minimise button of both call activities (shared lookups in
// CallMinimizeHooks.kt). The extension reads the conversation and ringing state from the call models.
private const val NOTE_CHAT_VIEW = "Lcom/zing/zalo/ui/chat/ChatView;"
private const val NOTE_ZDS_ACTION_BAR = "Lcom/zing/zalo/zdesign/component/header/ZdsActionBar;"
private const val NOTE_HEADER_BUTTON = "Lcom/zing/zalo/ui/chat/actionbar/ChatViewActionBarButton;"

/**
 * `ChatView.A5()`: the view's onResume. Calls `super.A5`, then registers the chat's event listeners; the strings
 * are in the order the method reads them (the contact-profile extra, the camera attachment parameters, the
 * group call member limit). The same method Lock chats fingerprints; repeated so the patches stay independent.
 */
private object NoteChatResumeFingerprint : Fingerprint(
    definingClass = NOTE_CHAT_VIEW,
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = emptyList(),
    filters = listOf(
        string("extra_input_contact_profile"),
        string("csc_attachment_camera"),
        string("LIMIT_MEMBER_IN_GROUP_CALL"),
    ),
)

/**
 * `ChatView.A7()`: `this.p1.g()` (the ZdsActionBar drops its trailing items), then nulls the ten
 * `ChatViewActionBarButton` fields. Straight-line code with a single `return-void`; the presenter calls it first
 * when it rebuilds the header buttons of a one-to-one chat.
 */
private object NoteTrailingResetFingerprint : Fingerprint(
    definingClass = NOTE_CHAT_VIEW,
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = emptyList(),
    filters = listOf(
        methodCall(definingClass = NOTE_ZDS_ACTION_BAR, returnType = "V", parameters = emptyList()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = NOTE_CHAT_VIEW, type = NOTE_HEADER_BUTTON),
    ),
)

/** Calls [hook] with `this` right after the method's `super` call; p0 may sit above register 15, hence the range form. */
private fun noteHookAfterSuper(method: MutableMethod, hook: String) {
    val instructions = method.implementation!!.instructions.toList()
    val superIndex = instructions.indexOfFirst {
        val called = (it as? ReferenceInstruction)?.reference as? MethodReference
        (it.opcode == Opcode.INVOKE_SUPER || it.opcode == Opcode.INVOKE_SUPER_RANGE) && called != null &&
            called.returnType == method.returnType &&
            called.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }
    check(superIndex >= 0) { "${method.name}: super call not found" }
    method.addInstructions(superIndex + 1, "invoke-static/range {p0 .. p0}, $hook")
}

/** True when a branch or switch of [method] jumps to instruction [index]: code inserted there would be bypassed. */
private fun noteIsBranchTarget(method: MutableMethod, index: Int): Boolean =
    method.implementation!!.instructions.any { instruction ->
        when (instruction) {
            is BuilderOffsetInstruction -> instruction.target.location.index == index
            is BuilderSwitchPayload -> instruction.switchElements.any { it.target.location.index == index }
            else -> false
        }
    }

/** Every obfuscated member CallNoteCall reads by reflection. */
private fun checkCallNoteMembers() {
    fun method(type: String, name: String, returns: String) = check(mutableClassDefBy(type).methods.any {
        it.name == name && it.parameterTypes.isEmpty() && it.returnType == returns
    }) { "$type->$name()$returns is missing" }
    fun field(type: String, name: String, fieldType: String) = check(mutableClassDefBy(type).fields.any {
        it.name == name && it.type == fieldType
    }) { "$type->$name:$fieldType is missing" }

    method("Lsgw;", "d", "Lsgw;")
    method("Lsgw;", "c", "Lu8t;")
    method("Lu8t;", "d", "Ljava/lang/String;")
    field("Lu8t;", "n", "J")
    field("Lu8t;", "b", "I")
    field("Lu8t;", "T", "Z")
    field("Lu8t;", "o", "I")
    field("Lp2w;", "a", "Lq2w;")
    method("Lq2w;", "a", "Lg5c;")
    for (name in listOf("H", "c", "d")) field("Lg5c;", name, "I")
    for (name in listOf("I", "J")) field("Lg5c;", name, "Z")
    field("Lg5c;", "j", "Ljava/lang/String;")
}

@Suppress("unused")
val conversationNotesPatch = patch(
    name = "Conversation notes",
    description = "Adds a private note to every chat, with formatting, from a Private note row in chat info or a header button that shows when the chat has a note; calls get a note button too.",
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

    dependsOn(chatInfoRowsPatch, richTextFormattingPatch)
    extendWith("extensions/extension.mpe")

    execute {
        registerApplied(PatchId.CONVERSATION_NOTES)

        // ---------- header button: onResume ----------
        check(NoteChatResumeFingerprint.matchAll(1..1).size == 1)
        val resume = NoteChatResumeFingerprint.method
        noteHookAfterSuper(resume, "$NOTE_HEADER->onChatResume(Ljava/lang/Object;)V")

        // ---------- header button: trailing items reset ----------
        check(NoteTrailingResetFingerprint.matchAll(1..1).size == 1)
        val reset = NoteTrailingResetFingerprint.method
        val resetCode = reset.implementation!!.instructions.toList()
        val resetReturns = resetCode.indices.filter { resetCode[it].opcode == Opcode.RETURN_VOID }
        check(resetReturns.size == 1) { "ChatView.A7: expected one return-void, found ${resetReturns.size}" }
        val resetReturn = resetReturns.single()
        check(!noteIsBranchTarget(reset, resetReturn)) { "ChatView.A7: return-void is a branch target" }
        // p0 is `this` for the whole method: nothing writes it.
        val thisRegister = reset.implementation!!.registerCount - 1
        check(resetCode.none { it is OneRegisterInstruction && it.opcode.setsRegister() && it.registerA == thisRegister }) {
            "ChatView.A7: p0 is overwritten"
        }
        reset.addInstructions(resetReturn, "invoke-static/range {p0 .. p0}, $NOTE_HEADER->onButtonsReset(Ljava/lang/Object;)V")

        registerHooks(PatchId.CONVERSATION_NOTES, resume, reset)

        // ---------- foreground activity for the editor opened from chat info, after everything else in attachBaseContext ----------
        val attach = mainApplicationAttachBaseContext()
        val attachReturn = attach.implementation!!.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        check(attachReturn > attachBaseContextSuperIndex(attach))
        attach.addInstructions(attachReturn, "invoke-static {p0}, $NOTE_SCREEN->install(Landroid/content/Context;)V")
        registerTouched(PatchId.CONVERSATION_NOTES, attach)

        // ---------- note button on the 1-1 and group call screens ----------
        checkCallNoteMembers()
        check(InCallMinimizeButtonFingerprint.matchAll(1..1).size == 1)
        check(GroupCallMinimizeButtonFingerprint.matchAll(1..1).size == 1)
        val inCall = InCallMinimizeButtonFingerprint.method
        val groupCall = GroupCallMinimizeButtonFingerprint.method
        for ((method, site) in listOf(
            inCall to inCallMinimizeAddView(inCall),
            groupCall to groupMinimizeAddView(groupCall),
        )) {
            val (index, view) = site
            method.addInstructions(index + 1, "invoke-static {v$view}, $CALL_NOTE_BUTTON->attach(Landroid/view/View;)V")
        }
        registerHooks(PatchId.CONVERSATION_NOTES, inCall, groupCall)
        attachNezumiSettings("attachCallNote")

        // "Private note" row in the conversation's ChatInfo list (shared rows hook).
        registerChatInfoRowFeature(PatchId.CONVERSATION_NOTES, NOTE_CHAT_ROW)
    }
}
