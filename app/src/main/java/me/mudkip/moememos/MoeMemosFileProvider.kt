package me.mudkip.moememos

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

class MoeMemosFileProvider: FileProvider(
    R.xml.file_paths
) {
    companion object {
        fun getImageUri(context: Context): Uri {
            val directory = File(context.cacheDir, "images")
            directory.mkdirs()

            val file = File.createTempFile("capture_picture_", ".jpg", directory)
            val authority = context.packageName + ".fileprovider"
            return getUriForFile(context, authority, file)
        }

        fun getFileUri(context: Context, file: File, displayName: String): Uri {
            val authority = context.packageName + ".fileprovider"
            return getUriForFile(context, authority, file, displayName)
        }
    }

    override fun getType(uri: Uri): String? {
        val fromProvider = super.getType(uri)
        if (!fromProvider.isNullOrBlank()) {
            return fromProvider
        }
        val extension = MimeTypeMap.getFileExtensionFromUrl(uri.toString()).lowercase()
        if (extension.isBlank()) {
            return null
        }
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
    }
}
