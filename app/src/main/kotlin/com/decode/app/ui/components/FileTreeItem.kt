package com.decode.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale

data class FileTreeNode(
    val file: File,
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val depth: Int,
    val sizeBytes: Long = 0L,
    val childrenCount: Int = 0,
    val isExpanded: Boolean = false
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileTreeItem(
    node: FileTreeNode,
    isSelected: Boolean = false,
    onToggleExpand: (FileTreeNode) -> Unit,
    onFileClick: (FileTreeNode) -> Unit,
    onLongClick: ((FileTreeNode) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val bgColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        Color.Transparent
    }

    val (iconVector, iconTint) = resolveNodeIconAndTint(node)
    val indentPadding = (node.depth * 16).coerceAtMost(160).dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .combinedClickable(
                onClick = {
                    if (node.isDirectory) {
                        onToggleExpand(node)
                    } else {
                        onFileClick(node)
                    }
                },
                onLongClick = { onLongClick?.invoke(node) }
            )
            .padding(start = 8.dp + indentPadding, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (node.isDirectory) {
            Icon(
                imageVector = if (node.isExpanded) {
                    Icons.Default.KeyboardArrowDown
                } else {
                    Icons.AutoMirrored.Filled.KeyboardArrowRight
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        } else {
            Spacer(modifier = Modifier.width(18.dp))
        }

        Spacer(modifier = Modifier.width(4.dp))

        Icon(
            imageVector = iconVector,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = node.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (node.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(contentAlignment = Alignment.CenterEnd) {
            val badgeText = if (node.isDirectory) {
                "${node.childrenCount} items"
            } else {
                formatReadableFileSize(node.sizeBytes)
            }
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun resolveNodeIconAndTint(node: FileTreeNode): Pair<ImageVector, Color> {
    if (node.isDirectory) {
        val folderIcon = if (node.isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder
        val folderColor = when (node.name.lowercase(Locale.US)) {
            "res" -> Color(0xFF4CAF50)
            "assets" -> Color(0xFFFF9800)
            "lib", "jnilibs" -> Color(0xFFE91E63)
            "smali", "java", "kotlin" -> Color(0xFF2196F3)
            else -> Color(0xFFFFB300)
        }
        return folderIcon to folderColor
    }

    val ext = node.file.extension.lowercase(Locale.US)
    return when {
        ext == "xml" -> Icons.Default.Description to Color(0xFF26A69A)
        ext in setOf("smali", "java", "kt", "kts", "gradle", "json", "yml", "yaml") ->
            Icons.Default.Code to Color(0xFF42A5F5)
        ext in setOf("so", "dex", "arsc", "dat", "bin", "pak", "assets", "bank") ->
            Icons.Default.Memory to Color(0xFFEF5350)
        ext in setOf("png", "jpg", "jpeg", "webp", "gif", "svg") ->
            Icons.Default.Image to Color(0xFFAB47BC)
        ext in setOf("apk", "xapk", "apks", "zip", "jar", "aar", "caproj") ->
            Icons.Default.Archive to Color(0xFF8D6E63)
        else -> Icons.AutoMirrored.Filled.InsertDriveFile to Color(0xFF90A4AE)
    }
}

fun formatReadableFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}
