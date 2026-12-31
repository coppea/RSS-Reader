package cn.coppea.rssreader.feature.update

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
import java.util.Locale

/**
 * APK verification and system installer helpers for the in-app updater.
 */
object UpdateInstaller {
    const val APK_MIME = "application/vnd.android.package-archive"

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Returns null when the APK matches the expected package, version code and signer of the
     * currently installed app; otherwise a user-facing error message.
     */
    fun verifyApk(
        context: Context,
        apkFile: File,
        expectedPackage: String,
        expectedVersionCode: Int,
    ): String? {
        val pm = context.packageManager
        val archive = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Throwable) {
            null
        } ?: return "安装包无法解析"
        if (archive.packageName != expectedPackage) return "安装包包名不匹配"
        val code = PackageInfoCompat.getLongVersionCode(archive).toInt()
        if (expectedVersionCode > 0 && code != expectedVersionCode) {
            return "安装包版本号不匹配（$code）"
        }
        val archiveCerts = signerDigests(archive) ?: return "无法读取安装包签名"
        val installed = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Throwable) {
            null
        } ?: return "无法读取当前应用签名"
        val installedCerts = signerDigests(installed) ?: return "无法读取当前应用签名"
        if (archiveCerts.isEmpty() || archiveCerts != installedCerts) {
            return "安装包签名与当前应用不一致"
        }
        return null
    }

    private fun signerDigests(info: PackageInfo): Set<String>? {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        if (signatures.isNullOrEmpty()) return null
        return signatures.map { sig ->
            MessageDigest.getInstance("SHA-256")
                .digest(sig.toByteArray())
                .joinToString("") { String.format(Locale.US, "%02x", it) }
        }.toSet()
    }
}
