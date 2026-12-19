package com.decode.app.ui.screens.elf

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.decode.app.engine.elf.ElfDetailedInfo
import com.decode.app.engine.elf.ElfDisassembler
import com.decode.app.engine.elf.ElfEditor
import com.decode.app.engine.elf.ElfSectionDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.ZipFile

data class NativeLibraryInfo(
    val id: Int,
    val entryPath: String,
    val abi: String,
    val name: String,
    val filePath: String,
    val size: Long,
    val isElf: Boolean,
    val architecture: String,
    val elfClass: String,
    val elfType: String,
    val error: String? = null
)

data class DisassemblyInstruction(
    val address: Long,
    val bytes: String,
    val mnemonic: String,
    val operands: String
)

data class DisassemblyResult(
    val instructions: List<DisassemblyInstruction> = emptyList(),
    val error: String? = null,
    val modeLabel: String = "",
    val sectionName: String = "",
    val startAddress: Long = 0L,
    val truncated: Boolean = false
)

data class ElfUiState(
    val isLoading: Boolean = false,
    val progress: String = "",
    val error: String? = null,
    val sourceName: String = "",
    val sourcePath: String = "",
    val libraries: List<NativeLibraryInfo> = emptyList(),
    val selectedLibraryId: Int = -1,
    val selectedDetail: ElfDetailedInfo? = null,
    val isDetailLoading: Boolean = false,
    val detailError: String? = null,
    val libraryFilter: String = "",
    val stringQuery: String = "",
    val stringSectionFilter: String = "All sections",
    val symbolQuery: String = "",
    val symbolFilter: String = "All",
    val functionQuery: String = "",
    val functionFilter: String = "All",
    val disassemblySectionIndex: Int = -1,
    val disassemblyQuery: String = "",
    val disassemblyResult: DisassemblyResult? = null,
    val isDisassembling: Boolean = false,
    val disassemblyTargetAddress: Long? = null
)

class ElfAnalyzerViewModel(application: Application) : AndroidViewModel(application) {

    private val editor = ElfEditor()
    private val _uiState = MutableStateFlow(ElfUiState())
    val uiState: StateFlow<ElfUiState> = _uiState.asStateFlow()

    private val detailCache = HashMap<String, ElfDetailedInfo>()
    private val disassemblyCache = HashMap<String, DisassemblyResult>()
    private var loadedSource: String? = null
    private var loadJob: Job? = null

    fun load(sourcePath: String) {
        if (loadedSource == sourcePath) return
        loadedSource = sourcePath
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = ElfUiState(
                isLoading = true,
                progress = "फाइल पढ़ी जा रही है...",
                sourceName = File(sourcePath).name,
                sourcePath = sourcePath
            )
            try {
                val result = withContext(Dispatchers.IO) { extractLibraries(File(sourcePath)) }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        progress = "",
                        libraries = result.first,
                        error = result.second,
                        selectedLibraryId = result.first.firstOrNull()?.id ?: -1
                    )
                }
                result.first.firstOrNull()?.let { selectLibrary(it.id) }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        progress = "",
                        error = t.message ?: t.javaClass.simpleName
                    )
                }
            }
        }
    }

    fun selectLibrary(id: Int) {
        val state = _uiState.value
        val library = state.libraries.firstOrNull { it.id == id } ?: return
        if (state.selectedLibraryId == id && state.selectedDetail != null) return
        _uiState.update {
            it.copy(
                selectedLibraryId = id,
                selectedDetail = detailCache[library.filePath],
                isDetailLoading = true,
                detailError = null,
                disassemblyResult = null,
                isDisassembling = false,
                disassemblyTargetAddress = null,
                disassemblySectionIndex = -1
            )
        }
        viewModelScope.launch {
            val detail = withContext(Dispatchers.IO) {
                detailCache[library.filePath] ?: editor.inspectDetailed(File(library.filePath)).also {
                    detailCache[library.filePath] = it
                }
            }
            if (_uiState.value.selectedLibraryId != id) return@launch
            _uiState.update {
                it.copy(
                    selectedDetail = detail,
                    isDetailLoading = false,
                    detailError = if (detail.isValid) null else detail.error,
                    disassemblySectionIndex = detail.sections.firstOrNull { s -> s.isExecutable }?.index ?: -1
                )
            }
            if (detail.isValid) {
                loadDisassembly(
                    libraryId = id,
                    sectionIndex = detail.sections.firstOrNull { s -> s.isExecutable }?.index ?: -1,
                    startAddress = null
                )
            }
        }
    }

    fun setLibraryFilter(value: String) = _uiState.update { it.copy(libraryFilter = value) }
    fun setStringQuery(value: String) = _uiState.update { it.copy(stringQuery = value) }
    fun setStringSectionFilter(value: String) = _uiState.update { it.copy(stringSectionFilter = value) }
    fun setSymbolQuery(value: String) = _uiState.update { it.copy(symbolQuery = value) }
    fun setSymbolFilter(value: String) = _uiState.update { it.copy(symbolFilter = value) }
    fun setFunctionQuery(value: String) = _uiState.update { it.copy(functionQuery = value) }
    fun setFunctionFilter(value: String) = _uiState.update { it.copy(functionFilter = value) }
    fun setDisassemblyQuery(value: String) = _uiState.update { it.copy(disassemblyQuery = value) }

    fun selectSectionForDisassembly(sectionIndex: Int) {
        _uiState.update { it.copy(disassemblySectionIndex = sectionIndex, disassemblyTargetAddress = null) }
        loadDisassembly(_uiState.value.selectedLibraryId, sectionIndex, null)
    }

    fun openFunctionInDisassembly(address: Long) {
        val detail = _uiState.value.selectedDetail ?: return
        val section = detail.sections.firstOrNull {
            it.isExecutable && it.address > 0 && address >= it.address && address < it.address + it.size
        } ?: detail.sections.firstOrNull { it.isExecutable }
        if (section == null) {
            _uiState.update { it.copy(disassemblyResult = DisassemblyResult(error = "कोई executable section नहीं मिला")) }
            return
        }
        _uiState.update {
            it.copy(
                disassemblySectionIndex = section.index,
                disassemblyTargetAddress = address,
                disassemblyResult = null,
                isDisassembling = true
            )
        }
        loadDisassembly(_uiState.value.selectedLibraryId, section.index, address)
    }

    fun loadDisassembly(libraryId: Int, sectionIndex: Int, startAddress: Long?, maxInstructions: Int = 20000) {
        val state = _uiState.value
        val library = state.libraries.firstOrNull { it.id == libraryId } ?: return
        val detail = detailCache[library.filePath] ?: state.selectedDetail ?: return
        val section = detail.sections.firstOrNull { it.index == sectionIndex }
        if (section == null) {
            _uiState.update { it.copy(disassemblyResult = DisassemblyResult(error = "Section उपलब्ध नहीं")) }
            return
        }
        val key = "${library.filePath}:${sectionIndex}:${startAddress ?: -1L}"
        disassemblyCache[key]?.let {
            _uiState.update { s -> s.copy(disassemblyResult = it, isDisassembling = false) }
            return
        }
        _uiState.update { s -> s.copy(isDisassembling = true, disassemblyResult = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                buildDisassembly(library, section, startAddress, maxInstructions)
            }
            if (_uiState.value.selectedLibraryId != libraryId) return@launch
            disassemblyCache[key] = result
            _uiState.update { s ->
                s.copy(
                    isDisassembling = false,
                    disassemblyResult = result,
                    disassemblySectionIndex = sectionIndex
                )
            }
        }
    }

    private fun buildDisassembly(
        library: NativeLibraryInfo,
        section: ElfSectionDetail,
        startAddress: Long?,
        maxInstructions: Int
    ): DisassemblyResult {
        val detail = detailCache[library.filePath]
            ?: return DisassemblyResult(error = "ELF डेटा उपलब्ध नहीं")
        val machine = detail.header?.machine.orEmpty()
        val is64 = machine.contains("AArch64") || machine.contains("arm64", true)
        val isArm = machine.contains("ARM", true)
        if (!is64 && !isArm) {
            return DisassemblyResult(error = "Disassembly केवल ARM64 और ARM32 के लिए उपलब्ध है ($machine)")
        }
        if (!ElfDisassembler.isAvailable()) {
            return DisassemblyResult(
                error = "Capstone डिसअसेम्बलर लोड नहीं हुआ: ${ElfDisassembler.unavailableReason() ?: "unknown"}"
            )
        }

        var mode = ElfDisassembler.MODE_ARM
        var address = startAddress ?: section.address
        var sectionOffset = 0L
        if (startAddress != null) {
            if (startAddress < section.address || startAddress >= section.address + section.size) {
                return DisassemblyResult(error = "Address 0x${startAddress.toString(16)} चुने गए section में नहीं है")
            }
            sectionOffset = startAddress - section.address
            if (!is64 && (startAddress and 1L) != 0L) {
                mode = ElfDisassembler.MODE_THUMB
                address = startAddress and 1L.inv()
                sectionOffset = address - section.address
            }
        }

        val maxBytes = 16 * 1024 * 1024L
        val available = minOf(section.size - sectionOffset, maxBytes)
        if (available <= 0) return DisassemblyResult(error = "Section खाली है")
        val data = try {
            readSectionBytes(library.filePath, section.offset + sectionOffset, available.toInt())
        } catch (t: Throwable) {
            return DisassemblyResult(error = "Section पढ़ने में त्रुटि: ${t.message}")
        }

        val arch = if (is64) ElfDisassembler.ARCH_ARM64 else ElfDisassembler.ARCH_ARM
        val res = ElfDisassembler.disassemble(
            code = data,
            offset = 0,
            length = data.size,
            address = address,
            arch = arch,
            mode = mode,
            maxInstructions = maxInstructions
        )
        return res.fold(
            onSuccess = { list ->
                DisassemblyResult(
                    instructions = list.map {
                        DisassemblyInstruction(it.address, it.bytes, it.mnemonic, it.operands)
                    },
                    modeLabel = when {
                        is64 -> "ARM64 (AArch64)"
                        mode == ElfDisassembler.MODE_THUMB -> "ARM32 Thumb"
                        else -> "ARM32"
                    },
                    sectionName = section.name,
                    startAddress = address,
                    truncated = list.size >= maxInstructions
                )
            },
            onFailure = { DisassemblyResult(error = it.message ?: "Disassembly त्रुटि") }
        )
    }

    private fun readSectionBytes(path: String, offset: Long, length: Int): ByteArray {
        val file = File(path)
        if (offset < 0 || offset >= file.length()) return ByteArray(0)
        val safeLength = minOf(length.toLong(), file.length() - offset).toInt()
        val out = ByteArray(safeLength)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(out)
        }
        return out
    }

    private fun extractLibraries(source: File): Pair<List<NativeLibraryInfo>, String?> {
        if (!source.exists() || !source.isFile) {
            return emptyList<NativeLibraryInfo>() to "फाइल मौजूद नहीं है"
        }
        val sessionDir = File(
            getApplication<Application>().cacheDir,
            "elf_analyzer/${System.currentTimeMillis()}_${source.nameWithoutExtension}"
        ).apply { mkdirs() }
        val libraries = mutableListOf<NativeLibraryInfo>()

        if (source.extension.equals("so", true) || source.name.contains(".so", true)) {
            val copied = File(sessionDir, source.name)
            source.copyTo(copied, overwrite = true)
            libraries.add(buildLibraryInfo(0, source.name, "standalone", copied))
            return libraries to null
        }

        if (!source.extension.equals("apk", true) && !source.extension.equals("zip", true)) {
            return emptyList<NativeLibraryInfo>() to "कृपया APK या .so फाइल चुनें"
        }

        var error: String? = null
        try {
            ZipFile(source).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.startsWith("lib/") && it.name.endsWith(".so", true) }
                    .sortedBy { it.name }
                    .toList()
                if (entries.isEmpty()) {
                    return emptyList<NativeLibraryInfo>() to "इस APK में कोई native .so library नहीं मिली"
                }
                var index = 0
                var extractedBytes = 0L
                for (entry in entries) {
                    val relative = entry.name.removePrefix("lib/")
                    val abi = relative.substringBefore('/', "unknown")
                    val outFile = File(sessionDir, entry.name).canonicalFile
                    val root = sessionDir.canonicalFile
                    if (!outFile.path.startsWith(root.path + File.separator)) {
                        continue
                    }
                    if (entry.size > 256L * 1024 * 1024) {
                        error = "कुछ libraries बहुत बड़ी थीं और skip की गईं"
                        continue
                    }
                    if (extractedBytes + entry.size > 768L * 1024 * 1024) {
                        error = "Extraction limit पहुँच गया; बाकी libraries skip की गईं"
                        break
                    }
                    outFile.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output, 32768) }
                    }
                    extractedBytes += outFile.length()
                    _uiState.update {
                        it.copy(progress = "Native libraries निकाली जा रही हैं: ${index + 1}/${entries.size}")
                    }
                    libraries.add(buildLibraryInfo(index, entry.name, abi, outFile))
                    index++
                }
            }
        } catch (t: Throwable) {
            return libraries to (t.message ?: "APK पढ़ने में त्रुटि")
        }
        return libraries to error
    }

    private fun buildLibraryInfo(
        id: Int,
        entryPath: String,
        abi: String,
        file: File
    ): NativeLibraryInfo {
        val header = editor.readHeaderQuick(file)
        return NativeLibraryInfo(
            id = id,
            entryPath = entryPath,
            abi = abi,
            name = file.name,
            filePath = file.absolutePath,
            size = file.length(),
            isElf = header.isElf,
            architecture = header.architecture,
            elfClass = if (header.is32Bit) "ELF32" else "ELF64",
            elfType = header.elfType,
            error = header.error
        )
    }
}
