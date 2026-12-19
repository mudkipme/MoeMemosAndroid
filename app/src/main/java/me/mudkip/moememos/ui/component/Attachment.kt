package me.mudkip.moememos.ui.component

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Attachment
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.skydoves.sandwich.ApiResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.mudkip.moememos.MoeMemosFileProvider
import me.mudkip.moememos.R
import me.mudkip.moememos.data.local.entity.ResourceEntity
import me.mudkip.moememos.data.model.ResourceRepresentable
import me.mudkip.moememos.ext.string
import me.mudkip.moememos.viewmodel.LocalMemos
import me.mudkip.moememos.viewmodel.LocalUserState
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File

@Composable
fun Attachment(
    resource: ResourceRepresentable,
    onRemove: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val memosViewModel = LocalMemos.current
    val userStateViewModel = LocalUserState.current
    AttachmentActions(
        filename = resource.filename.ifBlank { "attachment" },
        mimeType = resolveMimeType(resource),
        onRemove = onRemove
    ) {
        val file = resolveAttachmentFile(context, resource, userStateViewModel.okHttpClient) { identifier, uri ->
            if (memosViewModel.cacheResourceFile(identifier, uri) is ApiResponse.Success) {
                memosViewModel.getResourceById(identifier)
            } else {
                null
            }
        }
        checkNotNull(file)
    }
}

@Composable
internal fun AttachmentActions(
    filename: String,
    mimeType: String,
    onRemove: (() -> Unit)? = null,
    resolveFile: suspend () -> File
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pendingSave by rememberSaveable { mutableStateOf<File?>(null) }

    fun runAction(errorMessage: Int, action: suspend () -> Unit) {
        menuExpanded = false
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.d(e)
                Toast.makeText(context, errorMessage, Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    val createDocument = remember(mimeType) { CreateDocument(mimeType) }
    val saveLauncher = rememberLauncherForActivityResult(createDocument) { destination ->
        val file = pendingSave
        pendingSave = null
        if (file != null && destination != null) {
            runAction(R.string.failed_to_save_attachment) {
                withContext(Dispatchers.IO) {
                    file.inputStream().use { input ->
                        checkNotNull(context.contentResolver.openOutputStream(destination)).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                Toast.makeText(context, R.string.attachment_saved, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun share() = runAction(R.string.failed_to_open_attachment) {
        val fileUri = MoeMemosFileProvider.getFileUri(context, resolveFile(), filename)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, fileUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, filename, fileUri)
        }
        context.startActivity(Intent.createChooser(shareIntent, null))
    }

    Box {
        AttachmentChip(
            filename = filename,
            enabled = !busy,
            onClick = { if (onRemove == null) share() else menuExpanded = true },
            onLongClick = { menuExpanded = true }
        )
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
        ) {
            DropdownMenuItem(
                text = { Text(R.string.share.string) },
                onClick = ::share,
                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) }
            )
            DropdownMenuItem(
                text = { Text(R.string.save_as.string) },
                onClick = {
                    runAction(R.string.failed_to_save_attachment) {
                        pendingSave = resolveFile()
                        saveLauncher.launch(filename)
                    }
                },
                leadingIcon = { Icon(Icons.Outlined.Save, contentDescription = null) }
            )
            if (onRemove != null) {
                DropdownMenuItem(
                    text = { Text(R.string.remove.string) },
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    },
                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) }
                )
            }
        }
    }
}

@Composable
private fun AttachmentChip(
    filename: String,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = AssistChipDefaults.Height)
            .clip(AssistChipDefaults.shape)
            .border(AssistChipDefaults.assistChipBorder(enabled), AssistChipDefaults.shape)
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClickLabel = R.string.more_options.string,
                onLongClick = onLongClick
            )
            .padding(start = 8.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val iconModifier = Modifier.size(AssistChipDefaults.IconSize)
        if (enabled) {
            Icon(
                Icons.Outlined.Attachment,
                contentDescription = R.string.attachment.string,
                modifier = iconModifier,
                tint = MaterialTheme.colorScheme.primary
            )
        } else {
            CircularProgressIndicator(modifier = iconModifier, strokeWidth = 2.dp)
        }
        Text(filename, style = MaterialTheme.typography.labelLarge)
    }
}

private suspend fun resolveAttachmentFile(
    context: Context,
    resource: ResourceRepresentable,
    okHttpClient: OkHttpClient,
    cacheCanonical: suspend (resourceIdentifier: String, downloadedUri: Uri) -> ResourceEntity?
): File? {
    existingLocalFile(resource)?.let { return it }

    val uri = resource.uri.toUri()
    if (uri.scheme != "http" && uri.scheme != "https") {
        return null
    }

    val downloaded = downloadAttachment(context, okHttpClient, resource.uri, resource.filename) ?: return null
    val resourceEntity = resource as? ResourceEntity ?: return downloaded

    val cached = cacheCanonical(resourceEntity.identifier, downloaded.toUri())
    val canonical = cached?.localUri
        ?.toUri()
        ?.takeIf { it.scheme == "file" }
        ?.path
        ?.let(::File)
        ?.takeIf { it.exists() }

    downloaded.delete()
    return canonical
}

private fun existingLocalFile(resource: ResourceRepresentable): File? {
    val local = (resource.localUri ?: resource.uri).toUri()
    if (local.scheme != "file") {
        return null
    }
    val path = local.path ?: return null
    return File(path).takeIf { it.exists() }
}

private suspend fun downloadAttachment(
    context: Context,
    okHttpClient: OkHttpClient,
    url: String,
    filename: String
): File? = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(url).get().build()
    okHttpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            return@withContext null
        }
        val body = response.body
        val dir = File(context.cacheDir, "image_cache").also { it.mkdirs() }
        val suffix = "_${sanitizeFilename(filename.ifBlank { "attachment" })}"
        val target = File.createTempFile("attachment_", suffix, dir)
        body.byteStream().use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        target
    }
}

private fun sanitizeFilename(filename: String): String {
    return filename.replace(Regex("[^A-Za-z0-9._-]"), "_")
}

private fun resolveMimeType(resource: ResourceRepresentable): String {
    resource.mimeType?.takeIf { it.isNotBlank() }?.let { return it }
    val extension = resource.filename.substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
}
