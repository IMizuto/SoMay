package vn.somay

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String,
)

class Updater(private val context: Context) {
    private val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
    private val sha256Regex = Regex("[0-9a-fA-F]{64}")

    fun isConfigured(): Boolean {
        val url = BuildConfig.UPDATE_FEED_URL.trim()
        return url.startsWith("https://") && !url.contains("/OWNER/")
    }

    fun readyApk(info: UpdateInfo): File? {
        val file = File(updateDir, "somay-${info.versionCode}.apk")
        if (!file.isFile || file.length() == 0L) return null
        return if (sha256Hex(file).equals(info.sha256, ignoreCase = true)) file else null
    }

    fun clearCache() {
        updateDir.listFiles()?.forEach(File::delete)
    }

    suspend fun checkForUpdate(): UpdateInfo? {
        require(isConfigured()) {
            "Chưa gắn địa chỉ cập nhật trong gradle.properties (somay.updateUrl)."
        }
        val body = openHttps(BuildConfig.UPDATE_FEED_URL) { conn ->
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_FEED_BYTES) { "Tệp thông tin phiên bản quá lớn." }
                    out.write(buf, 0, n)
                }
            }
            out.toString(Charsets.UTF_8.name())
        }
        val obj = JSONObject(body)
        val versionCode = obj.getInt("versionCode")
        val versionName = obj.getString("versionName").trim()
        val apkUrl = obj.getString("apkUrl").trim()
        val sha256 = obj.getString("sha256").trim()
        val notes = obj.optString("notes", "").trim()
        require(versionCode > 0 && versionName.isNotBlank()) { "Thông tin phiên bản không hợp lệ." }
        require(apkUrl.startsWith("https://")) { "Liên kết tải bản cập nhật phải dùng HTTPS." }
        require(sha256Regex.matches(sha256)) { "Thiếu mã kiểm tra SHA-256 hợp lệ." }
        if (versionCode <= BuildConfig.VERSION_CODE) return null
        return UpdateInfo(versionCode, versionName, apkUrl, sha256, notes)
    }

    suspend fun downloadAndVerify(info: UpdateInfo, onProgress: (Float?) -> Unit): File {
        readyApk(info)?.let {
            onProgress(1f)
            return it
        }
        clearCache()
        val temp = File(updateDir, "download-${info.versionCode}.tmp")
        val target = File(updateDir, "somay-${info.versionCode}.apk")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            openHttps(info.apkUrl) { conn ->
                val totalLength = conn.contentLengthLong.takeIf { it > 0L }
                var copied = 0L
                conn.inputStream.use { input ->
                    temp.outputStream().buffered().use { output ->
                        val buf = ByteArray(DEFAULT_BUFFER_SIZE * 2)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            copied += n
                            require(copied <= MAX_APK_BYTES) { "Tệp cài đặt vượt quá giới hạn cho phép." }
                            digest.update(buf, 0, n)
                            output.write(buf, 0, n)
                            onProgress(totalLength?.let { (copied.toFloat() / it).coerceIn(0f, 1f) })
                        }
                    }
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            require(actualHash.equals(info.sha256, ignoreCase = true)) {
                "Tệp cập nhật bị hỏng hoặc không khớp mã kiểm tra."
            }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Không lưu được tệp cài đặt." }
            onProgress(1f)
            return target
        } catch (failure: Exception) {
            temp.delete()
            throw failure
        }
    }

    fun installApk(apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        return true
    }

    private suspend fun <T> openHttps(startUrl: String, block: suspend (HttpURLConnection) -> T): T {
        var current = startUrl
        repeat(MAX_REDIRECTS) {
            require(current.startsWith("https://")) { "Chỉ hỗ trợ kết nối HTTPS an toàn." }
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/json, application/octet-stream")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val next = conn.getHeaderField("Location") ?: error("Máy chủ chuyển hướng thiếu địa chỉ.")
                    current = URL(URL(current), next).toString()
                    conn.disconnect()
                } else {
                    require(code in 200..299) { "Máy chủ phản hồi lỗi ($code)." }
                    return block(conn)
                }
            } finally {
                conn.disconnect()
            }
        }
        error("Chuyển hướng quá nhiều lần.")
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

private const val MAX_FEED_BYTES = 64L * 1024
private const val MAX_APK_BYTES = 100L * 1024 * 1024
private const val MAX_REDIRECTS = 5
