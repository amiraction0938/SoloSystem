package com.solosystem.app.updater

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import com.solosystem.app.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Preserves the original GitHub Releases update checker, APK downloader, and FileProvider installer,
 * exposing clean callbacks for themed dialogs, status indicators, and progress bars.
 */
class AppUpdater(
    private val activity: Activity,
    private val onStatusText: (String) -> Unit,
    private val onDownloadProgress: (Int?) -> Unit,
    private val onMessage: (title: String, message: String, isError: Boolean) -> Unit,
    private val onUpdateAvailable: (tag: String, onConfirm: () -> Unit) -> Unit
) {

    private val ui = Handler(Looper.getMainLooper())
    var pendingApk: File? = null
        private set

    private fun isNewer(remote: String, local: String): Boolean =
        VersionComparator.isNewer(remote, local)

    fun checkUpdate() {
        if (BuildConfig.REPO == "USERNAME/REPO") {
            onMessage(
                "بروزرسانی سیستم",
                "آدرس ریپو تنظیم نشده (فقط با بیلد گیتهاب کار می‌کنه)",
                true
            )
            return
        }
        ui.post {
            onStatusText("در حال بررسی...")
            onDownloadProgress(null)
        }
        thread {
            try {
                val conn = URL("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "SoloSystem-App")
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                if (conn.responseCode != 200) {
                    throw Exception("خطای سرور: ${conn.responseCode}")
                }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val tag = json.getString("tag_name")
                val assets = json.getJSONArray("assets")
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.getString("name")
                    if (name.endsWith(".apk") && !name.contains("debug")) {
                        apkUrl = a.getString("browser_download_url")
                        break
                    }
                }
                if (!isNewer(tag, BuildConfig.VERSION_NAME)) {
                    ui.post {
                        onStatusText("بررسی و نصب بروزرسانی")
                        onMessage("به‌روز هستی", "نسخه فعلی (${BuildConfig.VERSION_NAME}) آخرین نسخه است.", false)
                    }
                    return@thread
                }
                val resolvedUrl = apkUrl ?: throw Exception("فایل APK توی ریلیز پیدا نشد")
                ui.post {
                    onStatusText("بررسی و نصب بروزرسانی")
                    onUpdateAvailable(tag) { downloadApk(resolvedUrl) }
                }
            } catch (e: Exception) {
                ui.post {
                    onStatusText("بررسی و نصب بروزرسانی")
                    onDownloadProgress(null)
                    onMessage("خطا در بررسی بروزرسانی", e.message ?: "خطای نامشخص", true)
                }
            }
        }
    }

    fun downloadApk(url: String) {
        ui.post {
            onStatusText("در حال دانلود: 0%")
            onDownloadProgress(0)
        }
        thread {
            var conn: HttpURLConnection? = null
            try {
                val dir = File(activity.cacheDir, "updates")
                dir.mkdirs()
                val file = File(dir, "update.apk")
                if (file.exists()) file.delete()

                conn = URL(url).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "SoloSystem-App")
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                if (conn.responseCode != 200) {
                    throw Exception("سرور فایل رو نداد (کد ${conn.responseCode})")
                }
                val total = conn.contentLength.toLong()
                var read = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            if (total > 0) {
                                val pct = (read * 100 / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    ui.post {
                                        onStatusText("در حال دانلود: $pct%")
                                        onDownloadProgress(pct)
                                    }
                                }
                            }
                        }
                    }
                }
                // A truncated APK is the classic cause of "package appears to be invalid" at install time.
                if (total > 0 && read != total) {
                    file.delete()
                    throw Exception("دانلود ناقص موند ($read از $total بایت)؛ دوباره امتحان کن")
                }
                if (read < 100_000L) {
                    file.delete()
                    throw Exception("فایل دانلودشده APK معتبر نیست")
                }
                pendingApk = file
                ui.post {
                    onStatusText("بررسی و نصب بروزرسانی")
                    onDownloadProgress(null)
                    if (!activity.isFinishing && !activity.isDestroyed) installApk(file)
                }
            } catch (e: Exception) {
                ui.post {
                    onStatusText("بررسی و نصب بروزرسانی")
                    onDownloadProgress(null)
                    onMessage("دانلود ناموفق", e.message ?: "خطای نامشخص", true)
                }
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
    }

    // ---------- Pre-install validation ----------

    @Suppress("DEPRECATION")
    private fun certsOf(info: PackageInfo): Set<String> {
        val out = HashSet<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo ?: return out
            val signers = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            signers?.forEach { out.add(it.toCharsString()) }
        } else {
            info.signatures?.forEach { out.add(it.toCharsString()) }
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

    /**
     * Checks the downloaded APK against the installed app BEFORE handing it to the system installer.
     * Android only says "App not installed" for these cases; here the person gets the real reason.
     * Returns a Persian error message, or null when everything is fine (or could not be determined,
     * in which case the system installer gets the final say).
     */
    private fun preflightProblem(file: File): String? {
        return try {
            val pm = activity.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
            val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
                ?: return "فایل دانلودشده یک APK سالم نیست (خراب یا ناقص)"
            if (archive.packageName != activity.packageName) {
                return "این APK برای برنامهٔ دیگه‌ای ساخته شده (${archive.packageName})"
            }
            val installed = pm.getPackageInfo(activity.packageName, flags)
            if (versionCodeOf(archive) < versionCodeOf(installed)) {
                return "نسخهٔ دانلودشده از نسخهٔ نصب‌شده قدیمی‌تره (Downgrade) و اندروید نصبش نمی‌کنه"
            }
            val a = certsOf(archive)
            val b = certsOf(installed)
            if (a.isNotEmpty() && b.isNotEmpty() && a.intersect(b).isEmpty()) {
                return "امضای این نسخه با نسخهٔ نصب‌شده فرق داره، برای همین اندروید اجازهٔ آپدیت نمیده. " +
                    "یه بار برنامه رو حذف کن و نسخهٔ جدید رو نصب کن (توجه: پیشرفت بازی پاک میشه)"
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    fun installApk(file: File) {
        preflightProblem(file)?.let {
            onMessage("نصب انجام نمیشه", it, true)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            onMessage(
                "نیاز به دسترسی نصب",
                "اجازه نصب از این برنامه رو فعال کن، بعد دوباره دکمه بروزرسانی رو بزن",
                false
            )
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }
}
