package me.mudkip.moe_memos

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val shares = ArrayDeque<Map<String, Any?>>()
    private lateinit var channel: MethodChannel

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "moe_memos/share")
        channel.setMethodCallHandler { call, result ->
            when (call.method) {
                "take" -> result.success(shares.removeFirstOrNull())
                "release" -> {
                    val paths = call.arguments as? List<*>
                    val sharedCache = File(cacheDir, "incoming")
                    worker.execute {
                        paths?.filterIsInstance<String>()?.forEach { path ->
                            val file = File(path)
                            if (file.parentFile == sharedCache) file.delete()
                        }
                    }
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }
        enqueue(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        enqueue(intent)
    }

    private fun enqueue(intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_PROCESS_TEXT)) return
        val text = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))?.toString()
        @Suppress("DEPRECATION")
        val uris = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        } else {
            listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }
        worker.execute {
            val files = uris.take(12).mapNotNull(::copySharedFile)
            runOnUiThread {
                shares.addLast(mapOf("text" to text, "files" to files))
                channel.invokeMethod("incoming", null)
            }
        }
    }

    private fun copySharedFile(uri: Uri): Map<String, String>? {
        if (uri.scheme != "content") return null
        val directory = File(cacheDir, "incoming").apply { mkdirs() }
        val target = File.createTempFile("share-", ".bin", directory)
        try {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?.replace('/', '_')?.replace('\\', '_')?.take(256) ?: "Attachment"
            val input = contentResolver.openInputStream(uri) ?: throw IOException("Missing stream")
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var size = 0
                    while (true) {
                        val read = source.read(buffer)
                        if (read == -1) break
                        size += read
                        if (size > 24 * 1024 * 1024) throw IOException("Attachment exceeds size limit")
                        output.write(buffer, 0, read)
                    }
                }
            }
            return mapOf("name" to name, "path" to target.path)
        } catch (_: Exception) {
            target.delete()
            return null
        }
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        channel.setMethodCallHandler(null)
        worker.shutdown()
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
