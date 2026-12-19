package com.decode.app.engine.reandroid

import com.reandroid.apk.APKLogger
import com.reandroid.apk.ApkModule
import com.reandroid.apk.ApkModuleEncoder
import com.reandroid.apk.ApkModuleXmlDecoder
import com.reandroid.apk.ApkModuleXmlEncoder
import com.reandroid.apk.DexDecoder
import com.reandroid.apk.DexEncoder
import com.reandroid.apk.DexFileInputSource
import com.reandroid.archive.FileInputSource
import com.reandroid.archive.InputSource
import com.reandroid.dex.model.DexFile
import com.reandroid.dex.smali.SmaliWriterSetting
import java.io.File
import java.io.IOException

private fun dexNumber(name: String): Int {
    if (name == "classes" || name == "classes.dex") return 0
    val rest = name.removePrefix("classes").removeSuffix(".dex")
    return rest.toIntOrNull() ?: -1
}

private fun dexFileName(number: Int): String {
    return if (number <= 0) "classes.dex" else "classes$number.dex"
}

class ReAndroidEngine {

    data class Result(
        val success: Boolean,
        val output: File? = null,
        val error: String? = null
    )

    companion object {
        const val MARKER_FILE = ".reandroid"
        private const val SMALI_DIR = "smali"

        fun isReAndroidProject(dir: File): Boolean {
            return File(dir, MARKER_FILE).exists() ||
                File(dir, "$SMALI_DIR/classes").isDirectory
        }

        private fun dexVersion(minSdk: Int?): Int {
            val api = minSdk ?: 26
            return when {
                api <= 23 -> 35
                api <= 25 -> 37
                api <= 27 -> 38
                api == 28 -> 39
                api <= 34 -> 40
                else -> 41
            }
        }

        private fun logger(onLog: (String) -> Unit): APKLogger {
            return object : APKLogger {
                override fun logMessage(msg: String) {
                    onLog(msg)
                }

                override fun logError(msg: String, tr: Throwable?) {
                    onLog("ERROR: ${msg}${tr?.message?.let { " ($it)" }.orEmpty()}")
                }

                override fun logVerbose(msg: String) {
                }
            }
        }
    }

    fun decode(apkFile: File, outputDir: File, onLog: (String) -> Unit = {}): Result {
        if (!apkFile.exists() || !apkFile.isFile) {
            return Result(false, error = "APK फाइल नहीं मिली: ${apkFile.name}")
        }
        return try {
            if (outputDir.exists()) {
                outputDir.deleteRecursively()
            }
            outputDir.mkdirs()

            val logger = logger(onLog)
            onLog("ARSCLib: resources, manifest, assets decode हो रहे हैं...")
            val module = ApkModule.loadApkFile(logger, apkFile)
            try {
                val decoder = ApkModuleXmlDecoder(module)
                decoder.setApkLogger(logger)
                decoder.setSanitizePaths(true)
                decoder.decode(outputDir)
            } finally {
                try { module.close() } catch (_: Throwable) {}
            }

            onLog("ARSCLib: raw dex files copy हो गईं (fast mode)")
            File(outputDir, MARKER_FILE).writeText("arsclib\n", Charsets.UTF_8)
            Result(true, outputDir)
        } catch (e: Throwable) {
            Result(false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    fun build(inputDir: File, outputApk: File, onLog: (String) -> Unit = {}): Result {
        if (!inputDir.exists() || !inputDir.isDirectory) {
            return Result(false, error = "प्रोजेक्ट फोल्डर नहीं मिला: ${inputDir.absolutePath}")
        }
        if (!isReAndroidProject(inputDir)) {
            return Result(false, error = "यह प्रोजेक्ट ARSCLib लेआउट में नहीं है")
        }

        val tempRoot = File(
            inputDir.parentFile ?: inputDir,
            ".dexbuild_${System.currentTimeMillis()}"
        )

        return try {
            outputApk.parentFile?.mkdirs()
            if (outputApk.exists()) {
                outputApk.delete()
            }

            val logger = logger(onLog)
            val encoder = ApkModuleXmlEncoder()
            encoder.setApkLogger(logger)
            encoder.setDexEncoder(SmaliEncoder(tempRoot, onLog))
            encoder.scanDirectory(inputDir)

            val module = encoder.getApkModule() ?: throw IOException("APK module नहीं बना")
            module.setAPKLogger(logger)
            module.writeApk(outputApk)
            Result(true, outputApk)
        } catch (e: Throwable) {
            Result(false, error = e.message ?: e.javaClass.simpleName)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private class SmaliDecoder(private val onLog: (String) -> Unit) : DexDecoder {
        override fun decodeDex(inputSource: DexFileInputSource, mainDir: File) {
            onLog("Baksmali: ${inputSource.alias}")
            val dex = inputSource.openStream().use { stream -> DexFile.read(stream) }
            try {
                dex.setSimpleName(inputSource.alias)
                val settings = SmaliWriterSetting().apply {
                    setSequentialLabel(true)
                    setEnableComments(true)
                    setLocalRegistersCount(false)
                }
                val smaliRoot = File(mainDir, DexDecoder.SMALI_DIRECTORY_NAME)
                val outDir = File(smaliRoot, dex.buildSmaliDirectoryName())
                outDir.mkdirs()
                dex.writeSmali(settings, outDir)
            } catch (e: IOException) {
                throw e
            } finally {
                dex.close()
            }
        }
    }

    private class SmaliEncoder(
        private val tempRoot: File,
        private val onLog: (String) -> Unit
    ) : DexEncoder {

        override fun buildDexFiles(encoder: ApkModuleEncoder, mainDir: File): List<InputSource>? {
            val smaliRoot = File(mainDir, DexDecoder.SMALI_DIRECTORY_NAME)
            if (!smaliRoot.isDirectory) {
                return null
            }

            val classDirs = smaliRoot.listFiles()
                ?.filter { it.isDirectory && dexNumber(it.name) >= 0 }
                ?.sortedBy { dexNumber(it.name) }
                ?: emptyList()
            if (classDirs.isEmpty()) {
                return null
            }

            val minSdk = runCatching {
                encoder.getApkModule()?.getAndroidManifest()?.minSdkVersion
            }.getOrNull()
            val version = dexVersion(minSdk)
            tempRoot.mkdirs()

            val result = ArrayList<InputSource>(classDirs.size)
            for (dir in classDirs) {
                val name = dexFileName(dexNumber(dir.name))
                onLog("Smali → $name")
                val dex = DexFile.createDefault()
                try {
                    dex.setSimpleName(name)
                    dex.setVersion(version)
                    dex.parseSmaliDirectory(dir)
                    dex.refreshFull()
                    val dexFile = File(tempRoot, name)
                    dex.write(dexFile)
                    result.add(FileInputSource(dexFile, name))
                } finally {
                    dex.close()
                }
            }
            return result
        }
    }
}
