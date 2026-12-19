package com.decode.app.ui.screens.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.decode.app.DecodeApp
import com.decode.app.engine.ApkProcessor
import com.decode.app.engine.axml.AxmlParser
import com.decode.app.engine.caproj.CaprojApkBuilder
import com.decode.app.engine.caproj.CaprojGenerator
import com.decode.app.engine.dex.DexAnalyzer
import com.decode.app.engine.elf.ElfEditor
import com.decode.app.engine.image.ImageTools
import com.decode.app.engine.pngquant.PngQuantizer
import com.decode.app.engine.signing.ApkSignerTool
import com.decode.app.engine.smali.SmaliEngine
import com.decode.app.ui.components.AppTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

data class ToolItem(
    val id: String,
    val name: String,
    val description: String,
    val icon: ImageVector,
    val category: String
)

private data class ToolOutputState(
    val title: String,
    val summary: String,
    val previewBitmap: Bitmap? = null,
    val exportFile: File? = null,
    val exportDefaultName: String? = null,
    val editableFiles: List<File> = emptyList()
)

val tools = listOf(
    ToolItem("caproj", "CodeAssist .caproj Builder", "Generate buildable .caproj tree from APK/Workspace OR build .caproj into signed APK", Icons.Filled.CreateNewFolder, "CodeAssist"),
    ToolItem("analyzer", "APK Analyzer", "Inspect APK structure and metadata", Icons.Filled.Visibility, "Analysis"),
    ToolItem("decompiler", "DEX Decompiler", "Decompile DEX to Java with JADX", Icons.Filled.Code, "Analysis"),
    ToolItem("smali", "Smali Assembler", "Assemble/disassemble DEX bytecode", Icons.Filled.SwapHoriz, "Development"),
    ToolItem("signer", "APK Signer", "Sign APKs with v1/v2/v3 schemes", Icons.Filled.Lock, "Signing"),
    ToolItem("rebuilder", "APK Rebuilder", "Rebuild APK from workspace", Icons.Filled.Transform, "Build"),
    ToolItem("resource", "Resource Editor", "Edit Android resources (ARSC / XML)", Icons.Filled.Description, "Editing"),
    ToolItem("optimizer", "Image Optimizer", "Compress and optimize PNG images", Icons.Filled.Compress, "Optimization"),
    ToolItem("axml", "AXML Viewer", "View parsed Android XML", Icons.AutoMirrored.Filled.Article, "Analysis"),
    ToolItem("svg", "SVG Renderer", "Preview SVG resources", Icons.Filled.Image, "Preview"),
    ToolItem("elf", "ELF Analyzer", "Inspect ELF native libraries", Icons.Filled.Memory, "Analysis"),
)

@Composable
fun ToolsScreen(
    onNavigateBack: () -> Unit,
    onOpenEditor: (String) -> Unit = {},
    onOpenElfAnalyzer: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as DecodeApp
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val projects by app.projectRepository.allProjects.collectAsState(initial = emptyList())

    var activeToolId by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var workingLabel by remember { mutableStateOf("Processing...") }
    var outputState by remember { mutableStateOf<ToolOutputState?>(null) }
    var showRebuilderDialog by remember { mutableStateOf(false) }
    var showSmaliChoiceDialog by remember { mutableStateOf(false) }
    var showCaprojDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val srcFile = outputState?.exportFile
        if (destUri != null && srcFile != null && srcFile.exists()) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            srcFile.inputStream().use { it.copyTo(out) }
                        }
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
                snackbarHostState.showSnackbar(
                    if (ok) "File saved successfully" else "Failed to save file"
                )
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val toolId = activeToolId ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult

        scope.launch {
            if (toolId == "elf") {
                isWorking = true
                workingLabel = "ELF session तैयार की जा रही है..."
                try {
                    val displayName = queryDisplayName(context, uri)
                    val destDir = File(context.cacheDir, "elf_inputs").apply { mkdirs() }
                    val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifEmpty { "native_file" }
                    val dest = File(destDir, "${System.currentTimeMillis()}_$safeName")
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(dest).use { output -> input.copyTo(output, 32768) }
                        } ?: throw IllegalStateException("फाइल खोली नहीं जा सकी")
                    }
                    isWorking = false
                    onOpenElfAnalyzer(dest.absolutePath)
                } catch (t: Throwable) {
                    isWorking = false
                    outputState = ToolOutputState(
                        title = "ELF Analyzer",
                        summary = "फाइल तैयार नहीं हो सकी: ${t.message ?: t.javaClass.simpleName}"
                    )
                }
                return@launch
            }
            isWorking = true
            workingLabel = when (toolId) {
                "caproj" -> "Building full CodeAssist .caproj tree..."
                "caproj_apk" -> "Building signed APK from .caproj..."
                else -> "Running ${tools.find { it.id == toolId }?.name ?: "Tool"}..."
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    executeToolOnUri(context, toolId, uri) { msg -> workingLabel = msg }
                }
                if (toolId == "resource" && result.editableFiles.size == 1 && result.summary.isEmpty()) {
                    onOpenEditor(result.editableFiles.first().absolutePath)
                } else {
                    outputState = result
                }
            } catch (t: Throwable) {
                outputState = ToolOutputState(
                    title = "Error",
                    summary = "Failed: ${t.javaClass.simpleName}: ${t.message ?: "Unknown error"}"
                )
            } finally {
                isWorking = false
            }
        }
    }

    // CodeAssist .caproj Builder Dialog (Workspace OR Pick APK)
    if (showCaprojDialog) {
        AlertDialog(
            onDismissRequest = { showCaprojDialog = false },
            title = { Text("CodeAssist .caproj Builder", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Generates a complete CodeAssist (.caproj) project with manifest.json, module.toml, Gradle files, decompiled Java sources, decoded XMLs, resources, assets & jniLibs. Original DEX + resource IDs (.decode/) भी साथ रहते हैं ताकि .caproj वापस APK में build हो सके।",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            showCaprojDialog = false
                            activeToolId = "caproj_apk"
                            filePickerLauncher.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Build .caproj → Signed APK")
                    }
                    Text(
                        text = "ऊपर वाला बटन किसी भी .caproj फ़ाइल को unpack करके resources + manifest + DEX/स्माली को ARSCLib से compile करके signed APK बनाता है।",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (projects.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Export from Open Project Workspace:",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        projects.forEach { proj ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showCaprojDialog = false
                                        scope.launch {
                                            isWorking = true
                                            workingLabel = "Building .caproj for ${proj.name}..."
                                            val state = withContext(Dispatchers.IO) {
                                                val outDir = context.getExternalFilesDir("exports") ?: File(context.cacheDir, "caproj_exports")
                                                outDir.mkdirs()
                                                val safeName = proj.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifEmpty { "project" }
                                                val caprojOut = File(outDir, "${safeName}.caproj")
                                                val res = CaprojGenerator(context).generateFromWorkspace(
                                                    workspaceDir = File(proj.workspacePath),
                                                    project = proj,
                                                    outputCaprojFile = caprojOut,
                                                    onProgress = { msg -> workingLabel = msg }
                                                )
                                                formatCaprojOutput(res)
                                            }
                                            isWorking = false
                                            outputState = state
                                        }
                                    },
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                )
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(proj.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        proj.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    showCaprojDialog = false
                    activeToolId = "caproj"
                    filePickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "*/*"))
                }) {
                    Text("Pick APK File")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCaprojDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showSmaliChoiceDialog) {
        AlertDialog(
            onDismissRequest = { showSmaliChoiceDialog = false },
            title = { Text("Smali / DEX Tool") },
            text = {
                Text("Choose whether to disassemble classes from an existing DEX/APK file or assemble a clean DEX template.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showSmaliChoiceDialog = false
                    activeToolId = "smali"
                    filePickerLauncher.launch(arrayOf("*/*"))
                }) {
                    Text("Disassemble DEX/APK")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showSmaliChoiceDialog = false
                    scope.launch {
                        isWorking = true
                        workingLabel = "Assembling DEX..."
                        val res = withContext(Dispatchers.IO) {
                            val outDir = File(context.cacheDir, "tools_out/${System.currentTimeMillis()}").apply { mkdirs() }
                            val dexOut = File(outDir, "classes_assembled.dex")
                            val smaliRes = SmaliEngine().assembleDex(dexOut)
                            if (smaliRes.success) {
                                ToolOutputState(
                                    title = "Smali Assembler",
                                    summary = "Assembled valid DEX bytecode file:\n${dexOut.name} (${dexOut.length()} bytes)",
                                    exportFile = dexOut,
                                    exportDefaultName = "classes_assembled.dex"
                                )
                            } else {
                                ToolOutputState(
                                    title = "Smali Assembler Failed",
                                    summary = smaliRes.error ?: "Assembly error"
                                )
                            }
                        }
                        isWorking = false
                        outputState = res
                    }
                }) {
                    Text("Assemble DEX")
                }
            }
        )
    }

    if (showRebuilderDialog) {
        AlertDialog(
            onDismissRequest = { showRebuilderDialog = false },
            title = { Text("APK Rebuilder") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (projects.isEmpty()) {
                        Text(
                            text = "No open project workspaces found. Open an APK from Home first, or pick a ZIP archive below to rebuild.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        Text(
                            text = "Select a project workspace to rebuild:",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        projects.forEach { proj ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showRebuilderDialog = false
                                        scope.launch {
                                            isWorking = true
                                            workingLabel = "Rebuilding ${proj.name}..."
                                            val workspace = File(proj.workspacePath)
                                            val outApk = File(workspace, "rebuilt_${proj.packageName}.apk")
                                            val res = ApkProcessor(context).rebuildApk(workspace, outApk)
                                            isWorking = false
                                            outputState = res.fold(
                                                onSuccess = { file ->
                                                    ToolOutputState(
                                                        title = "APK Rebuilt",
                                                        summary = "Package: ${proj.packageName}\nOutput: ${file.name}\nSize: ${formatBytes(file.length())}",
                                                        exportFile = file,
                                                        exportDefaultName = file.name
                                                    )
                                                },
                                                onFailure = { err ->
                                                    ToolOutputState(
                                                        title = "Rebuild Failed",
                                                        summary = err.message ?: "Error rebuilding APK"
                                                    )
                                                }
                                            )
                                        }
                                    },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(proj.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        proj.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showRebuilderDialog = false
                    activeToolId = "rebuilder_zip"
                    filePickerLauncher.launch(arrayOf("application/zip", "application/vnd.android.package-archive", "*/*"))
                }) {
                    Text("Pick ZIP/APK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRebuilderDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    outputState?.let { state ->
        AlertDialog(
            onDismissRequest = { outputState = null },
            title = { Text(state.title, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    state.previewBitmap?.let { bmp ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Rendered Preview",
                                modifier = Modifier.size(180.dp)
                            )
                        }
                    }

                    if (state.summary.isNotEmpty()) {
                        Text(
                            text = state.summary,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace
                            )
                        )
                    }

                    if (state.editableFiles.isNotEmpty()) {
                        HorizontalDivider()
                        Text(
                            text = "Open in Editor:",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        state.editableFiles.forEach { file ->
                            OutlinedButton(
                                onClick = {
                                    outputState = null
                                    onOpenEditor(file.absolutePath)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(file.name, maxLines = 1)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (state.exportFile != null && state.exportDefaultName != null) {
                    Button(onClick = {
                        exportLauncher.launch(state.exportDefaultName)
                    }) {
                        Text("Save File")
                    }
                } else {
                    TextButton(onClick = { outputState = null }) {
                        Text("OK")
                    }
                }
            },
            dismissButton = {
                if (state.exportFile != null) {
                    TextButton(onClick = { outputState = null }) {
                        Text("Close")
                    }
                }
            }
        )
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "Tools",
                showBackButton = true,
                onNavigateBack = onNavigateBack
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            Text(
                text = "Available Tools",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Select a tool to analyze, modify, or build CodeAssist (.caproj) projects",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isWorking) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(workingLabel, style = MaterialTheme.typography.bodyMedium)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val categories = tools.map { it.category }.distinct()
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.forEach { category ->
                    item {
                        Text(
                            text = category,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                        )
                    }
                    items(tools.filter { it.category == category }) { tool ->
                        ToolCard(
                            tool = tool,
                            enabled = !isWorking,
                            highlighted = tool.id == "caproj",
                            onClick = {
                                when (tool.id) {
                                    "caproj" -> showCaprojDialog = true
                                    "rebuilder" -> showRebuilderDialog = true
                                    "smali" -> showSmaliChoiceDialog = true
                                    "analyzer", "signer" -> {
                                        activeToolId = tool.id
                                        filePickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                                    }
                                    "optimizer" -> {
                                        activeToolId = tool.id
                                        filePickerLauncher.launch(arrayOf("image/*"))
                                    }
                                    "svg" -> {
                                        activeToolId = tool.id
                                        filePickerLauncher.launch(arrayOf("image/svg+xml", "*/*"))
                                    }
                                    else -> {
                                        activeToolId = tool.id
                                        filePickerLauncher.launch(arrayOf("*/*"))
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun formatCaprojOutput(res: CaprojGenerator.CaprojBuildResult): ToolOutputState {
    return if (res.success && res.outputFile != null) {
        val summary = buildString {
            appendLine("Project: ${res.projectName}")
            appendLine("Package: ${res.packageName}")
            appendLine("File: ${res.outputFile.name} (${formatBytes(res.outputFile.length())})")
            appendLine("\nComplete Project Tree Summary:")
            appendLine(" • Total Archive Files: ${res.totalFiles}")
            appendLine(" • Java/Kotlin Sources: ${res.javaFilesCount}")
            appendLine(" • Smali Bytecode: ${res.smaliFilesCount}")
            appendLine(" • Decoded Resources (res/): ${res.resFilesCount}")
            appendLine(" • Assets (assets/): ${res.assetsCount}")
            appendLine(" • Native Libs (jniLibs/): ${res.jniLibsCount}")
            appendLine(" • Configs: manifest.json, module.toml, build.gradle.kts, libs.versions.toml, workspace.json")
            appendLine("\nTap 'Save File' below and import directly into CodeAssist!")
        }
        ToolOutputState(
            title = "CodeAssist .caproj Ready",
            summary = summary,
            exportFile = res.outputFile,
            exportDefaultName = res.outputFile.name
        )
    } else {
        ToolOutputState(
            title = "CodeAssist .caproj Failed",
            summary = res.error ?: "Could not generate .caproj file"
        )
    }
}

private fun formatCaprojApkOutput(res: CaprojApkBuilder.ApkBuildResult): ToolOutputState {
    return if (res.success && res.outputFile != null) {
        val summary = buildString {
            appendLine("Project: ${res.projectName}")
            appendLine("Package: ${res.packageName}")
            appendLine("Version: ${res.versionName} (${res.versionCode})")
            appendLine("Output APK: ${res.outputFile.name} (${formatBytes(res.outputFile.length())})")
            appendLine("Signed: ${if (res.signed) "Yes (debug key)" else "No"}")
            appendLine()
            appendLine("Build Details:")
            appendLine(" • DEX files: ${res.dexCount}")
            appendLine(" • Resources encoded: ${res.resCount}")
            appendLine(" • Assets: ${res.assetsCount}")
            appendLine(" • Native libs (jniLibs): ${res.jniLibsCount}")
            appendLine("\nTap 'Save File' below to export the APK.")
        }
        ToolOutputState(
            title = "APK Built from .caproj",
            summary = summary,
            exportFile = res.outputFile,
            exportDefaultName = res.outputFile.name
        )
    } else {
        ToolOutputState(
            title = "Build .caproj → APK Failed",
            summary = res.error ?: "Could not build APK from .caproj"
        )
    }
}

private suspend fun executeToolOnUri(
    context: Context,
    toolId: String,
    uri: Uri,
    onProgress: (String) -> Unit = {}
): ToolOutputState {
    val workDir = File(context.cacheDir, "tools_out/${System.currentTimeMillis()}").apply { mkdirs() }
    val displayName = queryDisplayName(context, uri)
    val inputFile = File(workDir, displayName)
    context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(inputFile).use { output ->
            input.copyTo(output)
        }
    } ?: throw IllegalStateException("Unable to read selected file")

    return when (toolId) {
        "caproj" -> {
            val outCaproj = File(workDir, "${inputFile.nameWithoutExtension}.caproj")
            val res = CaprojGenerator(context).generateFromApk(inputFile, outCaproj) { msg -> onProgress(msg) }
            formatCaprojOutput(res)
        }
        "caproj_apk" -> {
            val outApk = File(workDir, "${inputFile.nameWithoutExtension}_built.apk")
            val res = CaprojApkBuilder(context).build(inputFile, outApk) { msg -> onProgress(msg) }
            formatCaprojApkOutput(res)
        }
        "analyzer" -> runApkAnalyzer(inputFile, workDir)
        "decompiler" -> runDexDecompiler(inputFile, workDir)
        "smali" -> runSmaliDisassembler(inputFile, workDir)
        "signer" -> runApkSigner(inputFile, workDir)
        "rebuilder_zip" -> runZipRebuilder(context, inputFile, workDir)
        "resource" -> runResourceEditor(inputFile, workDir)
        "optimizer" -> runImageOptimizer(inputFile, workDir)
        "axml" -> runAxmlViewer(inputFile, workDir)
        "svg" -> runSvgRenderer(inputFile, workDir)
        else -> ToolOutputState("Done", "Processed ${inputFile.name}")
    }
}

private fun runApkAnalyzer(apkFile: File, workDir: File): ToolOutputState {
    val parser = AxmlParser()
    var manifestXml = ""
    var totalEntries = 0
    val dexFiles = mutableListOf<String>()
    val nativeLibs = mutableListOf<String>()
    var resCount = 0

    ZipFile(apkFile).use { zip ->
        zip.entries().asSequence().forEach { entry ->
            if (!entry.isDirectory) {
                totalEntries++
                when {
                    entry.name.endsWith(".dex") -> dexFiles.add(entry.name)
                    entry.name.endsWith(".so") -> nativeLibs.add(entry.name)
                    entry.name.startsWith("res/") -> resCount++
                }
            }
        }
        val manifestEntry = zip.getEntry("AndroidManifest.xml")
        if (manifestEntry != null) {
            val bytes = zip.getInputStream(manifestEntry).readBytes()
            manifestXml = parser.decodeBinaryXml(bytes)
        }
    }

    val info = parser.parse(manifestXml.toByteArray(Charsets.UTF_8))
    val decodedManifestFile = File(workDir, "AndroidManifest_decoded.xml").apply {
        writeText(manifestXml)
    }

    val report = buildString {
        appendLine("File: ${apkFile.name} (${formatBytes(apkFile.length())})")
        appendLine("Package: ${info.packageName ?: "unknown"}")
        appendLine("Version: ${info.versionName ?: "?"} (${info.versionCode ?: 0})")
        appendLine("SDK: minSdk=${info.minSdk ?: "?"}, targetSdk=${info.targetSdk ?: "?"}")
        appendLine("Entries: $totalEntries total | ${dexFiles.size} DEX | $resCount res | ${nativeLibs.size} .so")
        if (dexFiles.isNotEmpty()) {
            appendLine("\nDEX Files: ${dexFiles.joinToString(", ")}")
        }
        if (nativeLibs.isNotEmpty()) {
            appendLine("Native Libs: ${nativeLibs.take(10).joinToString(", ")}")
        }
        appendLine("\nPermissions (${info.permissions.size}):")
        info.permissions.take(15).forEach { appendLine(" • $it") }
        appendLine("\nActivities (${info.activities.size}):")
        info.activities.take(15).forEach { appendLine(" • $it") }
    }

    val reportFile = File(workDir, "${apkFile.nameWithoutExtension}_analysis.txt").apply {
        writeText(report)
    }

    return ToolOutputState(
        title = "APK Analysis Report",
        summary = report,
        exportFile = reportFile,
        exportDefaultName = reportFile.name,
        editableFiles = listOf(decodedManifestFile)
    )
}

private fun runDexDecompiler(inputFile: File, workDir: File): ToolOutputState {
    val analyzer = DexAnalyzer()
    val outSrcDir = File(workDir, "java_src").apply { mkdirs() }

    val dexStats = if (inputFile.extension.equals("dex", true)) {
        val info = analyzer.analyzeDex(inputFile)
        "DEX Classes: ${info.classCount} | Methods: ${info.methodCount} | Fields: ${info.fieldCount}\n"
    } else ""

    val res = analyzer.decompileToJava(inputFile, outSrcDir)
    val javaFiles = outSrcDir.walkTopDown()
        .filter { it.isFile && it.extension == "java" }
        .toList()

    val summary = if (res.success) {
        buildString {
            append(dexStats)
            appendLine("Decompiled ${javaFiles.size} Java source files.")
            if (javaFiles.isNotEmpty()) {
                appendLine("\nSample files:")
                javaFiles.take(12).forEach {
                    appendLine(" • ${it.relativeTo(outSrcDir).path}")
                }
            }
        }
    } else {
        "Decompilation error: ${res.error}"
    }

    return ToolOutputState(
        title = "DEX Decompiler (JADX)",
        summary = summary,
        editableFiles = javaFiles.take(15)
    )
}

private fun runSmaliDisassembler(inputFile: File, workDir: File): ToolOutputState {
    val targetDex = if (inputFile.extension.equals("apk", true)) {
        val extracted = File(workDir, "classes.dex")
        ZipFile(inputFile).use { zip ->
            val entry = zip.getEntry("classes.dex")
                ?: throw IllegalStateException("No classes.dex found inside APK")
            zip.getInputStream(entry).use { inp ->
                FileOutputStream(extracted).use { out -> inp.copyTo(out) }
            }
        }
        extracted
    } else {
        inputFile
    }

    val res = SmaliEngine().disassembleDex(targetDex)
    return if (res.success) {
        val classListText = res.classes.joinToString("\n")
        val listFile = File(workDir, "${targetDex.nameWithoutExtension}_classes.smali.txt").apply {
            writeText(classListText)
        }
        val preview = buildString {
            appendLine("DEX File: ${targetDex.name}")
            appendLine("Total Classes: ${res.classes.size}\n")
            res.classes.take(30).forEach { appendLine(it) }
            if (res.classes.size > 30) appendLine("... (${res.classes.size - 30} more)")
        }
        ToolOutputState(
            title = "Smali / DEX Classes",
            summary = preview,
            exportFile = listFile,
            exportDefaultName = listFile.name,
            editableFiles = listOf(listFile)
        )
    } else {
        ToolOutputState(
            title = "Smali Disassemble Failed",
            summary = res.error ?: "Could not read DEX file"
        )
    }
}

private fun runApkSigner(inputApk: File, workDir: File): ToolOutputState {
    val signedFile = File(workDir, "signed_${inputApk.name}")
    val res = ApkSignerTool().signWithDefaultKey(inputApk, signedFile)
    return if (res.success && res.signedFile != null) {
        ToolOutputState(
            title = "APK Signed Successfully",
            summary = "Input: ${inputApk.name}\nSigned: ${res.signedFile.name}\nSize: ${formatBytes(res.signedFile.length())}\nSchemes: APK Signature v1 + v2 (RSA 2048)",
            exportFile = res.signedFile,
            exportDefaultName = res.signedFile.name
        )
    } else {
        ToolOutputState(
            title = "APK Signing Failed",
            summary = res.error ?: "Signing error"
        )
    }
}

private suspend fun runZipRebuilder(context: Context, inputZip: File, workDir: File): ToolOutputState {
    val extractDir = File(workDir, "extracted").apply { mkdirs() }
    ZipFile(inputZip).use { zip ->
        val canonicalRoot = extractDir.canonicalPath + File.separator
        zip.entries().asSequence().forEach { entry ->
            val out = File(extractDir, entry.name)
            if (!out.canonicalPath.startsWith(canonicalRoot)) {
                throw SecurityException("Invalid ZIP entry: ${entry.name}")
            }
            if (entry.isDirectory) out.mkdirs() else {
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { inp ->
                    FileOutputStream(out).use { fos -> inp.copyTo(fos) }
                }
            }
        }
    }
    val outApk = File(workDir, "rebuilt_${inputZip.nameWithoutExtension}.apk")
    val res = ApkProcessor(context).rebuildApk(extractDir, outApk)
    return res.fold(
        onSuccess = { file ->
            ToolOutputState(
                title = "APK Rebuilt",
                summary = "Source: ${inputZip.name}\nOutput: ${file.name}\nSize: ${formatBytes(file.length())}",
                exportFile = file,
                exportDefaultName = file.name
            )
        },
        onFailure = { err ->
            ToolOutputState("Rebuild Failed", err.message ?: "Rebuild failed")
        }
    )
}

private fun runResourceEditor(inputFile: File, workDir: File): ToolOutputState {
    val parser = AxmlParser()
    if (inputFile.extension.equals("apk", true)) {
        val extractedList = mutableListOf<File>()
        ZipFile(inputFile).use { zip ->
            zip.entries().asSequence()
                .filter { !it.isDirectory && (it.name == "AndroidManifest.xml" || (it.name.startsWith("res/") && it.name.endsWith(".xml"))) }
                .take(20)
                .forEach { entry ->
                    val bytes = zip.getInputStream(entry).readBytes()
                    val decoded = parser.decodeBinaryXml(bytes)
                    val safeName = entry.name.replace('/', '_')
                    val outXml = File(workDir, safeName).apply { writeText(decoded) }
                    extractedList.add(outXml)
                }
        }
        return ToolOutputState(
            title = "APK XML Resources",
            summary = "Extracted ${extractedList.size} decoded XML resources from ${inputFile.name}. Tap a file below to edit:",
            editableFiles = extractedList
        )
    }

    if (inputFile.extension.equals("arsc", true)) {
        val strings = extractArscStrings(inputFile.readBytes())
        val textFile = File(workDir, "${inputFile.nameWithoutExtension}_strings.txt").apply {
            writeText(strings.joinToString("\n"))
        }
        return ToolOutputState(
            title = "ARSC Resource Strings",
            summary = "Extracted ${strings.size} strings from ${inputFile.name}.\n\n" +
                strings.take(25).joinToString("\n"),
            exportFile = textFile,
            exportDefaultName = textFile.name,
            editableFiles = listOf(textFile)
        )
    }

    val bytes = inputFile.readBytes()
    val editable = if (parser.isBinaryXml(bytes)) {
        File(workDir, "${inputFile.nameWithoutExtension}_decoded.xml").apply {
            writeText(parser.decodeBinaryXml(bytes))
        }
    } else {
        inputFile
    }
    return ToolOutputState(
        title = "",
        summary = "",
        editableFiles = listOf(editable)
    )
}

private fun runImageOptimizer(inputFile: File, workDir: File): ToolOutputState {
    val outPng = File(workDir, "optimized_${inputFile.nameWithoutExtension}.png")
    val res = PngQuantizer().compress(inputFile, outPng)
    return if (res.success) {
        val bmp = BitmapFactory.decodeFile(outPng.absolutePath)
        val pct = String.format("%.1f", res.savingsPercent)
        ToolOutputState(
            title = "Image Optimized",
            summary = "Original: ${formatBytes(res.originalSize)}\nCompressed: ${formatBytes(res.compressedSize)}\nDifference: $pct%",
            previewBitmap = bmp,
            exportFile = outPng,
            exportDefaultName = outPng.name
        )
    } else {
        ToolOutputState("Optimization Failed", res.error ?: "Could not optimize image")
    }
}

private fun runAxmlViewer(inputFile: File, workDir: File): ToolOutputState {
    val parser = AxmlParser()
    val xmlBytes = if (inputFile.extension.equals("apk", true)) {
        ZipFile(inputFile).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml")
                ?: throw IllegalStateException("AndroidManifest.xml not found in APK")
            zip.getInputStream(entry).readBytes()
        }
    } else {
        inputFile.readBytes()
    }

    val decodedXml = parser.decodeBinaryXml(xmlBytes)
    val outXml = File(workDir, "${inputFile.nameWithoutExtension}_decoded.xml").apply {
        writeText(decodedXml)
    }
    return ToolOutputState(
        title = "AXML Viewer",
        summary = decodedXml.take(6000),
        exportFile = outXml,
        exportDefaultName = outXml.name,
        editableFiles = listOf(outXml)
    )
}

private fun runSvgRenderer(inputFile: File, workDir: File): ToolOutputState {
    val outPng = File(workDir, "${inputFile.nameWithoutExtension}_rendered.png")
    val ok = ImageTools().convertSvgToPng(inputFile, outPng, 512, 512)
    return if (ok && outPng.exists()) {
        val bmp = BitmapFactory.decodeFile(outPng.absolutePath)
        ToolOutputState(
            title = "SVG Renderer",
            summary = "Rendered ${inputFile.name} to 512x512 PNG (${formatBytes(outPng.length())})",
            previewBitmap = bmp,
            exportFile = outPng,
            exportDefaultName = outPng.name
        )
    } else {
        ToolOutputState("SVG Render Failed", "Invalid or unsupported SVG file")
    }
}

private fun extractArscStrings(bytes: ByteArray): List<String> {
    val result = mutableListOf<String>()
    val sb = StringBuilder()
    for (b in bytes) {
        val c = b.toInt() and 0xFF
        if (c in 32..126) {
            sb.append(c.toChar())
        } else {
            if (sb.length >= 4) {
                result.add(sb.toString())
            }
            sb.clear()
        }
    }
    if (sb.length >= 4) result.add(sb.toString())
    return result.distinct().take(500)
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    var name: String? = null
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            name = cursor.getString(idx)
        }
    }
    return name ?: "picked_file_${System.currentTimeMillis()}"
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

@Composable
private fun ToolCard(
    tool: ToolItem,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted)
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
            else
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                tool.icon,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tool.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = tool.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
