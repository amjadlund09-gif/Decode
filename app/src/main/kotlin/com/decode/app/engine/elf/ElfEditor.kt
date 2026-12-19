package com.decode.app.engine.elf

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class ElfEditor {

    data class ElfHeader(
        val isValid: Boolean,
        val isElf: Boolean = isValid,
        val is64Bit: Boolean,
        val is32Bit: Boolean = !is64Bit,
        val isLittleEndian: Boolean,
        val littleEndian: Boolean = isLittleEndian,
        val architecture: String,
        val machine: String,
        val type: String,
        val elfType: String,
        val entryPoint: Long,
        val sectionCount: Int,
        val segmentCount: Int = 0,
        val sections: List<String>,
        val error: String? = null
    )

    data class ElfSection(
        val index: Int,
        val name: String,
        val type: Int,
        val flags: Long,
        val address: Long,
        val offset: Long,
        val size: Long
    )

    data class ElfStringItem(
        val fileOffset: Int,
        val sectionName: String,
        val value: String,
        val maxByteCapacity: Int
    )

    data class ElfInfo(
        val fileName: String,
        val filePath: String,
        val isValidElf: Boolean,
        val is64Bit: Boolean,
        val isLittleEndian: Boolean,
        val architecture: String,
        val elfType: String,
        val entryPoint: Long,
        val segmentCount: Int = 0,
        val sections: List<ElfSection>,
        val jniMethods: List<String>,
        val strings: List<ElfStringItem>,
        val detectedEngineOrSdk: String?,
        val error: String? = null
    )

    fun readHeader(soFile: File): ElfHeader {
        val info = inspectElf(soFile, maxStrings = 100)
        return ElfHeader(
            isValid = info.isValidElf,
            isElf = info.isValidElf,
            is64Bit = info.is64Bit,
            is32Bit = !info.is64Bit,
            isLittleEndian = info.isLittleEndian,
            littleEndian = info.isLittleEndian,
            architecture = info.architecture,
            machine = info.architecture,
            type = info.elfType,
            elfType = info.elfType,
            entryPoint = info.entryPoint,
            sectionCount = info.sections.size,
            segmentCount = info.segmentCount,
            sections = info.sections.map { it.name },
            error = info.error
        )
    }

    fun inspectElf(soFile: File, maxStrings: Int = 5000): ElfInfo {
        if (!soFile.exists() || !soFile.isFile) {
            return invalidElf(soFile, "फाइल मौजूद नहीं है")
        }

        return try {
            val bytes = soFile.readBytes()
            if (bytes.size < 52) return invalidElf(soFile, "अमान्य ELF हेडर साइज़")

            if (bytes[0] != 0x7F.toByte() ||
                bytes[1] != 'E'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() ||
                bytes[3] != 'F'.code.toByte()
            ) {
                return invalidElf(soFile, "यह वैध ELF बाइनरी फाइल नहीं है")
            }

            val eiClass = bytes[4].toInt() and 0xFF
            val eiData = bytes[5].toInt() and 0xFF
            val is64Bit = (eiClass == 2)
            val isLittleEndian = (eiData != 2)
            val order = if (isLittleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN

            if (is64Bit && bytes.size < 64) return invalidElf(soFile, "अपूर्ण 64-बिट ELF हेडर")

            val buf = ByteBuffer.wrap(bytes).order(order)
            val eType = buf.getShort(16).toInt() and 0xFFFF
            val eMachine = buf.getShort(18).toInt() and 0xFFFF

            val entryPoint: Long
            val phNum: Int
            val shOff: Long
            val shEntSize: Int
            val shNum: Int
            val shStrNdx: Int

            if (is64Bit) {
                entryPoint = buf.getLong(24)
                shOff = buf.getLong(40)
                phNum = buf.getShort(56).toInt() and 0xFFFF
                shEntSize = buf.getShort(58).toInt() and 0xFFFF
                shNum = buf.getShort(60).toInt() and 0xFFFF
                shStrNdx = buf.getShort(62).toInt() and 0xFFFF
            } else {
                entryPoint = buf.getInt(24).toLong() and 0xFFFFFFFFL
                shOff = buf.getInt(32).toLong() and 0xFFFFFFFFL
                phNum = buf.getShort(44).toInt() and 0xFFFF
                shEntSize = buf.getShort(46).toInt() and 0xFFFF
                shNum = buf.getShort(48).toInt() and 0xFFFF
                shStrNdx = buf.getShort(50).toInt() and 0xFFFF
            }

            val sections = parseSectionHeaders(bytes, buf, is64Bit, shOff, shEntSize, shNum, shStrNdx)
            val extractedStrings = extractReadableStrings(bytes, sections, maxStrings)
            val jniMethods = extractedStrings.map { it.value }.filter { it.startsWith("Java_") && it.length > 8 }.distinct()

            ElfInfo(
                fileName = soFile.name,
                filePath = soFile.absolutePath,
                isValidElf = true,
                is64Bit = is64Bit,
                isLittleEndian = isLittleEndian,
                architecture = mapMachineArchitecture(eMachine),
                elfType = mapElfType(eType),
                entryPoint = entryPoint,
                segmentCount = phNum,
                sections = sections,
                jniMethods = jniMethods,
                strings = extractedStrings,
                detectedEngineOrSdk = detectNativeLibraryEngine(soFile.name, extractedStrings)
            )
        } catch (e: Exception) {
            e.printStackTrace()
            invalidElf(soFile, e.message ?: "ELF पार्सिंग त्रुटि")
        }
    }

    fun replaceStringSafely(
        soFile: File,
        fileOffset: Int,
        maxByteCapacity: Int,
        newText: String
    ): Result<Unit> {
        return try {
            if (!soFile.exists() || !soFile.isFile) return Result.failure(IllegalArgumentException("फाइल नहीं मिली"))
            val newBytes = newText.toByteArray(StandardCharsets.UTF_8)
            if (newBytes.size > maxByteCapacity) {
                return Result.failure(IllegalArgumentException("नया टेक्स्ट बहुत लंबा है"))
            }
            val fileBytes = soFile.readBytes()
            if (fileOffset < 0 || fileOffset + maxByteCapacity >= fileBytes.size) {
                return Result.failure(IndexOutOfBoundsException("अमान्य फाइल ऑफसेट"))
            }
            for (i in newBytes.indices) fileBytes[fileOffset + i] = newBytes[i]
            for (i in newBytes.size..maxByteCapacity) fileBytes[fileOffset + i] = 0
            soFile.writeBytes(fileBytes)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseSectionHeaders(
        bytes: ByteArray,
        buf: ByteBuffer,
        is64Bit: Boolean,
        shOff: Long,
        shEntSize: Int,
        shNum: Int,
        shStrNdx: Int
    ): List<ElfSection> {
        if (shOff <= 0 || shNum <= 0 || shNum > 512) return emptyList()
        val expectedMinSize = if (is64Bit) 64 else 40
        if (shEntSize < expectedMinSize || shOff + (shNum.toLong() * shEntSize) > bytes.size) return emptyList()

        var strTabOffset = -1L
        var strTabSize = 0L
        if (shStrNdx in 0 until shNum) {
            val strHdrPos = (shOff + shStrNdx.toLong() * shEntSize).toInt()
            if (is64Bit) {
                strTabOffset = buf.getLong(strHdrPos + 24)
                strTabSize = buf.getLong(strHdrPos + 32)
            } else {
                strTabOffset = buf.getInt(strHdrPos + 16).toLong() and 0xFFFFFFFFL
                strTabSize = buf.getInt(strHdrPos + 20).toLong() and 0xFFFFFFFFL
            }
        }

        val sections = ArrayList<ElfSection>(shNum)
        for (i in 0 until shNum) {
            val pos = (shOff + i.toLong() * shEntSize).toInt()
            val nameIdx = buf.getInt(pos)
            val shType = buf.getInt(pos + 4)
            val flags: Long
            val addr: Long
            val offset: Long
            val size: Long

            if (is64Bit) {
                flags = buf.getLong(pos + 8)
                addr = buf.getLong(pos + 16)
                offset = buf.getLong(pos + 24)
                size = buf.getLong(pos + 32)
            } else {
                flags = buf.getInt(pos + 8).toLong() and 0xFFFFFFFFL
                addr = buf.getInt(pos + 12).toLong() and 0xFFFFFFFFL
                offset = buf.getInt(pos + 16).toLong() and 0xFFFFFFFFL
                size = buf.getInt(pos + 20).toLong() and 0xFFFFFFFFL
            }

            val secName = readNullTerminatedName(bytes, strTabOffset, strTabSize, nameIdx).ifEmpty { "section_$i" }
            sections.add(ElfSection(i, secName, shType, flags, addr, offset, size))
        }
        return sections
    }

    private fun extractReadableStrings(
        bytes: ByteArray,
        sections: List<ElfSection>,
        maxStrings: Int
    ): List<ElfStringItem> {
        val result = ArrayList<ElfStringItem>(minOf(maxStrings, 2048))
        val targetSections = sections.filter {
            it.name in setOf(".rodata", ".dynstr", ".strtab", ".data", ".comment") &&
                it.offset > 0 && it.size > 0 && it.offset + it.size <= bytes.size
        }

        if (targetSections.isNotEmpty()) {
            for (sec in targetSections) {
                if (result.size >= maxStrings) break
                scanRangeForStrings(bytes, sec.offset.toInt(), (sec.offset + sec.size).toInt(), sec.name, maxStrings, result)
            }
        } else {
            scanRangeForStrings(bytes, 0, minOf(bytes.size, 8 * 1024 * 1024), "raw", maxStrings, result)
        }
        return result
    }

    private fun scanRangeForStrings(
        bytes: ByteArray,
        start: Int,
        end: Int,
        sectionName: String,
        maxStrings: Int,
        out: MutableList<ElfStringItem>
    ) {
        var i = start
        while (i < end && out.size < maxStrings) {
            val strStart = i
            while (i < end && (bytes[i].toInt() and 0xFF) in 0x20..0x7E) i++
            val len = i - strStart
            if (len >= 4 && i < end && bytes[i] == 0.toByte()) {
                out.add(ElfStringItem(strStart, sectionName, String(bytes, strStart, len, StandardCharsets.UTF_8), len))
            }
            i++
        }
    }

    private fun readNullTerminatedName(bytes: ByteArray, strTabOffset: Long, strTabSize: Long, nameIdx: Int): String {
        if (strTabOffset < 0 || nameIdx < 0) return ""
        val start = (strTabOffset + nameIdx).toInt()
        val limit = minOf(bytes.size, (strTabOffset + strTabSize).toInt())
        if (start < 0 || start >= limit) return ""
        var end = start
        while (end < limit && bytes[end] != 0.toByte()) end++
        return if (end > start) String(bytes, start, end - start, StandardCharsets.UTF_8) else ""
    }

    private fun mapMachineArchitecture(eMachine: Int): String = when (eMachine) {
        0xB7 -> "arm64-v8a (AArch64)"
        0x28 -> "armeabi-v7a (ARM)"
        0x3E -> "x86_64"
        0x03 -> "x86"
        else -> "Unknown (0x${eMachine.toString(16)})"
    }

    private fun mapElfType(eType: Int): String = when (eType) {
        1 -> "ET_REL"
        2 -> "ET_EXEC"
        3 -> "ET_DYN (.so)"
        else -> "Unknown ($eType)"
    }

    private fun detectNativeLibraryEngine(fileName: String, strings: List<ElfStringItem>): String? {
        val lower = fileName.lowercase()
        return when {
            lower == "libil2cpp.so" -> "Unity Engine (IL2CPP)"
            lower == "libunity.so" -> "Unity Engine"
            lower == "libue4.so" || lower == "libunreal.so" -> "Unreal Engine"
            lower.contains("cocos2d") -> "Cocos2d-x"
            lower == "libflutter.so" -> "Flutter"
            strings.any { it.value.contains("UnityPlayer") } -> "Unity Engine"
            else -> null
        }
    }

    private fun invalidElf(file: File, reason: String): ElfInfo = ElfInfo(
        file.name, file.absolutePath, false, false, true, "Unknown", "Invalid", 0L, 0, emptyList(), emptyList(), emptyList(), null, reason
    )
}
