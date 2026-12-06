package app.morphe.patches.zalo.backup

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.stringOption

@Suppress("unused")
val googleDriveBackupPatch = bytecodePatch(
    name = "Google Drive Full Backup",
    description = "Sao lưu toàn bộ tin nhắn, hình ảnh và tệp tin Zalo lên Google Drive."
) {
    compatibleWith("com.zing.zalo"("26.11.01"))

    val backupFolderName by stringOption(
        key = "backupFolderName",
        default = "Zalo_Full_Backup",
        title = "Tên thư mục trên Google Drive",
        description = "Thư mục gốc lưu trữ bản sao lưu trên Google Drive."
    )

    // Nhúng thư viện extension xử lý OAuth2 và Drive API v3
    extendWith("extensions/zalo-backup.mpe")

    execute {
        // 1. Hook vào Activity cài đặt của Zalo để chèn tùy chọn "Sao lưu lên Google Drive"
        settingsMenuFingerprint.method.addInstruction(
            0,
            """
            const-string v0, "$backupFolderName"
            invoke-static {p0, v0}, Lapp/morphe/extension/zalo/backup/DriveBackupManager;->initMenu(Landroid/app/Activity;Ljava/lang/String;)V
            """.trimIndent()
        )

        // 2. Hook vào trình quản lý tệp/ảnh nhận được để tự động đẩy lên hàng đợi đồng bộ
        mediaDownloadCompleteFingerprint.method.addInstruction(
            0,
            "invoke-static {p1}, Lapp/morphe/extension/zalo/backup/DriveBackupManager;->enqueueMediaFile(Ljava/io/File;)V"
        )
    }
}