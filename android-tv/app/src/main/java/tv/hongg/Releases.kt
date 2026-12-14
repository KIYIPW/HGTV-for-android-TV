package tv.hongg

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest

data class Release(val tag: String, val notes: String, val url: String, val digest: String, val size: Long)

class Releases(private val context: Context, private val repo: String) {
    private val api = web(120000)

    suspend fun latest(): Release? {
        val body = api.text("https://api.github.com/repos/$repo/releases/latest",limit = 1024 * 1024)
        val info = json.parseToJsonElement(body).jsonObject
        val tag = info.getValue("tag_name").jsonPrimitive.content
        require(tag.matches(Regex("v[0-9]+")))
        if (tag.drop(1).toLong() <= BuildConfig.VERSION_CODE) return null
        val apk = info.getValue("assets").jsonArray.map { it.jsonObject }
            .single { it["name"]?.jsonPrimitive?.content == "HonggTV.apk" }
        val url = apk.getValue("browser_download_url").jsonPrimitive.content
        require(url == "https://github.com/$repo/releases/download/$tag/HonggTV.apk")
        val size = apk.getValue("size").jsonPrimitive.long
        require(size in 1..268435456L)
        val digest = apk.getValue("digest").jsonPrimitive.content
        require(digest.matches(Regex("sha256:[a-f0-9]{64}")))
        return Release(tag, info["body"]?.jsonPrimitive?.content.orEmpty().take(500), url, digest.drop(7), size)
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val certificates = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return requireNotNull(certificates).map { it.toByteArray().sha256() }.toSet().also { require(it.isNotEmpty()) }
    }

    @Suppress("DEPRECATION")
    suspend fun download(release: Release): Intent = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        if (!pm.canRequestPackageInstalls()) {
            return@withContext Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
        }
        val folder = File(context.cacheDir, "installer").apply { mkdirs() }
        val file = File(folder,"HonggTV-${release.tag}.apk")
        val temp = File.createTempFile("download", ".apk",folder)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            api.read(release.url).use { response ->
                val input = response.byteStream()
                temp.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var count = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        require(count <= release.size)
                        digest.update(buffer,0,n)
                        output.write(buffer,0,n)
                    }
                    require(count == release.size)
                }
            }
            require(digest.digest().joinToString("") { "%02x".format(it) } == release.digest)
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val archive = requireNotNull(pm.getPackageArchiveInfo(temp.path, flags))
            val installed = pm.getPackageInfo(context.packageName,flags)
            require(archive.packageName == installed.packageName && archive.versionCode > installed.versionCode)
            require(archive.versionCode.toString() == release.tag.drop(1))
            require(signers(archive) == signers(installed))
            check(temp.renameTo(file))
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } finally {
            temp.delete()
        }
    }
}
