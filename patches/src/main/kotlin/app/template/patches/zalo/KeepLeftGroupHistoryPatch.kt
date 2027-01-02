package app.template.patches.zalo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

// Zalo 26.12.01 names. Every one of them is checked before it is used.
private const val STORE = "Lgj7;"
private const val RECORD = "Lej7;"
private const val ROW = "Ldj7;"
private const val LIST_ROW = "Lxeq;"
private const val PINS = "Lee20;"
private const val HIDDEN_STORE = "Lf2b;"
private const val GROUP_CACHE = "Lj6c;"
private const val GROUP_INFO = "La1c;"
private const val CLEANUP = "Lzq6;"
private const val MESSAGES = "Lbf7;"
private const val MESSAGES_HOLDER = "Lavj;"
private const val DELETE_PARAMS = "Laf7;"
private const val ROW_DELETE = "Lyi7;"
private const val ROW_PARAMS = "Lxi7;"
private const val REPOSITORY = "Lxng;"
private const val GROUP_EVENT = "Le9h;"
private const val CHAT = "Ldy3;"
private const val CONVERSATION = "Lcom/zing/zalo/data/chat/model/tabmessage/Conversation;"
private const val PRESENTER = "Lrd4;"
private const val MENU_ITEM = "Lhb6;"
private const val LEAVE_SHEET_BINDING = "Lno;"
private const val PROFILE = "Lcom/zing/zalo/control/ContactProfile;"
private const val INPUT_BAR = "Lcom/zing/zalo/ui/chat/widget/inputbar/ChatInputBar;"
private const val MESSAGE_MENU = "Lcom/zing/zalo/ui/chat/contextmenu/MessageContextMenuView;"
private const val MESSAGE_LIST = "Lcom/zing/zalo/ui/widget/recyclerview/SwipeItemListView;"
private const val CHAT_DIALOG = "Lcom/zing/zalo/ui/chat/dialog/ChatDialogView;"
private const val LEAVE_SHEET = "Lcom/zing/zalo/ui/group/leavegroup/LeaveGroupConfirmViewBottomSheet;"

private const val STRING = "Ljava/lang/String;"
private const val OBJECT = "Ljava/lang/Object;"

private fun method(type: String, name: String, returnType: String, vararg parameters: String): MutableMethod =
    mutableClassDefBy(type).methods.singleOrNull {
        it.name == name && it.returnType == returnType && it.parameterTypes.map(CharSequence::toString) == parameters.toList()
    } ?: error("Left groups: $type->$name(${parameters.joinToString("")})$returnType not found")

private fun MutableMethod.code(): List<Instruction> = implementation!!.instructions.toList()

private fun Instruction.reference(): String? = (this as? ReferenceInstruction)?.reference?.toString()

/** Index of the only instruction referring to [reference]. */
private fun MutableMethod.indexOf(reference: String, opcode: Opcode? = null): Int {
    val sites = code().withIndex().filter { (_, it) -> it.reference() == reference && (opcode == null || it.opcode == opcode) }
    check(sites.size == 1) { "Left groups: $definingClass->$name has ${sites.size} uses of $reference" }
    return sites.single().index
}

private fun MutableMethod.isJumpTarget(index: Int) = implementation!!.instructions.any { instruction ->
    when (instruction) {
        is BuilderOffsetInstruction -> instruction.target.location.index == index
        is BuilderSwitchPayload -> instruction.switchElements.any { it.target.location.index == index }
        else -> false
    }
}

/** Inserts before [index], which no jump may enter, or the jump would skip the insertion. */
private fun MutableMethod.insert(index: Int, smali: String) {
    check(!isJumpTarget(index)) { "Left groups: $definingClass->$name jumps to $index" }
    addInstructions(index, smali.trimIndent())
}

/** The registers of the invoke at [index], all reachable by a plain invoke. */
private fun MutableMethod.arguments(index: Int): List<Int> {
    val invoke = code()[index] as? FiveRegisterInstruction ?: error("Left groups: $name has a range invoke at $index")
    return listOf(invoke.registerC, invoke.registerD, invoke.registerE, invoke.registerF, invoke.registerG)
        .take(invoke.registerCount)
}

private fun MutableMethod.register(index: Int): Int {
    val register = (code()[index] as OneRegisterInstruction).registerA
    check(register < 16) { "Left groups: $name uses v$register at $index" }
    return register
}

/** The register of parameter [index] (0 = `this` of an instance method), checked to be unwritten before [before]. */
private fun MutableMethod.parameter(index: Int, before: Int): Int {
    val slots = (if (AccessFlags.STATIC.isSet(accessFlags)) listOf<String>() else listOf(definingClass)) +
        parameterTypes.map { it.toString() }
    val width = { type: String -> if (type == "J" || type == "D") 2 else 1 }
    val register = implementation!!.registerCount - slots.sumOf(width) + slots.take(index).sumOf(width)
    check(code().take(before).none {
        it.opcode.setsRegister() && it is OneRegisterInstruction && it.registerA == register
    }) { "Left groups: $name overwrites parameter $index" }
    return register
}

private fun requirePublic(type: String, vararg members: String) {
    val classDef = classDefBy(type)
    check(AccessFlags.PUBLIC.isSet(classDef.accessFlags)) { "Left groups: $type is not public" }
    members.forEach { member ->
        val flags = if ('(' in member) {
            classDef.methods.singleOrNull {
                "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == member
            }?.accessFlags
        } else {
            classDef.fields.singleOrNull { "${it.name}:${it.type}" == member }?.accessFlags
        }
        check(flags != null && AccessFlags.PUBLIC.isSet(flags)) { "Left groups: $type->$member is not public" }
    }
}

private fun bridge(name: String, locals: Int, body: String) = rewriteBridge(name, locals, body, LEFT_GROUPS_BRIDGE)

/** Zalo's members behind LeftGroupsBridge. */
private fun fillBridge() {
    requirePublic(STORE, "a:$STORE", "f($STRING)$RECORD", "g()Ljava/util/List;", "i($STRING${STRING}Z)V", "j($STRING)V")
    requirePublic(
        RECORD, "a:$GROUP_INFO", "b:$STRING", "c:J", "g()$STRING", "h()Z", "f()$MESSAGE",
    )
    requirePublic(GROUP_INFO, "D()Z")
    requirePublic(GROUP_CACHE, "e($STRING)$GROUP_INFO")
    requirePublic(ROW, "<init>($RECORD)V")
    requirePublic(LIST_ROW, "a:I", "e()$STRING", "f()J")
    requirePublic(PINS, "k($STRING)Z")
    requirePublic(HIDDEN_STORE, "n()$HIDDEN_STORE", "i($STRING)Z", "f:Ljava/util/Map;", "N(${STRING}Z)V")
    requirePublic(MESSAGES, "e0($OBJECT)V", "x:$ROW_DELETE")
    requirePublic(MESSAGES_HOLDER, "N()$MESSAGES")
    requirePublic(ROW_DELETE, "c0($OBJECT)V")
    requirePublic(ROW_PARAMS, "<init>(${STRING}Z)V")
    requirePublic(DELETE_PARAMS, "<init>(${STRING}I${STRING}Z)V", "a:$STRING", "b:$STRING")
    requirePublic(REPOSITORY, "h($STRING)V")
    requirePublic(GROUP_EVENT, "p:Z", "f:J")
    requirePublic(CHAT, "i:$CONVERSATION", "m:Z", "N(Z)V")
    requirePublic(CONVERSATION, "b:$STRING")
    requirePublic(INPUT_BAR, "u1:$STRING")
    requirePublic(MESSAGE, "K1()$STRING")
    requirePublic(MENU_ITEM, "a:I")
    requirePublic(LEAVE_SHEET_BINDING, "d:Landroid/view/View;")
    requirePublic(PROFILE, "c:$STRING", "C:$STRING")

    val store = "sget-object v0, $STORE->a:$STORE"
    bridge("record", 1, """
        $store
        invoke-virtual {v0, p0}, $STORE->f($STRING)$RECORD
        move-result-object v0
        return-object v0
    """)
    bridge("records", 1, """
        $store
        invoke-virtual {v0}, $STORE->g()Ljava/util/List;
        move-result-object v0
        return-object v0
    """)
    bridge("storeRecord", 1, """
        const/4 v0, 0x1
        invoke-static {p0, p1, v0}, $STORE->i($STRING${STRING}Z)V
        return-void
    """)
    bridge("forgetRecord", 0, "invoke-static {p0}, $STORE->j($STRING)V\nreturn-void")
    bridge("isMember", 1, """
        invoke-static {p0}, $GROUP_CACHE->e($STRING)$GROUP_INFO
        move-result-object v0
        if-eqz v0, :no
        const/4 v0, 0x1
        return v0
        :no
        const/4 v0, 0x0
        return v0
    """)
    bridge("recordThread", 1, """
        check-cast p0, $RECORD
        invoke-virtual {p0}, $RECORD->g()$STRING
        move-result-object v0
        return-object v0
    """)
    bridge("recordType", 1, "check-cast p0, $RECORD\niget-object v0, p0, $RECORD->b:$STRING\nreturn-object v0")
    bridge("recordTime", 2, "check-cast p0, $RECORD\niget-wide v0, p0, $RECORD->c:J\nreturn-wide v0")
    bridge("recordHidden", 1, "check-cast p0, $RECORD\ninvoke-virtual {p0}, $RECORD->h()Z\nmove-result v0\nreturn v0")
    bridge("recordCommunity", 1, """
        check-cast p0, $RECORD
        iget-object v0, p0, $RECORD->a:$GROUP_INFO
        invoke-virtual {v0}, $GROUP_INFO->D()Z
        move-result v0
        return v0
    """)
    bridge("card", 1, """
        check-cast p0, $RECORD
        invoke-virtual {p0}, $RECORD->f()$MESSAGE
        move-result-object v0
        return-object v0
    """)
    bridge("newRow", 1, """
        check-cast p0, $RECORD
        new-instance v0, $ROW
        invoke-direct {v0, p0}, $ROW-><init>($RECORD)V
        return-object v0
    """)
    bridge("isRecordRow", 1, "instance-of v0, p0, $ROW\nreturn v0")
    bridge("rowType", 1, "check-cast p0, $LIST_ROW\niget v0, p0, $LIST_ROW->a:I\nreturn v0")
    bridge("rowThread", 1, """
        check-cast p0, $LIST_ROW
        invoke-virtual {p0}, $LIST_ROW->e()$STRING
        move-result-object v0
        return-object v0
    """)
    bridge("rowTime", 2, """
        check-cast p0, $LIST_ROW
        invoke-virtual {p0}, $LIST_ROW->f()J
        move-result-wide v0
        return-wide v0
    """)
    bridge("isPinned", 1, "invoke-static {p0}, $PINS->k($STRING)Z\nmove-result v0\nreturn v0")
    val hidden = "invoke-static {}, $HIDDEN_STORE->n()$HIDDEN_STORE\nmove-result-object v0"
    bridge("isHidden", 1, "$hidden\ninvoke-virtual {v0, p0}, $HIDDEN_STORE->i($STRING)Z\nmove-result v0\nreturn v0")
    bridge("hiddenProfile", 1, """
        $hidden
        iget-object v0, v0, $HIDDEN_STORE->f:Ljava/util/Map;
        invoke-interface {v0, p0}, Ljava/util/Map;->get($OBJECT)$OBJECT
        move-result-object v0
        return-object v0
    """)
    bridge("hiddenStore", 1, "$hidden\nreturn-object v0")
    bridge("clearHidden", 0, "check-cast p0, $HIDDEN_STORE\ninvoke-virtual {p0, p1, p2}, $HIDDEN_STORE->N(${STRING}Z)V\nreturn-void")
    bridge("deleteMessagesAndRow", 0, "check-cast p0, $MESSAGES\ninvoke-virtual {p0, p1}, $MESSAGES->e0($OBJECT)V\nreturn-void")
    bridge("deleteRowOnly", 3, """
        check-cast p0, $MESSAGES
        iget-object v0, p0, $MESSAGES->x:$ROW_DELETE
        new-instance v1, $ROW_PARAMS
        const/4 v2, 0x1
        invoke-direct {v1, p1, v2}, $ROW_PARAMS-><init>(${STRING}Z)V
        invoke-virtual {v0, v1}, $ROW_DELETE->c0($OBJECT)V
        return-void
    """)
    // The same parameters Zalo's own cleanup passes: messages and row, without the optional extras.
    bridge("deleteMessages", 5, """
        invoke-static {}, $MESSAGES_HOLDER->N()$MESSAGES
        move-result-object v0
        new-instance v1, $DELETE_PARAMS
        const/16 v2, 0x10
        const-string v3, "GroupUtils"
        const/4 v4, 0x0
        invoke-direct {v1, p0, v2, v3, v4}, $DELETE_PARAMS-><init>(${STRING}I${STRING}Z)V
        invoke-virtual {v0, v1}, $MESSAGES->e0($OBJECT)V
        return-void
    """)
    bridge("deleteOwner", 1, "check-cast p0, $DELETE_PARAMS\niget-object v0, p0, $DELETE_PARAMS->a:$STRING\nreturn-object v0")
    bridge("deleteSource", 1, "check-cast p0, $DELETE_PARAMS\niget-object v0, p0, $DELETE_PARAMS->b:$STRING\nreturn-object v0")
    bridge("clearChat", 0, "check-cast p0, $REPOSITORY\ninvoke-virtual {p0, p1}, $REPOSITORY->h($STRING)V\nreturn-void")
    bridge("eventContainsMe", 1, "check-cast p0, $GROUP_EVENT\niget-boolean v0, p0, $GROUP_EVENT->p:Z\nreturn v0")
    bridge("eventTime", 2, "check-cast p0, $GROUP_EVENT\niget-wide v0, p0, $GROUP_EVENT->f:J\nreturn-wide v0")
    bridge("chatThread", 1, """
        check-cast p0, $CHAT
        iget-object v0, p0, $CHAT->i:$CONVERSATION
        iget-object v0, v0, $CONVERSATION->b:$STRING
        return-object v0
    """)
    bridge("clearHistory", 0, "check-cast p0, $CHAT\ninvoke-virtual {p0, p1}, $CHAT->N(Z)V\nreturn-void")
    bridge("stopHistory", 1, "check-cast p0, $CHAT\nconst/4 v0, 0x0\niput-boolean v0, p0, $CHAT->m:Z\nreturn-void")
    bridge("barThread", 1, "check-cast p0, $INPUT_BAR\niget-object v0, p0, $INPUT_BAR->u1:$STRING\nreturn-object v0")
    bridge("messageThread", 1, """
        check-cast p0, $MESSAGE
        invoke-virtual {p0}, $MESSAGE->K1()$STRING
        move-result-object v0
        return-object v0
    """)
    bridge("menuItemId", 1, "check-cast p0, $MENU_ITEM\niget v0, p0, $MENU_ITEM->a:I\nreturn v0")
    bridge("sheetTitle", 1, """
        check-cast p0, $LEAVE_SHEET_BINDING
        iget-object v0, p0, $LEAVE_SHEET_BINDING->d:Landroid/view/View;
        return-object v0
    """)
    bridge("profileId", 1, "check-cast p0, $PROFILE\niget-object v0, p0, $PROFILE->c:$STRING\nreturn-object v0")
    bridge("setSubtitle", 0, "check-cast p0, $PROFILE\niput-object p1, p0, $PROFILE->C:$STRING\nreturn-void")
}

/** Replaces Zalo's `xng.h(thread)` at its only site in [target], optionally running [before] first. */
private fun keepOpenChat(target: MutableMethod, before: String? = null) {
    val index = target.indexOf("$REPOSITORY->h($STRING)V")
    val (repository, thread) = target.arguments(index)
    val clear = "invoke-static {v$repository, v$thread}, $LEFT_GROUPS->clearChat($OBJECT$STRING)V"
    if (before == null) {
        target.replaceInstruction(index, clear)
    } else {
        target.replaceInstruction(index, "invoke-static {v$thread}, $LEFT_GROUPS->$before($STRING)V")
        target.addInstructions(index + 1, clear)
    }
}

/** The record store, the group cleanup and every path into them. */
private fun hookHistory(): List<MutableMethod> {
    val record = method(STORE, "i", "V", STRING, STRING, "Z")
    check(record.code().any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "tbl_deleted_group_info" })
    // deadGroupsPatch already records at index 0; that call must still run when this one skips the store.
    check(record.code().first().reference() == "$DEAD_GROUPS->record($STRING)V")
    check(record.implementation!!.registerCount > 3)
    check(!record.isJumpTarget(1))
    record.addInstructionsWithLabels(1, """
        invoke-static/range {p0 .. p2}, $LEFT_GROUPS->onRecord($STRING${STRING}Z)Z
        move-result v0
        if-eqz v0, :nezumi_store
        return-void
    """.trimIndent(), ExternalLabel("nezumi_store", record.getInstruction(1)))

    val forget = method(STORE, "j", "V", STRING)
    forget.insert(0, "invoke-static/range {p0 .. p0}, $LEFT_GROUPS->onForget($STRING)V")

    val cleanup = method(CLEANUP, "e", "V", STRING, STRING)
    val unhide = cleanup.indexOf("$HIDDEN_STORE->N(${STRING}Z)V")
    val unhideArguments = cleanup.arguments(unhide)
    // Zalo rebuilds the thread id into this register before both sites; the delete parameters prove it still holds it.
    val thread = unhideArguments[1]
    cleanup.replaceInstruction(unhide, "invoke-static {${unhideArguments.joinToString { "v$it" }}}, " +
        "$LEFT_GROUPS->clearHidden($OBJECT${STRING}Z)V")
    val delete = cleanup.indexOf("$MESSAGES->e0($OBJECT)V")
    val (messages, params) = cleanup.arguments(delete)
    val deleteParams = cleanup.code().take(delete).last { it.reference() == "$DELETE_PARAMS-><init>(${STRING}I${STRING}Z)V" }
    check((deleteParams as FiveRegisterInstruction).registerC == params && deleteParams.registerD == thread)
    cleanup.replaceInstruction(delete, "invoke-static {v$messages, v$params, v$thread}, " +
        "$LEFT_GROUPS->deleteConversation($OBJECT$OBJECT$STRING)V")
    cleanup.insert(0, "invoke-static/range {p1 .. p1}, $LEFT_GROUPS->beforeCleanup($STRING)V")

    val disband = method(CLEANUP, "f", "V", STRING)
    check(disband.code().any { it.reference() == "$CLEANUP->e($STRING$STRING)V" })
    disband.insert(0, "invoke-static/range {p0 .. p0}, $LEFT_GROUPS->onDisband($STRING)V")

    val removed = method(GROUP_EVENT, "e", "V", STRING, STRING, STRING)
    keepOpenChat(removed)
    val leaveFromList = mutableClassDefBy("Lm4e;").methods.single { it.name == "invokeSuspend" }
    val leaveFromChat = mutableClassDefBy("Ln8n;").methods.single { it.name == "r" }
    listOf(leaveFromList, leaveFromChat).forEach { leave ->
        check(leave.code().any { it.reference() == "$CLEANUP->e($STRING$STRING)V" })
        keepOpenChat(leave, before = "onLeave")
    }

    // Group events: before `if (event.i != null) gj7.j(event.i)`.
    val events = method("Laq3;", "run", "V")
    val forgetIndex = events.indexOf("$STORE->j($STRING)V")
    val guard = forgetIndex - 1
    check(events.code()[guard].opcode == Opcode.IF_EQZ)
    val load = events.code()[guard - 1]
    check(load.reference() == "$GROUP_EVENT->i:$STRING")
    val event = (load as TwoRegisterInstruction).registerB
    val threadRegister = events.register(guard)
    // The event type is switched on right after: the `hashCode` there proves its register.
    val type = events.code()[forgetIndex + 1]
    check(type.reference() == "$STRING->hashCode()I")
    val typeRegister = (type as FiveRegisterInstruction).registerC
    // v3 is dead here: every later path writes it before reading.
    val scratch = 3
    check(event < 16 && typeRegister < 16 && scratch !in listOf(event, typeRegister, threadRegister))
    check(!events.isJumpTarget(guard))
    events.addInstructionsWithLabels(guard, """
        invoke-static {v$event, v$threadRegister, v$typeRegister}, $LEFT_GROUPS->isStaleEvent($OBJECT$STRING$STRING)Z
        move-result v$scratch
        if-eqz v$scratch, :nezumi_event
        return-void
    """.trimIndent(), ExternalLabel("nezumi_event", events.getInstruction(guard)))

    // The user's own deletes.
    val deletion = method(MESSAGES, "e0", "V", OBJECT)
    deletion.insert(0, "invoke-static/range {p1 .. p1}, $LEFT_GROUPS->onDelete($OBJECT)V")
    val rowDelete = mutableClassDefBy("Ldpf;").methods.single { method ->
        method.implementation != null && method.code().any { it.reference() == "$STORE->j($STRING)V" }
    }
    val cardDelete = mutableClassDefBy(PRESENTER).methods.single { method ->
        method.implementation != null && method.code().any { it.reference() == "$STORE->j($STRING)V" }
    }
    listOf(rowDelete to "deleteRow", cardDelete to "userForgot").forEach { (target, hook) ->
        val index = target.indexOf("$STORE->j($STRING)V")
        val (argument) = target.arguments(index)
        target.replaceInstruction(index, "invoke-static {v$argument}, $LEFT_GROUPS->$hook($STRING)V")
    }

    return listOf(record, forget, cleanup, disband, removed, leaveFromList, leaveFromChat, events, deletion,
        rowDelete, cardDelete)
}

/** The open chat: its card, its input bar and what may still be done with a message. */
private fun hookChat(): List<MutableMethod> {
    val opened = method("Led4;", "run", "V")
    val clear = opened.indexOf("$CHAT->N(Z)V")
    val (chat, flag) = opened.arguments(clear)
    val threadLoad = opened.code().take(clear).indexOfLast { it.reference() == "$CONVERSATION->b:$STRING" }
    check(threadLoad >= 0)
    val thread = opened.register(threadLoad)
    val history = opened.indexOf("$CHAT->m:Z", Opcode.IPUT_BOOLEAN)
    check((opened.code()[history] as TwoRegisterInstruction).registerB == chat && thread != chat && thread != flag)
    val card = opened.indexOf("$RECORD->f()$MESSAGE")
    val (record) = opened.arguments(card)
    val result = opened.register(card + 1)
    check(opened.code()[card + 1].opcode == Opcode.MOVE_RESULT_OBJECT && !opened.isJumpTarget(card + 2))
    // Bottom up, so the indexes above stay valid.
    opened.addInstructions(card + 2, "check-cast v$result, $MESSAGE")
    opened.replaceInstruction(card, "invoke-static {v$record}, $LEFT_GROUPS->card($OBJECT)$OBJECT")
    opened.replaceInstruction(history, "invoke-static {v$chat, v$thread}, $LEFT_GROUPS->stopHistory($OBJECT$STRING)V")
    opened.replaceInstruction(clear, "invoke-static {v$chat, v$flag, v$thread}, $LEFT_GROUPS->clearForCard(${OBJECT}Z$STRING)V")

    // Event 52 for the open chat: v0 stays 0, v1 is free.
    val departed = method(PRESENTER, "q6", "V", "[$OBJECT")
    requirePublic(PRESENTER, "D8($STRING)V")
    val chatLoad = departed.indexOf("$PRESENTER->U1:$CHAT")
    check(departed.implementation!!.registerCount == 4 && departed.code()[chatLoad].opcode == Opcode.IGET_OBJECT)
    check(!departed.isJumpTarget(chatLoad))
    departed.addInstructionsWithLabels(chatLoad, """
        iget-object v1, p0, $PRESENTER->U1:$CHAT
        invoke-static {v1}, $LEFT_GROUPS->keptThread($OBJECT)$STRING
        move-result-object v1
        if-eqz v1, :nezumi_zalo
        invoke-virtual {p0, v1}, $PRESENTER->D8($STRING)V
        return-void
    """.trimIndent(), ExternalLabel("nezumi_zalo", departed.getInstruction(chatLoad)))

    val cardText = method(RECORD, "f", MESSAGE)
    val reason = cardText.indexOf("Ljg4;->k:$STRING")
    val text = cardText.register(reason)
    val self = cardText.parameter(0, reason)
    check(self < 16)
    cardText.insert(reason, """
        invoke-static {v$self, v$text}, $LEFT_GROUPS->cardReason($OBJECT$STRING)$STRING
        move-result-object v$text
    """)

    val bar = method(INPUT_BAR, "setCannotChatTypeDeletedGroup", "V", "Z")
    val setText = bar.indexOf("Landroid/widget/TextView;->setText(I)V")
    val (view, textId) = bar.arguments(setText)
    bar.replaceInstruction(setText, "invoke-static {v$view, v$textId}, $LEFT_GROUPS->lockText(Landroid/widget/TextView;I)V")
    bar.insert(0, "invoke-static/range {p0 .. p0}, $LEFT_GROUPS->noteBar($OBJECT)V")

    // Before `gj7.a` is loaded: v1 is the thread, v2 is about to be overwritten.
    val dialog = method(CHAT_DIALOG, "A6", "Ltx;")
    val storeLoad = dialog.indexOf("$STORE->a:$STORE")
    val groupCheck = dialog.code()[storeLoad - 1]
    check(groupCheck.opcode == Opcode.IF_EQZ)
    val none = (groupCheck as BuilderOffsetInstruction).target.location.index
    val (_, dialogThread) = dialog.arguments(dialog.indexOf("$STORE->b($STRING)Z"))
    val spare = dialog.register(storeLoad)
    check(spare != dialogThread && !dialog.isJumpTarget(storeLoad))
    dialog.addInstructionsWithLabels(storeLoad, """
        invoke-static {v$dialogThread}, $LEFT_GROUPS->hidesDeletedDialog($STRING)Z
        move-result v$spare
        if-nez v$spare, :nezumi_none
    """.trimIndent(), ExternalLabel("nezumi_none", dialog.getInstruction(none)))

    val menu = method(MESSAGE_MENU, "x6", "Ljava/util/List;", MESSAGE, CHAT, "Z")
    val returns = menu.code().withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }.map { it.index }
    check(returns.isNotEmpty())
    returns.asReversed().forEach { index ->
        val items = menu.register(index)
        val scratch = if (items == 1) 2 else 1
        val message = menu.parameter(1, index)
        menu.insert(index, """
            move-object/from16 v$scratch, v$message
            invoke-static {v$scratch, v$items}, $LEFT_GROUPS->filterMenu(${OBJECT}Ljava/util/List;)Ljava/util/List;
            move-result-object v$items
        """)
    }

    val reactions = method(MESSAGE_MENU, "w6", "V")
    val held = classDefBy(MESSAGE_MENU).fields.single { it.name == "V1" && it.type == MESSAGE }
    check(reactions.code().first().reference() == "$MESSAGE_MENU->${held.name}:$MESSAGE")
    check(!reactions.isJumpTarget(0))
    reactions.addInstructionsWithLabels(0, """
        iget-object v0, p0, $MESSAGE_MENU->V1:$MESSAGE
        invoke-static {v0}, $LEFT_GROUPS->isKeptMessage($OBJECT)Z
        move-result v0
        if-eqz v0, :nezumi_reactions
        return-void
    """.trimIndent(), ExternalLabel("nezumi_reactions", reactions.getInstruction(0)))

    val react = method("Lnog;", "m", "V", "Lm9l;", MESSAGE, "I", "Z")
    react.returnEarlyIf("invoke-static/range {p1 .. p1}, $LEFT_GROUPS->isKeptMessage($OBJECT)Z", "return-void")
    val send = method("Lnog;", "y0", "V", MESSAGE, "Lm9l;", "I", "Z", "Lorg/json/JSONObject;")
    send.returnEarlyIf("invoke-static/range {p0 .. p0}, $LEFT_GROUPS->isKeptMessage($OBJECT)Z", "return-void")

    // Swipe to reply: a null target is Zalo's own "this message cannot be swiped".
    val swipe = method(MESSAGE_LIST, "g1", "Z", "Landroid/view/MotionEvent;")
    // The first read of the swiped message is the touch down one; later ones only run once that accepted it.
    val down = swipe.code().indexOfFirst { it.reference() == "Lzj4;->getMessageForReply()$MESSAGE" }
    check(down >= 0 && swipe.code()[down + 1].opcode == Opcode.MOVE_RESULT_OBJECT)
    val target = down + 2
    val replied = swipe.register(target - 1)
    swipe.insert(target, """
        invoke-static {v$replied}, $LEFT_GROUPS->swipeTarget($OBJECT)$OBJECT
        move-result-object v$replied
        check-cast v$replied, $MESSAGE
    """)

    return listOf(opened, departed, cardText, bar, dialog, menu, reactions, react, send, swipe)
}

/** The chat list, the hidden list and the row's reason. */
private fun hookLists(): List<MutableMethod> {
    val time = method(RECORD, "e", "J")
    val exit = time.code().indexOfFirst { it.opcode == Opcode.RETURN_WIDE }
    val value = time.register(exit)
    val self = time.parameter(0, exit)
    check(self < 16)
    time.insert(exit, """
        invoke-static {v$self, v$value, v${value + 1}}, $LEFT_GROUPS->rowTime(${OBJECT}J)J
        move-result-wide v$value
    """)

    val profile = method(RECORD, "a", PROFILE)
    val last = profile.code().indexOfLast { it.opcode == Opcode.RETURN_OBJECT }
    val contact = profile.register(last)
    profile.insert(last, "invoke-static {v$contact}, $LEFT_GROUPS->fixReason($OBJECT)V")

    // Only the normal return: on the catch path the list register holds the exception.
    val merge = method("Lgng;", "d", "V", "Ljava/util/ArrayList;")
    val done = merge.code().indexOfFirst { it.opcode == Opcode.RETURN_VOID }
    merge.parameter(0, done)
    merge.replaceInstruction(done, "invoke-static/range {p0 .. p0}, $LEFT_GROUPS->completeRows(Ljava/util/List;)V")
    merge.addInstructions(done + 1, "return-void")

    val hiddenList = method(HIDDEN_STORE, "q", "Ljava/util/ArrayList;")
    val returns = hiddenList.code().withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }
    check(returns.size == 1)
    val listed = hiddenList.register(returns.single().index)
    hiddenList.replaceInstruction(returns.single().index,
        "invoke-static {v$listed}, $LEFT_GROUPS->filterHidden(Ljava/util/List;)V")
    hiddenList.addInstructions(returns.single().index + 1, "return-object v$listed")

    return listOf(time, profile, merge, hiddenList)
}

/** The leave question, which Zalo words as if the history went with the group. */
private fun hookLeaveDialogs(): List<MutableMethod> {
    val dialog = method("Lfs20;", "b", "V", "Landroid/content/Context;", "Lpn7;", "Z")
    val store = dialog.indexOf("La3h;->c:Ljava/lang/CharSequence;")
    val title = dialog.code().take(store).indexOfLast {
        it.reference() == "Landroid/content/Context;->getString(I)$STRING"
    }
    check(title >= 0 && dialog.code()[title + 1].opcode == Opcode.MOVE_RESULT_OBJECT)
    val text = dialog.register(title + 1)
    val community = dialog.parameter(2, title)
    check(community < 16 && community != text)
    dialog.insert(title + 2, """
        invoke-static {v$text, v$community}, $LEFT_GROUPS->leaveQuestion(${STRING}Z)$STRING
        move-result-object v$text
    """)

    val sheet = mutableClassDefBy(LEAVE_SHEET).methods.single { it.name == "r6" }
    val option = sheet.code().indexOfFirst { it.reference() == "$LEAVE_SHEET_BINDING->h:Landroid/view/View;" }
    check(option >= 0)
    val binding = (sheet.code()[option] as TwoRegisterInstruction).registerB
    val branch = sheet.code().withIndex().first { it.index > option && it.value.opcode == Opcode.IF_EQZ }.index
    val isCommunity = sheet.register(branch)
    // The flag comes from the community test just above.
    check(sheet.code().take(option).takeLast(16).any { it.reference() == "Ls5e;->l()Z" })
    check(binding < 16 && binding != isCommunity)
    sheet.insert(option, "invoke-static {v$binding, v$isCommunity}, $LEFT_GROUPS->ownerTitle(${OBJECT}Z)V")

    return listOf(dialog, sheet)
}

@Suppress("unused")
val keepLeftGroupHistoryPatch = patch(
    name = "Keep history of left groups",
    description = "Keeps the chat history of groups and communities you leave, are removed from or that are disbanded.",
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

    dependsOn(nativeSignaturePatch, deadGroupsPatch)
    extendWith("extensions/extension.mpe")

    execute {
        registerApplied(PatchId.KEEP_HISTORY_OF_LEFT_GROUPS)
        fillBridge()
        val hooked = hookHistory() + hookChat() + hookLists() + hookLeaveDialogs()
        registerHooks(PatchId.KEEP_HISTORY_OF_LEFT_GROUPS, *hooked.toTypedArray())
        attachNezumiSettings("attachKeepLeftGroupHistory")
    }
}
