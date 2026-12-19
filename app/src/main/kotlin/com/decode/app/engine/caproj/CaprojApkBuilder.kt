package com.decode.app.engine.caproj

import android.content.Context
import com.decode.app.engine.reandroid.ReAndroidEngine
import com.decode.app.engine.signing.ApkSignerTool
import com.reandroid.apk.APKLogger
import com.reandroid.apk.ApkModuleXmlEncoder
import com.reandroid.dex.model.DexFile
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/**
 * Builds a signed APK from a CodeAssist .caproj archive.
 *
 * The caproj is unpacked, its AndroidManifest.xml / res / assets / jniLibs / resources are
 * mapped into an ARSCLib build tree, original DEX (or smali) is added and ARSCLib encodes
 * resources.arsc + binary AndroidManifest.xml + APK. The result is signed with a debug key.
 *
 * No external build tools (aapt2 / Gradle / SDK) are needed - everything uses the bundled
 * ARSCLib (ReAndroid) library.
 */
class CaprojApkBuilder(private val context: Context? = null) {

    data class ApkBuildResult(
        val success: Boolean,
        val outputFile: File? = null,
        val projectName: String = "",
        val packageName: String = "",
        val versionName: String = "",
        val versionCode: Int = 0,
        val dexCount: Int = 0,
        val resCount: Int = 0,
        val assetsCount: Int = 0,
        val jniLibsCount: Int = 0,
        val signed: Boolean = false,
        val error: String? = null
    )

    companion object {
        private const val PACKAGE_DIR = "package_1"

        private val FILE_RES_TYPES = setOf(
            "anim", "animator", "color", "drawable", "font", "interpolator",
            "layout", "menu", "mipmap", "navigation", "raw", "transition", "xml"
        )
    }

    fun build(
        caprojFile: File,
        outputApkFile: File,
        onProgress: (String) -> Unit = {}
    ): ApkBuildResult {
        if (!caprojFile.exists() || !caprojFile.isFile) {
            return ApkBuildResult(success = false, error = "caproj फाइल नहीं मिली: ${caprojFile.name}")
        }

        val base = context?.cacheDir ?: outputApkFile.parentFile ?: caprojFile.parentFile
        val workRoot = File(base, "caproj_build_${System.currentTimeMillis()}").apply { mkdirs() }

        return try {
            onProgress("Step 1/5: .caproj खोला जा रहा है...")
            val extracted = File(workRoot, "extracted").apply { mkdirs() }
            val extractedCount = extractCaprojSafely(caprojFile, extracted) { done, total, name ->
                if (done % 100 == 0 || done == total) {
                    onProgress("Step 1/5: .caproj unpack ($done/$total) $name")
                }
            }

            val projectRoot = findProjectRoot(extracted)
                ?: return fail("caproj में CodeAssist प्रोजेक्ट स्ट्रक्चर नहीं मिला (AndroidManifest.xml missing)")

            val mainDir = findMainDir(projectRoot)
                ?: return fail("caproj में src/main या res फोल्डर नहीं मिला")

            val manifestFile = File(mainDir, "AndroidManifest.xml")
            val manifestText = manifestFile.readText(Charsets.UTF_8)
            val packageName = Regex("""package\s*=\s*"([^"]+)"""")
                .find(manifestText)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                ?: "com.decoded.app"
            val versionName = Regex("""android:versionName\s*=\s*"([^"]*)"""")
                .find(manifestText)?.groupValues?.get(1) ?: "1.0"
            val versionCode = Regex("""android:versionCode\s*=\s*"(\d+)"""")
                .find(manifestText)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val minSdk = Regex("""android:minSdkVersion\s*=\s*"(\d+)"""")
                .find(manifestText)?.groupValues?.get(1)?.toIntOrNull() ?: 26

            val projectName = extractProjectName(projectRoot, packageName)

            onProgress("Step 2/5: ARSCLib बिल्ड ट्री तैयार हो रहा है...")
            val arscProject = File(workRoot, "build_project").apply { mkdirs() }
            val resOutDir = File(arscProject, "resources/$PACKAGE_DIR/res").apply { mkdirs() }
            val dexOutDir = File(arscProject, "dex").apply { mkdirs() }
            val rootOutDir = File(arscProject, "root").apply { mkdirs() }

            // Manifest
            File(arscProject, "AndroidManifest.xml").writeText(manifestText, Charsets.UTF_8)

            // Resources
            val srcResDir = File(mainDir, "res")
            var resCount = 0
            if (srcResDir.isDirectory) {
                resCount = copyTree(srcResDir, resOutDir, excludeNames = setOf("public.xml", "raws.xml"))
            }
            // If the caproj carries a raw decoded res tree (res/res/...), flatten it
            val nestedRes = File(resOutDir, "res")
            if (nestedRes.isDirectory) {
                nestedRes.listFiles()?.forEach { child ->
                    val target = File(resOutDir, child.name)
                    if (target.exists()) target.deleteRecursively()
                    child.copyRecursively(target, overwrite = true)
                }
                nestedRes.deleteRecursively()
            }

            // DEX: embedded original dex or smali
            val embeddedDex = findDexFiles(projectRoot)
            var dexCount = 0
            if (embeddedDex.isNotEmpty()) {
                embeddedDex.forEachIndexed { index, srcDex ->
                    val name = if (index == 0) "classes.dex" else "classes${index + 1}.dex"
                    srcDex.copyTo(File(dexOutDir, name), overwrite = true)
                    dexCount++
                }
                onProgress("Step 2/5: ${dexCount} DEX file बिल्ड में शामिल हुईं")
            } else {
                val smaliDirs = findSmaliDirs(projectRoot)
                if (smaliDirs.isNotEmpty()) {
                    onProgress("Step 2/5: Smali से DEX बनाई जा रही हैं (${smaliDirs.size} फोल्डर)...")
                    dexCount = assembleSmali(smaliDirs, dexOutDir, minSdk, onProgress)
                }
            }

            if (dexCount == 0) {
                return fail(
                    "इस caproj में compiled DEX नहीं है।\n" +
                        "नए Decode app से APK का caproj दोबारा generate करें — अब caproj में original DEX साथ सेव रहती है, " +
                        "फिर 'Build .caproj → APK' काम करेगा।\n(Java-only CodeAssist प्रोजेक्ट के लिए पहले CodeAssist/Gradle से DEX बनाएँ।)"
                )
            }

            // Assets, jniLibs, resources
            var assetsCount = 0
            val srcAssets = File(mainDir, "assets")
            if (srcAssets.isDirectory) {
                assetsCount = copyTree(srcAssets, File(rootOutDir, "assets"))
            }
            var jniLibsCount = 0
            val srcJni = File(mainDir, "jniLibs")
            if (srcJni.isDirectory) {
                jniLibsCount = copyTree(srcJni, File(rootOutDir, "lib"))
            }
            val srcExtraRes = File(mainDir, "resources")
            if (srcExtraRes.isDirectory) {
                copyTree(srcExtraRes, rootOutDir)
            }

            // public.xml (preserves original resource IDs so original DEX keeps working)
            onProgress("Step 3/5: Resource IDs और public.xml तैयार हो रहे हैं...")
            val embeddedPublic = listOf(
                File(projectRoot, ".decode/public.xml"),
                File(extracted, ".decode/public.xml"),
                File(srcResDir, "values/public.xml")
            ).firstOrNull { it.isFile }
            preparePublicXml(resOutDir, embeddedPublic, packageName, onProgress)

            // Encode APK with ARSCLib
            onProgress("Step 4/5: ARSCLib से APK बनाया जा रहा है...")
            val unsignedApk = File(workRoot, "unsigned.apk")
            val logger = object : APKLogger {
                override fun logMessage(msg: String) {
                    if (msg.isNotBlank()) onProgress("Step 4/5: $msg")
                }
                override fun logError(msg: String, tr: Throwable?) {
                    onProgress("ARSCLib ERROR: $msg${tr?.message?.let { " ($it)" }.orEmpty()}")
                }

                override fun logVerbose(msg: String) {}
            }
            val encoder = ApkModuleXmlEncoder()
            encoder.setApkLogger(logger)
            encoder.scanDirectory(arscProject)
            val module = encoder.getApkModule() ?: return fail("ARSCLib APK module नहीं बना सका")
            module.setAPKLogger(logger)
            try {
                unsignedApk.parentFile?.mkdirs()
                if (unsignedApk.exists()) unsignedApk.delete()
                module.writeApk(unsignedApk)
            } finally {
                runCatching { module.close() }
            }
            if (!unsignedApk.exists() || unsignedApk.length() == 0L) {
                return fail("ARSCLib unsigned APK नहीं लिख सका")
            }

            // Sign
            onProgress("Step 5/5: APK sign हो रहा है...")
            outputApkFile.parentFile?.mkdirs()
            if (outputApkFile.exists()) outputApkFile.delete()
            val signRes = ApkSignerTool().signWithDefaultKey(unsignedApk, outputApkFile)
            if (!signRes.success || signRes.signedFile == null) {
                // fall back to unsigned copy so user still gets a file
                unsignedApk.copyTo(outputApkFile, overwrite = true)
                onProgress("Signing failed: ${signRes.error ?: "unknown"} - unsigned APK सेव किया")
            }

            onProgress("पूरा हुआ: ${outputApkFile.name}")
            ApkBuildResult(
                success = true,
                outputFile = outputApkFile,
                projectName = projectName,
                packageName = packageName,
                versionName = versionName,
                versionCode = versionCode,
                dexCount = dexCount,
                resCount = resCount,
                assetsCount = assetsCount,
                jniLibsCount = jniLibsCount,
                signed = signRes.success,
                error = null
            )
        } catch (t: Throwable) {
            t.printStackTrace()
            fail("${t.javaClass.simpleName}: ${t.message ?: "caproj build failed"}")
        } finally {
            runCatching { workRoot.deleteRecursively() }
        }
    }

    private fun fail(msg: String): ApkBuildResult = ApkBuildResult(success = false, error = msg)

    // ==================== EXTRACT / LOCATE ====================

    private fun extractCaprojSafely(
        zipFile: File,
        destDir: File,
        onProgress: (Int, Int, String) -> Unit
    ): Int {
        var count = 0
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val total = entries.size
            val buffer = ByteArray(65536)
            for (entry in entries) {
                val name = entry.name.replace('\\', '/')
                if (name.startsWith("/") || name.contains("..")) continue
                val out = File(destDir, name)
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { inp ->
                    FileOutputStream(out).use { os ->
                        var r: Int
                        while (inp.read(buffer).also { r = it } != -1) {
                            os.write(buffer, 0, r)
                        }
                    }
                }
                count++
                onProgress(count, total, name)
            }
        }
        return count
    }

    private fun findProjectRoot(extracted: File): File? {
        val candidates = listOf(
            File(extracted, "app/src/main"),
            File(extracted, "src/main"),
            extracted
        )
        // directly if manifest + app/src/main style
        if (File(extracted, "app/src/main/AndroidManifest.xml").isFile) return extracted
        if (File(extracted, "src/main/AndroidManifest.xml").isFile) return extracted
        if (File(extracted, "AndroidManifest.xml").isFile) return extracted
        // maybe one level nested
        extracted.listFiles()?.filter { it.isDirectory }?.forEach { d ->
            if (File(d, "app/src/main/AndroidManifest.xml").isFile) return d
            if (File(d, "src/main/AndroidManifest.xml").isFile) return d
            if (File(d, "AndroidManifest.xml").isFile) return d
        }
        candidates.forEach { c ->
            if (File(c, "AndroidManifest.xml").isFile) return c
        }
        return null
    }

    private fun findMainDir(projectRoot: File): File? {
        val candidates = listOf(
            File(projectRoot, "app/src/main"),
            File(projectRoot, "src/main"),
            projectRoot
        )
        return candidates.firstOrNull { File(it, "AndroidManifest.xml").isFile }
    }

    private fun extractProjectName(projectRoot: File, packageName: String): String {
        val manifestJson = File(projectRoot, "manifest.json")
        if (manifestJson.isFile) {
            runCatching {
                val m = Regex(""""name"\s*:\s*"([^"]+)"""").find(manifestJson.readText(Charsets.UTF_8))
                m?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        val toml = File(projectRoot, "project.toml")
        if (toml.isFile) {
            runCatching {
                val m = Regex("""name\s*=\s*"([^"]+)"""").find(toml.readText(Charsets.UTF_8))
                m?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return packageName.substringAfterLast('.').ifBlank { "app" }
    }

    // ==================== DEX / SMALI ====================

    private fun findDexFiles(projectRoot: File): List<File> {
        val preferredDirs = listOf(
            File(projectRoot, ".decode/dex"),
            File(projectRoot, "dex"),
            File(projectRoot, "app/libs/decode_dex"),
            File(projectRoot, "app/src/main/dex")
        )
        val result = ArrayList<File>()
        for (dir in preferredDirs) {
            if (dir.isDirectory) {
                dir.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".dex", true) }
                    ?.sortedBy { dexSortKey(it.name) }
                    ?.forEach { if (!result.contains(it)) result.add(it) }
            }
        }
        if (result.isNotEmpty()) return result

        // Root level classes*.dex (but NOT assets/ or res/ dex)
        projectRoot.listFiles()
            ?.filter { it.isFile && it.name.matches(Regex("classes\\d*\\.dex")) }
            ?.sortedBy { dexSortKey(it.name) }
            ?.forEach { result.add(it) }
        return result
    }

    private fun dexSortKey(name: String): Int {
        if (name == "classes.dex") return 1
        return Regex("classes(\\d+)\\.dex").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 999
    }

    private fun findSmaliDirs(projectRoot: File): List<File> {
        val dirs = ArrayList<File>()
        projectRoot.walkTopDown()
            .maxDepth(6)
            .onEnter { dir ->
                val n = dir.name
                dir == projectRoot || n == "app" || n == "src" || n == "main" ||
                    n.startsWith("smali") || n == "java"
            }
            .filter { it.isDirectory && it.name.matches(Regex("smali(_classes\\d+)?")) }
            .forEach { if (!dirs.contains(it)) dirs.add(it) }
        return dirs.sortedBy { dir ->
            if (dir.name == "smali") 1 else {
                Regex("smali_classes(\\d+)").find(dir.name)?.groupValues?.get(1)?.toIntOrNull() ?: 999
            }
        }
    }

    private fun assembleSmali(
        smaliDirs: List<File>,
        dexOutDir: File,
        minSdk: Int,
        onProgress: (String) -> Unit
    ): Int {
        val version = when {
            minSdk <= 23 -> 35
            minSdk <= 25 -> 37
            minSdk <= 27 -> 38
            minSdk == 28 -> 39
            minSdk <= 34 -> 40
            else -> 41
        }
        var count = 0
        for ((idx, dir) in smaliDirs.withIndex()) {
            if (dir.walkTopDown().none { it.isFile && it.name.endsWith(".smali") }) continue
            val name = if (count == 0) "classes.dex" else "classes${count + 1}.dex"
            onProgress("Smali → $name (${dir.name})")
            val dex = DexFile.createDefault()
            try {
                dex.setSimpleName(name)
                dex.setVersion(version)
                dex.parseSmaliDirectory(dir)
                dex.refreshFull()
                dex.write(File(dexOutDir, name))
                count++
            } finally {
                runCatching { dex.close() }
            }
        }
        return count
    }

    // ==================== PUBLIC.XML / RESOURCES ====================

    private fun sanitizeEntryName(name: String): String {
        val sb = StringBuilder(name.length + 1)
        for (ch in name) {
            sb.append(if ((ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '_' || ch == '.') ch else '_')
        }
        if (sb.isEmpty() || sb[0].isDigit()) sb.insert(0, '_')
        return sb.toString()
    }

    private fun resourceEntryFromFileName(fileName: String): String {
        return if (fileName.lowercase().endsWith(".9.png")) {
            fileName.substring(0, fileName.length - 6)
        } else {
            fileName.substringBeforeLast('.')
        }
    }

    private class PublicEntry(var type: String, var name: String, var id: Long)

    private fun preparePublicXml(
        resDir: File,
        embeddedPublic: File?,
        packageName: String,
        onProgress: (String) -> Unit
    ) {
        val entries = ArrayList<PublicEntry>()
        val seen = HashMap<String, PublicEntry>() // "type/name" -> entry

        fun addEntry(type: String, name: String, id: Long) {
            val key = "$type/$name"
            val existing = seen[key]
            if (existing != null) return
            val e = PublicEntry(type, name, id)
            entries.add(e)
            seen[key] = e
        }

        if (embeddedPublic != null && embeddedPublic.isFile) {
            val regex = Regex("""<public\b[^>]*>""")
            val attrRegex = Regex("""(\w+)\s*=\s*"([^"]*)"""")
            embeddedPublic.readText(Charsets.UTF_8).let { text ->
                regex.findAll(text).forEach { m ->
                    val attrs = HashMap<String, String>()
                    attrRegex.findAll(m.value).forEach { a -> attrs[a.groupValues[1]] = a.groupValues[2] }
                    val type = attrs["type"]?.trim().orEmpty()
                    val rawName = attrs["name"]?.trim().orEmpty()
                    val idHex = attrs["id"]?.removePrefix("0x")?.removePrefix("0X").orEmpty()
                    val id = idHex.toLongOrNull(16) ?: return@forEach
                    if (type.isEmpty() || rawName.isEmpty()) return@forEach
                    addEntry(type, sanitizeEntryName(rawName), id)
                }
            }
            onProgress("embedded public.xml मिला (${entries.size} entries, original resource IDs सुरक्षित)")
        }

        // Existing resource entries in res tree
        val existingByType = HashMap<String, MutableSet<String>>()
        val resDirs = resDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        for (dir in resDirs) {
            val baseType = dir.name.substringBefore('-')
            val set = existingByType.getOrPut(baseType) { HashSet() }
            dir.listFiles()?.filter { it.isFile }?.forEach { f ->
                set.add(resourceEntryFromFileName(f.name))
            }
        }

        // Parse values XML definitions, sanitize invalid names, fill missing public entries
        val valuesDirs = resDirs.filter { it.name == "values" || it.name.startsWith("values-") }
        val renameMap = HashMap<String, String>()
        val defsByType = HashMap<String, LinkedHashSet<String>>()
        val tagToType = mapOf(
            "string" to "string", "color" to "color", "dimen" to "dimen", "bool" to "bool",
            "integer" to "integer", "fraction" to "fraction", "array" to "array",
            "string-array" to "array", "integer-array" to "array", "plurals" to "plurals",
            "style" to "style", "attr" to "attr", "declare-styleable" to "styleable",
            "id" to "id", "drawable" to "drawable"
        )
        val nameAttrRegex = Regex("""name\s*=\s*"([^"]*)"""")
        val tagRegex = Regex("""<(string|color|dimen|bool|integer|fraction|array|string-array|integer-array|plurals|style|attr|declare-styleable|id|drawable|item)\b([^>]*)>""")

        for (vdir in valuesDirs) {
            val files = vdir.listFiles()?.filter { it.isFile && it.extension == "xml" } ?: continue
            for (file in files) {
                if (file.name == "public.xml" || file.name == "raws.xml") continue
                var text = file.readText(Charsets.UTF_8)
                var changed = false
                text = tagRegex.replace(text) { m ->
                    val tag = m.groupValues[1]
                    val attrs = m.groupValues[2]
                    val type = if (tag == "item") {
                        Regex("""type\s*=\s*"([^"]*)"""").find(attrs)?.groupValues?.get(1) ?: return@replace m.value
                    } else {
                        tagToType[tag] ?: return@replace m.value
                    }
                    if (type == "eat-comment") return@replace m.value
                    val rawName = nameAttrRegex.find(attrs)?.groupValues?.get(1) ?: return@replace m.value
                    if (rawName.isEmpty() || rawName.startsWith("android:")) return@replace m.value
                    val safeName = sanitizeEntryName(rawName)
                    defsByType.getOrPut(type) { LinkedHashSet() }.add(safeName)
                    if (safeName != rawName) {
                        renameMap[rawName] = safeName
                        changed = true
                        m.value.replaceFirst(Regex("""name\s*=\s*"${Regex.escape(rawName)}""""), "name=\"$safeName\"")
                    } else m.value
                }
                if (changed) file.writeText(text, Charsets.UTF_8)
            }
        }

        // Rewrite references for renamed value entries
        if (renameMap.isNotEmpty()) {
            val refRegex = Regex("""(@(?:\+)?(?:android:)?[a-zA-Z0-9_]+/)([A-Za-z0-9_.$]+)""")
            resDir.walkTopDown().filter { it.isFile && it.extension == "xml" }.forEach { f ->
                var t = f.readText(Charsets.UTF_8)
                val n = refRegex.replace(t) { m ->
                    val mapped = renameMap[m.groupValues[2]]
                    if (mapped != null) m.groupValues[1] + mapped else m.value
                }
                if (n != t) f.writeText(n, Charsets.UTF_8)
            }
        }

        // Drop public entries whose file/entry does not exist (safe for encoder)
        val definedTypes = defsByType.keys
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            val fileExists = FILE_RES_TYPES.contains(e.type) && existingByType[e.type]?.contains(e.name) == true
            val valueExists = defsByType[e.type]?.contains(e.name) == true
            val keep = fileExists || valueExists || (!FILE_RES_TYPES.contains(e.type) && e.type != "id")
            if (!keep && embeddedPublic != null) {
                // keep existing public entry only if its definition exists; drop dangling entries
                if (!fileExists && !valueExists) {
                    iterator.remove()
                    seen.remove("${e.type}/${e.name}")
                }
            }
        }

        // Allocate ids for missing definitions
        var maxTypeId = entries.maxOfOrNull { ((it.id shr 16) and 0xFF).toInt() } ?: 0
        if (maxTypeId <= 0) maxTypeId = 0
        val typeIds = HashMap<String, Int>()
        // known type ids from existing entries
        entries.forEach { e ->
            val tId = ((e.id shr 16) and 0xFF).toInt()
            if (tId > 0) typeIds.putIfAbsent(e.type, tId)
        }
        fun nextIdFor(type: String): Long {
            val existingMax = entries.filter { it.type == type }.maxOfOrNull { it.id and 0xFFFFL } ?: -1L
            var tId = typeIds[type]
            if (tId == null) {
                maxTypeId++
                tId = maxTypeId
                typeIds[type] = tId
            }
            return 0x7f000000L or (tId.toLong() shl 16) or (existingMax + 1)
        }

        for ((type, names) in defsByType) {
            for (name in names) {
                if (seen.containsKey("$type/$name")) continue
                // if a file with same type/name exists, fine too
                addEntry(type, name, nextIdFor(type))
            }
        }
        for ((type, names) in existingByType) {
            if (!FILE_RES_TYPES.contains(type)) continue
            for (name in names) {
                if (seen.containsKey("$type/$name")) continue
                val safe = sanitizeEntryName(name)
                if (!seen.containsKey("$type/$safe")) addEntry(type, safe, nextIdFor(type))
            }
        }

        val sb = StringBuilder(entries.size * 64 + 128)
        sb.append("<?xml version='1.0' encoding='utf-8' ?>\n")
        sb.append("<resources package=\"").append(packageName).append("\" id=\"0x7f\">\n")
        for (e in entries.sortedWith(compareBy({ it.id }, { it.name }))) {
            sb.append("  <public id=\"0x").append(java.lang.Long.toHexString(e.id))
                .append("\" type=\"").append(e.type)
                .append("\" name=\"").append(e.name).append("\" />\n")
        }
        sb.append("</resources>\n")
        val valuesDir = File(resDir, "values").apply { mkdirs() }
        File(valuesDir, "public.xml").writeText(sb.toString(), Charsets.UTF_8)
        onProgress("public.xml तैयार (${entries.size} entries)")
    }

    // ==================== FILE COPY ====================

    private fun copyTree(
        srcDir: File,
        destDir: File,
        excludeNames: Set<String> = emptySet()
    ): Int {
        if (!srcDir.isDirectory) return 0
        val rootPath = srcDir.toPath()
        var count = 0
        val buffer = ByteArray(65536)
        srcDir.walkTopDown().filter { it.isFile }.forEach { file ->
            if (excludeNames.contains(file.name.lowercase())) return@forEach
            val rel = rootPath.relativize(file.toPath()).toString().replace('\\', '/')
            if (rel.isEmpty() || rel.contains("..")) return@forEach
            val out = File(destDir, rel)
            out.parentFile?.mkdirs()
            file.inputStream().use { inp ->
                FileOutputStream(out).use { os ->
                    var r: Int
                    while (inp.read(buffer).also { r = it } != -1) {
                        os.write(buffer, 0, r)
                    }
                }
            }
            count++
        }
        return count
    }
}
