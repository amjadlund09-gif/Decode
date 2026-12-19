package com.decode.app.engine.zip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * APK, XAPK, APKS और APKM बंडल्स को बिना किसी फाइल को छोड़े
 * 100% सुरक्षित तरीके से एक्सट्रैक्ट और पैक करने वाला टूल।
 */
object ZipTools {

    data class ExtractionSummary(
        val extractedFiles: List<File>,
        val isSplitBundle: Boolean,
        val splitApkCount: Int,
        val warnings: List<String>
    )

    /**
     * किसी भी .apk, .xapk, .apks, .apkm या .zip फाइल को पूरा एक्सट्रैक्ट करता है।
     * यदि इनपुट एक Split बंडल है, तो base.apk और सभी config.*.apk को एक साथ मर्ज करता है।
     */
    suspend fun extractAnyPackage(
        inputFile: File,
        targetDir: File,
        onProgress: ((progress: Int, message: String) -> Unit)? = null
    ): ExtractionSummary = withContext(Dispatchers.IO) {
        val warnings = mutableListOf<String>()
        val allExtracted = mutableListOf<File>()

        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()

        // अस्थायी फोल्डर यह देखने के लिए कि अंदर Split APKs हैं या नहीं
        val tempStagingDir = File(targetDir.parentFile, "${targetDir.name}_staging_${System.currentTimeMillis()}")
        tempStagingDir.mkdirs()

        try {
            onProgress?.invoke(5, "पैकेज आर्काइव खोला जा रहा है...")
            val rawEntries = extractZipRaw(inputFile, tempStagingDir, warnings)

            // चेक करें कि क्या अंदर एक से ज़्यादा .apk फाइलें हैं (XAPK / APKS / APKM बंडल)
            val innerApks = tempStagingDir.walkTopDown()
                .filter { it.isFile && it.extension.equals("apk", ignoreCase = true) }
                .toList()

            if (innerApks.isNotEmpty()) {
                // यह एक Split APK बंडल (.xapk / .apks / .apkm) है
                val sortedApks = innerApks.sortedWith(
                    compareBy<File> { !it.name.equals("base.apk", ignoreCase = true) }
                        .thenBy { it.name }
                )

                var nextDexIndex = findNextDexIndex(targetDir)

                sortedApks.forEachIndexed { index, splitApk ->
                    val percent = 15 + ((index + 1) * 70 / sortedApks.size)
                    onProgress?.invoke(percent, "मर्ज हो रहा है (${index + 1}/${sortedApks.size}): ${splitApk.name}")

                    val isBase = splitApk.name.equals("base.apk", ignoreCase = true) || index == 0
                    val merged = extractSingleApkIntoWorkspace(
                        apkFile = splitApk,
                        workspaceDir = targetDir,
                        isBaseApk = isBase,
                        splitTag = splitApk.nameWithoutExtension,
                        startDexIndex = nextDexIndex,
                        warnings = warnings
                    )
                    allExtracted.addAll(merged)
                    nextDexIndex = findNextDexIndex(targetDir)
                }

                // यदि XAPK में Android/obb या कोई अन्य अतिरिक्त डेटा फोल्डर है, तो उसे भी कॉपी करें
                tempStagingDir.walkTopDown()
                    .filter { it.isFile && !it.extension.equals("apk", ignoreCase = true) }
                    .forEach { extraFile ->
                        val relPath = extraFile.relativeTo(tempStagingDir).path
                        val destFile = File(targetDir, "bundle_extras/$relPath")
                        destFile.parentFile?.mkdirs()
                        extraFile.copyTo(destFile, overwrite = true)
                        allExtracted.add(destFile)
                    }

                onProgress?.invoke(95, "सभी Split APKs सफलतापूर्वक मर्ज हो गए")
                ExtractionSummary(
                    extractedFiles = allExtracted.distinctBy { it.absolutePath },
                    isSplitBundle = true,
                    splitApkCount = sortedApks.size,
                    warnings = warnings
                )
            } else {
                // यह एक सामान्य सिंगल APK या ZIP फाइल है -> staging से सीधे targetDir में मूव करें
                onProgress?.invoke(60, "सभी फाइलों को प्रोजेक्ट में व्यवस्थित किया जा रहा है...")
                rawEntries.forEach { stagedFile ->
                    if (stagedFile.exists() && stagedFile.isFile) {
                        val relPath = stagedFile.relativeTo(tempStagingDir).path
                        val destFile = File(targetDir, relPath)
                        destFile.parentFile?.mkdirs()
                        stagedFile.copyTo(destFile, overwrite = true)
                        allExtracted.add(destFile)
                    }
                }

                onProgress?.invoke(95, "एक्सट्रैक्शन पूरा हुआ")
                ExtractionSummary(
                    extractedFiles = allExtracted.distinctBy { it.absolutePath },
                    isSplitBundle = false,
                    splitApkCount = 1,
                    warnings = warnings
                )
            }
        } finally {
            tempStagingDir.deleteRecursively()
        }
    }

    /**
     * एक APK को वर्कस्पेस में इस तरह निकालता है कि किसी भी Split APK की
     * classes.dex या AndroidManifest.xml फाइल ओवरराइट होकर नष्ट न हो।
     */
    private fun extractSingleApkIntoWorkspace(
        apkFile: File,
        workspaceDir: File,
        isBaseApk: Boolean,
        splitTag: String,
        startDexIndex: Int,
        warnings: MutableList<String>
    ): List<File> {
        val extracted = mutableListOf<File>()
        val canonicalRoot = workspaceDir.canonicalPath + File.separator
        var dexCounter = startDexIndex

        ZipInputStream(BufferedInputStream(FileInputStream(apkFile))).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                val entryName = entry.name
                if (!entry.isDirectory && entryName.isNotBlank()) {
                    val targetRelativePath = when {
                        // सेकेंडरी Split APKs के Manifest को अलग नाम से सेव करें
                        !isBaseApk && entryName == "AndroidManifest.xml" ->
                            "split_manifests/AndroidManifest_$splitTag.xml"

                        // सेकेंडरी Split APKs के classes*.dex को अगले नंबर पर रीनेम करें ताकि कोड मिस न हो
                        !isBaseApk && entryName.matches(Regex("^classes\\d*\\.dex$")) -> {
                            val newName = if (dexCounter == 1) "classes.dex" else "classes$dexCounter.dex"
                            dexCounter++
                            newName
                        }

                        // resources.arsc यदि सेकेंडरी split में हो तो अलग रखें
                        !isBaseApk && entryName == "resources.arsc" ->
                            "split_resources/resources_$splitTag.arsc"

                        else -> entryName
                    }

                    val outFile = File(workspaceDir, targetRelativePath)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        warnings.add("असुरक्षित पाथ स्किप किया गया: $entryName")
                    } else {
                        try {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                BufferedOutputStream(fos, 16384).use { bos ->
                                    zis.copyTo(bos, bufferSize = 16384)
                                }
                            }
                            extracted.add(outFile)
                        } catch (e: Exception) {
                            warnings.add("फाइल निकालने में त्रुटि ($entryName): ${e.message}")
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extracted
    }

    /**
     * बिना किसी फाइल एक्सटेंशन फिल्टर के हर ZIP एंट्री को डिस्क पर निकालता है।
     */
    fun extractZipRaw(
        zipFile: File,
        destDir: File,
        warnings: MutableList<String> = mutableListOf()
    ): List<File> {
        val extractedFiles = mutableListOf<File>()
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath + File.separator

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (name.isNotBlank()) {
                    val outFile = File(destDir, name)
                    if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                        warnings.add("असुरक्षित एंट्री स्किप की गई: $name")
                    } else if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        try {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                BufferedOutputStream(fos, 16384).use { bos ->
                                    zis.copyTo(bos, bufferSize = 16384)
                                }
                            }
                            extractedFiles.add(outFile)
                        } catch (e: Exception) {
                            warnings.add("एंट्री त्रुटि ($name): ${e.message}")
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extractedFiles
    }

    /**
     * किसी प्रोजेक्ट फोल्डर को वापस ZIP/APK में पैक करने के लिए।
     */
    suspend fun createZipFromDirectory(
        sourceDir: File,
        outputZip: File
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            outputZip.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
                sourceDir.walkTopDown()
                    .filter { it.isFile }
                    .forEach { file ->
                        val relativePath = file.relativeTo(sourceDir).path.replace("\\", "/")
                        val entry = ZipEntry(relativePath)
                        zos.putNextEntry(entry)
                        BufferedInputStream(FileInputStream(file)).use { bis ->
                            bis.copyTo(zos, bufferSize = 16384)
                        }
                        zos.closeEntry()
                    }
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private fun findNextDexIndex(dir: File): Int {
        val existingIndices = dir.listFiles()
            ?.filter { it.isFile && it.name.matches(Regex("^classes\\d*\\.dex$")) }
            ?.map { file ->
                val num = file.name.removePrefix("classes").removeSuffix(".dex")
                if (num.isEmpty()) 1 else num.toIntOrNull() ?: 1
            }
            .orEmpty()

        return if (existingIndices.isEmpty()) 1 else (existingIndices.max() + 1)
    }
}
