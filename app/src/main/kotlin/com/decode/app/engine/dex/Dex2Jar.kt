package com.decode.app.engine.dex

import jadx.api.JadxArgs
import jadx.api.JadxDecompiler
import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.iface.ClassDef
import org.jf.dexlib2.iface.Field
import org.jf.dexlib2.iface.Method
import org.jf.dexlib2.iface.instruction.Instruction
import org.jf.dexlib2.iface.instruction.NarrowLiteralInstruction
import org.jf.dexlib2.iface.instruction.ReferenceInstruction
import org.jf.dexlib2.iface.reference.FieldReference
import org.jf.dexlib2.iface.reference.MethodReference
import org.jf.dexlib2.iface.reference.StringReference
import org.jf.dexlib2.iface.value.*
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class Dex2JarConverter {

    data class ConversionResult(
        val success: Boolean,
        val outputFile: File? = null,
        val classCount: Int = 0,
        val error: String? = null
    )

    companion object {
        private val LIBRARY_PACKAGE_PREFIXES = listOf(
            "android.",
            "androidx.",
            "android.support.",
            "kotlin.",
            "kotlinx.",
            "java.",
            "javax.",
            "dalvik.",
            "sun.",
            "org.jetbrains.",
            "org.intellij.",
            "com.google.android.material.",
            "com.google.android.gms.",
            "com.google.firebase.",
            "com.google.gson.",
            "com.google.protobuf.",
            "com.google.common.",
            "com.google.errorprone.",
            "com.google.j2objc.",
            "com.squareup.",
            "okhttp3.",
            "okio.",
            "retrofit2.",
            "io.reactivex.",
            "org.apache.",
            "org.json.",
            "org.xmlpull.",
            "org.slf4j.",
            "coil.",
            "com.bumptech.glide.",
            "io.ktor.",
            "org.koin.",
            "dagger.",
            "hilt_aggregated_deps."
        )
    }

    fun convert(dexFile: File, outputJar: File): ConversionResult {
        return try {
            outputJar.parentFile?.mkdirs()
            val classes = mutableListOf<String>()
            val dex = DexFileFactory.loadDexFile(dexFile, Opcodes.getDefault())

            JarOutputStream(outputJar.outputStream()).use { jos ->
                dex.classes.forEach { classDef ->
                    val className = classDef.type
                        .removePrefix("L")
                        .removeSuffix(";") + ".class"
                    classes.add(className)
                    jos.putNextEntry(JarEntry(className))
                    jos.closeEntry()
                }
            }
            ConversionResult(true, outputJar, classes.size)
        } catch (t: Throwable) {
            ConversionResult(false, error = t.message)
        }
    }

    /**
     * Workspace डिरेक्टरी से सभी classes*.dex फाइलों को Hybrid मोड में Java में बदलता है।
     */
    fun decompileAllDexToJava(
        projectDir: File,
        javaOutputDir: File,
        appPackageName: String,
        manifestClasses: Set<String> = emptySet(),
        detectedLibsOut: MutableSet<String> = linkedSetOf(),
        onProgress: ((String) -> Unit)? = null
    ): Int {
        val dexFiles = projectDir.listFiles()
            ?.filter { it.isFile && it.name.matches(Regex("^classes\\d*\\.dex$")) }
            ?.sortedWith(compareBy {
                val idx = it.name.removePrefix("classes").removeSuffix(".dex")
                if (idx.isEmpty()) 1 else idx.toIntOrNull() ?: 999
            })
            .orEmpty()

        return decompileDexFilesHybrid(
            dexFiles = dexFiles,
            javaOutputDir = javaOutputDir,
            appPackageName = appPackageName,
            manifestClasses = manifestClasses,
            detectedLibsOut = detectedLibsOut,
            onProgress = onProgress
        )
    }

    /**
     * Hybrid Engine:
     * 1) पहले JADX से असली लॉजिक के साथ पूरा Java सोर्स कोड निकालता है।
     * 2) यदि किसी क्लास पर JADX फेल हो या RAM कम हो, तो dexlib2 से क्लीन Java फॉलबैक बनाता है।
     */
    fun decompileDexFilesHybrid(
        dexFiles: List<File>,
        javaOutputDir: File,
        appPackageName: String,
        manifestClasses: Set<String> = emptySet(),
        detectedLibsOut: MutableSet<String> = linkedSetOf(),
        onProgress: ((String) -> Unit)? = null
    ): Int {
        javaOutputDir.mkdirs()
        if (dexFiles.isEmpty()) return 0

        val sortedDexFiles = dexFiles.sortedWith(compareBy {
            val idx = it.name.removePrefix("classes").removeSuffix(".dex")
            if (idx.isEmpty()) 1 else idx.toIntOrNull() ?: 999
        })

        val alreadyWrittenClasses = HashSet<String>(4096)

        for ((idx, dexFile) in sortedDexFiles.withIndex()) {
            val dexTag = "${dexFile.name} (${idx + 1}/${sortedDexFiles.size})"
            onProgress?.invoke("Scanning classes in $dexTag...")

            var hasAppClasses = false
            runCatching {
                val dex = DexFileFactory.loadDexFile(dexFile, Opcodes.getDefault())
                for (cls in dex.classes) {
                    val dotName = descriptorToJavaType(cls.type)
                    detectLibraryFromClass(dotName, detectedLibsOut)
                    if (isAppOwnedClass(dotName, appPackageName, manifestClasses)) {
                        hasAppClasses = true
                    }
                }
            }

            if (!hasAppClasses) continue

            // STEP A: JADX से असली Java लॉजिक डीकंपाइल करें
            if (hasSafeMemory(96L * 1024L * 1024L)) {
                try {
                    val args = JadxArgs().apply {
                        inputFiles.add(dexFile)
                        outDir = javaOutputDir
                        isCfgOutput = false
                        threadsCount = 1
                        isSkipResources = true
                        isShowInconsistentCode = true
                    }

                    JadxDecompiler(args).use { decompiler ->
                        decompiler.load()
                        var processed = 0
                        for (javaCls in decompiler.classes) {
                            if (!hasSafeMemory(80L * 1024L * 1024L)) break

                            val clsFullName = javaCls.fullName ?: javaCls.toString()
                            if (!isAppOwnedClass(clsFullName, appPackageName, manifestClasses)) continue
                            if (clsFullName.contains('$')) continue

                            processed++
                            if (processed % 20 == 0 || processed == 1) {
                                onProgress?.invoke("Decompiling real Java code ($dexTag) •$processed classes...")
                            }

                            try {
                                val rawCode = javaCls.code
                                if (!rawCode.isNullOrBlank()) {
                                    val cleanedCode = sanitizeJadxJavaCode(rawCode, clsFullName, appPackageName)
                                    val relPath = resolveJavaRelativePath(clsFullName, cleanedCode, appPackageName)
                                    val outFile = File(javaOutputDir, relPath)
                                    outFile.parentFile?.mkdirs()
                                    outFile.writeText(cleanedCode, Charsets.UTF_8)
                                    alreadyWrittenClasses.add(clsFullName)
                                }
                            } catch (_: Throwable) {
                            }

                            if (processed % 120 == 0) {
                                System.gc()
                            }
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    System.gc()
                }
            }

            // STEP B: जो क्लासेज JADX से छूट गईं, उनके लिए Low-Memory Structural Java Fallback
            onProgress?.invoke("Verifying remaining classes in $dexTag...")
            runCatching {
                val dex = DexFileFactory.loadDexFile(dexFile, Opcodes.getDefault())
                val outerClassMap = linkedMapOf<String, ClassDef>()
                val innerClassesByOuter = linkedMapOf<String, MutableList<ClassDef>>()

                for (classDef in dex.classes) {
                    val fullJavaName = descriptorToJavaType(classDef.type)
                    if (!isAppOwnedClass(fullJavaName, appPackageName, manifestClasses)) continue

                    if (fullJavaName.contains('$')) {
                        val innerTail = fullJavaName.substringAfterLast('$')
                        if (innerTail.firstOrNull()?.isDigit() == true) continue
                        val outerName = fullJavaName.substringBefore('$')
                        innerClassesByOuter.getOrPut(outerName) { mutableListOf() }.add(classDef)
                    } else if (!alreadyWrittenClasses.contains(fullJavaName)) {
                        val expectedFile = File(javaOutputDir, fullJavaName.replace('.', '/') + ".java")
                        if (!expectedFile.exists()) {
                            outerClassMap.putIfAbsent(fullJavaName, classDef)
                        } else {
                            alreadyWrittenClasses.add(fullJavaName)
                        }
                    }
                }

                for ((fullJavaName, classDef) in outerClassMap) {
                    alreadyWrittenClasses.add(fullJavaName)
                    val relPath = fullJavaName.replace('.', '/') + ".java"
                    val outFile = File(javaOutputDir, relPath)
                    outFile.parentFile?.mkdirs()

                    val inners = innerClassesByOuter[fullJavaName].orEmpty()
                    val javaCode = renderFallbackJavaFile(
                        classDef = classDef,
                        innerClasses = inners,
                        appPackageName = appPackageName
                    )
                    outFile.writeText(javaCode, Charsets.UTF_8)
                }

                outerClassMap.clear()
                innerClassesByOuter.clear()
            }
            System.gc()
        }

        return javaOutputDir.walkTopDown()
            .count { it.isFile && (it.extension == "java" || it.extension == "kt") }
    }

    /**
     * JADX आउटपुट से कम्पाइलर एरर पैदा करने वाले सिंथेटिक कमेंट्स और मिसिंग R इम्पोर्ट ठीक करता है।
     */
    private fun sanitizeJadxJavaCode(rawCode: String, clsFullName: String, appPackageName: String): String {
        var code = rawCode
            .replace(Regex("""/\*\s*access modifiers changed from:.*?\*/\s*"""), "")
            .replace(Regex("""/\*\s*reason:.*?\*/\s*"""), "")

        val pkgName = clsFullName.substringBeforeLast('.', "")
        if (appPackageName.isNotBlank() &&
            pkgName != appPackageName &&
            code.contains("R.") &&
            !code.contains("import $appPackageName.R;")
        ) {
            val pkgLineEnd = code.indexOf('\n')
            if (pkgLineEnd != -1 && code.startsWith("package ")) {
                code = code.substring(0, pkgLineEnd + 1) +
                    "\nimport $appPackageName.R;\n" +
                    code.substring(pkgLineEnd + 1)
            }
        }
        return code
    }

    private fun resolveJavaRelativePath(clsFullName: String, code: String, fallbackPkg: String): String {
        val pkgMatch = Regex("""^\s*package\s+([a-zA-Z0-9_.]+)\s*;""", RegexOption.MULTILINE).find(code)
        val pkg = pkgMatch?.groupValues?.get(1)
            ?: clsFullName.substringBeforeLast('.', fallbackPkg)
        val simpleName = clsFullName.substringAfterLast('.').substringBefore('$')
        return if (pkg.isNotBlank()) {
            "${pkg.replace('.', '/')}/$simpleName.java"
        } else {
            "$simpleName.java"
        }
    }

    fun isAppOwnedClass(
        fullJavaName: String,
        appPackageName: String,
        manifestClasses: Set<String> = emptySet()
    ): Boolean {
        if (fullJavaName.isBlank()) return false
        val simpleName = fullJavaName.substringAfterLast('.')
        if (simpleName == "R" || simpleName.startsWith("R$") || simpleName == "BuildConfig") {
            return false
        }

        val outerName = fullJavaName.substringBefore('$')
        if (outerName in manifestClasses || fullJavaName in manifestClasses) {
            return true
        }

        if (appPackageName.isNotBlank()) {
            if (fullJavaName == appPackageName || fullJavaName.startsWith("$appPackageName.")) {
                return true
            }
            val parts = appPackageName.split('.')
            if (parts.size >= 2) {
                val baseTwoSegments = "${parts[0]}.${parts[1]}"
                if (baseTwoSegments !in setOf("com.google", "com.android", "org.apache", "io.github") &&
                    fullJavaName.startsWith("$baseTwoSegments.")
                ) {
                    return true
                }
            }
        }

        return LIBRARY_PACKAGE_PREFIXES.none { fullJavaName.startsWith(it) }
    }

    fun detectLibraryFromClass(dotName: String, detectedLibs: MutableSet<String>) {
        when {
            dotName.startsWith("androidx.appcompat.") -> detectedLibs.add("androidx.appcompat:appcompat:1.7.0")
            dotName.startsWith("com.google.android.material.") -> detectedLibs.add("com.google.android.material:material:1.12.0")
            dotName.startsWith("androidx.constraintlayout.") -> detectedLibs.add("androidx.constraintlayout:constraintlayout:2.1.4")
            dotName.startsWith("androidx.recyclerview.") -> detectedLibs.add("androidx.recyclerview:recyclerview:1.3.2")
            dotName.startsWith("androidx.cardview.") -> detectedLibs.add("androidx.cardview:cardview:1.0.0")
            dotName.startsWith("androidx.viewpager2.") -> detectedLibs.add("androidx.viewpager2:viewpager2:1.1.0")
            dotName.startsWith("com.google.gson.") -> detectedLibs.add("com.google.code.gson:gson:2.11.0")
            dotName.startsWith("okhttp3.") -> detectedLibs.add("com.squareup.okhttp3:okhttp:4.12.0")
            dotName.startsWith("retrofit2.") -> detectedLibs.add("com.squareup.retrofit2:retrofit:2.11.0")
            dotName.startsWith("com.bumptech.glide.") -> detectedLibs.add("com.github.bumptech.glide:glide:4.16.0")
            dotName.startsWith("com.squareup.picasso.") -> detectedLibs.add("com.squareup.picasso:picasso:2.8")
            dotName.startsWith("org.greenrobot.eventbus.") -> detectedLibs.add("org.greenrobot:eventbus:3.3.1")
        }
    }

    private fun hasSafeMemory(minFreeBytes: Long): Boolean {
        val rt = Runtime.getRuntime()
        val used = rt.totalMemory() - rt.freeMemory()
        val available = rt.maxMemory() - used
        return available >= minFreeBytes
    }

    // ==================== FALLBACK SKELETON GENERATOR ====================

    private fun renderFallbackJavaFile(
        classDef: ClassDef,
        innerClasses: List<ClassDef>,
        appPackageName: String
    ): String {
        val fullName = descriptorToJavaType(classDef.type)
        val pkgName = fullName.substringBeforeLast('.', "")
        val bodyBuilder = StringBuilder(2048)

        renderClassBody(
            sb = bodyBuilder,
            classDef = classDef,
            indent = "",
            isInner = false,
            innerClasses = innerClasses
        )

        val bodyText = bodyBuilder.toString()
        return buildString(bodyText.length + 128) {
            if (pkgName.isNotEmpty()) {
                append("package ").append(pkgName).append(";\n\n")
            }
            if (appPackageName.isNotBlank() &&
                pkgName != appPackageName &&
                bodyText.contains("R.")
            ) {
                append("import ").append(appPackageName).append(".R;\n\n")
            }
            append(bodyText)
        }
    }

    private fun renderClassBody(
        sb: StringBuilder,
        classDef: ClassDef,
        indent: String,
        isInner: Boolean,
        innerClasses: List<ClassDef> = emptyList()
    ) {
        val fullName = descriptorToJavaType(classDef.type)
        val rawSimple = fullName.substringAfterLast('.')
        val simpleName = sanitizeIdentifier(
            if (isInner) rawSimple.substringAfterLast('$') else rawSimple
        )

        val flags = classDef.accessFlags
        val isInterface = (flags and 0x0200) != 0
        val isEnum = (flags and 0x4000) != 0
        val isAbstract = (flags and 0x0400) != 0 && !isInterface
        val isFinal = (flags and 0x0010) != 0 && !isEnum && !isInterface

        sb.append(indent)
        if ((flags and 0x0001) != 0 || !isInner) sb.append("public ")
        if (isInner) sb.append("static ")
        if (isAbstract) sb.append("abstract ")
        if (isFinal) sb.append("final ")

        when {
            isInterface -> sb.append("interface ")
            isEnum -> sb.append("enum ")
            else -> sb.append("class ")
        }
        sb.append(simpleName)

        val superDesc = classDef.superclass
        val isContextSubclass = superDesc != null && (
            superDesc.contains("Activity;") ||
                superDesc.contains("Service;") ||
                superDesc.contains("Application;") ||
                superDesc.contains("Context")
            )

        if (!isInterface && !isEnum && superDesc != null && superDesc != "Ljava/lang/Object;") {
            val superJava = descriptorToJavaType(superDesc).replace('$', '.')
            sb.append(" extends ").append(superJava)
        }

        val ifaces = classDef.interfaces.map { descriptorToJavaType(it).replace('$', '.') }
        if (ifaces.isNotEmpty()) {
            sb.append(if (isInterface) " extends " else " implements ")
            sb.append(ifaces.joinToString(", "))
        }

        sb.append(" {\n\n")

        if (isEnum) {
            val enumConstants = classDef.staticFields
                .filter { (it.accessFlags and 0x4000) != 0 }
                .map { sanitizeIdentifier(it.name) }
            if (enumConstants.isNotEmpty()) {
                sb.append(indent).append("    ").append(enumConstants.joinToString(", ")).append(";\n\n")
            } else {
                sb.append(indent).append("    INSTANCE;\n\n")
            }
        }

        val memberIndent = "$indent    "
        val seenFieldNames = mutableSetOf<String>()
        val allFields = (classDef.staticFields + classDef.instanceFields)
            .filter { (it.accessFlags and 0x1000) == 0 && (it.accessFlags and 0x4000) == 0 }
        for (field in allFields) {
            val safeName = sanitizeIdentifier(field.name)
            if (seenFieldNames.add(safeName)) {
                appendFieldDeclaration(sb, field, memberIndent, isInterface)
            }
        }
        if (seenFieldNames.isNotEmpty()) sb.append("\n")

        val seenSignatures = mutableSetOf<String>()
        val allMethods = (classDef.directMethods + classDef.virtualMethods)
            .filter { it.name != "<clinit>" && (it.accessFlags and 0x1040) == 0 }

        for (method in allMethods) {
            val paramTypesKey = method.parameters.joinToString(",") { it.type }
            val sigKey = "${method.name}($paramTypesKey)"
            if (!seenSignatures.add(sigKey)) continue

            appendMethodDeclaration(
                sb = sb,
                method = method,
                ownerSimpleName = simpleName,
                superDescriptor = superDesc,
                isContextSubclass = isContextSubclass,
                indent = memberIndent,
                isInterface = isInterface
            )
        }

        for (inner in innerClasses) {
            val innerRaw = descriptorToJavaType(inner.type).substringAfterLast('$')
            if (innerRaw.firstOrNull()?.isDigit() == true) continue
            renderClassBody(sb, inner, memberIndent, isInner = true)
            sb.append("\n")
        }

        sb.append(indent).append("}\n")
    }

    private fun appendFieldDeclaration(sb: StringBuilder, field: Field, indent: String, isInterface: Boolean) {
        val fFlags = field.accessFlags
        val fName = sanitizeIdentifier(field.name)
        val fType = descriptorToJavaType(field.type).replace('$', '.')
        val initLiteral = formatEncodedValue(field.initialValue)

        sb.append(indent)
        if (!isInterface) {
            when {
                (fFlags and 0x0001) != 0 -> sb.append("public ")
                (fFlags and 0x0004) != 0 -> sb.append("protected ")
                (fFlags and 0x0002) != 0 -> sb.append("private ")
            }
            if ((fFlags and 0x0008) != 0) sb.append("static ")
            if ((fFlags and 0x0010) != 0 && initLiteral != null) sb.append("final ")
        }
        sb.append(fType).append(" ").append(fName)

        if (initLiteral != null) {
            sb.append(" = ").append(initLiteral)
        } else if (isInterface) {
            sb.append(" = ").append(defaultReturnLiteral(field.type))
        }
        sb.append(";\n")
    }

    private fun appendMethodDeclaration(
        sb: StringBuilder,
        method: Method,
        ownerSimpleName: String,
        superDescriptor: String?,
        isContextSubclass: Boolean,
        indent: String,
        isInterface: Boolean
    ) {
        val mFlags = method.accessFlags
        val isConstructor = method.name == "<init>"
        val isStatic = (mFlags and 0x0008) != 0
        val isAbstract = (mFlags and 0x0400) != 0 || isInterface
        val isNative = (mFlags and 0x0100) != 0

        val paramList = method.parameters.mapIndexed { idx, p ->
            val pType = descriptorToJavaType(p.type).replace('$', '.')
            val pName = p.name?.takeIf { it.isNotBlank() }?.let { sanitizeIdentifier(it) } ?: "p$idx"
            pType to pName
        }
        val params = paramList.joinToString(", ") { "${it.first}${it.second}" }

        sb.append(indent)
        if (!isInterface) {
            when {
                (mFlags and 0x0001) != 0 -> sb.append("public ")
                (mFlags and 0x0004) != 0 -> sb.append("protected ")
                (mFlags and 0x0002) != 0 -> sb.append("private ")
                else -> sb.append("public ")
            }
            if (isStatic) sb.append("static ")
            if ((mFlags and 0x0400) != 0) sb.append("abstract ")
            if (isNative) sb.append("native ")
        }

        if (isConstructor) {
            sb.append(ownerSimpleName).append("(").append(params).append(")")
        } else {
            val retType = descriptorToJavaType(method.returnType).replace('$', '.')
            val mName = sanitizeIdentifier(method.name)
            sb.append(retType).append(" ").append(mName).append("(").append(params).append(")")
        }

        if (isAbstract || isNative) {
            sb.append(";\n\n")
            return
        }

        sb.append(" {\n")
        val bodyIndent = "$indent    "

        if (isConstructor && superDescriptor != null && superDescriptor != "Ljava/lang/Object;") {
            if (paramList.isNotEmpty() && paramList[0].first == "android.content.Context") {
                sb.append(bodyIndent).append("super(").append(paramList[0].second).append(");\n")
            } else {
                sb.append(bodyIndent).append("super();\n")
            }
        }

        val instructions = method.implementation?.instructions
        if (instructions != null) {
            val canUseThisAsContext = !isStatic && isContextSubclass
            val statements = reconstructReadableStatements(instructions, canUseThisAsContext)
            for (stmt in statements) {
                sb.append(bodyIndent).append(stmt).append("\n")
            }
        }

        if (!isConstructor && method.returnType != "V") {
            sb.append(bodyIndent).append("return ").append(defaultReturnLiteral(method.returnType)).append(";\n")
        }

        sb.append(indent).append("}\n\n")
    }

    private fun reconstructReadableStatements(
        instructions: Iterable<Instruction>,
        canUseThisAsContext: Boolean
    ): List<String> {
        val out = LinkedHashSet<String>(16)
        var lastLiteralInt: Int? = null
        var lastString: String? = null

        for (insn in instructions) {
            if (out.size >= 30) break

            if (insn is NarrowLiteralInstruction) {
                lastLiteralInt = insn.narrowLiteral
            }

            if (insn is ReferenceInstruction) {
                when (val ref = insn.reference) {
                    is StringReference -> lastString = ref.string
                    is MethodReference -> {
                        val mName = ref.name
                        val owner = descriptorToJavaType(ref.definingClass)
                        when {
                            mName == "setContentView" && lastLiteralInt != null && lastLiteralInt > 0x7f000000 -> {
                                out.add("// setContentView(0x${lastLiteralInt.toString(16)});")
                            }
                            mName == "makeText" && owner.endsWith("Toast") && lastString != null -> {
                                val escaped = escapeJavaString(lastString)
                                if (canUseThisAsContext) {
                                    out.add("android.widget.Toast.makeText(this, \"$escaped\", android.widget.Toast.LENGTH_SHORT).show();")
                                } else {
                                    out.add("// Toast: \"$escaped\"")
                                }
                            }
                            mName != "<init>" -> {
                                out.add("// Call: ${owner.substringAfterLast('.')}.$mName(...)")
                            }
                        }
                    }
                    is FieldReference -> {
                        if (ref.definingClass.endsWith("/R\$layout;") && canUseThisAsContext) {
                            out.add("setContentView(R.layout.${sanitizeIdentifier(ref.name)});")
                        }
                    }
                }
            }
        }
        return out.toList()
    }

    private fun formatEncodedValue(value: EncodedValue?): String? = when (value) {
        is IntEncodedValue -> value.value.toString()
        is LongEncodedValue -> "${value.value}L"
        is FloatEncodedValue -> "${value.value}f"
        is DoubleEncodedValue -> value.value.toString()
        is BooleanEncodedValue -> value.value.toString()
        is ByteEncodedValue -> "(byte) ${value.value}"
        is ShortEncodedValue -> "(short) ${value.value}"
        is CharEncodedValue -> "'\\u${String.format("%04x", value.value.code)}'"
        is StringEncodedValue -> "\"${escapeJavaString(value.value)}\""
        else -> null
    }

    private fun defaultReturnLiteral(typeDesc: String): String = when (typeDesc) {
        "Z" -> "false"
        "B" -> "(byte) 0"
        "S" -> "(short) 0"
        "C" -> "'\\0'"
        "I" -> "0"
        "J" -> "0L"
        "F" -> "0.0f"
        "D" -> "0.0"
        else -> "null"
    }

    fun descriptorToJavaType(desc: String): String {
        if (desc.startsWith("[")) {
            return "${descriptorToJavaType(desc.substring(1))}[]"
        }
        return when (desc) {
            "V" -> "void"
            "Z" -> "boolean"
            "B" -> "byte"
            "S" -> "short"
            "C" -> "char"
            "I" -> "int"
            "J" -> "long"
            "F" -> "float"
            "D" -> "double"
            else -> if (desc.startsWith("L") && desc.endsWith(";") && desc.length > 2) {
                desc.substring(1, desc.length - 1).replace('/', '.')
            } else {
                "Object"
            }
        }
    }

    private fun sanitizeIdentifier(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_$]"), "_")
        val base = if (cleaned.isEmpty() || cleaned[0].isDigit()) "_$cleaned" else cleaned
        return if (base in JAVA_KEYWORDS) "${base}_" else base
    }

    private fun escapeJavaString(str: String): String = buildString(str.length) {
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
}

private val JAVA_KEYWORDS = setOf(
    "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
    "class", "const", "continue", "default", "do", "double", "else", "enum",
    "extends", "final", "finally", "float", "for", "goto", "if", "implements",
    "import", "instanceof", "int", "interface", "long", "native", "new",
    "package", "private", "protected", "public", "return", "short", "static",
    "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
    "transient", "try", "void", "volatile", "while", "true", "false", "null"
)
