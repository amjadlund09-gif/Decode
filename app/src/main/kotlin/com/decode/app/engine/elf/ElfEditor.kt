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

    fun readHeaderQuick(soFile: File): ElfHeader {
        if (!soFile.exists() || !soFile.isFile) {
            return ElfHeader(false, false, false, true, true, true, "Unknown", "Unknown", "Invalid", "Invalid", 0L, 0, 0, emptyList(), "फाइल मौजूद नहीं है")
        }
        return try {
            val header = ByteArray(if (soFile.length() >= 64) 64 else 52)
            soFile.inputStream().use { input ->
                var read = 0
                while (read < header.size) {
                    val n = input.read(header, read, header.size - read)
                    if (n <= 0) break
                    read += n
                }
            }
            if (header.size < 52 || header[0] != 0x7F.toByte() || header[1] != 'E'.code.toByte() ||
                header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
            ) {
                return ElfHeader(false, false, false, true, true, true, "Unknown", "Unknown", "Invalid", "Invalid", 0L, 0, 0, emptyList(), "वैध ELF नहीं")
            }
            val is64 = (header[4].toInt() and 0xFF) == 2
            val little = (header[5].toInt() and 0xFF) != 2
            val order = if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            val buf = ByteBuffer.wrap(header).order(order)
            val eType = buf.getShort(16).toInt() and 0xFFFF
            val eMachine = buf.getShort(18).toInt() and 0xFFFF
            val entry: Long
            val phNum: Int
            val shNum: Int
            if (is64) {
                entry = buf.getLong(24)
                phNum = buf.getShort(56).toInt() and 0xFFFF
                shNum = buf.getShort(60).toInt() and 0xFFFF
            } else {
                entry = buf.getInt(24).toLong() and 0xFFFFFFFFL
                phNum = buf.getShort(44).toInt() and 0xFFFF
                shNum = buf.getShort(48).toInt() and 0xFFFF
            }
            ElfHeader(
                isValid = true,
                isElf = true,
                is64Bit = is64,
                is32Bit = !is64,
                isLittleEndian = little,
                littleEndian = little,
                architecture = mapMachineArchitecture(eMachine),
                machine = mapMachineArchitecture(eMachine),
                type = mapElfType(eType),
                elfType = mapElfType(eType),
                entryPoint = entry,
                sectionCount = shNum,
                segmentCount = phNum,
                sections = emptyList()
            )
        } catch (e: Exception) {
            ElfHeader(false, false, false, true, true, true, "Unknown", "Unknown", "Invalid", "Invalid", 0L, 0, 0, emptyList(), e.message)
        }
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


    data class ElfHeaderDetail(
        val elfClass: String,
        val endianness: String,
        val osAbi: String,
        val abiVersion: Int,
        val type: String,
        val machine: String,
        val version: Int,
        val entryPoint: Long,
        val programHeaderOffset: Long,
        val sectionHeaderOffset: Long,
        val flags: Long,
        val headerSize: Int,
        val programHeaderEntrySize: Int,
        val programHeaderCount: Int,
        val sectionHeaderEntrySize: Int,
        val sectionHeaderCount: Int,
        val sectionNameIndex: Int
    )

    data class ElfSectionDetail(
        val index: Int,
        val name: String,
        val typeId: Int,
        val type: String,
        val flags: Long,
        val flagsText: String,
        val address: Long,
        val offset: Long,
        val size: Long,
        val link: Int,
        val info: Int,
        val addressAlign: Long,
        val entrySize: Long,
        val isExecutable: Boolean
    )

    data class ElfSegmentDetail(
        val index: Int,
        val typeId: Int,
        val type: String,
        val flags: Long,
        val flagsText: String,
        val offset: Long,
        val virtualAddress: Long,
        val physicalAddress: Long,
        val fileSize: Long,
        val memorySize: Long,
        val alignment: Long
    )

    enum class ElfSymbolKind { IMPORTED, EXPORTED, LOCAL }

    data class ElfSymbolDetail(
        val name: String,
        val address: Long,
        val size: Long,
        val binding: String,
        val type: String,
        val visibility: String,
        val sectionIndex: Int,
        val sectionName: String,
        val kind: ElfSymbolKind,
        val table: String,
        val isFunction: Boolean
    )

    data class ElfDetailedInfo(
        val fileName: String,
        val filePath: String,
        val fileSize: Long,
        val isValid: Boolean,
        val error: String?,
        val header: ElfHeaderDetail?,
        val sections: List<ElfSectionDetail>,
        val segments: List<ElfSegmentDetail>,
        val symbols: List<ElfSymbolDetail>,
        val imports: List<ElfSymbolDetail>,
        val exports: List<ElfSymbolDetail>,
        val dependencies: List<String>,
        val dynamicSymbols: List<ElfSymbolDetail>,
        val strings: List<ElfStringItem>,
        val jniMethods: List<String>,
        val detectedEngineOrSdk: String?
    )

    fun inspectDetailed(soFile: File, maxStrings: Int = 20000): ElfDetailedInfo {
        if (!soFile.exists() || !soFile.isFile) {
            return invalidDetailed(soFile, "फाइल मौजूद नहीं है")
        }
        return try {
            val bytes = soFile.readBytes()
            if (bytes.size < 52) return invalidDetailed(soFile, "अमान्य ELF हेडर साइज़")
            if (bytes[0] != 0x7F.toByte() || bytes[1] != 'E'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()
            ) {
                return invalidDetailed(soFile, "यह वैध ELF बाइनरी फाइल नहीं है")
            }

            val eiClass = bytes[4].toInt() and 0xFF
            val eiData = bytes[5].toInt() and 0xFF
            val is64Bit = eiClass == 2
            val isLittleEndian = eiData != 2
            val order = if (isLittleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            if (is64Bit && bytes.size < 64) return invalidDetailed(soFile, "अपूर्ण 64-बिट ELF हेडर")
            val minHeader = if (is64Bit) 64 else 52
            if (bytes.size < minHeader) return invalidDetailed(soFile, "अपूर्ण ELF हेडर")

            val buf = ByteBuffer.wrap(bytes).order(order)
            val eType = buf.getShort(16).toInt() and 0xFFFF
            val eMachine = buf.getShort(18).toInt() and 0xFFFF
            val eVersion = buf.getInt(20)
            val osAbi = bytes[7].toInt() and 0xFF
            val abiVersion = bytes[8].toInt() and 0xFF

            val entryPoint: Long
            val phOff: Long
            val shOff: Long
            val eFlags: Long
            val ehSize: Int
            val phEntSize: Int
            val phNum: Int
            val shEntSize: Int
            val shNum: Int
            val shStrNdx: Int

            if (is64Bit) {
                entryPoint = buf.getLong(24)
                phOff = buf.getLong(32)
                shOff = buf.getLong(40)
                eFlags = buf.getInt(48).toLong() and 0xFFFFFFFFL
                ehSize = buf.getShort(52).toInt() and 0xFFFF
                phEntSize = buf.getShort(54).toInt() and 0xFFFF
                phNum = buf.getShort(56).toInt() and 0xFFFF
                shEntSize = buf.getShort(58).toInt() and 0xFFFF
                shNum = buf.getShort(60).toInt() and 0xFFFF
                shStrNdx = buf.getShort(62).toInt() and 0xFFFF
            } else {
                entryPoint = buf.getInt(24).toLong() and 0xFFFFFFFFL
                phOff = buf.getInt(28).toLong() and 0xFFFFFFFFL
                shOff = buf.getInt(32).toLong() and 0xFFFFFFFFL
                eFlags = buf.getInt(36).toLong() and 0xFFFFFFFFL
                ehSize = buf.getShort(40).toInt() and 0xFFFF
                phEntSize = buf.getShort(42).toInt() and 0xFFFF
                phNum = buf.getShort(44).toInt() and 0xFFFF
                shEntSize = buf.getShort(46).toInt() and 0xFFFF
                shNum = buf.getShort(48).toInt() and 0xFFFF
                shStrNdx = buf.getShort(50).toInt() and 0xFFFF
            }

            val shstrOffset: Long
            val shstrSize: Long
            if (shStrNdx in 0 until shNum && shEntSize > 0 &&
                shOff >= 0 && shOff + shStrNdx.toLong() * shEntSize + shEntSize <= bytes.size
            ) {
                val p = (shOff + shStrNdx.toLong() * shEntSize).toInt()
                if (is64Bit) {
                    shstrOffset = buf.getLong(p + 24)
                    shstrSize = buf.getLong(p + 32)
                } else {
                    shstrOffset = buf.getInt(p + 16).toLong() and 0xFFFFFFFFL
                    shstrSize = buf.getInt(p + 20).toLong() and 0xFFFFFFFFL
                }
            } else {
                shstrOffset = -1
                shstrSize = 0
            }

            val sections = if (shOff > 0 && shNum in 1..4096 && shEntSize >= (if (is64Bit) 64 else 40)) {
                val list = ArrayList<ElfSectionDetail>(shNum)
                for (i in 0 until shNum) {
                    val posL = shOff + i.toLong() * shEntSize
                    if (posL < 0 || posL + shEntSize > bytes.size) continue
                    val pos = posL.toInt()
                    val nameIdx = buf.getInt(pos)
                    val typeId = buf.getInt(pos + 4)
                    val flags: Long
                    val addr: Long
                    val off: Long
                    val size: Long
                    val link: Int
                    val info: Int
                    val align: Long
                    val entSize: Long
                    if (is64Bit) {
                        flags = buf.getLong(pos + 8)
                        addr = buf.getLong(pos + 16)
                        off = buf.getLong(pos + 24)
                        size = buf.getLong(pos + 32)
                        link = buf.getInt(pos + 40)
                        info = buf.getInt(pos + 44)
                        align = buf.getLong(pos + 48)
                        entSize = buf.getLong(pos + 56)
                    } else {
                        flags = buf.getInt(pos + 8).toLong() and 0xFFFFFFFFL
                        addr = buf.getInt(pos + 12).toLong() and 0xFFFFFFFFL
                        off = buf.getInt(pos + 16).toLong() and 0xFFFFFFFFL
                        size = buf.getInt(pos + 20).toLong() and 0xFFFFFFFFL
                        link = buf.getInt(pos + 24)
                        info = buf.getInt(pos + 28)
                        align = buf.getInt(pos + 32).toLong() and 0xFFFFFFFFL
                        entSize = buf.getInt(pos + 36).toLong() and 0xFFFFFFFFL
                    }
                    val name = if (shstrOffset >= 0) {
                        readNullTerminatedName(bytes, shstrOffset, shstrSize, nameIdx)
                    } else ""
                    list.add(
                        ElfSectionDetail(
                            index = i,
                            name = name.ifEmpty { "section_$i" },
                            typeId = typeId,
                            type = mapSectionType(typeId),
                            flags = flags,
                            flagsText = mapSectionFlags(flags),
                            address = addr,
                            offset = off,
                            size = size,
                            link = link,
                            info = info,
                            addressAlign = align,
                            entrySize = entSize,
                            isExecutable = (flags and 0x4L) != 0L
                        )
                    )
                }
                list
            } else emptyList()

            val segments = if (phOff > 0 && phNum in 1..4096 && phEntSize >= (if (is64Bit) 56 else 32)) {
                val list = ArrayList<ElfSegmentDetail>(phNum)
                for (i in 0 until phNum) {
                    val posL = phOff + i.toLong() * phEntSize
                    if (posL < 0 || posL + phEntSize > bytes.size) continue
                    val pos = posL.toInt()
                    val typeId = buf.getInt(pos)
                    val flags: Long
                    val off: Long
                    val vaddr: Long
                    val paddr: Long
                    val filesz: Long
                    val memsz: Long
                    val align: Long
                    if (is64Bit) {
                        flags = buf.getInt(pos + 4).toLong() and 0xFFFFFFFFL
                        off = buf.getLong(pos + 8)
                        vaddr = buf.getLong(pos + 16)
                        paddr = buf.getLong(pos + 24)
                        filesz = buf.getLong(pos + 32)
                        memsz = buf.getLong(pos + 40)
                        align = buf.getLong(pos + 48)
                    } else {
                        off = buf.getInt(pos + 4).toLong() and 0xFFFFFFFFL
                        vaddr = buf.getInt(pos + 8).toLong() and 0xFFFFFFFFL
                        paddr = buf.getInt(pos + 12).toLong() and 0xFFFFFFFFL
                        filesz = buf.getInt(pos + 16).toLong() and 0xFFFFFFFFL
                        memsz = buf.getInt(pos + 20).toLong() and 0xFFFFFFFFL
                        flags = buf.getInt(pos + 24).toLong() and 0xFFFFFFFFL
                        align = buf.getInt(pos + 28).toLong() and 0xFFFFFFFFL
                    }
                    list.add(
                        ElfSegmentDetail(
                            index = i,
                            typeId = typeId,
                            type = mapSegmentType(typeId),
                            flags = flags,
                            flagsText = mapSegmentFlags(flags),
                            offset = off,
                            virtualAddress = vaddr,
                            physicalAddress = paddr,
                            fileSize = filesz,
                            memorySize = memsz,
                            alignment = align
                        )
                    )
                }
                list
            } else emptyList()

            val symbols = ArrayList<ElfSymbolDetail>()
            val dependencies = LinkedHashSet<String>()
            for (sec in sections) {
                if (sec.typeId == 6 && sec.offset in 0..bytes.size.toLong() && sec.size > 0) {
                    val dynStrSec = sections.getOrNull(sec.link)
                    val entrySize = if (sec.entrySize > 0) sec.entrySize.toInt() else if (is64Bit) 16 else 8
                    var pos = sec.offset
                    val end = minOf(bytes.size.toLong(), sec.offset + sec.size)
                    while (pos + entrySize <= end) {
                        try {
                            val p = pos.toInt()
                            val tag = if (is64Bit) buf.getLong(p) else (buf.getInt(p).toLong() and 0xFFFFFFFFL)
                            val value = if (is64Bit) buf.getLong(p + 8) else (buf.getInt(p + 4).toLong() and 0xFFFFFFFFL)
                            if (tag == 0L) break
                            if (tag == 1L && dynStrSec != null) {
                                val name = readNullTerminatedName(bytes, dynStrSec.offset, dynStrSec.size, value.toInt())
                                if (name.isNotBlank()) dependencies.add(name)
                            }
                        } catch (_: Exception) {
                        }
                        pos += entrySize
                    }
                }
                val isDyn = sec.typeId == 11
                val isSym = sec.typeId == 2
                if ((isDyn || isSym) && sec.offset in 0..bytes.size.toLong() && sec.size > 0) {
                    val strSec = sections.getOrNull(sec.link)
                    val entrySize = if (sec.entrySize > 0) sec.entrySize.toInt() else if (is64Bit) 24 else 16
                    if (entrySize < (if (is64Bit) 24 else 16)) continue
                    val count = minOf(sec.size / entrySize, 500000L).toInt()
                    for (i in 0 until count) {
                        val posL = sec.offset + i.toLong() * entrySize
                        if (posL + entrySize > bytes.size) break
                        val p = posL.toInt()
                        try {
                            val nameIdx: Int
                            val value: Long
                            val size: Long
                            val info: Int
                            val other: Int
                            val shndx: Int
                            if (is64Bit) {
                                nameIdx = buf.getInt(p)
                                info = bytes[p + 4].toInt() and 0xFF
                                other = bytes[p + 5].toInt() and 0xFF
                                shndx = buf.getShort(p + 6).toInt() and 0xFFFF
                                value = buf.getLong(p + 8)
                                size = buf.getLong(p + 16)
                            } else {
                                nameIdx = buf.getInt(p)
                                value = buf.getInt(p + 4).toLong() and 0xFFFFFFFFL
                                size = buf.getInt(p + 8).toLong() and 0xFFFFFFFFL
                                info = bytes[p + 12].toInt() and 0xFF
                                other = bytes[p + 13].toInt() and 0xFF
                                shndx = buf.getShort(p + 14).toInt() and 0xFFFF
                            }
                            if (i == 0) continue
                            val name = if (strSec != null) {
                                readNullTerminatedName(bytes, strSec.offset, strSec.size, nameIdx)
                            } else ""
                            if (name.isBlank()) continue
                            val bind = info ushr 4
                            val type = info and 0xF
                            val visibility = other and 0x3
                            val kind = when {
                                shndx == 0 -> ElfSymbolKind.IMPORTED
                                bind == 1 || bind == 2 -> ElfSymbolKind.EXPORTED
                                else -> ElfSymbolKind.LOCAL
                            }
                            val sym = ElfSymbolDetail(
                                name = name,
                                address = value,
                                size = size,
                                binding = mapSymbolBinding(bind),
                                type = mapSymbolType(type),
                                visibility = mapSymbolVisibility(visibility),
                                sectionIndex = shndx,
                                sectionName = sections.getOrNull(shndx)?.name ?: if (shndx == 0) "UND" else "ABS",
                                kind = kind,
                                table = if (isDyn) ".dynsym" else ".symtab",
                                isFunction = type == 2 || type == 10
                            )
                            symbols.add(sym)
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            val uniqueSymbols = LinkedHashMap<String, ElfSymbolDetail>()
            for (sym in symbols) {
                val key = "${sym.table}|${sym.name}|${sym.address}|${sym.kind}|${sym.sectionIndex}"
                uniqueSymbols[key] = sym
            }
            val allSymbols = uniqueSymbols.values.toList()
            val dynamicSymbols = allSymbols.filter { it.table == ".dynsym" }
            val imports = allSymbols.filter { it.kind == ElfSymbolKind.IMPORTED }
            val exports = allSymbols.filter { it.kind == ElfSymbolKind.EXPORTED }

            val strings = extractDetailedStrings(bytes, sections, maxStrings)

            val headerDetail = ElfHeaderDetail(
                elfClass = if (is64Bit) "ELF64" else "ELF32",
                endianness = if (isLittleEndian) "Little Endian" else "Big Endian",
                osAbi = mapOsAbi(osAbi),
                abiVersion = abiVersion,
                type = mapElfType(eType),
                machine = mapMachineArchitecture(eMachine),
                version = eVersion,
                entryPoint = entryPoint,
                programHeaderOffset = phOff,
                sectionHeaderOffset = shOff,
                flags = eFlags,
                headerSize = ehSize,
                programHeaderEntrySize = phEntSize,
                programHeaderCount = phNum,
                sectionHeaderEntrySize = shEntSize,
                sectionHeaderCount = shNum,
                sectionNameIndex = shStrNdx
            )

            ElfDetailedInfo(
                fileName = soFile.name,
                filePath = soFile.absolutePath,
                fileSize = soFile.length(),
                isValid = true,
                error = null,
                header = headerDetail,
                sections = sections,
                segments = segments,
                symbols = allSymbols,
                imports = imports,
                exports = exports,
                dependencies = dependencies.toList(),
                dynamicSymbols = dynamicSymbols,
                strings = strings,
                jniMethods = strings.map { it.value }.filter { it.startsWith("Java_") && it.length > 8 }.distinct(),
                detectedEngineOrSdk = detectNativeLibraryEngine(soFile.name, strings)
            )
        } catch (e: OutOfMemoryError) {
            invalidDetailed(soFile, "फाइल बहुत बड़ी है (memory limit)")
        } catch (e: Exception) {
            invalidDetailed(soFile, e.message ?: "ELF पार्सिंग त्रुटि")
        }
    }

    private fun extractDetailedStrings(
        bytes: ByteArray,
        sections: List<ElfSectionDetail>,
        maxStrings: Int
    ): List<ElfStringItem> {
        val result = ArrayList<ElfStringItem>(minOf(maxStrings, 4096))
        val names = setOf(".rodata", ".dynstr", ".strtab", ".data", ".comment", ".ARM.exidx")
        val targets = sections.filter {
            it.name in names && it.offset > 0 && it.size > 0 &&
                it.offset + it.size <= bytes.size
        }.sortedBy { it.offset }
        if (targets.isNotEmpty()) {
            for (sec in targets) {
                if (result.size >= maxStrings) break
                scanRangeForStrings(
                    bytes,
                    sec.offset.toInt(),
                    (sec.offset + sec.size).toInt(),
                    sec.name,
                    maxStrings,
                    result
                )
            }
        } else {
            scanRangeForStrings(bytes, 0, minOf(bytes.size, 8 * 1024 * 1024), "raw", maxStrings, result)
        }
        return result
    }

    private fun invalidDetailed(file: File, reason: String): ElfDetailedInfo = ElfDetailedInfo(
        fileName = file.name,
        filePath = file.absolutePath,
        fileSize = if (file.exists()) file.length() else 0L,
        isValid = false,
        error = reason,
        header = null,
        sections = emptyList(),
        segments = emptyList(),
        symbols = emptyList(),
        imports = emptyList(),
        exports = emptyList(),
        dependencies = emptyList(),
        dynamicSymbols = emptyList(),
        strings = emptyList(),
        jniMethods = emptyList(),
        detectedEngineOrSdk = null
    )

    private fun mapSectionType(type: Int): String = when (type) {
        0 -> "SHT_NULL"
        1 -> "SHT_PROGBITS"
        2 -> "SHT_SYMTAB"
        3 -> "SHT_STRTAB"
        4 -> "SHT_RELA"
        5 -> "SHT_HASH"
        6 -> "SHT_DYNAMIC"
        7 -> "SHT_NOTE"
        8 -> "SHT_NOBITS"
        9 -> "SHT_REL"
        10 -> "SHT_SHLIB"
        11 -> "SHT_DYNSYM"
        14 -> "SHT_INIT_ARRAY"
        15 -> "SHT_FINI_ARRAY"
        16 -> "SHT_PREINIT_ARRAY"
        17 -> "SHT_GROUP"
        18 -> "SHT_SYMTAB_SHNDX"
        else -> "SHT_0x${type.toString(16)}"
    }

    private fun mapSectionFlags(flags: Long): String {
        val list = mutableListOf<String>()
        if (flags and 0x1L != 0L) list.add("WRITE")
        if (flags and 0x2L != 0L) list.add("ALLOC")
        if (flags and 0x4L != 0L) list.add("EXEC")
        if (flags and 0x10L != 0L) list.add("MERGE")
        if (flags and 0x20L != 0L) list.add("STRINGS")
        if (flags and 0x40L != 0L) list.add("INFO_LINK")
        return if (list.isEmpty()) "-" else list.joinToString("|")
    }

    private fun mapSegmentType(type: Int): String = when (type) {
        0 -> "PT_NULL"
        1 -> "PT_LOAD"
        2 -> "PT_DYNAMIC"
        3 -> "PT_INTERP"
        4 -> "PT_NOTE"
        5 -> "PT_SHLIB"
        6 -> "PT_PHDR"
        7 -> "PT_TLS"
        0x6474E550 -> "PT_GNU_EH_FRAME"
        0x6474E551 -> "PT_GNU_STACK"
        0x6474E552 -> "PT_GNU_RELRO"
        else -> "PT_0x${type.toString(16)}"
    }

    private fun mapSegmentFlags(flags: Long): String {
        val list = mutableListOf<String>()
        if (flags and 0x1L != 0L) list.add("X")
        if (flags and 0x2L != 0L) list.add("W")
        if (flags and 0x4L != 0L) list.add("R")
        return if (list.isEmpty()) "-" else list.joinToString("")
    }

    private fun mapOsAbi(abi: Int): String = when (abi) {
        0 -> "UNIX System V"
        3 -> "GNU/Linux"
        9 -> "FreeBSD"
        12 -> "OpenBSD"
        97 -> "ARM"
        0xB6 -> "Android"
        else -> "ABI $abi"
    }

    private fun mapSymbolBinding(binding: Int): String = when (binding) {
        0 -> "LOCAL"
        1 -> "GLOBAL"
        2 -> "WEAK"
        else -> "BIND_$binding"
    }

    private fun mapSymbolType(type: Int): String = when (type) {
        0 -> "NOTYPE"
        1 -> "OBJECT"
        2 -> "FUNC"
        3 -> "SECTION"
        4 -> "FILE"
        5 -> "COMMON"
        6 -> "TLS"
        10 -> "IFUNC"
        else -> "TYPE_$type"
    }

    private fun mapSymbolVisibility(visibility: Int): String = when (visibility) {
        0 -> "DEFAULT"
        1 -> "INTERNAL"
        2 -> "HIDDEN"
        3 -> "PROTECTED"
        else -> "VIS_$visibility"
    }

}

typealias ElfHeaderDetail = ElfEditor.ElfHeaderDetail
typealias ElfSectionDetail = ElfEditor.ElfSectionDetail
typealias ElfSegmentDetail = ElfEditor.ElfSegmentDetail
typealias ElfSymbolKind = ElfEditor.ElfSymbolKind
typealias ElfSymbolDetail = ElfEditor.ElfSymbolDetail
typealias ElfDetailedInfo = ElfEditor.ElfDetailedInfo
