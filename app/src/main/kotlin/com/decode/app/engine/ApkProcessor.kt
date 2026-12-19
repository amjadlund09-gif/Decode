package com.decode.app.engine

import android.content.Context
import android.net.Uri
import com.decode.app.engine.apktool.ApktoolEngine
import com.decode.app.engine.reandroid.ReAndroidEngine
import com.decode.app.engine.smali.SmaliEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class ApkProcessor(private val context: Context? = null) {

    data class ApkInfo(
        val packageName: String,
        val versionName: String,
        val versionCode: Int,
        val fileSize: Long,
        val outputDir: File,
        val totalFilesCount: Int = 0
    )

    private val apktoolEngine = ApktoolEngine()
    private val reAndroidEngine = ReAndroidEngine()
    private val smaliEngine = SmaliEngine()

    suspend fun processApk(
        uri: Uri,
        outputDir: File,
        onProgress: (String) -> Unit = {}
    ): Result<ApkInfo> = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext Result.failure(
            IllegalStateException("Context उपलब्ध नहीं है")
        )

        val sourceFile = File(ctx.cacheDir, "sources/${outputDir.name}.apk")
        sourceFile.parentFile?.mkdirs()
        try {
            onProgress("APK copy हो रही है...")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(sourceFile).use { output ->
                    input.copyTo(output, 16384)
                }
            } ?: return@withContext Result.failure(IllegalArgumentException("फाइल खोली नहीं जा सकी"))

            processApkFromFile(sourceFile, outputDir, onProgress)
        } catch (e: Exception) {
            if (sourceFile.exists()) sourceFile.delete()
            Result.failure(e)
        }
    }

    suspend fun processApkFromFile(
        apkFile: File,
        outputDir: File,
        onProgress: (String) -> Unit = {}
    ): Result<ApkInfo> = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || !apkFile.isFile) {
            return@withContext Result.failure(IllegalArgumentException("APK फाइल नहीं मिली: ${apkFile.name}"))
        }

        try {
            val fileSize = apkFile.length()

            // चरण 1: ARSCLib (ReAndroid) से resources + manifest + raw dex fast decode
            onProgress("Resources और manifest decode हो रहे हैं...")
            val reAndroidRes = reAndroidEngine.decode(apkFile, outputDir) { msg ->
                onProgress(msg)
            }
            if (!reAndroidRes.success) {
                onProgress("Fallback Apktool decoder पर जा रहे हैं...")
                val decodeRes = apktoolEngine.decodeApk(apkFile, outputDir)
                if (!decodeRes.success) {
                    return@withContext Result.failure(
                        RuntimeException(decodeRes.error ?: reAndroidRes.error ?: "APK डिकोड विफल रहा")
                    )
                }
                smaliEngine.disassembleAllDex(outputDir)
            }

            // चरण 3: AndroidManifest.xml से पैकेज और वर्जन जानकारी निकालें
            onProgress("Manifest पढ़ा जा रहा है...")
            val manifestFile = File(outputDir, "AndroidManifest.xml")
            val (pkgName, verName, verCode) = parseManifestDetails(
                manifestFile = manifestFile,
                fallbackName = apkFile.nameWithoutExtension
            )

            onProgress("Project files finalize हो रही हैं...")
            val totalFiles = outputDir.walkTopDown().filter { it.isFile }.count()

            Result.success(
                ApkInfo(
                    packageName = pkgName,
                    versionName = verName,
                    versionCode = verCode,
                    fileSize = fileSize,
                    outputDir = outputDir,
                    totalFilesCount = totalFiles
                )
            )
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun rebuildApk(inputDir: File, outputApk: File): Result<File> = withContext(Dispatchers.IO) {
        try {
            if (ReAndroidEngine.isReAndroidProject(inputDir)) {
                val buildRes = reAndroidEngine.build(inputDir, outputApk)
                if (buildRes.success && buildRes.output != null) {
                    Result.success(buildRes.output)
                } else {
                    Result.failure(RuntimeException(buildRes.error ?: "APK रीबिल्ड विफल रहा"))
                }
            } else {
                val buildRes = apktoolEngine.buildApk(inputDir, outputApk)
                if (buildRes.success && buildRes.outputDir != null) {
                    Result.success(buildRes.outputDir)
                } else {
                    Result.failure(RuntimeException(buildRes.error ?: "APK रीबिल्ड विफल रहा"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseManifestDetails(
        manifestFile: File,
        fallbackName: String
    ): Triple<String, String, Int> {
        if (!manifestFile.exists() || !manifestFile.isFile) {
            return Triple(fallbackName, "1.0", 1)
        }
        return try {
            val xml = manifestFile.readText(Charsets.UTF_8)
            val pkg = Regex("""package\s*=\s*["']([^"']+)["']""")
                .find(xml)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: fallbackName
            val vName = Regex("""android:versionName\s*=\s*["']([^"']+)["']""")
                .find(xml)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "1.0"
            val vCode = Regex("""android:versionCode\s*=\s*["'](\d+)["']""")
                .find(xml)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
            Triple(pkg, vName, vCode)
        } catch (_: Exception) {
            Triple(fallbackName, "1.0", 1)
        }
    }
}
