package com.decode.app.engine.caproj

import android.content.Context
import android.graphics.*
import com.decode.app.data.model.Project
import com.decode.app.engine.arsc.ArscParser
import com.decode.app.engine.axml.AxmlParser
import com.decode.app.engine.dex.Dex2JarConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class CaprojGenerator(private val context: Context? = null) {

    data class CaprojBuildResult(
        val success: Boolean,
        val outputFile: File? = null,
        val projectName: String = "",
        val packageName: String = "",
        val totalFiles: Int = 0,
        val mappedFilesCount: Int = totalFiles,
        val javaFilesCount: Int = 0,
        val smaliFilesCount: Int = 0,
        val resFilesCount: Int = 0,
        val assetsCount: Int = 0,
        val jniLibsCount: Int = 0,
        val error: String? = null
    )

    data class ManifestMetadata(
        val packageName: String,
        val versionCode: Int,
        val versionName: String,
        val minSdk: Int,
        val targetSdk: Int
    )

    private val axmlParser = AxmlParser()
    private val arscParser = ArscParser()
    private val dex2JarConverter = Dex2JarConverter()

    // ==================== 1. DIRECT APK -> .CAPROJ ====================

    fun generateFromApk(
        apkFile: File,
        outputCaprojFile: File,
        onProgress: (String) -> Unit = {}
    ): CaprojBuildResult {
        if (!apkFile.exists() || !apkFile.isFile) {
            return CaprojBuildResult(success = false, error = "APK फाइल नहीं मिली")
        }

        val baseCache = context?.cacheDir ?: outputCaprojFile.parentFile ?: apkFile.parentFile
        val stagingRoot = File(baseCache, "caproj_stage_${System.currentTimeMillis()}").apply { mkdirs() }
        val dexTempDir = File(stagingRoot, "_dex_tmp").apply { mkdirs() }
        val projectDir = File(stagingRoot, "project").apply { mkdirs() }
        val appModuleDir = File(projectDir, "app").apply { mkdirs() }
        val appMainDir = File(appModuleDir, "src/main").apply { mkdirs() }

        return try {
            onProgress("Step 1/5: resources.arsc और AndroidManifest.xml डिकोड हो रहे हैं...")

            var arscResult = ArscParser.ArscResult(emptyMap(), emptyMap())
            var rawManifestBytes: ByteArray? = null
            val dexFiles = mutableListOf<File>()
            var bestLauncherIconBytes: ByteArray? = null
            var bestLauncherIconSize = -1

            ZipFile(apkFile).use { zip ->
                zip.getEntry("resources.arsc")?.let { arscEntry ->
                    val arscBytes = zip.getInputStream(arscEntry).use { it.readBytes() }
                    arscResult = arscParser.parse(arscBytes)
                }
                zip.getEntry("AndroidManifest.xml")?.let { manifestEntry ->
                    rawManifestBytes = zip.getInputStream(manifestEntry).use { it.readBytes() }
                }
            }

            var resFilesCount = 0
            val destResDir = File(appMainDir, "res").apply { mkdirs() }

            for ((relValPath, xmlContent) in arscResult.valuesXmlFiles) {
                if (relValPath.endsWith("public.xml", ignoreCase = true)) continue
                val outFile = File(destResDir, relValPath)
                outFile.parentFile?.mkdirs()
                val sanitizedXml = sanitizeResourceXml(xmlContent, outFile.name)
                outFile.writeText(sanitizedXml, Charsets.UTF_8)
                resFilesCount++
            }

            val decodedManifestRaw = rawManifestBytes?.let {
                axmlParser.decodeBinaryXml(it, arscResult.idToRef)
            } ?: defaultManifest("com.decoded.app")

            val parsedInfo = axmlParser.parse(decodedManifestRaw.toByteArray(Charsets.UTF_8))
            val meta = ManifestMetadata(
                packageName = parsedInfo.packageName?.takeIf { it.isNotBlank() } ?: "com.decoded.app",
                versionCode = (parsedInfo.versionCode ?: 1).coerceAtLeast(1),
                versionName = parsedInfo.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0",
                minSdk = (parsedInfo.minSdk ?: 24).coerceIn(21, 35),
                targetSdk = (parsedInfo.targetSdk ?: 34).coerceIn(24, 35)
            )

            val manifestClasses = collectManifestComponentClasses(decodedManifestRaw, meta.packageName)
            val appName = extractAppLabel(decodedManifestRaw, File(destResDir, "values/strings.xml"))
                ?: apkFile.nameWithoutExtension.ifBlank { meta.packageName.substringAfterLast('.') }

            // AAPT2-Safe Manifest
            val cleanManifest = sanitizeAndroidManifestSafe(decodedManifestRaw)
            File(appMainDir, "AndroidManifest.xml").writeText(cleanManifest, Charsets.UTF_8)

            val stringsXmlFile = File(destResDir, "values/strings.xml")
            if (!stringsXmlFile.exists()) {
                stringsXmlFile.parentFile?.mkdirs()
                val safeAppName = escapeXmlText(appName)
                stringsXmlFile.writeText(
                    """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">$safeAppName</string>
</resources>
""",
                    Charsets.UTF_8
                )
                resFilesCount++
            }

            onProgress("Step 2/5: Resources, Assets और Native Libraries निकाले जा रहे हैं...")
            var assetsCount = 0
            var jniLibsCount = 0
            val copyBuffer = ByteArray(65536)

            ZipFile(apkFile).use { zip ->
                val entries = zip.entries().asSequence().toList()
                for (entry in entries) {
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/')
                    if (name.contains("..")) continue

                    when {
                        name == "AndroidManifest.xml" || name == "resources.arsc" -> Unit

                        name.matches(Regex("""^classes\d*\.dex$""")) -> {
                            val dexOut = File(dexTempDir, name)
                            zip.getInputStream(entry).use { inp ->
                                FileOutputStream(dexOut).use { out -> inp.copyTo(out, copyBuffer.size) }
                            }
                            dexFiles.add(dexOut)
                        }

                        name.startsWith("res/") -> {
                            val relRes = name.removePrefix("res/")
                            if (relRes.isEmpty()) continue
                            val fileNameOnly = relRes.substringAfterLast('/').lowercase()
                            if (isLibraryResourceFile(fileNameOnly)) continue

                            val outFile = File(destResDir, relRes)
                            outFile.parentFile?.mkdirs()
                            val lower = relRes.lowercase()

                            if (lower.endsWith(".xml")) {
                                val rawBytes = zip.getInputStream(entry).use { it.readBytes() }
                                val decoded = if (axmlParser.isBinaryXml(rawBytes)) {
                                    axmlParser.decodeBinaryXml(rawBytes, arscResult.idToRef)
                                } else {
                                    String(rawBytes, Charsets.UTF_8)
                                }
                                outFile.writeText(sanitizeResourceXml(decoded, outFile.name), Charsets.UTF_8)
                            } else {
                                zip.getInputStream(entry).use { inp ->
                                    FileOutputStream(outFile).use { out ->
                                        var r: Int
                                        while (inp.read(copyBuffer).also { r = it } != -1) {
                                            out.write(copyBuffer, 0, r)
                                        }
                                    }
                                }
                                if (lower.contains("ic_launcher") && lower.endsWith(".png") &&
                                    !lower.contains("background") && !lower.contains("monochrome") &&
                                    outFile.length() > bestLauncherIconSize
                                ) {
                                    bestLauncherIconSize = outFile.length().toInt()
                                    bestLauncherIconBytes = outFile.readBytes()
                                }
                            }
                            resFilesCount++
                        }

                        name.startsWith("assets/") -> {
                            val relAsset = name.removePrefix("assets/")
                            if (relAsset.isNotEmpty()) {
                                val outFile = File(appMainDir, "assets/$relAsset")
                                outFile.parentFile?.mkdirs()
                                zip.getInputStream(entry).use { inp ->
                                    FileOutputStream(outFile).use { out ->
                                        var r: Int
                                        while (inp.read(copyBuffer).also { r = it } != -1) {
                                            out.write(copyBuffer, 0, r)
                                        }
                                    }
                                }
                                assetsCount++
                            }
                        }

                        name.startsWith("lib/") && name.endsWith(".so") -> {
                            val relLib = name.removePrefix("lib/")
                            if (relLib.isNotEmpty()) {
                                val outFile = File(appMainDir, "jniLibs/$relLib")
                                outFile.parentFile?.mkdirs()
                                zip.getInputStream(entry).use { inp ->
                                    FileOutputStream(outFile).use { out ->
                                        var r: Int
                                        while (inp.read(copyBuffer).also { r = it } != -1) {
                                            out.write(copyBuffer, 0, r)
                                        }
                                    }
                                }
                                jniLibsCount++
                            }
                        }

                        name.startsWith("META-INF/") ||
                        name.startsWith("kotlin/") ||
                        name.startsWith("okhttp3/") ||
                        name.startsWith("org/jetbrains/") ||
                        name.startsWith("org/intellij/") ||
                        name.endsWith(".kotlin_builtins") ||
                        name.endsWith(".kotlin_module") ||
                        name == "DebugProbesKt.bin" -> Unit

                        else -> {
                            val outFile = File(appMainDir, "resources/$name")
                            outFile.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { inp ->
                                FileOutputStream(outFile).use { out ->
                                    var r: Int
                                    while (inp.read(copyBuffer).also { r = it } != -1) {
                                        out.write(copyBuffer, 0, r)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // मिसिंग @style / @string / @color रेफरेंस की भरपाई करें ताकि AAPT2 फेल न हो
            ensureReferencedValuesExistSafe(cleanManifest, destResDir, appName)

            arscResult = ArscParser.ArscResult(emptyMap(), emptyMap())
            System.gc()

            // Step 3: Hybrid Decompilation (JADX + dexlib2 fallback)
            onProgress("Step 3/5: DEX से असली Java सोर्स कोड निकाला जा रहा है...")
            val javaRootDir = File(appMainDir, "java").apply { mkdirs() }
            val detectedLibs = linkedSetOf<String>()

            var javaFilesCount = dex2JarConverter.decompileDexFilesHybrid(
                dexFiles = dexFiles,
                javaOutputDir = javaRootDir,
                appPackageName = meta.packageName,
                manifestClasses = manifestClasses,
                detectedLibsOut = detectedLibs,
                onProgress = onProgress
            )

            if (javaFilesCount == 0) {
                val pkgPath = meta.packageName.replace('.', '/')
                val placeholder = File(javaRootDir, "$pkgPath/MainActivity.java")
                placeholder.parentFile?.mkdirs()
                placeholder.writeText(
                    """package ${meta.packageName};

import android.app.Activity;
import android.os.Bundle;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }
}
""",
                    Charsets.UTF_8
                )
                javaFilesCount = 1
            }

            dexTempDir.deleteRecursively()

            // Step 4: CodeAssist प्रोजेक्ट और बिल्ड फाइलें लिखें
            onProgress("Step 4/5: CodeAssist बिल्ड और मॉड्यूल कॉन्फ़िग तैयार हो रहे हैं...")
            val mergedDeps = detectRequiredDependenciesSafe(appMainDir, detectedLibs)
            writeCodeAssistConfigs(
                projectRootDir = projectDir,
                appModuleDir = appModuleDir,
                projectName = appName,
                meta = meta,
                dependencies = mergedDeps
            )

            val iconFile = File(projectDir, "icon.png")
            iconFile.writeBytes(bestLauncherIconBytes ?: generateFallbackIconPng())

            // Step 5: .caproj ZIP पैक करें
            onProgress("Step 5/5: .caproj प्रोजेक्ट पैकेज बनाया जा रहा है...")
            outputCaprojFile.parentFile?.mkdirs()
            if (outputCaprojFile.exists()) outputCaprojFile.delete()
            val totalArchiveFiles = packDirectoryToZip(projectDir, outputCaprojFile)

            CaprojBuildResult(
                success = true,
                outputFile = outputCaprojFile,
                projectName = appName,
                packageName = meta.packageName,
                totalFiles = totalArchiveFiles,
                mappedFilesCount = totalArchiveFiles,
                javaFilesCount = javaFilesCount,
                smaliFilesCount = 0,
                resFilesCount = resFilesCount,
                assetsCount = assetsCount,
                jniLibsCount = jniLibsCount
            )
        } catch (t: Throwable) {
            t.printStackTrace()
            CaprojBuildResult(
                success = false,
                error = "${t.javaClass.simpleName}: ${t.message ?: "Failed to generate .caproj"}"
            )
        } finally {
            runCatching { stagingRoot.deleteRecursively() }
        }
    }

    // ==================== 2. WORKSPACE / DIRECTORY -> .CAPROJ ====================

    suspend fun generateFromWorkspace(
        workspaceDir: File? = null,
        project: Project? = null,
        outputCaprojFile: File,
        onProgress: ((String) -> Unit)? = null
    ): CaprojBuildResult {
        val resolvedDir = workspaceDir
            ?: project?.let { resolveWorkspaceFromProject(it) }
            ?: return CaprojBuildResult(success = false, error = "प्रोजेक्ट फोल्डर नहीं मिला")

        val resolvedName = project?.name?.takeIf { it.isNotBlank() } ?: resolvedDir.name

        return generateFromDirectory(
            workspaceDir = resolvedDir,
            outputFile = outputCaprojFile,
            projectName = resolvedName,
            onProgress = onProgress
        )
    }

    suspend fun generateCaproj(
        decodedProjectDir: File,
        outputCaprojFile: File,
        projectName: String = decodedProjectDir.name,
        onProgress: ((Int, String) -> Unit)? = null
    ): CaprojBuildResult {
        onProgress?.invoke(10, "प्रोजेक्ट मैपिंग शुरू हो रही है...")
        val res = generateFromDirectory(
            workspaceDir = decodedProjectDir,
            outputFile = outputCaprojFile,
            projectName = projectName,
            onProgress = { msg -> onProgress?.invoke(60, msg) }
        )
        onProgress?.invoke(100, if (res.success) "पूरा हुआ" else (res.error ?: "त्रुटि"))
        return res
    }

    suspend fun generateFromDirectory(
        workspaceDir: File,
        outputFile: File,
        projectName: String = workspaceDir.name,
        onProgress: ((String) -> Unit)? = null
    ): CaprojBuildResult = withContext(Dispatchers.IO) {
        if (!workspaceDir.exists() || !workspaceDir.isDirectory) {
            return@withContext CaprojBuildResult(
                success = false,
                error = "प्रोजेक्ट फोल्डर नहीं मिला: ${workspaceDir.absolutePath}"
            )
        }

        val stagingDir = File(
            outputFile.parentFile ?: workspaceDir.parentFile,
            ".caproj_staging_${System.currentTimeMillis()}"
        )

        try {
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            onProgress?.invoke("Step 1/5: AndroidManifest.xml तैयार हो रहा है...")
            val manifestFile = File(workspaceDir, "AndroidManifest.xml")
            val meta = extractManifestMetadata(manifestFile, fallbackName = projectName)
            val displayProjectName = projectName.ifBlank { meta.packageName.substringAfterLast('.') }

            val appModuleDir = File(stagingDir, "app").apply { mkdirs() }
            val appMainDir = File(appModuleDir, "src/main").apply { mkdirs() }
            var resCount = 0
            var assetsCount = 0
            var jniLibsCount = 0
            var javaCount = 0
            var bestLauncherIconBytes: ByteArray? = null
            var bestLauncherIconSize = -1

            var sanitizedManifestText = ""
            var manifestClasses = emptySet<String>()
            if (manifestFile.exists() && manifestFile.isFile) {
                val rawManifest = manifestFile.readText(Charsets.UTF_8)
                manifestClasses = collectManifestComponentClasses(rawManifest, meta.packageName)
                sanitizedManifestText = sanitizeAndroidManifestSafe(rawManifest)
                File(appMainDir, "AndroidManifest.xml").writeText(sanitizedManifestText, Charsets.UTF_8)
            }

            onProgress?.invoke("Step 2/5: Resources (res/) साफ और मैप किए जा रहे हैं...")
            val srcResDir = File(workspaceDir, "res")
            val destResDir = File(appMainDir, "res").apply { mkdirs() }
            if (srcResDir.exists() && srcResDir.isDirectory) {
                resCount = copyAndSanitizeResourcesSafe(srcResDir, destResDir) { pngFile ->
                    val lower = pngFile.name.lowercase()
                    if (lower.contains("ic_launcher") && lower.endsWith(".png") &&
                        !lower.contains("background") && !lower.contains("monochrome") &&
                        pngFile.length() > bestLauncherIconSize
                    ) {
                        bestLauncherIconSize = pngFile.length().toInt()
                        bestLauncherIconBytes = pngFile.readBytes()
                    }
                }
            }

            if (sanitizedManifestText.isNotEmpty()) {
                ensureReferencedValuesExistSafe(sanitizedManifestText, destResDir, displayProjectName)
            }

            onProgress?.invoke("Step 3/5: Assets और Native Libraries मैप हो रहे हैं...")
            val srcAssetsDir = File(workspaceDir, "assets")
            if (srcAssetsDir.exists() && srcAssetsDir.isDirectory) {
                assetsCount = copyDirectoryComplete(srcAssetsDir, File(appMainDir, "assets"))
            }

            val srcLibDir = File(workspaceDir, "lib")
            if (srcLibDir.exists() && srcLibDir.isDirectory) {
                jniLibsCount = copyDirectoryComplete(srcLibDir, File(appMainDir, "jniLibs"))
            }

            onProgress?.invoke("Step 4/5: DEX से असली Java सोर्स कोड निकाला जा रहा है...")
            val targetJavaDir = File(appMainDir, "java").apply { mkdirs() }
            val srcJavaDir = File(workspaceDir, "java")
            if (srcJavaDir.exists() && srcJavaDir.isDirectory) {
                javaCount += copyDirectoryComplete(srcJavaDir, targetJavaDir)
            }

            val detectedLibs = linkedSetOf<String>()
            javaCount = dex2JarConverter.decompileAllDexToJava(
                projectDir = workspaceDir,
                javaOutputDir = targetJavaDir,
                appPackageName = meta.packageName,
                manifestClasses = manifestClasses,
                detectedLibsOut = detectedLibs,
                onProgress = onProgress
            ).coerceAtLeast(javaCount)

            onProgress?.invoke("Step 5/5: CodeAssist प्रोजेक्ट पैकेज (.caproj) बनाया जा रहा है...")
            val detectedDeps = detectRequiredDependenciesSafe(appMainDir, detectedLibs)
            writeCodeAssistConfigs(
                projectRootDir = stagingDir,
                appModuleDir = appModuleDir,
                projectName = displayProjectName,
                meta = meta,
                dependencies = detectedDeps
            )

            File(stagingDir, "icon.png").writeBytes(bestLauncherIconBytes ?: generateFallbackIconPng())

            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()
            val totalFiles = packDirectoryToZip(stagingDir, outputFile)

            CaprojBuildResult(
                success = true,
                outputFile = outputFile,
                projectName = displayProjectName,
                packageName = meta.packageName,
                totalFiles = totalFiles,
                mappedFilesCount = totalFiles,
                javaFilesCount = javaCount,
                smaliFilesCount = 0,
                resFilesCount = resCount,
                assetsCount = assetsCount,
                jniLibsCount = jniLibsCount
            )
        } catch (t: Throwable) {
            t.printStackTrace()
            CaprojBuildResult(
                success = false,
                error = t.message ?: t.javaClass.simpleName
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    // ==================== AAPT2-SAFE XML SANITIZERS ====================

    private fun sanitizeAndroidManifestSafe(rawXml: String): String {
        var xml = rawXml
            .replace(Regex("""\s+android:compileSdkVersion\s*=\s*"[^"]*""""), "")
            .replace(Regex("""\s+android:compileSdkVersionCodename\s*=\s*"[^"]*""""), "")
            .replace(Regex("""\s+platformBuildVersionCode\s*=\s*"[^"]*""""), "")
            .replace(Regex("""\s+platformBuildVersionName\s*=\s*"[^"]*""""), "")
            .replace(Regex("""\s+android:isSplitRequired\s*=\s*"[^"]*""""), "")
            .replace(Regex("""\s+android:requiredSplitTypes\s*=\s*"[^"]*""""), "")
            .replace(Regex("""\s+android:splitTypes\s*=\s*"[^"]*""""), "")
            .replace(Regex("""\s+[a-zA-Z0-9_:]+\s*=\s*"@0x[0-9a-fA-F]+""""), "")
            .replace(Regex("""\s+[a-zA-Z0-9_:]+\s*=\s*"\?0x[0-9a-fA-F]+""""), "")
            .replace("@*android:", "@android:")

        for (tag in listOf("activity", "service", "receiver")) {
            xml = injectExportedAttributeLinear(xml, tag)
        }
        return xml
    }

    private fun injectExportedAttributeLinear(xml: String, tagName: String): String {
        val openToken = "<$tagName"
        val closeToken = "</$tagName>"
        val sb = StringBuilder(xml.length + 256)
        var cursor = 0

        while (cursor < xml.length) {
            val startIdx = xml.indexOf(openToken, cursor)
            if (startIdx == -1) {
                sb.append(xml, cursor, xml.length)
                break
            }

            val nextCharIdx = startIdx + openToken.length
            if (nextCharIdx < xml.length && !xml[nextCharIdx].isWhitespace() && xml[nextCharIdx] != '>') {
                sb.append(xml, cursor, nextCharIdx)
                cursor = nextCharIdx
                continue
            }

            val tagEndIdx = xml.indexOf('>', nextCharIdx)
            if (tagEndIdx == -1) {
                sb.append(xml, cursor, xml.length)
                break
            }

            sb.append(xml, cursor, startIdx)

            if (xml[tagEndIdx - 1] == '/') {
                sb.append(xml, startIdx, tagEndIdx + 1)
                cursor = tagEndIdx + 1
                continue
            }

            val closeIdx = xml.indexOf(closeToken, tagEndIdx + 1)
            if (closeIdx == -1) {
                sb.append(xml, startIdx, tagEndIdx + 1)
                cursor = tagEndIdx + 1
                continue
            }

            val openTagHeader = xml.substring(startIdx, tagEndIdx)
            val bodyAndClose = xml.substring(tagEndIdx, closeIdx + closeToken.length)

            if (bodyAndClose.contains("<intent-filter") && !openTagHeader.contains("android:exported")) {
                sb.append(openTagHeader).append(" android:exported=\"true\"").append(bodyAndClose)
            } else {
                sb.append(openTagHeader).append(bodyAndClose)
            }
            cursor = closeIdx + closeToken.length
        }

        return sb.toString()
    }

    private fun sanitizeResourceXml(rawContent: String, fileName: String): String {
        var content = rawContent
        if (content.contains("@*android:")) {
            content = content.replace("@*android:", "@android:")
        }
        if (content.contains("@0x")) {
            content = content.replace(Regex("""@0x[0-9a-fA-F]+"""), "@null")
        }
        if (content.contains("?0x")) {
            content = content.replace(Regex("""\?0x[0-9a-fA-F]+"""), "?android:attr/textAppearance")
        }
        if (fileName.equals("strings.xml", ignoreCase = true)) {
            content = sanitizeStringsXmlLinear(content)
        }
        return content
    }

    private fun copyAndSanitizeResourcesSafe(
        srcResDir: File,
        destResDir: File,
        onPngFound: ((File) -> Unit)? = null
    ): Int {
        var count = 0
        destResDir.mkdirs()

        srcResDir.walkTopDown().forEach { item ->
            val relPath = item.relativeTo(srcResDir).path.replace("\\", "/")
            if (relPath.isEmpty()) return@forEach

            val fileNameOnly = item.name.lowercase()
            if (fileNameOnly == "public.xml" || isLibraryResourceFile(fileNameOnly)) {
                return@forEach
            }

            val target = File(destResDir, relPath)
            if (item.isDirectory) {
                target.mkdirs()
            } else if (item.isFile) {
                target.parentFile?.mkdirs()
                if (item.extension.equals("xml", ignoreCase = true)) {
                    val sanitized = sanitizeResourceXml(item.readText(Charsets.UTF_8), item.name)
                    target.writeText(sanitized, Charsets.UTF_8)
                } else {
                    item.copyTo(target, overwrite = true)
                    if (fileNameOnly.endsWith(".png")) {
                        onPngFound?.invoke(target)
                    }
                }
                count++
            }
        }
        return count
    }

    private fun sanitizeStringsXmlLinear(xml: String): String {
        val sb = StringBuilder(xml.length + 128)
        var cursor = 0
        val openToken = "<string"
        val closeToken = "</string>"

        while (cursor < xml.length) {
            val startIdx = xml.indexOf(openToken, cursor)
            if (startIdx == -1) {
                sb.append(xml, cursor, xml.length)
                break
            }

            val nextCharIdx = startIdx + openToken.length
            if (nextCharIdx < xml.length && !xml[nextCharIdx].isWhitespace() && xml[nextCharIdx] != '>') {
                sb.append(xml, cursor, nextCharIdx)
                cursor = nextCharIdx
                continue
            }

            val tagEndIdx = xml.indexOf('>', nextCharIdx)
            if (tagEndIdx == -1) {
                sb.append(xml, cursor, xml.length)
                break
            }

            sb.append(xml, cursor, tagEndIdx + 1)

            if (xml[tagEndIdx - 1] == '/') {
                cursor = tagEndIdx + 1
                continue
            }

            val closeIdx = xml.indexOf(closeToken, tagEndIdx + 1)
            if (closeIdx == -1) {
                sb.append(xml, tagEndIdx + 1, xml.length)
                break
            }

            var body = xml.substring(tagEndIdx + 1, closeIdx)
            if (body.contains('\'')) {
                body = body.replace(Regex("""(?<!\\)'"""), """\'""")
            }
            if (body.startsWith("@") && !body.matches(Regex("""^@(android:)?[a-z]+/[a-zA-Z0-9_.]+$"""))) {
                body = "\\$body"
            }

            sb.append(body).append(closeToken)
            cursor = closeIdx + closeToken.length
        }

        return sb.toString()
    }

    private fun ensureReferencedValuesExistSafe(
        manifestXml: String,
        destResDir: File,
        fallbackAppName: String
    ) {
        val valuesDir = File(destResDir, "values").apply { mkdirs() }
        val definedNames = HashSet<String>(512)
        val nameAttrRegex = Regex("""name\s*=\s*"([^"]+)"""")

        valuesDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("xml", ignoreCase = true) }
            ?.forEach { file ->
                runCatching {
                    file.useLines(Charsets.UTF_8) { lines ->
                        lines.forEach { line ->
                            if (line.contains("name=")) {
                                nameAttrRegex.findAll(line).forEach { m ->
                                    definedNames.add(m.groupValues[1])
                                }
                            }
                        }
                    }
                }
            }

        val missingStyles = Regex("""@style/([a-zA-Z0-9_.]+)""")
            .findAll(manifestXml)
            .map { it.groupValues[1] }
            .distinct()
            .filter { it !in definedNames }
            .toList()

        val missingStrings = Regex("""@string/([a-zA-Z0-9_.]+)""")
            .findAll(manifestXml)
            .map { it.groupValues[1] }
            .distinct()
            .filter { it !in definedNames }
            .toList()

        if (missingStyles.isEmpty() && missingStrings.isEmpty()) return

        val safeAppName = escapeXmlText(fallbackAppName).replace("'", "\\'")
        val fallbackXml = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
            for (s in missingStrings) {
                append("    <string name=\"").append(s).append("\">").append(safeAppName).append("</string>\n")
            }
            for (st in missingStyles) {
                append("    <style name=\"").append(st).append("\" parent=\"Theme.AppCompat.Light.NoActionBar\" />\n")
            }
            append("</resources>\n")
        }
        File(valuesDir, "decode_auto_fallbacks.xml").writeText(fallbackXml, Charsets.UTF_8)
    }

    private fun isLibraryResourceFile(fileNameOnly: String): Boolean {
        return fileNameOnly.startsWith("abc_") ||
            fileNameOnly.startsWith("mtrl_") ||
            fileNameOnly.startsWith("m3_") ||
            fileNameOnly.startsWith("design_") ||
            fileNameOnly.startsWith("notification_") ||
            fileNameOnly.startsWith("common_google_play_services_") ||
            fileNameOnly.startsWith("googleg_") ||
            fileNameOnly.startsWith("tooltip_frame_")
    }

    // ==================== CODEASSIST CONFIG & PACKAGING ====================

    private fun detectRequiredDependenciesSafe(
        appMainDir: File,
        dexDetectedLibs: Set<String>
    ): Map<String, String> {
        val deps = linkedMapOf(
            "androidx.core:core" to "1.13.1",
            "androidx.appcompat:appcompat" to "1.7.0",
            "com.google.android.material:material" to "1.12.0",
            "androidx.constraintlayout:constraintlayout" to "2.1.4",
            "androidx.multidex:multidex" to "2.0.1"
        )

        for (coord in dexDetectedLibs) {
            val parts = coord.split(':')
            if (parts.size == 3) {
                deps["${parts[0]}:${parts[1]}"] = parts[2]
            }
        }

        val filesToCheck = listOf(
            File(appMainDir, "AndroidManifest.xml"),
            File(appMainDir, "res/values/styles.xml"),
            File(appMainDir, "res/values/themes.xml")
        )

        for (f in filesToCheck) {
            if (!f.exists()) continue
            runCatching {
                f.useLines(Charsets.UTF_8) { lines ->
                    lines.forEach { line ->
                        if (line.contains("RecyclerView", ignoreCase = true)) {
                            deps["androidx.recyclerview:recyclerview"] = "1.3.2"
                        }
                        if (line.contains("CardView", ignoreCase = true)) {
                            deps["androidx.cardview:cardview"] = "1.0.0"
                        }
                        if (line.contains("ViewPager2", ignoreCase = true)) {
                            deps["androidx.viewpager2:viewpager2"] = "1.1.0"
                        }
                    }
                }
            }
        }
        return deps
    }

    private fun writeCodeAssistConfigs(
        projectRootDir: File,
        appModuleDir: File,
        projectName: String,
        meta: ManifestMetadata,
        dependencies: Map<String, String>
    ) {
        // 1. project.json
        val projectJson = JSONObject().apply {
            put("name", projectName)
            put("packageName", meta.packageName)
            put("modules", JSONArray().put("app"))
        }
        File(projectRootDir, "project.json").writeText(projectJson.toString(2), Charsets.UTF_8)

        // 2. project.toml
        File(projectRootDir, "project.toml").writeText(
            """name = "${projectName.replace("\"", "")}"
modules = ["app"]
""",
            Charsets.UTF_8
        )

        // 3. app/module.toml (CodeAssist Native Module Spec)
        val moduleToml = buildString {
            append("name = \"app\"\n")
            append("type = \"android_app\"\n")
            append("packageName = \"${meta.packageName}\"\n")
            append("minSdk = ${meta.minSdk}\n")
            append("targetSdk = ${meta.targetSdk}\n")
            append("compileSdk = 34\n")
            append("versionCode = ${meta.versionCode}\n")
            append("versionName = \"${meta.versionName}\"\n\n")
            append("[dependencies]\n")
            for ((artifact, version) in dependencies) {
                append("\"$artifact\" = \"$version\"\n")
            }
        }
        File(appModuleDir, "module.toml").writeText(moduleToml, Charsets.UTF_8)

        // 4. Gradle Compatibility Files (settings.gradle, build.gradle, app/build.gradle)
        File(projectRootDir, "settings.gradle").writeText(
            """rootProject.name = "${projectName.replace("\"", "")}"
include ':app'
""",
            Charsets.UTF_8
        )

        File(projectRootDir, "build.gradle").writeText(
            """buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath 'com.android.tools.build:gradle:8.2.2'
    }
}

allprojects {
    repositories {
        google()
        mavenCentral()
    }
}
""",
            Charsets.UTF_8
        )

        val appGradle = buildString {
            append("plugins {\n    id 'com.android.application'\n}\n\n")
            append("android {\n")
            append("    namespace '${meta.packageName}'\n")
            append("    compileSdk 34\n\n")
            append("    defaultConfig {\n")
            append("        applicationId \"${meta.packageName}\"\n")
            append("        minSdk ${meta.minSdk}\n")
            append("        targetSdk ${meta.targetSdk}\n")
            append("        versionCode ${meta.versionCode}\n")
            append("        versionName \"${meta.versionName}\"\n")
            append("        multiDexEnabled true\n")
            append("    }\n\n")
            append("    compileOptions {\n")
            append("        sourceCompatibility JavaVersion.VERSION_17\n")
            append("        targetCompatibility JavaVersion.VERSION_17\n")
            append("    }\n\n")
            append("    lint {\n")
            append("        abortOnError false\n")
            append("        checkReleaseBuilds false\n")
            append("    }\n")
            append("}\n\n")
            append("dependencies {\n")
            for ((artifact, version) in dependencies) {
                append("    implementation '$artifact:$version'\n")
            }
            append("}\n")
        }
        File(appModuleDir, "build.gradle").writeText(appGradle, Charsets.UTF_8)
    }

    private fun packDirectoryToZip(sourceDir: File, outputZip: File): Int {
        var fileCount = 0
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)
            sourceDir.walkTopDown().forEach { file ->
                if (!file.isFile) return@forEach
                val relPath = file.relativeTo(sourceDir).path.replace("\\", "/")
                if (relPath.isEmpty()) return@forEach

                val entry = ZipEntry(relPath)
                zos.putNextEntry(entry)
                FileInputStream(file).use { fis ->
                    fis.copyTo(zos, 65536)
                }
                zos.closeEntry()
                fileCount++
            }
        }
        return fileCount
    }

    // ==================== METADATA & HELPERS ====================

    private fun extractManifestMetadata(manifestFile: File, fallbackName: String): ManifestMetadata {
        if (!manifestFile.exists()) {
            return ManifestMetadata("com.decoded.${fallbackName.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { "app" }}", 1, "1.0.0", 24, 34)
        }
        val xml = manifestFile.readText(Charsets.UTF_8)
        val pkg = Regex("""package\s*=\s*"([^"]+)"""").find(xml)?.groupValues?.get(1) ?: "com.decoded.app"
        val vCode = Regex("""android:versionCode\s*=\s*"(\d+)"""").find(xml)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val vName = Regex("""android:versionName\s*=\s*"([^"]+)"""").find(xml)?.groupValues?.get(1) ?: "1.0.0"
        val minSdk = Regex("""android:minSdkVersion\s*=\s*"(\d+)"""").find(xml)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(21, 35) ?: 24
        val targetSdk = Regex("""android:targetSdkVersion\s*=\s*"(\d+)"""").find(xml)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(minSdk, 35) ?: 34
        return ManifestMetadata(pkg, vCode, vName, minSdk, targetSdk)
    }

    private fun collectManifestComponentClasses(manifestXml: String, packageName: String): Set<String> {
        val classes = linkedSetOf<String>()
        val nameRegex = Regex("""android:name\s*=\s*"([^"]+)"""")
        for (match in nameRegex.findAll(manifestXml)) {
            val raw = match.groupValues[1].trim()
            if (raw.isEmpty()) continue
            val fullClass = when {
                raw.startsWith(".") -> "$packageName$raw"
                !raw.contains(".") -> "$packageName.$raw"
                else -> raw
            }
            if (!fullClass.startsWith("android.") && !fullClass.startsWith("androidx.")) {
                classes.add(fullClass)
            }
        }
        return classes
    }

    private fun extractAppLabel(manifestXml: String, stringsXml: File): String? {
        val labelMatch = Regex("""<application[^>]*android:label\s*=\s*"([^"]+)"""", RegexOption.DOT_MATCHES_ALL)
            .find(manifestXml)?.groupValues?.get(1) ?: return null

        if (!labelMatch.startsWith("@string/")) {
            return labelMatch.takeIf { !it.startsWith("@") }
        }

        val key = labelMatch.removePrefix("@string/")
        if (stringsXml.exists()) {
            val strContent = stringsXml.readText(Charsets.UTF_8)
            val strMatch = Regex("""<string\s+name\s*=\s*"${Regex.escape(key)}"[^>]*>([^<]+)</string>""")
                .find(strContent)?.groupValues?.get(1)
            if (!strMatch.isNullOrBlank()) return strMatch
        }
        return null
    }

    private fun copyDirectoryComplete(srcDir: File, destDir: File): Int {
        var count = 0
        destDir.mkdirs()
        srcDir.walkTopDown().forEach { item ->
            val relPath = item.relativeTo(srcDir).path.replace("\\", "/")
            if (relPath.isEmpty()) return@forEach
            val target = File(destDir, relPath)
            if (item.isDirectory) {
                target.mkdirs()
            } else if (item.isFile) {
                target.parentFile?.mkdirs()
                item.copyTo(target, overwrite = true)
                count++
            }
        }
        return count
    }

    private fun resolveWorkspaceFromProject(project: Project): File? {
        val candidateMethods = listOf("getWorkspaceDir", "getProjectDir", "getDecodedDir", "getPath", "getDir")
        for (methodName in candidateMethods) {
            runCatching {
                val res = project.javaClass.methods.firstOrNull { it.name == methodName && it.parameterCount == 0 }?.invoke(project)
                when (res) {
                    is File -> if (res.exists()) return res
                    is String -> File(res).takeIf { it.exists() }?.let { return it }
                }
            }
        }
        return null
    }

    private fun defaultManifest(packageName: String): String = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="$packageName">
    <application
        android:allowBackup="true"
        android:label="@string/app_name"
        android:theme="@style/Theme.AppCompat.Light.NoActionBar">
    </application>
</manifest>
"""

    private fun escapeXmlText(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun generateFallbackIconPng(): ByteArray {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(),
            Color.parseColor("#1E88E5"),
            Color.parseColor("#0D47A1"),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 42f, 42f, paint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 76f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val yPos = (canvas.height / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText("</>", size / 2f, yPos, textPaint)

        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }
}
