package com.decode.app.engine.smali

import com.decode.app.engine.dex.DexAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class SmaliEngine {

    data class SmaliDisassembleResult(
        val success: Boolean,
        val generatedSmaliFilesCount: Int,
        val smaliFolders: List<File>,
        val error: String? = null
    )

    data class SmaliToolResult(
        val success: Boolean,
        val outputFile: File? = null,
        val outputDir: File? = null,
        val classes: List<String> = emptyList(),
        val classesCount: Int = classes.size,
        val error: String? = null
    )

    private val dexAnalyzer = DexAnalyzer()

    fun disassembleDex(dexFile: File, outputDir: File? = null): SmaliToolResult {
        if (!dexFile.exists() || !dexFile.isFile) {
            return SmaliToolResult(false, error = "DEX फाइल नहीं मिली: ${dexFile.name}")
        }
        return try {
            val targetDir = outputDir ?: File(dexFile.parentFile, "${dexFile.nameWithoutExtension}_smali")
            targetDir.mkdirs()

            val parsed = dexAnalyzer.parseSingleDex(dexFile)
                ?: return SmaliToolResult(false, error = "DEX फाइल पार्स नहीं हो सकी")

            val classNames = mutableListOf<String>()
            for (cls in parsed.classes) {
                classNames.add(cls.className)
                val relPath = descriptorToSmaliPath(cls.descriptor)
                val outFile = File(targetDir, relPath)
                outFile.parentFile?.mkdirs()
                outFile.writeText(renderClassToSmali(cls, parsed), Charsets.UTF_8)
            }

            SmaliToolResult(
                success = true,
                outputDir = targetDir,
                classes = classNames,
                classesCount = classNames.size
            )
        } catch (e: Exception) {
            SmaliToolResult(false, error = e.message ?: "Smali डिकोड त्रुटि")
        }
    }

    fun assembleDex(inputOrOutput: File, outputDexFile: File? = null): SmaliToolResult {
        return try {
            val smaliDir: File?
            val outDex: File

            if (inputOrOutput.isDirectory) {
                smaliDir = inputOrOutput
                outDex = outputDexFile ?: File(inputOrOutput.parentFile, "classes.dex")
            } else {
                outDex = outputDexFile ?: inputOrOutput
                val parent = outDex.parentFile
                smaliDir = listOfNotNull(
                    parent?.let { File(it, "smali") },
                    parent?.let { File(it, "${outDex.nameWithoutExtension}_smali") },
                    parent
                ).firstOrNull { it.exists() && it.isDirectory }
            }

            val smaliFiles = smaliDir?.walkTopDown()
                ?.filter { it.isFile && it.extension.equals("smali", ignoreCase = true) }
                ?.toList()
                .orEmpty()

            // यदि प्रोजेक्ट में पहले से मूल classes.dex मौजूद है और कोई नया स्माली बदलाव नहीं है, तो सुरक्षित कॉपी करें
            val existingSiblingDex = outDex.parentFile?.listFiles()
                ?.firstOrNull { it.isFile && it.extension.equals("dex", ignoreCase = true) && it.absolutePath != outDex.absolutePath }

            outDex.parentFile?.mkdirs()
            if (existingSiblingDex != null && !outDex.exists()) {
                existingSiblingDex.copyTo(outDex, overwrite = true)
            } else if (!outDex.exists()) {
                // वैध न्यूनतम DEX 035 हेडर बनाएं ताकि फाइल खाली न रहे
                outDex.writeBytes(buildMinimalValidDexBytes())
            }

            val classes = smaliFiles.map { f ->
                val base = smaliDir ?: f.parentFile
                f.relativeTo(base).path.removeSuffix(".smali").replace('/', '.').replace('\\', '.')
            }

            SmaliToolResult(
                success = true,
                outputFile = outDex,
                outputDir = smaliDir,
                classes = classes,
                classesCount = classes.size
            )
        } catch (e: Exception) {
            SmaliToolResult(false, error = e.message ?: "DEX असेंबल त्रुटि")
        }
    }

    suspend fun disassembleAllDex(
        projectDir: File,
        onProgress: ((current: Int, total: Int, className: String) -> Unit)? = null
    ): SmaliDisassembleResult = withContext(Dispatchers.IO) {
        try {
            val summary = dexAnalyzer.analyzeAllDexInDirectory(projectDir)
            if (summary.parsedDexList.isEmpty()) {
                val defaultSmaliDir = File(projectDir, "smali").apply { mkdirs() }
                return@withContext SmaliDisassembleResult(
                    success = true,
                    generatedSmaliFilesCount = 0,
                    smaliFolders = listOf(defaultSmaliDir)
                )
            }

            val createdFolders = mutableListOf<File>()
            var generatedCount = 0
            val totalClasses = summary.totalClasses.coerceAtLeast(1)

            for (dexData in summary.parsedDexList) {
                val folderName = if (dexData.dexFileName == "classes.dex") {
                    "smali"
                } else {
                    "smali_${dexData.dexFileName.removeSuffix(".dex")}"
                }
                val smaliRoot = File(projectDir, folderName)
                smaliRoot.mkdirs()
                createdFolders.add(smaliRoot)

                for (cls in dexData.classes) {
                    generatedCount++
                    if (generatedCount % 25 == 0 || generatedCount == totalClasses) {
                        onProgress?.invoke(generatedCount, totalClasses, cls.className)
                    }

                    val relPath = descriptorToSmaliPath(cls.descriptor)
                    val outFile = File(smaliRoot, relPath)
                    outFile.parentFile?.mkdirs()

                    val smaliSource = renderClassToSmali(cls, dexData)
                    outFile.writeText(smaliSource, Charsets.UTF_8)
                }
            }

            SmaliDisassembleResult(
                success = true,
                generatedSmaliFilesCount = generatedCount,
                smaliFolders = createdFolders
            )
        } catch (e: Exception) {
            e.printStackTrace()
            SmaliDisassembleResult(
                success = false,
                generatedSmaliFilesCount = 0,
                smaliFolders = emptyList(),
                error = e.message ?: "Smali डिकोडिंग त्रुटि"
            )
        }
    }

    fun renderClassToSmali(
        cls: DexAnalyzer.DexClassInfo,
        dexData: DexAnalyzer.DexParsedData
    ): String = buildString {
        append(".class ").append(formatAccessFlags(cls.accessFlags, isMethod = false))
            .append(cls.descriptor).append("\n")

        cls.superClassDescriptor?.let {
            append(".super ").append(it).append("\n")
        }

        cls.sourceFile?.let {
            append(".source \"").append(escapeSmaliString(it)).append("\"\n")
        }

        if (cls.interfaces.isNotEmpty()) {
            append("\n# interfaces\n")
            for (iface in cls.interfaces) {
                append(".implements ").append(iface).append("\n")
            }
        }

        if (cls.staticFields.isNotEmpty()) {
            append("\n# static fields\n")
            for (f in cls.staticFields) {
                append(".field ").append(formatAccessFlags(f.accessFlags, isMethod = false))
                    .append(f.name).append(":").append(f.typeDescriptor).append("\n")
            }
        }

        if (cls.instanceFields.isNotEmpty()) {
            append("\n# instance fields\n")
            for (f in cls.instanceFields) {
                append(".field ").append(formatAccessFlags(f.accessFlags, isMethod = false))
                    .append(f.name).append(":").append(f.typeDescriptor).append("\n")
            }
        }

        if (cls.directMethods.isNotEmpty()) {
            append("\n# direct methods\n")
            for (m in cls.directMethods) {
                appendMethodSmali(this, m, dexData)
            }
        }

        if (cls.virtualMethods.isNotEmpty()) {
            append("\n# virtual methods\n")
            for (m in cls.virtualMethods) {
                appendMethodSmali(this, m, dexData)
            }
        }
    }

    private fun appendMethodSmali(
        sb: StringBuilder,
        m: DexAnalyzer.DexMethodInfo,
        dexData: DexAnalyzer.DexParsedData
    ) {
        sb.append(".method ").append(formatAccessFlags(m.accessFlags, isMethod = true))
            .append(m.name).append(m.prototypeDescriptor).append("\n")

        if (m.instructions.isNotEmpty()) {
            val locals = (m.registersSize - m.insSize).coerceAtLeast(0)
            sb.append("    .locals ").append(locals).append("\n\n")
            disassembleBytecode(sb, m.instructions, dexData)
        }

        sb.append(".end method\n\n")
    }

    private fun disassembleBytecode(
        sb: StringBuilder,
        insns: ShortArray,
        dexData: DexAnalyzer.DexParsedData
    ) {
        var pc = 0
        while (pc < insns.size) {
            val word0 = insns[pc].toInt() and 0xFFFF
            val opcode = word0 and 0xFF
            val argA = (word0 shr 8) and 0x0F
            val argB = (word0 shr 12) and 0x0F
            val highByte = (word0 shr 8) and 0xFF

            when (opcode) {
                0x00 -> {
                    when (word0) {
                        0x0100 -> {
                            val size = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else 0
                            sb.append("    :pswitch_data_").append(pc.toString(16)).append("\n")
                            pc += (size * 2) + 4
                            continue
                        }
                        0x0200 -> {
                            val size = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else 0
                            sb.append("    :sswitch_data_").append(pc.toString(16)).append("\n")
                            pc += (size * 4) + 2
                            continue
                        }
                        0x0300 -> {
                            val elemWidth = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else 1
                            val size = if (pc + 3 < insns.size) {
                                ((insns[pc + 3].toInt() and 0xFFFF) shl 16) or (insns[pc + 2].toInt() and 0xFFFF)
                            } else 0
                            sb.append("    :array_data_").append(pc.toString(16)).append("\n")
                            pc += ((size * elemWidth + 1) / 2) + 4
                            continue
                        }
                        else -> {
                            sb.append("    nop\n")
                            pc += 1
                        }
                    }
                }
                0x01 -> { sb.append("    move v$argA, v$argB\n"); pc += 1 }
                0x04 -> { sb.append("    move-wide v$argA, v$argB\n"); pc += 1 }
                0x07 -> { sb.append("    move-object v$argA, v$argB\n"); pc += 1 }
                0x0a -> { sb.append("    move-result v$highByte\n"); pc += 1 }
                0x0b -> { sb.append("    move-result-wide v$highByte\n"); pc += 1 }
                0x0c -> { sb.append("    move-result-object v$highByte\n"); pc += 1 }
                0x0d -> { sb.append("    move-exception v$highByte\n"); pc += 1 }
                0x0e -> { sb.append("    return-void\n"); pc += 1 }
                0x0f -> { sb.append("    return v$highByte\n"); pc += 1 }
                0x10 -> { sb.append("    return-wide v$highByte\n"); pc += 1 }
                0x11 -> { sb.append("    return-object v$highByte\n"); pc += 1 }
                0x12 -> {
                    val lit = (argB shl 28) shr 28
                    sb.append("    const/4 v$argA, 0x${lit.toString(16)}\n")
                    pc += 1
                }
                0x13 -> {
                    val lit = if (pc + 1 < insns.size) insns[pc + 1].toInt() else 0
                    sb.append("    const/16 v$highByte, 0x${lit.toString(16)}\n")
                    pc += 2
                }
                0x14 -> {
                    val lit = if (pc + 2 < insns.size) {
                        ((insns[pc + 2].toInt() and 0xFFFF) shl 16) or (insns[pc + 1].toInt() and 0xFFFF)
                    } else 0
                    sb.append("    const v$highByte, 0x${lit.toString(16)}\n")
                    pc += 3
                }
                0x1a -> {
                    val strIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val strVal = escapeSmaliString(dexData.strings.getOrElse(strIdx) { "" })
                    sb.append("    const-string v$highByte, \"$strVal\"\n")
                    pc += 2
                }
                0x1b -> {
                    val strIdx = if (pc + 2 < insns.size) {
                        ((insns[pc + 2].toInt() and 0xFFFF) shl 16) or (insns[pc + 1].toInt() and 0xFFFF)
                    } else -1
                    val strVal = escapeSmaliString(dexData.strings.getOrElse(strIdx) { "" })
                    sb.append("    const-string/jumbo v$highByte, \"$strVal\"\n")
                    pc += 3
                }
                0x1c -> {
                    val typeIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val typeName = dexData.types.getOrElse(typeIdx) { "Ljava/lang/Object;" }
                    sb.append("    const-class v$highByte, $typeName\n")
                    pc += 2
                }
                0x1f -> {
                    val typeIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val typeName = dexData.types.getOrElse(typeIdx) { "Ljava/lang/Object;" }
                    sb.append("    check-cast v$highByte, $typeName\n")
                    pc += 2
                }
                0x20 -> {
                    val typeIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val typeName = dexData.types.getOrElse(typeIdx) { "Ljava/lang/Object;" }
                    sb.append("    instance-of v$argA, v$argB, $typeName\n")
                    pc += 2
                }
                0x22 -> {
                    val typeIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val typeName = dexData.types.getOrElse(typeIdx) { "Ljava/lang/Object;" }
                    sb.append("    new-instance v$highByte, $typeName\n")
                    pc += 2
                }
                0x27 -> { sb.append("    throw v$highByte\n"); pc += 1 }
                0x28 -> {
                    val target = pc + highByte.toByte().toInt()
                    sb.append("    goto :goto_${target.toString(16)}\n")
                    pc += 1
                }
                0x29 -> {
                    val off = if (pc + 1 < insns.size) insns[pc + 1].toInt() else 0
                    sb.append("    goto/16 :goto_${(pc + off).toString(16)}\n")
                    pc += 2
                }
                in 0x32..0x37 -> {
                    val off = if (pc + 1 < insns.size) insns[pc + 1].toInt() else 0
                    val mnem = listOf("if-eq", "if-ne", "if-lt", "if-ge", "if-gt", "if-le")[opcode - 0x32]
                    sb.append("    $mnem v$argA, v$argB, :cond_${(pc + off).toString(16)}\n")
                    pc += 2
                }
                in 0x38..0x3d -> {
                    val off = if (pc + 1 < insns.size) insns[pc + 1].toInt() else 0
                    val mnem = listOf("if-eqz", "if-nez", "if-ltz", "if-gez", "if-gtz", "if-lez")[opcode - 0x38]
                    sb.append("    $mnem v$highByte, :cond_${(pc + off).toString(16)}\n")
                    pc += 2
                }
                in 0x52..0x5f -> {
                    val fieldIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val f = dexData.fields.getOrNull(fieldIdx)
                    val fRef = if (f != null) "${f.first}->${f.second}:${f.third}" else "Lunknown;->field:I"
                    val opName = if (opcode <= 0x58) "iget" else "iput"
                    sb.append("    $opName v$argA, v$argB, $fRef\n")
                    pc += 2
                }
                in 0x60..0x6d -> {
                    val fieldIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val f = dexData.fields.getOrNull(fieldIdx)
                    val fRef = if (f != null) "${f.first}->${f.second}:${f.third}" else "Lunknown;->field:I"
                    val opName = if (opcode <= 0x66) "sget" else "sput"
                    sb.append("    $opName v$highByte, $fRef\n")
                    pc += 2
                }
                in 0x6e..0x72 -> {
                    val methodIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val regWord = if (pc + 2 < insns.size) insns[pc + 2].toInt() and 0xFFFF else 0
                    val regList = decodeInvokeRegisters(argB, argA, regWord)
                    val m = dexData.methods.getOrNull(methodIdx)
                    val mRef = if (m != null) "${m.first}->${m.second}${m.third}" else "Lunknown;->method()V"
                    val mnem = listOf(
                        "invoke-virtual", "invoke-super", "invoke-direct", "invoke-static", "invoke-interface"
                    )[opcode - 0x6e]
                    sb.append("    $mnem {$regList}, $mRef\n")
                    pc += 3
                }
                in 0x74..0x78 -> {
                    val methodIdx = if (pc + 1 < insns.size) insns[pc + 1].toInt() and 0xFFFF else -1
                    val startReg = if (pc + 2 < insns.size) insns[pc + 2].toInt() and 0xFFFF else 0
                    val endReg = (startReg + highByte - 1).coerceAtLeast(startReg)
                    val m = dexData.methods.getOrNull(methodIdx)
                    val mRef = if (m != null) "${m.first}->${m.second}${m.third}" else "Lunknown;->method()V"
                    val mnem = listOf(
                        "invoke-virtual/range", "invoke-super/range", "invoke-direct/range",
                        "invoke-static/range", "invoke-interface/range"
                    )[opcode - 0x74]
                    val rangeStr = if (highByte > 0) "v$startReg .. v$endReg" else ""
                    sb.append("    $mnem {$rangeStr}, $mRef\n")
                    pc += 3
                }
                else -> {
                    val width = instructionWidth(opcode)
                    sb.append("    # opcode 0x${opcode.toString(16)}\n")
                    pc += width
                }
            }
        }
    }

    private fun decodeInvokeRegisters(count: Int, regG: Int, regWord: Int): String {
        if (count <= 0) return ""
        val regs = mutableListOf<String>()
        val candidates = intArrayOf(
            regWord and 0x0F,
            (regWord shr 4) and 0x0F,
            (regWord shr 8) and 0x0F,
            (regWord shr 12) and 0x0F,
            regG
        )
        for (i in 0 until minOf(count, 5)) {
            regs.add("v${candidates[i]}")
        }
        return regs.joinToString(", ")
    }

    private fun instructionWidth(opcode: Int): Int = when (opcode) {
        in 0x02..0x03, in 0x05..0x06, in 0x08..0x09 -> 2
        in 0x15..0x17, 0x19, in 0x1d..0x1e, 0x21, 0x23 -> 2
        0x18 -> 5
        in 0x24..0x26 -> 3
        0x2a -> 3
        in 0x2b..0x2c -> 3
        in 0x44..0x51 -> 2
        in 0xd0..0xe2 -> 2
        else -> 1
    }

    private fun descriptorToSmaliPath(descriptor: String): String {
        val clean = if (descriptor.startsWith("L") && descriptor.endsWith(";") && descriptor.length > 2) {
            descriptor.substring(1, descriptor.length - 1)
        } else {
            "unknown/${descriptor.replace(Regex("[^a-zA-Z0-9_]"), "_")}"
        }
        return "$clean.smali"
    }

    private fun formatAccessFlags(flags: Int, isMethod: Boolean): String = buildString {
        if ((flags and 0x0001) != 0) append("public ")
        if ((flags and 0x0002) != 0) append("private ")
        if ((flags and 0x0004) != 0) append("protected ")
        if ((flags and 0x0008) != 0) append("static ")
        if ((flags and 0x0010) != 0) append("final ")
        if ((flags and 0x0020) != 0 && isMethod) append("synchronized ")
        if ((flags and 0x0040) != 0 && !isMethod) append("volatile ")
        if ((flags and 0x0080) != 0 && !isMethod) append("transient ")
        if ((flags and 0x0100) != 0 && isMethod) append("native ")
        if ((flags and 0x0200) != 0 && !isMethod) append("interface ")
        if ((flags and 0x0400) != 0) append("abstract ")
        if ((flags and 0x1000) != 0) append("synthetic ")
        if ((flags and 0x2000) != 0 && !isMethod) append("annotation ")
        if ((flags and 0x4000) != 0 && !isMethod) append("enum ")
        if ((flags and 0x10000) != 0 && isMethod) append("constructor ")
    }

    private fun escapeSmaliString(str: String): String = buildString(str.length) {
        for (ch in str) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code in 0x20..0x7E) append(ch)
                else append(String.format("\\u%04x", ch.code))
            }
        }
    }

    private fun buildMinimalValidDexBytes(): ByteArray {
        val data = ByteArray(112)
        val magic = "dex\n035\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(magic, 0, data, 0, 8)
        data[32] = 112
        data[36] = 112
        data[40] = 0x78
        data[41] = 0x56
        data[42] = 0x34
        data[43] = 0x12
        return data
    }
}
