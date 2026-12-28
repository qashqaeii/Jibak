package ir.jibik.app

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Verified, pinned upstream Telegram TinyASR model assets. Downloads once.
 * Git blob SHA-1 covers exact compressed bytes including the git blob length header.
 * Files are private to the application and are only used for on-device inference.
 */
internal object TinyAsrAssets {
    private const val REV = "39021c5372df3d311c9968583c60331e03ab097b"
    private const val BASE = "https://raw.githubusercontent.com/dkaraush/tinyasr/$REV/models/"
    private data class Asset(val remote: String, val local: String, val bytes: Long, val gitSha: String, val maxRaw: Long)
    private val ASR = Asset("fa.tzf.gz", "fa.tzf", 35_815_700, "548616f1c77cf1bc24e23b851b1d4f83310f2871", 100_000_000)
    private val VAD = Asset("silero_vad.onnx.gz", "silero_vad.onnx", 1_936_861, "a7c248644718ed29544de783889463a292995045", 10_000_000)

    data class Ready(val model: String, val vad: String)

    fun ensure(context: Context, progress: (Int) -> Unit = {}): Ready {
        val dir = File(context.noBackupFilesDir, "tinyasr-v10").also { it.mkdirs() }
        val stamp = File(dir, ".verified-$REV")
        val model = File(dir, ASR.local)
        val vad = File(dir, VAD.local)
        if (stamp.isFile && model.length() > 1_000_000 && vad.length() > 100_000) {
            progress(100)
            return Ready(model.absolutePath, vad.absolutePath)
        }
        stamp.delete()
        try {
            download(dir, ASR) { progress((it * 90).toInt()) }
            download(dir, VAD) { progress(90 + (it * 10).toInt()) }
            check(stamp.writeText(REV).let { true })
            progress(100)
            return Ready(model.absolutePath, vad.absolutePath)
        } catch (error: Exception) {
            stamp.delete()
            model.delete()
            vad.delete()
            throw error
        }
    }

    private fun download(dir: File, asset: Asset, progress: (Double) -> Unit) {
        val packed = File(dir, asset.remote + ".part")
        val unpacked = File(dir, asset.local + ".part")
        packed.delete()
        unpacked.delete()
        val url = URL(BASE + asset.remote)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 35_000
            instanceFollowRedirects = false
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "Model download failed: HTTP ${connection.responseCode}" }
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update("blob ${asset.bytes}\u0000".toByteArray(Charsets.UTF_8))
            var received = 0L
            connection.inputStream.use { source ->
                packed.outputStream().use { target ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        received += count
                        check(received <= asset.bytes) { "Model exceeds pinned size" }
                        digest.update(buffer, 0, count)
                        target.write(buffer, 0, count)
                        progress(received.toDouble() / asset.bytes)
                    }
                }
            }
            check(received == asset.bytes) { "Model download incomplete" }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual.equals(asset.gitSha, ignoreCase = true)) { "Pinned model checksum mismatch" }
            var rawBytes = 0L
            GZIPInputStream(packed.inputStream()).use { source ->
                unpacked.outputStream().use { target ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        rawBytes += n
                        check(rawBytes <= asset.maxRaw) { "Uncompressed model exceeds safety limit" }
                        target.write(buffer, 0, n)
                    }
                }
            }
            check(rawBytes > 100_000) { "Empty or invalid model" }
            check(unpacked.renameTo(File(dir, asset.local))) { "Unable to finalize model file" }
        } finally {
            connection.disconnect()
            packed.delete()
            unpacked.delete()
        }
    }
}
