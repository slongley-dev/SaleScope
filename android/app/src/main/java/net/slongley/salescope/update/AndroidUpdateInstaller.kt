package net.slongley.salescope.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

internal data class ApkIdentity(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    val signers: Set<String>,
)

internal fun verifyIdentity(installed: ApkIdentity, candidate: ApkIdentity, version: SemVer) {
    if (candidate.packageName != installed.packageName) throw UpdateFailure("APK принадлежит другому приложению.")
    if (candidate.versionCode <= installed.versionCode || candidate.versionName?.let(SemVer::parse) != version) {
        throw UpdateFailure("Версия APK не соответствует обновлению.")
    }
    if (candidate.signers.isEmpty() || installed.signers != candidate.signers) {
        throw UpdateFailure("Подпись APK не совпадает с подписью установленного SaleScope.")
    }
}

internal class AndroidUpdateInstaller(private val context: Context) {
    private val packages get() = context.packageManager
    private val directory get() = File(context.cacheDir, "updates")
    val apk get() = File(directory, "update.apk")

    fun prepare(): File {
        if (!directory.exists() && !directory.mkdirs()) throw UpdateFailure("Не удалось создать каталог обновления.")
        return apk
    }

    fun clear() { apk.delete() }

    @Suppress("DEPRECATION")
    fun verify(file: File, release: UpdateRelease) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = packages.getPackageInfo(context.packageName, flags).identity()
        val candidate = packages.getPackageArchiveInfo(file.absolutePath, flags)?.identity()
            ?: throw UpdateFailure("Android не распознал загруженный APK.")
        verifyIdentity(installed, candidate, release.version)
    }

    fun isAllowed(): Boolean = packages.canRequestPackageInstalls()

    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))

    @Suppress("DEPRECATION")
    fun installIntent(): Intent {
        if (!apk.isFile) throw UpdateFailure("Файл обновления недоступен. Скачайте его заново.")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        return Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.identity(): ApkIdentity {
        val certificates = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
        return ApkIdentity(
            packageName, PackageInfoCompat.getLongVersionCode(this), versionName,
            certificates.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }.toSet(),
        )
    }
}
