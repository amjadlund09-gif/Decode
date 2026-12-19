package com.decode.app.ui.screens.project

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.decode.app.ui.components.FileTreeItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

@Composable
fun ProjectScreen(
    projectId: Any,
    onNavigateBack: () -> Unit,
    onOpenEditor: (String) -> Unit,
    projectViewModel: ProjectViewModel = viewModel()
) {
    val context = LocalContext.current
    var resolvedDir by remember(projectId) { mutableStateOf<File?>(null) }
    var resolving by remember(projectId) { mutableStateOf(true) }

    LaunchedEffect(projectId) {
        resolving = true
        resolvedDir = resolveProjectDirectory(context, projectId)
        resolving = false
    }

    when {
        resolving -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        resolvedDir != null -> {
            ProjectDirectoryScreen(
                projectDir = resolvedDir!!,
                onBackClick = onNavigateBack,
                onOpenFileInEditor = { file: File -> onOpenEditor(file.absolutePath) },
                projectViewModel = projectViewModel
            )
        }
        else -> {
            ProjectDirectoryScreen(
                projectDir = File(context.filesDir, "projects/$projectId"),
                onBackClick = onNavigateBack,
                onOpenFileInEditor = { file: File -> onOpenEditor(file.absolutePath) },
                projectViewModel = projectViewModel
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectDirectoryScreen(
    projectDir: File,
    onBackClick: () -> Unit,
    onOpenFileInEditor: (File) -> Unit,
    projectViewModel: ProjectViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by projectViewModel.uiState.collectAsState()

    LaunchedEffect(projectDir.absolutePath) {
        projectViewModel.loadProject(projectDir)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.packageName.ifEmpty { projectDir.name },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "वापस जाएं"
                        )
                    }
                },
                actions = {
                    if (state.isWorking) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(22.dp),
                            strokeWidth = 2.5.dp
                        )
                    }
                    IconButton(onClick = { projectViewModel.expandAll() }) {
                        Icon(
                            imageVector = Icons.Default.OpenInFull,
                            contentDescription = "सभी फोल्डर खोलें"
                        )
                    }
                    IconButton(onClick = { projectViewModel.collapseAll() }) {
                        Icon(
                            imageVector = Icons.Default.CloseFullscreen,
                            contentDescription = "सभी फोल्डर समेटें"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. टॉप एक्शन बटन्स: Rebuild और Build & Sign
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { projectViewModel.rebuildProjectApk(context) },
                            enabled = !state.isWorking,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Rebuild",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = { projectViewModel.buildAndSignProjectApk(context) },
                            enabled = !state.isWorking,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Build,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Build & Sign",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // 2. पूरा चौड़ा बटन: Export CodeAssist (.caproj)
                    OutlinedButton(
                        onClick = { projectViewModel.exportToCaproj(context) },
                        enabled = !state.isWorking,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CreateNewFolder,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Export CodeAssist (.caproj)",
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // 3. नीला लोडिंग बार बैनर (Step-by-step progress)
                    if (state.isWorking || state.workingStatus != null) {
                        Surface(
                            color = Color(0xFF143A6B),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(
                                        color = Color(0xFF9ECAFF),
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = state.workingStatus ?: "Processing...",
                                        color = Color(0xFFD6E4FF),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                LinearProgressIndicator(
                                    color = Color(0xFF9ECAFF),
                                    trackColor = Color(0xFF0E294D),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                )
                            }
                        }
                    }

                    // 4. एक्सपोर्ट / बिल्ड पूरा होने का बैनर + Share बटन
                    state.resultBanner?.let { bannerText ->
                        val isError = bannerText.startsWith("Error") || bannerText.contains("Error:")
                        Surface(
                            color = if (isError) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                Color(0xFF14452F)
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (isError) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        Color(0xFF81C784)
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = bannerText,
                                    color = if (isError) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        Color(0xFFE8F5E9)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!isError && state.exportedFilePath != null) {
                                    IconButton(
                                        onClick = {
                                            shareExportedFile(context, File(state.exportedFilePath!!))
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Share,
                                            contentDescription = "Share",
                                            tint = Color(0xFFE8F5E9),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 5. प्रोजेक्ट जानकारी कार्ड (Package, Version, Source, Total Files)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = state.packageName.ifEmpty { projectDir.name },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = state.versionLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Source: ${state.sourceApkName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${state.totalFoldersCount} Folders • ${state.totalFilesCount} Files (A-Z)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // 6. Project Files हेडर और सर्च बॉक्स
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Project Files",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = { projectViewModel.updateSearchQuery(it) },
                        placeholder = { Text("कोई भी फाइल, क्लास, XML या .so खोजें...") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { projectViewModel.updateSearchQuery("") }) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = "सर्च साफ करें"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
                HorizontalDivider()
            }

            // 7. A-to-Z प्रोजेक्ट फाइल ट्री
            when {
                state.isLoading && state.visibleNodes.isEmpty() -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("पूरा प्रोजेक्ट ट्री स्कैन हो रहा है...")
                            }
                        }
                    }
                }

                state.errorMessage != null -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = state.errorMessage ?: "त्रुटि हुई",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                state.visibleNodes.isEmpty() -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (state.searchQuery.isNotEmpty()) {
                                    "\"${state.searchQuery}\" से मिलती कोई फाइल नहीं मिली"
                                } else {
                                    "इस फोल्डर में कोई फाइल मौजूद नहीं है"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                else -> {
                    items(
                        items = state.visibleNodes,
                        key = { it.path }
                    ) { node ->
                        FileTreeItem(
                            node = node,
                            isSelected = state.selectedFilePath == node.path,
                            onToggleExpand = { projectViewModel.toggleDirectory(it) },
                            onFileClick = {
                                projectViewModel.selectFile(it.file)
                                onOpenFileInEditor(it.file)
                            }
                        )
                    }
                    item {
                        Spacer(modifier = Modifier.height(32.dp))
                    }
                }
            }
        }
    }
}

private fun shareExportedFile(context: Context, file: File) {
    if (!file.exists()) return
    runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
    }
}

private suspend fun resolveProjectDirectory(context: Context, projectId: Any): File? =
    withContext(Dispatchers.IO) {
        val idStr = projectId.toString().trim()
        if (idStr.isEmpty()) return@withContext null

        val direct = File(idStr)
        if (direct.exists() && direct.isDirectory) return@withContext direct

        val baseRoots = listOfNotNull(
            context.filesDir,
            context.getExternalFilesDir(null),
            context.cacheDir
        )

        for (root in baseRoots) {
            val candidates = listOf(
                File(root, "projects/$idStr"),
                File(root, "workspaces/$idStr"),
                File(root, "decoded/$idStr"),
                File(root, idStr)
            )
            candidates.firstOrNull { it.exists() && it.isDirectory }?.let { return@withContext it }
        }

        try {
            val dbClass = Class.forName("com.decode.app.data.db.AppDatabase")
            val dbInstance = obtainDatabaseInstance(dbClass, context)

            if (dbInstance != null) {
                val daoMethod = dbInstance.javaClass.methods.firstOrNull {
                    it.parameterCount == 0 && (it.name == "projectDao" || it.returnType.name.contains("ProjectDao"))
                }
                val dao = daoMethod?.invoke(dbInstance)

                if (dao != null) {
                    for (m in dao.javaClass.methods) {
                        if (m.parameterCount == 0 && Flow::class.java.isAssignableFrom(m.returnType)) {
                            val flowObj = m.invoke(dao) as? Flow<*>
                            val list = flowObj?.firstOrNull() as? List<*>
                            val matched = list?.firstOrNull { item ->
                                item != null && extractEntityId(item) == idStr
                            }
                            if (matched != null) {
                                extractDirectoryFromEntity(matched, baseRoots)?.let { return@withContext it }
                            }
                        }
                    }

                    val numericId: Any = idStr.toLongOrNull() ?: idStr.toIntOrNull() ?: idStr
                    for (m in dao.javaClass.methods) {
                        if (m.name.contains("Project", ignoreCase = true) || m.name.contains("ById", ignoreCase = true)) {
                            val entity = when (m.parameterCount) {
                                1 -> runCatching { m.invoke(dao, numericId) }.getOrNull()
                                2 -> runCatching {
                                    suspendCoroutineUninterceptedOrReturn<Any?> { cont ->
                                        m.invoke(dao, numericId, cont)
                                    }
                                }.getOrNull()
                                else -> null
                            }
                            if (entity != null) {
                                extractDirectoryFromEntity(entity, baseRoots)?.let { return@withContext it }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        val decodedWorkspaces = mutableListOf<File>()
        for (root in baseRoots) {
            root.walkTopDown().maxDepth(3).forEach { dir ->
                if (dir.isDirectory && dir.absolutePath != root.absolutePath) {
                    val hasDecodedMarker = File(dir, "AndroidManifest.xml").exists() ||
                        File(dir, "apktool.yml").exists() ||
                        File(dir, "res").isDirectory ||
                        File(dir, "smali").isDirectory
                    if (hasDecodedMarker) {
                        decodedWorkspaces.add(dir)
                    }
                }
            }
        }

        if (decodedWorkspaces.isNotEmpty()) {
            val sortedByTime = decodedWorkspaces.distinctBy { it.canonicalPath }.sortedBy { it.lastModified() }
            val idx = (idStr.toIntOrNull() ?: 1) - 1
            return@withContext if (idx in sortedByTime.indices) {
                sortedByTime[idx]
            } else {
                sortedByTime.last()
            }
        }

        null
    }

private fun obtainDatabaseInstance(dbClass: Class<*>, context: Context): Any? {
    for (field in dbClass.declaredFields) {
        field.isAccessible = true
        val value = runCatching { field.get(null) }.getOrNull()
        if (value != null && dbClass.isInstance(value)) return value
    }

    val companion = runCatching { dbClass.getDeclaredField("Companion").apply { isAccessible = true }.get(null) }.getOrNull()
    if (companion != null) {
        for (m in companion.javaClass.methods) {
            if (m.parameterCount == 1 && Context::class.java.isAssignableFrom(m.parameterTypes[0])) {
                val res = runCatching { m.invoke(companion, context.applicationContext) }.getOrNull()
                if (res != null && dbClass.isInstance(res)) return res
            }
        }
    }

    for (m in dbClass.methods) {
        if (m.parameterCount == 1 && Context::class.java.isAssignableFrom(m.parameterTypes[0])) {
            val res = runCatching { m.invoke(null, context.applicationContext) }.getOrNull()
            if (res != null && dbClass.isInstance(res)) return res
        }
    }
    return null
}

private fun extractEntityId(entity: Any): String? {
    val idField = entity.javaClass.declaredFields.firstOrNull { it.name.equals("id", ignoreCase = true) }
    if (idField != null) {
        idField.isAccessible = true
        return idField.get(entity)?.toString()
    }
    val idMethod = entity.javaClass.methods.firstOrNull { it.name == "getId" && it.parameterCount == 0 }
    return idMethod?.invoke(entity)?.toString()
}

private fun extractDirectoryFromEntity(entity: Any, baseRoots: List<File>): File? {
    val stringValues = mutableListOf<String>()
    for (field in entity.javaClass.declaredFields) {
        field.isAccessible = true
        (field.get(entity) as? String)?.let { stringValues.add(it) }
    }
    for (m in entity.javaClass.methods) {
        if (m.parameterCount == 0 && m.returnType == String::class.java) {
            runCatching { m.invoke(entity) as? String }.getOrNull()?.let { stringValues.add(it) }
        }
    }

    for (strVal in stringValues) {
        if (strVal.isBlank()) continue
        val direct = File(strVal)
        if (direct.exists() && direct.isDirectory) return direct

        for (root in baseRoots) {
            val rel = File(root, strVal)
            if (rel.exists() && rel.isDirectory) return rel
        }
    }
    return null
}
