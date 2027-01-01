package id.workspace.multiai.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import id.workspace.multiai.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String = ""
)

object AppUpdater {
    private class UpdateException(message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true }
    private val hexRegex = Regex("^[0-9a-fA-F]{64}$")

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun fetchManifest(settings: AppSettings): Result<UpdateManifest> =
        fetchManifest(settings.updateManifestUrl.ifBlank { AppSettings().updateManifestUrl })

    suspend fun fetchManifest(url: String): Result<UpdateManifest> = withContext(Dispatchers.IO) {
        try {
            val cleanUrl = url.trim()
            if (!cleanUrl.startsWith("https://")) {
                throw UpdateException("Update service unavailable")
            }
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "Slotra-Android/${BuildConfig.VERSION_NAME}")
                .header("Accept", "application/json, */*")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw UpdateException("HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val manifest = try {
                    json.decodeFromString<UpdateManifest>(body)
                } catch (_: Exception) {
                    throw UpdateException("Invalid update response")
                }
                Result.success(manifest)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpdateException) {
            Result.failure(e)
        } catch (_: Exception) {
            Result.failure(UpdateException("Network error"))
        }
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        manifest: UpdateManifest,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var outFile: File? = null
        try {
            if (!hexRegex.matches(manifest.sha256.trim())) {
                throw UpdateException("Invalid checksum metadata")
            }
            val cleanApkUrl = manifest.apkUrl.trim()
            if (!cleanApkUrl.startsWith("https://")) {
                throw UpdateException("Invalid download configuration")
            }

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val targetFile = File(updatesDir, "update-${manifest.versionCode}.apk").also {
                if (it.exists()) it.delete()
                outFile = it
            }

            val req = Request.Builder()
                .url(cleanApkUrl)
                .header("User-Agent", "Slotra-Android/${BuildConfig.VERSION_NAME}")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw UpdateException("HTTP ${resp.code}")
                val body = resp.body ?: throw UpdateException("Empty download response")
                val total = body.contentLength()
                val digest = MessageDigest.getInstance("SHA-256")
                var readTotal = 0L

                body.byteStream().use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buf = ByteArray(16384)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            readTotal += n
                            if (total > 0) {
                                onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(manifest.sha256.trim(), ignoreCase = true)) {
                    targetFile.delete()
                    throw UpdateException("SHA-256 mismatch")
                }
            }
            Result.success(targetFile)
        } catch (e: CancellationException) {
            outFile?.let { if (it.exists()) it.delete() }
            throw e
        } catch (e: UpdateException) {
            outFile?.let { if (it.exists()) it.delete() }
            Result.failure(e)
        } catch (_: Exception) {
            outFile?.let { if (it.exists()) it.delete() }
            Result.failure(UpdateException("Download failed"))
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }
}
