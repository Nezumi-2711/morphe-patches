package app.template.patches.zalo

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val GROUP_CACHE = "Lj6c;"
private const val DEAD_GROUP_MESSAGE_ID = "Lcom/zing/zalo/data/entity/chat/message/MessageId;"

// The deleted-group store (26.12.01: gj7.i(threadId, type, Z)): a group was disbanded or left.
private object DeletedGroupRecordFingerprint : Fingerprint(
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;", "Z"),
    filters = listOf(
        string("current_user_uid"),
        string("thread_id"),
        string("thread_info"),
        string("tbl_deleted_group_info"),
    ),
)

// The message repository's insertion filter (26.12.01: xng.e(h04)), true = drop. It has no strings
// of its own: match its delete-marker map lookup and id comparison, in the "MessageRepository" class.
private object InsertionFilterFingerprint : Fingerprint(
    returnType = "Z",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("L"),
    filters = listOf(
        methodCall(definingClass = "Ljava/util/Map;", name = "get"),
        methodCall(definingClass = DEAD_GROUP_MESSAGE_ID),
    ),
    custom = { _, classDef ->
        classDef.methods.any { method ->
            method.implementation?.instructions?.any {
                ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "MessageRepository"
            } == true
        }
    },
)

/**
 * Hidden dependency of the patches that hold back what the app would otherwise tell the server or
 * record about a message: remembers disbanded/left groups and drops their resent messages, so a
 * deleted group does not come back. See the extension class DeadGroups.
 */
internal val deadGroupsPatch = patch {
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
        check(DeletedGroupRecordFingerprint.matchAll(1..1).size == 1)
        check(InsertionFilterFingerprint.matchAll(1..1).size == 1)
        val record = DeletedGroupRecordFingerprint.method
        val filter = InsertionFilterFingerprint.method

        // DeadGroups calls j6c.e(threadId) by reflection: null means the user is not in the group.
        // The store itself uses that lookup, which guards against the name moving to something else.
        val groupLookup = record.implementation!!.instructions
            .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
            .filter { it.definingClass == GROUP_CACHE && it.name == "e" }
        check(groupLookup.isNotEmpty()) { "The deleted-group store no longer calls $GROUP_CACHE->e" }
        check(classDefBy(GROUP_CACHE).methods.any {
            it.name == "e" && it.parameterTypes == listOf("Ljava/lang/String;") &&
                it.returnType == groupLookup.first().returnType &&
                AccessFlags.PUBLIC.isSet(it.accessFlags) && AccessFlags.STATIC.isSet(it.accessFlags)
        }) { "$GROUP_CACHE has no public static group lookup e(String)" }

        // DeadGroups reads message.b (MessageId) and its owner thread id MessageId.c by reflection.
        val message = filter.parameterTypes.single().toString()
        check(classDefBy(message).fields.any {
            it.name == "b" && it.type == DEAD_GROUP_MESSAGE_ID && AccessFlags.PUBLIC.isSet(it.accessFlags)
        }) { "$message has no public MessageId b" }
        check(classDefBy(DEAD_GROUP_MESSAGE_ID).fields.any {
            it.name == "c" && it.type == "Ljava/lang/String;" && AccessFlags.PUBLIC.isSet(it.accessFlags)
        }) { "MessageId has no public String c" }

        // p0 may be above v15, so pass it with the range form.
        check(record.implementation!!.registerCount > record.parameterTypes.size)
        record.addInstructions(0, "invoke-static/range {p0 .. p0}, $DEAD_GROUPS->record(Ljava/lang/String;)V")
        filter.returnEarlyIf(
            "invoke-static/range {p1 .. p1}, $DEAD_GROUPS->isDeadGroupMessage(Ljava/lang/Object;)Z",
            "const/4 v0, 0x1\nreturn v0",
        )
        registerHooks(PatchId.HIDE_DELIVERY_RECEIPTS, record, filter)
    }
}
