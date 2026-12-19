package com.decode.app.engine.axml

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AxmlParser {

    data class AXmlInfo(
        val packageName: String?,
        val versionName: String?,
        val versionCode: Int?,
        val minSdk: Int?,
        val targetSdk: Int?,
        val activities: List<String>,
        val services: List<String>,
        val receivers: List<String>,
        val permissions: List<String>,
        val rawXml: String
    )

    fun isBinaryXml(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val type = buf.getShort(0).toInt() and 0xFFFF
        return type == 0x0003
    }

    fun decodeBinaryXml(bytes: ByteArray, resourceIdMap: Map<Int, String> = emptyMap()): String {
        if (!isBinaryXml(bytes)) return String(bytes, Charsets.UTF_8)
        return try {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val fileSize = buf.getInt(4).coerceAtMost(bytes.size)
            var offset = 8
            var strings: List<String> = emptyList()
            val namespaces = mutableMapOf<String, String>()
            val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            var indent = 0
            val pendingNamespaces = mutableListOf<Pair<String, String>>()

            while (offset + 8 <= fileSize) {
                val chunkType = buf.getShort(offset).toInt() and 0xFFFF
                val headerSize = buf.getShort(offset + 2).toInt() and 0xFFFF
                val chunkSize = buf.getInt(offset + 4)
                if (chunkSize < 8 || offset + chunkSize > fileSize) break

                when (chunkType) {
                    0x0001 -> {
                        strings = parseStringPool(bytes, offset, chunkSize)
                    }
                    0x0100 -> {
                        if (offset + 24 <= fileSize) {
                            val prefixIdx = buf.getInt(offset + 16)
                            val uriIdx = buf.getInt(offset + 20)
                            val prefix = strings.getOrNull(prefixIdx) ?: ""
                            val uri = strings.getOrNull(uriIdx) ?: ""
                            if (uri.isNotEmpty()) {
                                namespaces[uri] = prefix
                                pendingNamespaces.add(prefix to uri)
                            }
                        }
                    }
                    0x0102 -> {
                        if (offset + 36 <= fileSize) {
                            val nsIdx = buf.getInt(offset + 16)
                            val nameIdx = buf.getInt(offset + 20)
                            val attrStart = buf.getShort(offset + 24).toInt() and 0xFFFF
                            val attrSize = (buf.getShort(offset + 26).toInt() and 0xFFFF).coerceAtLeast(20)
                            val attrCount = buf.getShort(offset + 28).toInt() and 0xFFFF

                            val tagName = strings.getOrNull(nameIdx) ?: "tag"
                            val tagNs = strings.getOrNull(nsIdx)
                            val fullTag = if (!tagNs.isNullOrEmpty() && namespaces.containsKey(tagNs)) {
                                "${namespaces[tagNs]}:$tagName"
                            } else tagName

                            sb.append("  ".repeat(indent)).append("<").append(fullTag)

                            for ((p, u) in pendingNamespaces) {
                                if (p.isNotEmpty()) {
                                    sb.append(" xmlns:").append(p).append("=\"").append(escapeXml(u)).append("\"")
                                }
                            }
                            pendingNamespaces.clear()

                            var attrOffset = offset + headerSize + attrStart - 20
                            if (attrOffset < offset + 36) attrOffset = offset + 36

                            for (i in 0 until attrCount) {
                                if (attrOffset + 20 > offset + chunkSize) break
                                val aNsIdx = buf.getInt(attrOffset)
                                val aNameIdx = buf.getInt(attrOffset + 4)
                                val aRawStrIdx = buf.getInt(attrOffset + 8)
                                val aValueType = (buf.getInt(attrOffset + 12) ushr 24) and 0xFF
                                val aValueData = buf.getInt(attrOffset + 16)

                                val aName = strings.getOrNull(aNameIdx) ?: "attr_$i"
                                val aNs = strings.getOrNull(aNsIdx)
                                val prefix = when {
                                    !aNs.isNullOrEmpty() && namespaces.containsKey(aNs) -> "${namespaces[aNs]}:"
                                    !aNs.isNullOrEmpty() && aNs.contains("android") -> "android:"
                                    else -> ""
                                }

                                val valueStr = formatAttributeValue(aValueType, aValueData, aRawStrIdx, strings, resourceIdMap)
                                sb.append(" ").append(prefix).append(aName).append("=\"").append(escapeXml(valueStr)).append("\"")
                                attrOffset += attrSize
                            }

                            sb.append(">\n")
                            indent++
                        }
                    }
                    0x0103 -> {
                        if (offset + 24 <= fileSize) {
                            indent = (indent - 1).coerceAtLeast(0)
                            val nsIdx = buf.getInt(offset + 16)
                            val nameIdx = buf.getInt(offset + 20)
                            val tagName = strings.getOrNull(nameIdx) ?: "tag"
                            val tagNs = strings.getOrNull(nsIdx)
                            val fullTag = if (!tagNs.isNullOrEmpty() && namespaces.containsKey(tagNs)) {
                                "${namespaces[tagNs]}:$tagName"
                            } else tagName
                            sb.append("  ".repeat(indent)).append("</").append(fullTag).append(">\n")
                        }
                    }
                    0x0104 -> {
                        if (offset + 20 <= fileSize) {
                            val dataIdx = buf.getInt(offset + 16)
                            val text = strings.getOrNull(dataIdx)
                            if (!text.isNullOrBlank()) {
                                sb.append("  ".repeat(indent)).append(escapeXml(text.trim())).append("\n")
                            }
                        }
                    }
                }
                offset += chunkSize
            }
            sb.toString()
        } catch (_: Throwable) {
            String(bytes, Charsets.UTF_8)
        }
    }

    private fun parseStringPool(bytes: ByteArray, offset: Int, chunkSize: Int): List<String> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (offset + 28 > bytes.size) return emptyList()
        val stringCount = buf.getInt(offset + 8)
        val flags = buf.getInt(offset + 16)
        val stringsStart = buf.getInt(offset + 20)
        val isUtf8 = (flags and (1 shl 8)) != 0
        val poolBase = offset + stringsStart
        val offsetsBase = offset + 28
        val result = ArrayList<String>(stringCount.coerceIn(0, 100000))

        for (i in 0 until stringCount) {
            if (offsetsBase + i * 4 + 4 > offset + chunkSize) break
            val strRelOffset = buf.getInt(offsetsBase + i * 4)
            var pos = poolBase + strRelOffset
            if (pos < poolBase || pos >= offset + chunkSize) {
                result.add("")
                continue
            }
            if (isUtf8) {
                var u16Len = bytes[pos].toInt() and 0xFF
                pos++
                if ((u16Len and 0x80) != 0 && pos < offset + chunkSize) {
                    u16Len = ((u16Len and 0x7F) shl 8) or (bytes[pos].toInt() and 0xFF)
                    pos++
                }
                if (pos >= offset + chunkSize) {
                    result.add("")
                    continue
                }
                var u8Len = bytes[pos].toInt() and 0xFF
                pos++
                if ((u8Len and 0x80) != 0 && pos < offset + chunkSize) {
                    u8Len = ((u8Len and 0x7F) shl 8) or (bytes[pos].toInt() and 0xFF)
                    pos++
                }
                val safeLen = u8Len.coerceIn(0, (offset + chunkSize - pos).coerceAtLeast(0))
                result.add(String(bytes, pos, safeLen, Charsets.UTF_8))
            } else {
                if (pos + 2 > offset + chunkSize) {
                    result.add("")
                    continue
                }
                var len = buf.getShort(pos).toInt() and 0xFFFF
                pos += 2
                if ((len and 0x8000) != 0 && pos + 2 <= offset + chunkSize) {
                    len = ((len and 0x7FFF) shl 16) or (buf.getShort(pos).toInt() and 0xFFFF)
                    pos += 2
                }
                val byteLen = (len * 2).coerceIn(0, (offset + chunkSize - pos).coerceAtLeast(0))
                result.add(String(bytes, pos, byteLen, Charsets.UTF_16LE))
            }
        }
        return result
    }

    private fun formatAttributeValue(
        valueType: Int,
        valueData: Int,
        rawStrIdx: Int,
        strings: List<String>,
        resourceIdMap: Map<Int, String>
    ): String {
        if (rawStrIdx >= 0 && rawStrIdx < strings.size) {
            return strings[rawStrIdx]
        }
        return when (valueType) {
            0x01 -> resourceIdMap[valueData] ?: "@0x${Integer.toHexString(valueData)}"
            0x02 -> resourceIdMap[valueData]?.replaceFirst("@", "?") ?: "?0x${Integer.toHexString(valueData)}"
            0x03 -> strings.getOrNull(valueData) ?: ""
            0x04 -> java.lang.Float.intBitsToFloat(valueData).toString()
            0x10 -> valueData.toString()
            0x11 -> "0x${Integer.toHexString(valueData)}"
            0x12 -> (valueData != 0).toString()
            in 0x1C..0x1F -> "#${String.format("%08X", valueData)}"
            else -> valueData.toString()
        }
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    fun parse(inputStream: InputStream): AXmlInfo {
        val xmlBytes = inputStream.readBytes()
        val xmlString = decodeBinaryXml(xmlBytes)

        val pkg = extractAttribute(xmlString, "package")
        val verName = extractAttribute(xmlString, "versionName")
        val verCode = extractAttribute(xmlString, "versionCode")?.toIntOrNull()
        val minSdk = extractAttribute(xmlString, "minSdkVersion")?.toIntOrNull()
        val targetSdk = extractAttribute(xmlString, "targetSdkVersion")?.toIntOrNull()

        val activities = extractTags(xmlString, "activity")
        val services = extractTags(xmlString, "service")
        val receivers = extractTags(xmlString, "receiver")
        val permissions = extractTags(xmlString, "uses-permission")

        return AXmlInfo(
            packageName = pkg,
            versionName = verName,
            versionCode = verCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            activities = activities,
            services = services,
            receivers = receivers,
            permissions = permissions,
            rawXml = xmlString
        )
    }

    private fun extractAttribute(xml: String, attr: String): String? {
        val regex = Regex("""(?:android:)?$attr="([^"]+)"""")
        return regex.find(xml)?.groupValues?.getOrNull(1)
    }

    private fun extractTags(xml: String, tag: String): List<String> {
        val regex = Regex("""<$tag[^>]*?(?:android:)?name="([^"]+)"""")
        return regex.findAll(xml).map { it.groupValues[1] }.toList()
    }

    fun parse(file: File): AXmlInfo = file.inputStream().use { parse(it) }
    fun parse(bytes: ByteArray): AXmlInfo = ByteArrayInputStream(bytes).use { parse(it) }
}
