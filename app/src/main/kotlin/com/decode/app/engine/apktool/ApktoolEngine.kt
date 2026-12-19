package com.decode.app.engine.apktool

import com.decode.app.engine.arsc.ArscParser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ApktoolEngine {

    data class ApktoolResult(
        val success: Boolean,
        val outputDir: File? = null,
        val error: String? = null
    )

    private val arscParser = ArscParser()

    companion object {
        private const val RES_XML_TYPE = 0x0003
        private const val RES_STRING_POOL_TYPE = 0x0001
        private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
        private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
        private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
        private const val RES_XML_START_ELEMENT_TYPE = 0x0102
        private const val RES_XML_END_ELEMENT_TYPE = 0x0103
        private const val RES_XML_CDATA_TYPE = 0x0104

        private const val ANDROID_NS_URI = "http://schemas.android.com/apk/res/android"
        private const val APP_NS_URI = "http://schemas.android.com/apk/res-auto"

        private val DIMENSION_UNITS = arrayOf("px", "dp", "sp", "pt", "in", "mm", "dp", "dp")
        private val FRACTION_UNITS = arrayOf("%", "%p", "%", "%", "%", "%", "%", "%")

        private val SYSTEM_ATTRS = mapOf(
            0x01010000 to "theme", 0x01010001 to "label", 0x01010002 to "icon",
            0x01010003 to "name", 0x01010006 to "permission", 0x0101000e to "enabled",
            0x0101000f to "debuggable", 0x01010010 to "exported", 0x01010011 to "process",
            0x01010018 to "authorities", 0x0101001b to "grantUriPermissions",
            0x0101001d to "launchMode", 0x0101001e to "screenOrientation",
            0x0101001f to "configChanges", 0x01010024 to "value", 0x01010025 to "resource",
            0x01010095 to "textSize", 0x01010098 to "textColor", 0x010100af to "gravity",
            0x010100c4 to "orientation", 0x010100d0 to "id", 0x010100d4 to "background",
            0x010100d5 to "padding", 0x010100dc to "visibility", 0x010100f4 to "layout_width",
            0x010100f5 to "layout_height", 0x010100ff to "orientation", 0x01010119 to "src",
            0x0101014f to "text", 0x01010150 to "hint", 0x0101020c to "minSdkVersion",
            0x0101021b to "versionCode", 0x0101021c to "versionName",
            0x01010270 to "targetSdkVersion", 0x01010280 to "allowBackup",
            0x010102b7 to "hardwareAccelerated", 0x010103af to "supportsRtl",
            0x010103f2 to "fontFamily", 0x010103f3 to "usesCleartextTraffic",
            0x010104ec to "roundIcon", 0x0101054e to "appComponentFactory",
            0x01010572 to "compileSdkVersion", 0x01010573 to "compileSdkVersionCodename"
        )
    }

    fun decodeApk(apkFile: File, outputDir: File): ApktoolResult {
        if (!apkFile.exists() || !apkFile.isFile) {
            return ApktoolResult(false, error = "APK फाइल नहीं मिली: ${apkFile.absolutePath}")
        }

        return try {
            if (outputDir.exists()) {
                outputDir.deleteRecursively()
            }
            outputDir.mkdirs()

            val innerApks = extractNestedApksIfBundle(apkFile, outputDir)

            if (innerApks.isNotEmpty()) {
                val tempBundleDir = innerApks.first().parentFile
                try {
                    val sortedApks = innerApks.sortedWith(
                        compareBy<File> { !it.name.equals("base.apk", ignoreCase = true) }
                            .thenBy { it.name }
                    )

                    val baseApk = sortedApks.first()
                    decodeSingleApkFull(baseApk, outputDir, isBaseApk = true, splitTag = "base")

                    for (i in 1 until sortedApks.size) {
                        val splitFile = sortedApks[i]
                        decodeSingleApkFull(
                            apk = splitFile,
                            outputDir = outputDir,
                            isBaseApk = false,
                            splitTag = splitFile.nameWithoutExtension
                        )
                    }
                } finally {
                    tempBundleDir?.deleteRecursively()
                }
            } else {
                decodeSingleApkFull(apkFile, outputDir, isBaseApk = true, splitTag = "base")
            }

            writeApktoolMetadata(apkFile, outputDir, innerApks.size.coerceAtLeast(1))

            ApktoolResult(true, outputDir)
        } catch (e: Exception) {
            e.printStackTrace()
            ApktoolResult(false, error = e.message ?: "APK डिकोड करने में त्रुटि हुई")
        }
    }

    private fun decodeSingleApkFull(
        apk: File,
        outputDir: File,
        isBaseApk: Boolean,
        splitTag: String
    ) {
        val canonicalRoot = outputDir.canonicalPath + File.separator
        var nextDexIndex = findNextDexIndex(outputDir)

        ZipFile(apk).use { zip ->
            val arscEntry = zip.getEntry("resources.arsc")
            val arscResult = if (arscEntry != null) {
                val arscBytes = zip.getInputStream(arscEntry).use { it.readBytes() }
                val arscOut = if (isBaseApk) {
                    File(outputDir, "resources.arsc")
                } else {
                    File(outputDir, "split_resources/resources_$splitTag.arsc")
                }
                arscOut.parentFile?.mkdirs()
                arscOut.writeBytes(arscBytes)

                arscParser.parse(arscBytes)
            } else {
                ArscParser.ArscResult(emptyMap(), emptyMap())
            }

            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                if (name.isBlank() || name == "resources.arsc") continue

                if (entry.isDirectory) {
                    val dir = File(outputDir, name)
                    if (dir.canonicalPath.startsWith(canonicalRoot)) {
                        dir.mkdirs()
                    }
                    continue
                }

                when {
                    name == "AndroidManifest.xml" -> {
                        val rawBytes = zip.getInputStream(entry).use { it.readBytes() }
                        val decodedXml = decodeBinaryXml(rawBytes, arscResult.idToRef)
                        val manifestOut = if (isBaseApk) {
                            File(outputDir, "AndroidManifest.xml")
                        } else {
                            File(outputDir, "split_manifests/AndroidManifest_$splitTag.xml")
                        }
                        manifestOut.parentFile?.mkdirs()
                        if (decodedXml.isNotBlank()) {
                            manifestOut.writeText(decodedXml, Charsets.UTF_8)
                        } else {
                            manifestOut.writeBytes(rawBytes)
                        }
                    }

                    name.startsWith("res/") -> {
                        val outFile = File(outputDir, name)
                        if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                            outFile.parentFile?.mkdirs()
                            if (name.endsWith(".xml", ignoreCase = true)) {
                                val rawBytes = zip.getInputStream(entry).use { it.readBytes() }
                                val decodedXml = decodeBinaryXml(rawBytes, arscResult.idToRef)
                                if (decodedXml.isNotBlank()) {
                                    outFile.writeText(decodedXml, Charsets.UTF_8)
                                } else {
                                    outFile.writeBytes(rawBytes)
                                }
                            } else {
                                zip.getInputStream(entry).use { input ->
                                    BufferedOutputStream(FileOutputStream(outFile), 16384).use { out ->
                                        input.copyTo(out, 16384)
                                    }
                                }
                            }
                        }
                    }

                    name.matches(Regex("^classes\\d*\\.dex$")) -> {
                        val targetDexName = if (isBaseApk) {
                            name
                        } else {
                            val assigned = if (nextDexIndex == 1) "classes.dex" else "classes$nextDexIndex.dex"
                            nextDexIndex++
                            assigned
                        }
                        val dexOut = File(outputDir, targetDexName)
                        zip.getInputStream(entry).use { input ->
                            BufferedOutputStream(FileOutputStream(dexOut), 16384).use { out ->
                                input.copyTo(out, 16384)
                            }
                        }
                    }

                    name.startsWith("assets/") -> {
                        val outFile = File(outputDir, name)
                        if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                            outFile.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { input ->
                                BufferedOutputStream(FileOutputStream(outFile), 16384).use { out ->
                                    input.copyTo(out, 16384)
                                }
                            }
                        }
                    }

                    name.startsWith("lib/") -> {
                        val outFile = File(outputDir, name)
                        if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                            outFile.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { input ->
                                BufferedOutputStream(FileOutputStream(outFile), 16384).use { out ->
                                    input.copyTo(out, 16384)
                                }
                            }
                        }
                    }

                    else -> {
                        val outFile = File(outputDir, name)
                        if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                            outFile.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { input ->
                                BufferedOutputStream(FileOutputStream(outFile), 16384).use { out ->
                                    input.copyTo(out, 16384)
                                }
                            }
                        }
                    }
                }
            }

            for ((relPath, xmlContent) in arscResult.valuesXmlFiles) {
                val valFile = File(outputDir, relPath)
                if (valFile.canonicalPath.startsWith(canonicalRoot)) {
                    valFile.parentFile?.mkdirs()
                    if (!isBaseApk && valFile.exists()) {
                        val existing = valFile.readText(Charsets.UTF_8)
                        val merged = mergeValuesXml(existing, xmlContent)
                        valFile.writeText(merged, Charsets.UTF_8)
                    } else {
                        valFile.writeText(xmlContent, Charsets.UTF_8)
                    }
                }
            }
        }

        File(outputDir, "smali").mkdirs()
    }

    private fun decodeBinaryXml(bytes: ByteArray, resourceMap: Map<Int, String>): String {
        if (bytes.isEmpty()) return ""

        val preview = bytes.take(64).toByteArray()
            .toString(StandardCharsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (preview.startsWith("<")) {
            return String(bytes, StandardCharsets.UTF_8)
        }

        if (bytes.size < 8) return String(bytes, StandardCharsets.UTF_8)

        return try {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val rootType = buf.getShort(0).toInt() and 0xFFFF
            val rootHeaderSize = buf.getShort(2).toInt() and 0xFFFF
            val fileSize = buf.getInt(4).coerceAtMost(bytes.size)

            if (rootType != RES_XML_TYPE || rootHeaderSize < 8 || rootHeaderSize > bytes.size) {
                return String(bytes, StandardCharsets.UTF_8)
            }

            var strings: List<String> = emptyList()
            var resourceIds = IntArray(0)
            val namespaces = linkedMapOf<String, String>()
            val pendingNs = mutableListOf<Pair<String, String>>()
            val sb = StringBuilder("""<?xml version="1.0" encoding="utf-8"?>""").append('\n')
            var indent = 0
            var isRootElement = true

            var offset = rootHeaderSize
            val limit = if (fileSize > rootHeaderSize) fileSize else bytes.size

            while (offset + 8 <= limit) {
                val chunkType = buf.getShort(offset).toInt() and 0xFFFF
                val chunkHeaderSize = buf.getShort(offset + 2).toInt() and 0xFFFF
                val chunkSize = buf.getInt(offset + 4)

                if (chunkSize < 8 || offset + chunkSize > limit) break

                when (chunkType) {
                    RES_STRING_POOL_TYPE -> {
                        strings = readStringPool(bytes, offset, chunkHeaderSize, chunkSize)
                    }
                    RES_XML_RESOURCE_MAP_TYPE -> {
                        val idsStart = offset + chunkHeaderSize
                        val count = ((chunkSize - chunkHeaderSize) / 4).coerceAtLeast(0)
                        if (idsStart + count * 4 <= limit) {
                            resourceIds = IntArray(count) { i ->
                                buf.getInt(idsStart + i * 4)
                            }
                        }
                    }
                    RES_XML_START_NAMESPACE_TYPE -> {
                        if (offset + 24 <= limit) {
                            val prefix = strings.getOrNull(buf.getInt(offset + 16)).orEmpty()
                            val uri = strings.getOrNull(buf.getInt(offset + 20)).orEmpty()
                            if (uri.isNotEmpty()) {
                                val resolvedPrefix = prefix.ifEmpty {
                                    when (uri) {
                                        ANDROID_NS_URI -> "android"
                                        APP_NS_URI -> "app"
                                        else -> "ns${namespaces.size + 1}"
                                    }
                                }
                                namespaces[uri] = resolvedPrefix
                                pendingNs.add(resolvedPrefix to uri)
                            }
                        }
                    }
                    RES_XML_END_NAMESPACE_TYPE -> {
                        if (offset + 24 <= limit) {
                            val uri = strings.getOrNull(buf.getInt(offset + 20)).orEmpty()
                            namespaces.remove(uri)
                        }
                    }
                    RES_XML_START_ELEMENT_TYPE -> {
                        if (offset + 36 <= limit) {
                            val nsUri = strings.getOrNull(buf.getInt(offset + 16))
                            val name = strings.getOrNull(buf.getInt(offset + 20))?.ifEmpty { "node" } ?: "node"
                            val attrStart = buf.getShort(offset + 24).toInt() and 0xFFFF
                            val attrSize = (buf.getShort(offset + 26).toInt() and 0xFFFF).coerceAtLeast(20)
                            val attrCount = buf.getShort(offset + 28).toInt() and 0xFFFF

                            val fullTag = withPrefix(nsUri, name, namespaces)
                            sb.append("    ".repeat(indent)).append('<').append(fullTag)

                            if (isRootElement) {
                                if (pendingNs.none { it.second == ANDROID_NS_URI }) {
                                    namespaces[ANDROID_NS_URI] = "android"
                                    pendingNs.add(0, "android" to ANDROID_NS_URI)
                                }
                                isRootElement = false
                            }

                            val emittedPrefixes = HashSet<String>()
                            for ((p, u) in pendingNs) {
                                if (p.isNotEmpty() && emittedPrefixes.add(p)) {
                                    sb.append(" xmlns:").append(p).append("=\"").append(escapeXml(u)).append('"')
                                }
                            }
                            pendingNs.clear()

                            val attrsBase = offset + 16 + attrStart
                            val chunkEnd = offset + chunkSize

                            for (i in 0 until attrCount) {
                                val aPos = attrsBase + i * attrSize
                                if (aPos < offset || aPos + 20 > chunkEnd) break

                                val attrNs = strings.getOrNull(buf.getInt(aPos))
                                val attrNameIdx = buf.getInt(aPos + 4)
                                val rawValIdx = buf.getInt(aPos + 8)
                                val dataType = bytes[aPos + 15].toInt() and 0xFF
                                val data = buf.getInt(aPos + 16)

                                val resId = resourceIds.getOrNull(attrNameIdx) ?: 0
                                var attrName = strings.getOrNull(attrNameIdx).orEmpty()
                                if (attrName.isEmpty() && resId != 0) {
                                    attrName = SYSTEM_ATTRS[resId] ?: "attr_${toHex(resId)}"
                                }
                                if (attrName.isEmpty()) continue

                                val fullAttr = when {
                                    !attrNs.isNullOrEmpty() -> withPrefix(attrNs, attrName, namespaces)
                                    (resId ushr 24) == 0x01 -> "android:$attrName"
                                    else -> attrName
                                }

                                val valueStr = formatXmlValue(dataType, data, rawValIdx, strings, resourceMap, attrName)
                                sb.append('\n').append("    ".repeat(indent + 1))
                                    .append(fullAttr).append("=\"").append(escapeXml(valueStr)).append('"')
                            }
                            sb.append(">\n")
                            indent++
                        }
                    }
                    RES_XML_END_ELEMENT_TYPE -> {
                        if (offset + 24 <= limit) {
                            val nsUri = strings.getOrNull(buf.getInt(offset + 16))
                            val name = strings.getOrNull(buf.getInt(offset + 20))?.ifEmpty { "node" } ?: "node"
                            indent = (indent - 1).coerceAtLeast(0)
                            sb.append("    ".repeat(indent)).append("</").append(withPrefix(nsUri, name, namespaces)).append(">\n")
                        }
                    }
                    RES_XML_CDATA_TYPE -> {
                        if (offset + 20 <= limit) {
                            val text = strings.getOrNull(buf.getInt(offset + 16)).orEmpty()
                            if (text.isNotBlank()) {
                                sb.append("    ".repeat(indent)).append(escapeXml(text)).append('\n')
                            }
                        }
                    }
                }
                offset += chunkSize
            }
            sb.toString()
        } catch (e: Exception) {
            "<!-- AXML डिकोड त्रुटि: ${e.message} -->\n"
        }
    }

    private fun readStringPool(
        bytes: ByteArray,
        chunkStart: Int,
        chunkHeaderSize: Int,
        chunkSize: Int
    ): List<String> {
        if (chunkStart + 28 > bytes.size) return emptyList()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.getInt(chunkStart + 8).coerceIn(0, 300000)
        val flags = buf.getInt(chunkStart + 16)
        val isUtf8 = (flags and (1 shl 8)) != 0
        val stringsStart = buf.getInt(chunkStart + 20)

        val offsetsBase = chunkStart + chunkHeaderSize.coerceAtLeast(28)
        val dataBase = chunkStart + stringsStart
        val chunkEnd = (chunkStart + chunkSize).coerceAtMost(bytes.size)

        return List(count) { i ->
            if (offsetsBase + i * 4 + 4 > chunkEnd) return@List ""
            val rel = buf.getInt(offsetsBase + i * 4)
            var pos = dataBase + rel
            if (pos < dataBase || pos >= chunkEnd) ""
            else {
                try {
                    if (isUtf8) {
                        val u16 = bytes[pos++].toInt() and 0xFF
                        if ((u16 and 0x80) != 0 && pos < chunkEnd) pos++
                        if (pos >= chunkEnd) return@List ""
                        var len = bytes[pos++].toInt() and 0xFF
                        if ((len and 0x80) != 0 && pos < chunkEnd) {
                            len = ((len and 0x7F) shl 8) or (bytes[pos++].toInt() and 0xFF)
                        }
                        if (len <= 0 || pos + len > chunkEnd) ""
                        else String(bytes, pos, len, StandardCharsets.UTF_8)
                    } else {
                        if (pos + 2 > chunkEnd) return@List ""
                        var charLen = buf.getShort(pos).toInt() and 0xFFFF
                        pos += 2
                        if ((charLen and 0x8000) != 0 && pos + 2 <= chunkEnd) {
                            charLen = ((charLen and 0x7FFF) shl 16) or (buf.getShort(pos).toInt() and 0xFFFF)
                            pos += 2
                        }
                        val byteLen = charLen * 2
                        if (byteLen <= 0 || pos + byteLen > chunkEnd) ""
                        else String(bytes, pos, byteLen, StandardCharsets.UTF_16LE)
                    }
                } catch (_: Exception) {
                    ""
                }
            }
        }
    }

    private fun withPrefix(uri: String?, name: String, ns: Map<String, String>): String {
        if (uri.isNullOrEmpty()) return name
        val p = ns[uri] ?: when {
            uri.contains("schemas.android.com/apk/res/android") -> "android"
            uri.contains("schemas.android.com/apk/res-auto") -> "app"
            uri.contains("schemas.android.com/tools") -> "tools"
            else -> "app"
        }
        return if (p.isNotEmpty()) "$p:$name" else name
    }

    private fun formatXmlValue(
        type: Int,
        data: Int,
        rawIdx: Int,
        strings: List<String>,
        resMap: Map<Int, String>,
        attrName: String
    ): String {
        if (type == 0x03) return strings.getOrNull(data) ?: strings.getOrNull(rawIdx).orEmpty()
        strings.getOrNull(rawIdx)?.takeIf { it.isNotEmpty() }?.let { return it }

        return when (type) {
            0x00 -> "@null"
            0x01 -> if (data == 0) "@null" else resMap[data] ?: "@0x${toHex(data)}"
            0x02 -> resMap[data]?.let { "?${it.removePrefix("@")}" } ?: "?0x${toHex(data)}"
            0x12 -> if (data != 0) "true" else "false"
            0x10 -> when (attrName) {
                "layout_width", "layout_height" -> if (data == -1) "match_parent" else if (data == -2) "wrap_content" else data.toString()
                "orientation" -> if (data == 0) "horizontal" else if (data == 1) "vertical" else data.toString()
                "visibility" -> if (data == 0) "visible" else if (data == 1) "invisible" else if (data == 2) "gone" else data.toString()
                else -> data.toString()
            }
            0x11 -> "0x${toHex(data)}"
            0x04 -> java.lang.Float.intBitsToFloat(data).toString()
            0x05 -> "${complexToFloat(data)}${DIMENSION_UNITS[data and 0x07]}"
            0x06 -> "${complexToFloat(data, true)}${FRACTION_UNITS[data and 0x07]}"
            in 0x1C..0x1F -> String.format(Locale.US, "#%08X", data)
            else -> data.toString()
        }
    }

    private fun toHex(value: Int): String = (value.toLong() and 0xFFFFFFFFL).toString(16)

    private fun complexToFloat(c: Int, isFraction: Boolean = false): String {
        val mantissa = (c and 0xFFFFFF00.toInt()) shr 8
        val shift = when ((c shr 4) and 0x03) {
            0 -> 8; 1 -> 15; 2 -> 23; else -> 31
        }
        val mult = 1.0 / (1L shl shift)
        val formatted = String.format(Locale.US, "%.2f", mantissa * mult * (if (isFraction) 100.0 else 1.0))
        return if (formatted.contains('.')) formatted.trimEnd('0').trimEnd('.') else formatted
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (ch.code >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') append(ch)
            }
        }
    }

    private fun extractNestedApksIfBundle(bundleFile: File, outputDir: File): List<File> {
        val ext = bundleFile.extension.lowercase()
        val mightBeBundle = ext in setOf("xapk", "apks", "apkm", "zip")

        val foundNestedNames = mutableListOf<String>()
        ZipFile(bundleFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (!e.isDirectory && e.name.endsWith(".apk", ignoreCase = true)) {
                    foundNestedNames.add(e.name)
                }
            }
        }

        if (!mightBeBundle && foundNestedNames.isEmpty()) return emptyList()
        if (foundNestedNames.isEmpty()) return emptyList()

        val tempDir = File(outputDir.parentFile, ".tmp_split_${System.currentTimeMillis()}")
        tempDir.mkdirs()
        val extractedApks = mutableListOf<File>()

        ZipInputStream(BufferedInputStream(FileInputStream(bundleFile))).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                    val flatName = File(entry.name).name
                    val outApk = File(tempDir, flatName)
                    BufferedOutputStream(FileOutputStream(outApk), 16384).use { bos ->
                        zis.copyTo(bos, 16384)
                    }
                    extractedApks.add(outApk)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extractedApks
    }

    private fun findNextDexIndex(dir: File): Int {
        val indices = dir.listFiles()
            ?.filter { it.isFile && it.name.matches(Regex("^classes\\d*\\.dex$")) }
            ?.map { f ->
                val num = f.name.removePrefix("classes").removeSuffix(".dex")
                if (num.isEmpty()) 1 else num.toIntOrNull() ?: 1
            }
            .orEmpty()
        return if (indices.isEmpty()) 1 else (indices.max() + 1)
    }

    private fun mergeValuesXml(existingXml: String, newXml: String): String {
        val existingBody = existingXml.substringAfter("<resources>", "").substringBeforeLast("</resources>", "")
        val newBody = newXml.substringAfter("<resources>", "").substringBeforeLast("</resources>", "")
        if (newBody.isBlank()) return existingXml
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
            append(existingBody.trimEnd())
            append("\n")
            append(newBody.trimStart())
            append("</resources>\n")
        }
    }

    private fun writeApktoolMetadata(apkFile: File, outputDir: File, splitCount: Int) {
        val dexList = outputDir.listFiles()
            ?.filter { it.isFile && it.name.matches(Regex("^classes\\d*\\.dex$")) }
            ?.sortedBy { it.name }
            ?.joinToString(", ") { it.name }
            .orEmpty()

        val hasAssets = File(outputDir, "assets").exists()
        val hasLibs = File(outputDir, "lib").exists()

        val yml = buildString {
            append("version: 2.9.3\n")
            append("apkFileName: ${apkFile.name}\n")
            append("isSplitBundle: ${splitCount > 1}\n")
            append("splitCount: $splitCount\n")
            append("dexFiles: [$dexList]\n")
            append("hasAssets: $hasAssets\n")
            append("hasNativeLibs: $hasLibs\n")
        }
        File(outputDir, "apktool.yml").writeText(yml, Charsets.UTF_8)
    }

    fun buildApk(inputDir: File, outputFile: File): ApktoolResult {
        if (!inputDir.exists() || !inputDir.isDirectory) {
            return ApktoolResult(false, error = "प्रोजेक्ट फोल्डर नहीं मिला: ${inputDir.absolutePath}")
        }

        return try {
            outputFile.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outputFile))).use { zos ->
                inputDir.walkTopDown()
                    .filter { it.isFile }
                    .forEach { file ->
                        val entryName = file.relativeTo(inputDir).path.replace("\\", "/")

                        if (entryName == "apktool.yml" ||
                            entryName.startsWith("split_manifests/") ||
                            entryName.startsWith("split_resources/")
                        ) {
                            return@forEach
                        }

                        val storeUncompressed = entryName == "resources.arsc"
                        writeZipEntry(zos, file, entryName, storeUncompressed)
                    }
            }
            ApktoolResult(true, outputFile)
        } catch (e: Exception) {
            e.printStackTrace()
            ApktoolResult(false, error = e.message ?: "APK बिल्ड करने में त्रुटि हुई")
        }
    }

    private fun writeZipEntry(
        zos: ZipOutputStream,
        file: File,
        entryName: String,
        uncompressed: Boolean
    ) {
        val entry = ZipEntry(entryName)
        if (uncompressed) {
            entry.method = ZipEntry.STORED
            val size = file.length()
            entry.size = size
            entry.compressedSize = size
            val crc = CRC32()
            BufferedInputStream(FileInputStream(file)).use { bis ->
                val buffer = ByteArray(16384)
                var read: Int
                while (bis.read(buffer).also { read = it } != -1) {
                    crc.update(buffer, 0, read)
                }
            }
            entry.crc = crc.value
        } else {
            entry.method = ZipEntry.DEFLATED
        }
        zos.putNextEntry(entry)
        BufferedInputStream(FileInputStream(file)).use { bis ->
            bis.copyTo(zos, 16384)
        }
        zos.closeEntry()
    }
}
