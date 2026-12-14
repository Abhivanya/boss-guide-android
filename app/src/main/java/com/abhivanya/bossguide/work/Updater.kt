package com.abhivanya.bossguide.work

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.abhivanya.bossguide.BuildConfig
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.net.Http
import com.abhivanya.bossguide.net.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

data class UpdateInfo(val versionCode: Long, val versionName: String, val apkUrl: String)

/**
 * Settings → About → Check for updates. scripts/publish-apk.sh puts bossguide.apk and
 * version.json on the "apk" branch. A newer build is downloaded and handed to Android's
 * installer, which updates the app in place: jobs, settings and the sign-in are kept.
 *
 * Before handing it over, the APK is checked: same package, same signing key, higher version.
 * Anything else would fail to update (or install as a second app), so it is refused here.
 */
class Updater(private val context: Context) {
    private val base = "https://raw.githubusercontent.com/${BuildConfig.UPDATE_REPO}/apk"

    suspend fun check(): UpdateInfo? {
        val json = try {
            Http.getJson("$base/version.json?t=${System.currentTimeMillis()}", null, "UPDATE")
        } catch (e: ApiException) {
            throw ApiException("UPDATE", if (e.httpStatus == 404) "No published build was found at ${BuildConfig.UPDATE_REPO} (branch apk). Run scripts/publish-apk.sh, and make sure the repository is public." else "Could not check for updates: ${e.message}")
        }
        val code = (json["versionCode"] as? JsonPrimitive)?.longOrNull ?: return null
        if (code <= BuildConfig.VERSION_CODE) return null
        return UpdateInfo(code, json.str("versionName") ?: "1.0.$code", "$base/${json.str("apk") ?: "bossguide.apk"}")
    }

    suspend fun download(info: UpdateInfo, progress: (Float) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "bossguide-${info.versionCode}.apk")
        val response = Http.execute(Request.Builder().url(info.apkUrl).get().build())
        response.use {
            if (!it.isSuccessful) throw ApiException("UPDATE", "The download failed (HTTP ${it.code}).")
            val body = it.body ?: throw ApiException("UPDATE", "The download was empty.")
            val total = body.contentLength().takeIf { n -> n > 0 } ?: -1L
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        if (total > 0) progress(read.toFloat() / total)
                    }
                }
            }
        }
        verify(file)
        file
    }

    /** Refuses an APK Android would not accept as an update of this app. */
    private fun verify(file: File) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: throw ApiException("UPDATE", "The downloaded file is not a valid APK.")
        if (archive.packageName != context.packageName) throw ApiException("UPDATE", "That APK is a different app (${archive.packageName}). Not installing.")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (signer(archive) != signer(installed)) {
            throw ApiException("UPDATE", "That APK is signed with a different key, so Android would refuse to update and ask to uninstall first. Not installing. Publish with keystore/bossguide.keystore.")
        }
        val newCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else @Suppress("DEPRECATION") archive.versionCode.toLong()
        if (newCode <= BuildConfig.VERSION_CODE) throw ApiException("UPDATE", "That build is not newer than the one installed.")
    }

    @Suppress("DEPRECATION")
    private fun signer(info: PackageInfo): String {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        val first = signatures?.firstOrNull() ?: return ""
        return MessageDigest.getInstance("SHA-256").digest(first.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** True when Android lets this app open the installer; otherwise opens the switch for it. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun install(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
