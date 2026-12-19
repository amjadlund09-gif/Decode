package com.decode.app.engine.dex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class DexAnalyzer {

    data class DexFieldInfo(
        val accessFlags: Int,
        val name: String,
        val typeDescriptor: String
    )

    data class DexMethodInfo(
        val accessFlags: Int,
        val name: String,
        val prototypeDescriptor: String,
        val registersSize: Int,
        val insSize: Int,
        val outsSize: Int,
        val instructions: ShortArray
    )

    data class DexClassInfo(
        val dexFileName: String,
        val descriptor: String,
        val className: String,
        val packageName: String,
        val simpleName: String,
        val accessFlags: Int,
        val superClassDescriptor: String?,
        val interfaces: List<String>,
        val sourceFile: String?,
        val staticFields: List<DexFieldInfo>,
        val instanceFields: List<DexFieldInfo>,
        val directMethods: List<DexMethodInfo>,
        val virtualMethods: List<DexMethodInfo>
    )

    data class DexParsedData(
        val dexFileName: String,
        val strings: List<String>,
        val types: List<String>,
        val fields: List<Triple<String, String, String>>,
        val methods: List<Triple<String, String, String>>,
        val classes: List<DexClassInfo>
    )

    data class MultiDexSummary(
        val dexFilesCount: Int,
        val totalClasses: Int,
        val totalMethods: Int,
        val totalFields: Int,
        val detectedFrameworks: List<String>,
        val parsedDexList: List<DexParsedData>
    )

    data class DexInfo(
        val fileName: String,
        val version: String,
        val classCount: Int,
        val methodCount: Int,
        val fieldCount: Int,
        val stringCount: Int,
        val classes: List<String>,
        val packages: List<String>,
        val frameworks: List<String>
    )

    data class DecompileJavaResult(
        val success: Boolean,
        val outputDir: File? = null,
        val filesCount: Int = 0,
        val classesCount: Int = 0,
        val error: String? = null
    )

    fun analyzeDex(dexFile: File): DexInfo {
        val parsed = parseSingleDex(dexFile)
            ?: return DexInfo(dexFile.name, "035", 0, 0, 0, 0, emptyList(), emptyList(), emptyList())

        val version = try {
            val bytes = dexFile.readBytes()
            if (bytes.size >= 7) String(bytes, 4, 3, StandardCharsets.US_ASCII) else "035"
        } catch (_: Exception) { "035" }

        val frameworks = linkedSetOf<String>()
        parsed.classes.forEach { detectFrameworkFromPackage(it.packageName, frameworks) }

        return DexInfo(
            fileName = dexFile.name,
            version = version,
            classCount = parsed.classes.size,
            methodCount = parsed.methods.size,
            fieldCount = parsed.fields.size,
            stringCount = parsed.strings.size,
            classes = parsed.classes.map { it.className },
            packages = parsed.classes.map { it.packageName }.filter { it.isNotEmpty() }.distinct().sorted(),
            frameworks = frameworks.toList()
        )
    }

    fun decompileToJava(dexFile: File, outputDir: File): DecompileJavaResult {
        if (!dexFile.exists() || !dexFile.isFile) {
            return DecompileJavaResult(false, error = "DEX फाइल नहीं मिली")
        }
        return try {
            outputDir.mkdirs()
            val parsed = parseSingleDex(dexFile)
                ?: return DecompileJavaResult(false, error = "DEX पार्स नहीं हो सकी")

            var count = 0
            for (cls in parsed.classes) {
                val relPath = cls.className.replace('.', '/') + ".java"
                val javaFile = File(outputDir, relPath)
                javaFile.parentFile?.mkdirs()
                javaFile.writeText(renderJavaSource(cls), Charsets.UTF_8)
                count++
            }

            DecompileJavaResult(
                success = true,
                outputDir = outputDir,
                filesCount = count,
                classesCount = count
            )
        } catch (e: Exception) {
            DecompileJavaResult(false, error = e.message ?: "Java डीकंपाइल त्रुटि")
        }
    }

    private fun renderJavaSource(cls: DexClassInfo): String = buildString {
        if (cls.packageName.isNotEmpty()) {
            append("package ").append(cls.packageName).append(";\n\n")
        }
        val safeSimpleName = cls.simpleName.replace('$', '_')
        val superJava = cls.superClassDescriptor?.let { descriptorToJavaName(it) }
        append("public class ").append(safeSimpleName)
        if (!superJava.isNullOrEmpty() && superJava != "java.lang.Object") {
            append(" extends ").append(superJava)
        }
        append(" {\n\n")

        for (f in cls.staticFields + cls.instanceFields) {
            append("    private ").append(descriptorToSimpleJavaType(f.typeDescriptor))
                .append(" ").append(f.name).append(";\n")
        }
        if (cls.staticFields.isNotEmpty() || cls.instanceFields.isNotEmpty()) append("\n")

        for (m in cls.directMethods + cls.virtualMethods) {
            if (m.name == "<clinit>") continue
            val mName = if (m.name == "<init>") safeSimpleName else m.name
            val retType = if (m.name == "<init>") "" else "${descriptorToSimpleJavaType(m.prototypeDescriptor.substringAfter(')'))} "
            append("    public ").append(retType).append(mName).append("() {\n")
            append("        // Bytecode instructions: ").append(m.instructions.size).append(" units\n")
            append("    }\n\n")
        }
        append("}\n")
    }

    private fun descriptorToSimpleJavaType(desc: String): String = when {
        desc == "V" -> "void"
        desc == "Z" -> "boolean"
        desc == "B" -> "byte"
        desc == "S" -> "short"
        desc == "C" -> "char"
        desc == "I" -> "int"
        desc == "J" -> "long"
        desc == "F" -> "float"
        desc == "D" -> "double"
        desc.startsWith("[") -> "${descriptorToSimpleJavaType(desc.substring(1))}[]"
        desc.startsWith("L") && desc.endsWith(";") -> descriptorToJavaName(desc)
        else -> "Object"
    }

    suspend fun analyzeAllDexInDirectory(projectDir: File): MultiDexSummary = withContext(Dispatchers.IO) {
        val dexFiles = projectDir.listFiles()
            ?.filter { it.isFile && it.name.matches(Regex("^classes\\d*\\.dex$")) }
            ?.sortedWith(compareBy {
                val idx = it.name.removePrefix("classes").removeSuffix(".dex")
                if (idx.isEmpty()) 1 else idx.toIntOrNull() ?: 999
            })
            .orEmpty()

        val parsedList = mutableListOf<DexParsedData>()
        var totalClasses = 0
        var totalMethods = 0
        var totalFields = 0
        val frameworks = linkedSetOf<String>()

        for (dexFile in dexFiles) {
            val parsed = parseSingleDex(dexFile)
            if (parsed != null) {
                parsedList.add(parsed)
                totalClasses += parsed.classes.size
                for (cls in parsed.classes) {
                    totalMethods += cls.directMethods.size + cls.virtualMethods.size
                    totalFields += cls.staticFields.size + cls.instanceFields.size
                    detectFrameworkFromPackage(cls.packageName, frameworks)
                }
            }
        }

        MultiDexSummary(
            dexFilesCount = parsedList.size,
            totalClasses = totalClasses,
            totalMethods = totalMethods,
            totalFields = totalFields,
            detectedFrameworks = frameworks.toList(),
            parsedDexList = parsedList
        )
    }

    fun parseSingleDex(dexFile: File): DexParsedData? {
        if (!dexFile.exists() || !dexFile.isFile) return null
        val bytes = dexFile.readBytes()
        if (bytes.size < 112) return null

        return try {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magicPrefix = String(bytes, 0, 4, StandardCharsets.US_ASCII)
            if (magicPrefix != "dex\n") return null

            val stringIdsSize = buf.getInt(56).coerceIn(0, 500_000)
            val stringIdsOff = buf.getInt(60)
            val typeIdsSize = buf.getInt(64).coerceIn(0, 200_000)
            val typeIdsOff = buf.getInt(68)
            val protoIdsSize = buf.getInt(72).coerceIn(0, 200_000)
            val protoIdsOff = buf.getInt(76)
            val fieldIdsSize = buf.getInt(80).coerceIn(0, 300_000)
            val fieldIdsOff = buf.getInt(84)
            val methodIdsSize = buf.getInt(88).coerceIn(0, 300_000)
            val methodIdsOff = buf.getInt(92)
            val classDefsSize = buf.getInt(96).coerceIn(0, 200_000)
            val classDefsOff = buf.getInt(100)

            val strings = ArrayList<String>(stringIdsSize)
            for (i in 0 until stringIdsSize) {
                val idPos = stringIdsOff + i * 4
                if (idPos + 4 > bytes.size) break
                val strDataOff = buf.getInt(idPos)
                strings.add(readMutf8String(bytes, strDataOff))
            }

            val types = ArrayList<String>(typeIdsSize)
            for (i in 0 until typeIdsSize) {
                val pos = typeIdsOff + i * 4
                if (pos + 4 > bytes.size) break
                val descIdx = buf.getInt(pos)
                types.add(strings.getOrElse(descIdx) { "Ljava/lang/Object;" })
            }

            val protos = ArrayList<String>(protoIdsSize)
            for (i in 0 until protoIdsSize) {
                val pos = protoIdsOff + i * 12
                if (pos + 12 > bytes.size) break
                val returnTypeIdx = buf.getInt(pos + 4)
                val paramsOff = buf.getInt(pos + 8)
                val retType = types.getOrElse(returnTypeIdx) { "V" }
                val paramsStr = if (paramsOff > 0 && paramsOff + 4 <= bytes.size) {
                    val paramCount = buf.getInt(paramsOff).coerceIn(0, 255)
                    buildString {
                        for (p in 0 until paramCount) {
                            val pPos = paramsOff + 4 + p * 2
                            if (pPos + 2 > bytes.size) break
                            val tIdx = buf.getShort(pPos).toInt() and 0xFFFF
                            append(types.getOrElse(tIdx) { "Ljava/lang/Object;" })
                        }
                    }
                } else ""
                protos.add("($paramsStr)$retType")
            }

            val fields = ArrayList<Triple<String, String, String>>(fieldIdsSize)
            for (i in 0 until fieldIdsSize) {
                val pos = fieldIdsOff + i * 8
                if (pos + 8 > bytes.size) break
                val classIdx = buf.getShort(pos).toInt() and 0xFFFF
                val typeIdx = buf.getShort(pos + 2).toInt() and 0xFFFF
                val nameIdx = buf.getInt(pos + 4)
                fields.add(
                    Triple(
                        types.getOrElse(classIdx) { "Ljava/lang/Object;" },
                        strings.getOrElse(nameIdx) { "field_$i" },
                        types.getOrElse(typeIdx) { "I" }
                    )
                )
            }

            val methods = ArrayList<Triple<String, String, String>>(methodIdsSize)
            for (i in 0 until methodIdsSize) {
                val pos = methodIdsOff + i * 8
                if (pos + 8 > bytes.size) break
                val classIdx = buf.getShort(pos).toInt() and 0xFFFF
                val protoIdx = buf.getShort(pos + 2).toInt() and 0xFFFF
                val nameIdx = buf.getInt(pos + 4)
                methods.add(
                    Triple(
                        types.getOrElse(classIdx) { "Ljava/lang/Object;" },
                        strings.getOrElse(nameIdx) { "method_$i" },
                        protos.getOrElse(protoIdx) { "()V" }
                    )
                )
            }

            val classes = ArrayList<DexClassInfo>(classDefsSize)
            for (i in 0 until classDefsSize) {
                val pos = classDefsOff + i * 32
                if (pos + 32 > bytes.size) break

                val classIdx = buf.getInt(pos)
                val accessFlags = buf.getInt(pos + 4)
                val superClassIdx = buf.getInt(pos + 8)
                val interfacesOff = buf.getInt(pos + 12)
                val sourceFileIdx = buf.getInt(pos + 16)
                val classDataOff = buf.getInt(pos + 24)

                val descriptor = types.getOrElse(classIdx) { "Lunknown/Class_$i;" }
                val javaFullName = descriptorToJavaName(descriptor)
                val lastDot = javaFullName.lastIndexOf('.')
                val pkgName = if (lastDot > 0) javaFullName.substring(0, lastDot) else ""
                val simpleName = if (lastDot >= 0) javaFullName.substring(lastDot + 1) else javaFullName

                val superDesc = if (superClassIdx != -1) types.getOrNull(superClassIdx) else null
                val sourceFile = if (sourceFileIdx != -1) strings.getOrNull(sourceFileIdx) else null

                val ifaceList = mutableListOf<String>()
                if (interfacesOff > 0 && interfacesOff + 4 <= bytes.size) {
                    val ifaceCount = buf.getInt(interfacesOff).coerceIn(0, 256)
                    for (k in 0 until ifaceCount) {
                        val iPos = interfacesOff + 4 + k * 2
                        if (iPos + 2 > bytes.size) break
                        val tIdx = buf.getShort(iPos).toInt() and 0xFFFF
                        types.getOrNull(tIdx)?.let { ifaceList.add(it) }
                    }
                }

                val staticFields = mutableListOf<DexFieldInfo>()
                val instanceFields = mutableListOf<DexFieldInfo>()
                val directMethods = mutableListOf<DexMethodInfo>()
                val virtualMethods = mutableListOf<DexMethodInfo>()

                if (classDataOff > 0 && classDataOff < bytes.size) {
                    parseClassData(
                        bytes, buf, classDataOff, fields, methods,
                        staticFields, instanceFields, directMethods, virtualMethods
                    )
                }

                classes.add(
                    DexClassInfo(
                        dexFileName = dexFile.name,
                        descriptor = descriptor,
                        className = javaFullName,
                        packageName = pkgName,
                        simpleName = simpleName,
                        accessFlags = accessFlags,
                        superClassDescriptor = superDesc,
                        interfaces = ifaceList,
                        sourceFile = sourceFile,
                        staticFields = staticFields,
                        instanceFields = instanceFields,
                        directMethods = directMethods,
                        virtualMethods = virtualMethods
                    )
                )
            }

            DexParsedData(dexFile.name, strings, types, fields, methods, classes)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun parseClassData(
        bytes: ByteArray,
        buf: ByteBuffer,
        startOffset: Int,
        fieldsTable: List<Triple<String, String, String>>,
        methodsTable: List<Triple<String, String, String>>,
        staticFieldsOut: MutableList<DexFieldInfo>,
        instanceFieldsOut: MutableList<DexFieldInfo>,
        directMethodsOut: MutableList<DexMethodInfo>,
        virtualMethodsOut: MutableList<DexMethodInfo>
    ) {
        val cursor = IntArray(1) { startOffset }
        val staticFieldsSize = readUleb128(bytes, cursor).coerceIn(0, 50_000)
        val instanceFieldsSize = readUleb128(bytes, cursor).coerceIn(0, 50_000)
        val directMethodsSize = readUleb128(bytes, cursor).coerceIn(0, 50_000)
        val virtualMethodsSize = readUleb128(bytes, cursor).coerceIn(0, 50_000)

        var fieldIdx = 0
        for (i in 0 until staticFieldsSize) {
            fieldIdx += readUleb128(bytes, cursor)
            val flags = readUleb128(bytes, cursor)
            fieldsTable.getOrNull(fieldIdx)?.let { staticFieldsOut.add(DexFieldInfo(flags, it.second, it.third)) }
        }

        fieldIdx = 0
        for (i in 0 until instanceFieldsSize) {
            fieldIdx += readUleb128(bytes, cursor)
            val flags = readUleb128(bytes, cursor)
            fieldsTable.getOrNull(fieldIdx)?.let { instanceFieldsOut.add(DexFieldInfo(flags, it.second, it.third)) }
        }

        var methodIdx = 0
        for (i in 0 until directMethodsSize) {
            methodIdx += readUleb128(bytes, cursor)
            val flags = readUleb128(bytes, cursor)
            val codeOff = readUleb128(bytes, cursor)
            methodsTable.getOrNull(methodIdx)?.let {
                directMethodsOut.add(readMethodCode(buf, bytes.size, flags, it.second, it.third, codeOff))
            }
        }

        methodIdx = 0
        for (i in 0 until virtualMethodsSize) {
            methodIdx += readUleb128(bytes, cursor)
            val flags = readUleb128(bytes, cursor)
            val codeOff = readUleb128(bytes, cursor)
            methodsTable.getOrNull(methodIdx)?.let {
                virtualMethodsOut.add(readMethodCode(buf, bytes.size, flags, it.second, it.third, codeOff))
            }
        }
    }

    private fun readMethodCode(
        buf: ByteBuffer,
        fileSize: Int,
        flags: Int,
        name: String,
        proto: String,
        codeOff: Int
    ): DexMethodInfo {
        if (codeOff <= 0 || codeOff + 16 > fileSize) {
            return DexMethodInfo(flags, name, proto, 0, 0, 0, ShortArray(0))
        }
        val registersSize = buf.getShort(codeOff).toInt() and 0xFFFF
        val insSize = buf.getShort(codeOff + 2).toInt() and 0xFFFF
        val outsSize = buf.getShort(codeOff + 4).toInt() and 0xFFFF
        val insnsSize = buf.getInt(codeOff + 12).coerceIn(0, 65535)

        val insnsStart = codeOff + 16
        val availableUnits = ((fileSize - insnsStart) / 2).coerceAtLeast(0)
        val count = minOf(insnsSize, availableUnits)
        val instructions = ShortArray(count) { i -> buf.getShort(insnsStart + i * 2) }
        return DexMethodInfo(flags, name, proto, registersSize, insSize, outsSize, instructions)
    }

    private fun readUleb128(bytes: ByteArray, cursor: IntArray): Int {
        var result = 0
        var shift = 0
        while (cursor[0] < bytes.size && shift < 35) {
            val b = bytes[cursor[0]++].toInt() and 0xFF
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result
    }

    private fun readMutf8String(bytes: ByteArray, offset: Int): String {
        if (offset < 0 || offset >= bytes.size) return ""
        val cursor = IntArray(1) { offset }
        readUleb128(bytes, cursor)
        val start = cursor[0]
        var end = start
        while (end < bytes.size && bytes[end].toInt() != 0) end++
        return if (end > start) String(bytes, start, end - start, StandardCharsets.UTF_8) else ""
    }

    fun descriptorToJavaName(desc: String): String {
        if (desc.startsWith("L") && desc.endsWith(";") && desc.length > 2) {
            return desc.substring(1, desc.length - 1).replace('/', '.')
        }
        return desc
    }

    private fun detectFrameworkFromPackage(pkg: String, out: MutableSet<String>) {
        when {
            pkg.startsWith("com.unity3d") -> out.add("Unity Engine")
            pkg.startsWith("com.epicgames.ue4") || pkg.startsWith("com.epicgames.unreal") -> out.add("Unreal Engine")
            pkg.startsWith("org.cocos2dx") -> out.add("Cocos2d-x")
            pkg.startsWith("io.flutter") -> out.add("Flutter")
            pkg.startsWith("com.facebook.react") -> out.add("React Native")
            pkg.startsWith("com.google.firebase") -> out.add("Firebase")
            pkg.startsWith("com.google.android.gms.ads") -> out.add("Google AdMob")
            pkg.startsWith("kotlin") || pkg.startsWith("kotlinx") -> out.add("Kotlin")
        }
    }
}
