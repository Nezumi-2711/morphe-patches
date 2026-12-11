package app.template.patches.zalo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.mutableClassDefBy
import com.android.tools.smali.dexlib2.Opcode

private const val ZDS_ACTION_BAR = "Lcom/zing/zalo/zdesign/component/header/ZdsActionBar;"

@Suppress("unused")
val modernHeaderPatch = patch(
    name = "Modern header",
    description = "Modern main-screen header: flat theme background (optional liquid glass), " +
        "the Zalo wordmark and a search bar that folds away while the list scrolls. " +
        "Can be switched off in Nezumi Settings.",
    // Off by default until it has had more testing on devices.
    default = false,
) {
    compatibleWith(Compatibility(
        name = "Zalo",
        packageName = "com.zing.zalo",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0x0068FF,
        targets = listOf(AppTarget(version = "26.11.01")),
    ))

    dependsOn(nativeSignaturePatch)
    extendWith("extensions/extension.mpe")

    execute {
        registerApplied(PatchId.MODERN_HEADER)

        // The pager also covers the action bar, so content can scroll behind the header.
        installPagerHeightHook(PatchId.MODERN_HEADER)
        // Dark status bar icons over the light header.
        installMainStatusBarHook(PatchId.MODERN_HEADER)
        // Background, search row and title row, before onCreateView returns MainTabFrameLayout.
        hookMainTabCreated(PatchId.MODERN_HEADER, "$MODERN_HEADER->install(Landroid/view/View;)V")

        hookSubScreenHeaders()

        attachNezumiSettings("attachModernHeader")
    }
}

/**
 * Sub-screen headers (settings, profile, ...): after ZdsActionBar(Context, AttributeSet), the
 * constructor layouts inflate with, a blue header is restyled with Zalo's white header style through
 * the bar's own style method f(Context, int), the one that applies a ZdsActionBar style resource.
 * Hooked here rather than at the end of the 3-argument constructor, whose registers no longer hold
 * `this` by then.
 */
private fun hookSubScreenHeaders() {
    val bar = mutableClassDefBy(ZDS_ACTION_BAR)
    val constructor = bar.methods.single {
        it.name == "<init>" && it.parameterTypes == listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;")
    }
    val restyle = bar.methods.single {
        it.parameterTypes == listOf("Landroid/content/Context;", "I") && it.returnType == "V" && it.name != "<init>"
    }
    val implementation = constructor.implementation!!
    val last = implementation.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
    // One free local; p0..p2 (this, context, attrs) are only read by this short constructor.
    check(last >= 0 && implementation.registerCount >= 4)
    constructor.addInstructionsWithLabels(last, """
        invoke-static {p0, p2}, $MODERN_HEADER->zdsHeaderStyle(Landroid/view/View;Landroid/util/AttributeSet;)I
        move-result v0
        if-eqz v0, :keep
        invoke-virtual {p0, p1, v0}, $ZDS_ACTION_BAR->${restyle.name}(Landroid/content/Context;I)V
        invoke-static {p0}, $MODERN_HEADER->restyleZdsButtons(Landroid/view/View;)V
        :keep
        nop
    """.trimIndent())
}
