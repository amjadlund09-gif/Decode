package com.decode.app.ui.screens.project

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.decode.app.engine.ApkProcessor
import com.decode.app.engine.caproj.CaprojGenerator
import com.decode.app.engine.signing.ApkSignerTool
import com.decode.app.ui.components.FileTreeNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class ProjectUiState(
    val projectDirPath: String = "",
    val projectName: String = "",
    val packageName: String = "",
    val versionLabel: String = "v1.0 (1)",
    val sourceApkName: String = "source.apk",
    val isLoading: Boolean = false,
    val isWorking: Boolean = false,
    val workingStatus: String? = null,
    val resultBanner: String? = null,
    val exportedFilePath: String? = null,
    val visibleNodes: List<FileTreeNode> = emptyList(),
    val totalFilesCount: Int = 0,
    val totalFoldersCount: Int = 0,
    val searchQuery: String = "",
    val selectedFilePath: String? = null,
    val errorMessage: String? = null
)

class ProjectViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(ProjectUiState())
    val uiState: StateFlow<ProjectUiState> = _uiState.asStateFlow()

    private var rootDirectory: File? = null
    private val expandedDirPaths = linkedSetOf<String>()
    private val caprojGenerator = CaprojGenerator()

    fun loadProject(projectDir: File) {
        if (!projectDir.exists() || !projectDir.isDirectory) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    errorMessage = "प्रोजेक्ट फोल्डर नहीं मिला: ${projectDir.absolutePath}"
                )
            }
            return
        }

        rootDirectory = projectDir
        if (expandedDirPaths.isEmpty()) {
            expandedDirPaths.add(projectDir.absolutePath)
        }

        val meta = readProjectMetadata(projectDir)

        _uiState.update {
            it.copy(
                projectDirPath = projectDir.absolutePath,
                projectName = projectDir.name,
                packageName = meta.first,
                versionLabel = meta.second,
                sourceApkName = meta.third,
                isLoading = true,
                errorMessage = null
            )
        }

        rebuildTreeAsync()
    }

    fun toggleDirectory(node: FileTreeNode) {
        if (!node.isDirectory) return
        if (expandedDirPaths.contains(node.path)) {
            expandedDirPaths.remove(node.path)
        } else {
            expandedDirPaths.add(node.path)
        }
        rebuildTreeAsync()
    }

    fun expandAll() {
        val root = rootDirectory ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                root.walkTopDown()
                    .filter { it.isDirectory }
                    .forEach { expandedDirPaths.add(it.absolutePath) }
            }
            rebuildTreeAsync()
        }
    }

    fun collapseAll() {
        val root = rootDirectory ?: return
        expandedDirPaths.clear()
        expandedDirPaths.add(root.absolutePath)
        rebuildTreeAsync()
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        rebuildTreeAsync()
    }

    fun selectFile(file: File) {
        _uiState.update { it.copy(selectedFilePath = file.absolutePath) }
    }

    fun clearResultBanner() {
        _uiState.update { it.copy(resultBanner = null) }
    }

    /**
     * पूरे A-to-Z प्रोजेक्ट को CodeAssist (.caproj) में बदलकर Downloads/Decode/ में सेव करता है।
     */
    fun exportToCaproj(context: Context) {
        val root = rootDirectory ?: return
        if (_uiState.value.isWorking) return

        viewModelScope.launch {
            val baseName = (_uiState.value.packageName.ifBlank { root.name })
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val fileName = "${baseName}.caproj"
            val cacheOutput = File(context.cacheDir, "exports/$fileName")

            _uiState.update {
                it.copy(
                    isWorking = true,
                    workingStatus = "Step 1/4: Preparing CodeAssist (.caproj) workspace...",
                    resultBanner = null
                )
            }

            val result = caprojGenerator.generateFromDirectory(
                workspaceDir = root,
                outputFile = cacheOutput,
                projectName = baseName
            ) { msg ->
                _uiState.update { it.copy(workingStatus = msg) }
            }

            if (result.success && result.outputFile != null) {
                _uiState.update {
                    it.copy(workingStatus = "Step 4/4: Saving $fileName to Downloads/Decode/...")
                }
                val savedLocation = saveFileToPublicDownloads(
                    context = context,
                    sourceFile = result.outputFile,
                    displayName = fileName,
                    mimeType = "application/octet-stream"
                )
                _uiState.update {
                    it.copy(
                        isWorking = false,
                        workingStatus = null,
                        exportedFilePath = result.outputFile.absolutePath,
                        resultBanner = "Saved: $savedLocation (${result.totalFiles} files)"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isWorking = false,
                        workingStatus = null,
                        resultBanner = "Error: ${result.error ?: "Could not generate .caproj"}"
                    )
                }
            }
        }
    }

    /**
     * प्रोजेक्ट को वापस APK में Rebuild करता है।
     */
    fun rebuildProjectApk(context: Context) {
        val root = rootDirectory ?: return
        if (_uiState.value.isWorking) return

        viewModelScope.launch {
            val baseName = (_uiState.value.packageName.ifBlank { root.name })
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val fileName = "${baseName}_rebuilt.apk"
            val cacheApk = File(context.cacheDir, "exports/$fileName")

            _uiState.update {
                it.copy(
                    isWorking = true,
                    workingStatus = "Step 1/2: Rebuilding APK resources & DEX...",
                    resultBanner = null
                )
            }

            val buildRes = ApkProcessor(context).rebuildApk(root, cacheApk)
            buildRes.fold(
                onSuccess = { builtFile ->
                    _uiState.update {
                        it.copy(workingStatus = "Step 2/2: Saving $fileName to Downloads/Decode/...")
                    }
                    val savedPath = saveFileToPublicDownloads(
                        context = context,
                        sourceFile = builtFile,
                        displayName = fileName,
                        mimeType = "application/vnd.android.package-archive"
                    )
                    _uiState.update {
                        it.copy(
                            isWorking = false,
                            workingStatus = null,
                            exportedFilePath = builtFile.absolutePath,
                            resultBanner = "Rebuilt: $savedPath"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isWorking = false,
                            workingStatus = null,
                            resultBanner = "Rebuild Error: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    /**
     * प्रोजेक्ट को Rebuild करके Sign करता है ताकि फोन में सीधे इंस्टॉल हो सके।
     */
    fun buildAndSignProjectApk(context: Context) {
        val root = rootDirectory ?: return
        if (_uiState.value.isWorking) return

        viewModelScope.launch {
            val baseName = (_uiState.value.packageName.ifBlank { root.name })
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val unsignedApk = File(context.cacheDir, "exports/${baseName}_unsigned.apk")
            val signedFileName = "${baseName}_signed.apk"
            val signedApk = File(context.cacheDir, "exports/$signedFileName")

            _uiState.update {
                it.copy(
                    isWorking = true,
                    workingStatus = "Step 1/3: Building APK package...",
                    resultBanner = null
                )
            }

            val buildRes = ApkProcessor(context).rebuildApk(root, unsignedApk)
            buildRes.fold(
                onSuccess = { builtFile ->
                    _uiState.update {
                        it.copy(workingStatus = "Step 2/3: Signing APK with v1/v2 signature...")
                    }

                    val signResult = withContext(Dispatchers.IO) {
                        ApkSignerTool().signWithDefaultKey(builtFile, signedApk)
                    }
                    if (!signResult.success || !signedApk.exists() || signedApk.length() <= 0L) {
                        _uiState.update {
                            it.copy(
                                isWorking = false,
                                workingStatus = null,
                                resultBanner = "Sign Error: ${signResult.error ?: "APK sign नहीं हो पाई"}"
                            )
                        }
                        return@launch
                    }
                    val finalApk = signedApk

                    _uiState.update {
                        it.copy(workingStatus = "Step 3/3: Saving $signedFileName to Downloads/Decode/...")
                    }
                    val savedPath = saveFileToPublicDownloads(
                        context = context,
                        sourceFile = finalApk,
                        displayName = signedFileName,
                        mimeType = "application/vnd.android.package-archive"
                    )
                    _uiState.update {
                        it.copy(
                            isWorking = false,
                            workingStatus = null,
                            exportedFilePath = finalApk.absolutePath,
                            resultBanner = "Signed & Saved: $savedPath"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isWorking = false,
                            workingStatus = null,
                            resultBanner = "Build & Sign Error: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    private suspend fun saveFileToPublicDownloads(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String
    ): String = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/Decode"
                    )
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(sourceFile).use { input ->
                            input.copyTo(out, 16384)
                        }
                    }
                    return@withContext "Downloads/Decode/$displayName"
                }
            }

            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Decode"
            ).apply { mkdirs() }
            val dest = File(downloadsDir, displayName)
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(dest).use { out ->
                    input.copyTo(out, 16384)
                }
            }
            "Downloads/Decode/$displayName"
        } catch (_: Exception) {
            sourceFile.absolutePath
        }
    }

    private fun readProjectMetadata(projectDir: File): Triple<String, String, String> {
        var pkg = projectDir.name
        var verName = "1.0"
        var verCode = "1"
        var sourceApk = "source.apk"

        val manifestFile = File(projectDir, "AndroidManifest.xml")
        if (manifestFile.exists() && manifestFile.isFile) {
            runCatching {
                val xml = manifestFile.readText(Charsets.UTF_8)
                Regex("""package\s*=\s*["']([^"']+)["']""")
                    .find(xml)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { pkg = it }
                Regex("""android:versionName\s*=\s*["']([^"']+)["']""")
                    .find(xml)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { verName = it }
                Regex("""android:versionCode\s*=\s*["'](\d+)["']""")
                    .find(xml)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { verCode = it }
            }
        }

        val ymlFile = File(projectDir, "apktool.yml")
        if (ymlFile.exists() && ymlFile.isFile) {
            runCatching {
                val yml = ymlFile.readText(Charsets.UTF_8)
                Regex("""apkFileName:\s*(.+)""")
                    .find(yml)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }?.let { sourceApk = it }
            }
        }

        return Triple(pkg, "v$verName ($verCode)", sourceApk)
    }

    private fun rebuildTreeAsync() {
        val root = rootDirectory ?: return
        val query = _uiState.value.searchQuery.trim()

        viewModelScope.launch {
            val scanResult = withContext(Dispatchers.IO) {
                var filesCount = 0
                var foldersCount = 0

                root.walkTopDown().forEach { f ->
                    if (f.absolutePath != root.absolutePath) {
                        if (f.isDirectory) foldersCount++ else filesCount++
                    }
                }

                val nodes = mutableListOf<FileTreeNode>()
                if (query.isNotEmpty()) {
                    root.walkTopDown()
                        .filter { it.absolutePath != root.absolutePath }
                        .filter { it.name.contains(query, ignoreCase = true) }
                        .sortedWith(
                            compareBy<File> { !it.isDirectory }
                                .thenBy { it.name.lowercase() }
                        )
                        .forEach { match ->
                            val relPath = match.relativeTo(root).path
                            val children = if (match.isDirectory) match.listFiles()?.size ?: 0 else 0
                            nodes.add(
                                FileTreeNode(
                                    file = match,
                                    name = relPath,
                                    path = match.absolutePath,
                                    isDirectory = match.isDirectory,
                                    depth = 0,
                                    sizeBytes = if (match.isFile) match.length() else 0L,
                                    childrenCount = children,
                                    isExpanded = false
                                )
                            )
                        }
                } else {
                    collectVisibleNodes(
                        dir = root,
                        depth = 0,
                        expandedPaths = expandedDirPaths,
                        out = nodes
                    )
                }

                Triple(nodes, filesCount, foldersCount)
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    visibleNodes = scanResult.first,
                    totalFilesCount = scanResult.second,
                    totalFoldersCount = scanResult.third
                )
            }
        }
    }

    private fun collectVisibleNodes(
        dir: File,
        depth: Int,
        expandedPaths: Set<String>,
        out: MutableList<FileTreeNode>
    ) {
        val rawChildren = dir.listFiles() ?: return

        val sortedChildren = rawChildren.sortedWith(
            compareBy<File> { !it.isDirectory }
                .thenBy { it.name.lowercase() }
        )

        for (child in sortedChildren) {
            val isDir = child.isDirectory
            val isExpanded = isDir && expandedPaths.contains(child.absolutePath)
            val subCount = if (isDir) (child.listFiles()?.size ?: 0) else 0

            out.add(
                FileTreeNode(
                    file = child,
                    name = child.name,
                    path = child.absolutePath,
                    isDirectory = isDir,
                    depth = depth,
                    sizeBytes = if (child.isFile) child.length() else 0L,
                    childrenCount = subCount,
                    isExpanded = isExpanded
                )
            )

            if (isExpanded) {
                collectVisibleNodes(child, depth + 1, expandedPaths, out)
            }
        }
    }
}
