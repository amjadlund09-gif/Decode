package com.decode.app.ui.screens.elf

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.decode.app.engine.elf.ElfDetailedInfo
import com.decode.app.engine.elf.ElfSectionDetail
import com.decode.app.engine.elf.ElfSegmentDetail
import com.decode.app.engine.elf.ElfSymbolDetail
import com.decode.app.engine.elf.ElfSymbolKind

private val Bg = Color(0xFF0B0F14)
private val Panel = Color(0xFF111820)
private val PanelAlt = Color(0xFF16202B)
private val Border = Color(0xFF263341)
private val TextMain = Color(0xFFE6EDF3)
private val TextMuted = Color(0xFF8B98A5)
private val Accent = Color(0xFF58A6FF)
private val Green = Color(0xFF7EE787)
private val Orange = Color(0xFFFFA657)
private val Pink = Color(0xFFD2A8FF)
private val Red = Color(0xFFFF7B72)

private val elfTabs = listOf(
    "Overview", "Header", "Sections", "Segments",
    "Strings", "Symbols", "Functions", "Disassembly"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ElfAnalyzerScreen(
    sourcePath: String,
    onNavigateBack: () -> Unit,
    viewModel: ElfAnalyzerViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(sourcePath) {
        viewModel.load(sourcePath)
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "ELF Native Analyzer",
                            color = TextMain,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        if (state.sourceName.isNotBlank()) {
                            Text(
                                text = state.sourceName,
                                color = TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextMain)
                    }
                },
                actions = {
                    Box(
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(34.dp)
                            .background(PanelAlt, RoundedCornerShape(10.dp))
                            .border(1.dp, Border, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = Accent, modifier = Modifier.size(19.dp))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Panel)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Bg)
        ) {
            if (state.isLoading) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = Accent)
                    Spacer(Modifier.height(14.dp))
                    Text(state.progress.ifBlank { "Native libraries स्कैन हो रही हैं..." }, color = TextMuted)
                }
                return@Column
            }

            if (state.error != null && state.libraries.isEmpty()) {
                EmptyState("विश्लेषण नहीं हो सका", state.error ?: "Unknown error")
                return@Column
            }

            LibraryRibbon(state, onSelect = viewModel::selectLibrary)

            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                edgePadding = 8.dp,
                containerColor = Panel,
                contentColor = Accent,
                divider = { HorizontalDivider(color = Border) }
            ) {
                elfTabs.forEachIndexed { index, label ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Medium,
                                color = if (selectedTab == index) Accent else TextMuted
                            )
                        }
                    )
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    0 -> OverviewTab(state, viewModel::selectLibrary)
                    1 -> HeaderTab(state)
                    2 -> SectionsTab(state)
                    3 -> SegmentsTab(state)
                    4 -> StringsTab(state, viewModel)
                    5 -> SymbolsTab(state, viewModel)
                    6 -> FunctionsTab(state, viewModel) { address ->
                        viewModel.openFunctionInDisassembly(address)
                        selectedTab = 7
                    }
                    else -> DisassemblyTab(state, viewModel)
                }
            }
        }
    }
}

@Composable
private fun LibraryRibbon(state: ElfUiState, onSelect: (Int) -> Unit) {
    if (state.libraries.isEmpty()) return
    Column(modifier = Modifier.background(PanelAlt)) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.libraries, key = { it.id }) { lib ->
                val selected = lib.id == state.selectedLibraryId
                Row(
                    modifier = Modifier
                        .background(if (selected) Accent.copy(alpha = 0.16f) else Panel, RoundedCornerShape(20.dp))
                        .border(1.dp, if (selected) Accent else Border, RoundedCornerShape(20.dp))
                        .clickable { onSelect(lib.id) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(if (lib.isElf) Green else Red, RoundedCornerShape(4.dp))
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = lib.name,
                        color = if (selected) TextMain else TextMuted,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(text = lib.abi, color = TextMuted, fontSize = 10.sp)
                }
            }
        }
        HorizontalDivider(color = Border)
    }
}

@Composable
private fun OverviewTab(state: ElfUiState, onSelect: (Int) -> Unit) {
    var filter by remember(state.sourcePath) { mutableStateOf("") }
    val detail = state.selectedDetail
    val filtered = remember(state.libraries, filter) {
        if (filter.isBlank()) state.libraries
        else state.libraries.filter {
            it.name.contains(filter, true) || it.entryPath.contains(filter, true) ||
                it.abi.contains(filter, true) || it.architecture.contains(filter, true)
        }
    }
    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            PanelCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("NATIVE LIBRARY EXPLORER", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(state.sourceName, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "${state.libraries.size} native libraries • ${state.libraries.map { it.abi }.distinct().size} ABIs",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .background(Green.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                            .border(1.dp, Green.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text("ELF", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                SearchField(filter, "Library, ABI या architecture खोजें") { filter = it }
            }
        }

        if (detail != null && detail.isValid) {
            item {
                PanelCard {
                    Text("SELECTED LIBRARY", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(detail.fileName, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    KeyValueRow("Architecture", detail.header?.machine ?: "?")
                    KeyValueRow("ELF type", detail.header?.type ?: "?")
                    KeyValueRow("Class / Endian", "${detail.header?.elfClass ?: "?"} • ${detail.header?.endianness ?: "?"}")
                    KeyValueRow("Entry point", hex(detail.header?.entryPoint ?: 0L))
                    KeyValueRow("Sections / Segments", "${detail.sections.size} / ${detail.segments.size}")
                    KeyValueRow("Symbols", "${detail.symbols.size} total • ${detail.imports.size} imported • ${detail.exports.size} exported")
                    KeyValueRow("File size", formatBytes(detail.fileSize))
                    detail.detectedEngineOrSdk?.let { KeyValueRow("Detected runtime", it) }
                }
            }
        }

        item {
            Text(
                "Native Libraries (${filtered.size})",
                color = TextMain,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(filtered, key = { it.id }) { lib ->
            val selected = lib.id == state.selectedLibraryId
            PanelCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(lib.id) },
                borderColor = if (selected) Accent else Border
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(if (lib.isElf) Accent.copy(alpha = 0.12f) else Red.copy(alpha = 0.12f), RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = lib.abi.replace("arm64-v8a", "64").replace("armeabi-v7a", "32").take(3),
                            color = if (lib.isElf) Accent else Red,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(lib.name, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(lib.entryPath, color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(5.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Badge(lib.abi, Accent)
                            Badge(lib.elfClass, Pink)
                            Badge(lib.elfType, Orange)
                            Badge(formatBytes(lib.size), Green)
                        }
                        if (!lib.isElf) {
                            Text(lib.error ?: "Invalid ELF", color = Red, fontSize = 10.sp, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderTab(state: ElfUiState) {
    val detail = state.selectedDetail
    if (detail == null) {
        LoadingDetail(state)
        return
    }
    if (!detail.isValid || detail.header == null) {
        EmptyState("Invalid ELF", detail.error ?: "ELF header पढ़ा नहीं जा सका")
        return
    }
    val h = detail.header
    LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            PanelCard {
                Text("ELF HEADER", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(8.dp))
                KeyValueRow("File", detail.fileName)
                KeyValueRow("File size", formatBytes(detail.fileSize))
                KeyValueRow("ELF class", h.elfClass)
                KeyValueRow("Endianness", h.endianness)
                KeyValueRow("OS / ABI", h.osAbi)
                KeyValueRow("ABI version", h.abiVersion.toString())
                KeyValueRow("Type", h.type)
                KeyValueRow("Machine", h.machine)
                KeyValueRow("ELF version", h.version.toString())
                KeyValueRow("Entry point", hex(h.entryPoint))
                KeyValueRow("Program header offset", hex(h.programHeaderOffset))
                KeyValueRow("Section header offset", hex(h.sectionHeaderOffset))
                KeyValueRow("Flags", hex(h.flags))
                KeyValueRow("Header size", "${h.headerSize} bytes")
                KeyValueRow("Program header entry", "${h.programHeaderEntrySize} bytes × ${h.programHeaderCount}")
                KeyValueRow("Section header entry", "${h.sectionHeaderEntrySize} bytes × ${h.sectionHeaderCount}")
                KeyValueRow("Section name index", h.sectionNameIndex.toString())
            }
        }
        item {
            PanelCard {
                Text("DEPENDENCIES (DT_NEEDED)", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(8.dp))
                if (detail.dependencies.isEmpty()) {
                    Text("कोई dynamic dependency नहीं", color = TextMuted, fontSize = 12.sp)
                } else {
                    detail.dependencies.forEach { dep ->
                        Row(modifier = Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(5.dp).background(Green, RoundedCornerShape(3.dp)))
                            Spacer(Modifier.width(8.dp))
                            Text(dep, color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            PanelCard {
                Text("JNI METHODS (${detail.jniMethods.size})", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(8.dp))
                if (detail.jniMethods.isEmpty()) {
                    Text("कोई Java_* JNI export नहीं मिला", color = TextMuted, fontSize = 12.sp)
                } else {
                    detail.jniMethods.take(80).forEach {
                        Text(it, color = Pink, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionsTab(state: ElfUiState) {
    val detail = state.selectedDetail
    if (detail == null) {
        LoadingDetail(state)
        return
    }
    LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("SECTION HEADERS (${detail.sections.size})", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        items(detail.sections, key = { it.index }) { section ->
            SectionRow(section)
        }
    }
}

@Composable
private fun SectionRow(section: ElfSectionDetail) {
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("#${section.index}", color = TextMuted, fontSize = 10.sp, modifier = Modifier.width(34.dp))
            Text(section.name, color = if (section.isExecutable) Orange else TextMain, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Badge(section.type.removePrefix("SHT_"), Pink)
        }
        Spacer(Modifier.height(7.dp))
        KeyValueRow("Flags", section.flagsText)
        KeyValueRow("Address", hex(section.address))
        KeyValueRow("Offset", hex(section.offset))
        KeyValueRow("Size", "${section.size}  (${formatBytes(section.size)})")
        KeyValueRow("Align / EntSize", "${section.addressAlign} / ${section.entrySize}")
        KeyValueRow("Link / Info", "${section.link} / ${section.info}")
    }
}

@Composable
private fun SegmentsTab(state: ElfUiState) {
    val detail = state.selectedDetail
    if (detail == null) {
        LoadingDetail(state)
        return
    }
    LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("PROGRAM SEGMENTS (${detail.segments.size})", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        items(detail.segments, key = { it.index }) { segment ->
            SegmentRow(segment)
        }
    }
}

@Composable
private fun SegmentRow(segment: ElfSegmentDetail) {
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("#${segment.index}", color = TextMuted, fontSize = 10.sp, modifier = Modifier.width(34.dp))
            Text(segment.type, color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Badge(segment.flagsText, Orange)
        }
        Spacer(Modifier.height(7.dp))
        KeyValueRow("Virtual address", hex(segment.virtualAddress))
        KeyValueRow("Physical address", hex(segment.physicalAddress))
        KeyValueRow("Offset", hex(segment.offset))
        KeyValueRow("File / Mem size", "${formatBytes(segment.fileSize)} / ${formatBytes(segment.memorySize)}")
        KeyValueRow("Alignment", segment.alignment.toString())
    }
}

@Composable
private fun StringsTab(state: ElfUiState, viewModel: ElfAnalyzerViewModel) {
    val detail = state.selectedDetail
    if (detail == null) {
        LoadingDetail(state)
        return
    }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val sections = remember(detail.strings) { listOf("All sections") + detail.strings.map { it.sectionName }.distinct().sorted() }
    val strings = remember(detail.strings, state.stringQuery, state.stringSectionFilter) {
        val q = state.stringQuery.trim()
        detail.strings.filter { item ->
            (state.stringSectionFilter == "All sections" || item.sectionName == state.stringSectionFilter) &&
                (q.isEmpty() || item.value.contains(q, ignoreCase = true))
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            SearchField(state.stringQuery, "Strings खोजें") { viewModel.setStringQuery(it) }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                sections.forEach { section ->
                    FilterChip(
                        label = section,
                        selected = state.stringSectionFilter == section,
                        onClick = { viewModel.setStringSectionFilter(section) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("${strings.size} strings • ${detail.strings.size} total", color = TextMuted, fontSize = 11.sp)
        }
        HorizontalDivider(color = Border)
        if (strings.isEmpty()) {
            EmptyState("कोई string नहीं", "Search/filter बदलकर देखें")
        } else {
            LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                itemsIndexed(strings) { _, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (item.sectionName == ".rodata") Panel.copy(alpha = 0.6f) else Color.Transparent)
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(hex(item.fileOffset.toLong()), color = Accent, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                Spacer(Modifier.width(8.dp))
                                Text(item.sectionName, color = TextMuted, fontSize = 9.sp)
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                item.value,
                                color = TextMain,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(item.value))
                                Toast.makeText(context, "String copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy", tint = TextMuted, modifier = Modifier.size(15.dp))
                        }
                    }
                    HorizontalDivider(color = Border.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
private fun SymbolsTab(state: ElfUiState, viewModel: ElfAnalyzerViewModel) {
    val detail = state.selectedDetail
    if (detail == null) {
        LoadingDetail(state)
        return
    }
    val symbols = remember(detail.symbols, state.symbolQuery, state.symbolFilter) {
        val q = state.symbolQuery.trim()
        detail.symbols.filter { sym ->
            val kindOk = when (state.symbolFilter) {
                "Imported" -> sym.kind == ElfSymbolKind.IMPORTED
                "Exported" -> sym.kind == ElfSymbolKind.EXPORTED
                "Local" -> sym.kind == ElfSymbolKind.LOCAL
                else -> true
            }
            kindOk && (q.isEmpty() || sym.name.contains(q, true))
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            SearchField(state.symbolQuery, "Symbols खोजें") { viewModel.setSymbolQuery(it) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                listOf("All", "Imported", "Exported", "Local").forEach { filter ->
                    FilterChip(filter, state.symbolFilter == filter) { viewModel.setSymbolFilter(filter) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "${symbols.size} symbols • ${detail.dynamicSymbols.size} dynamic • ${detail.imports.size} imported",
                color = TextMuted,
                fontSize = 11.sp
            )
        }
        HorizontalDivider(color = Border)
        LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
            items(symbols, key = { "${it.table}:${it.name}:${it.address}:${it.kind}" }) { sym ->
                SymbolRow(sym)
            }
        }
    }
}

@Composable
private fun FunctionsTab(
    state: ElfUiState,
    viewModel: ElfAnalyzerViewModel,
    onOpenDisassembly: (Long) -> Unit
) {
    val detail = state.selectedDetail
    if (detail == null) {
        LoadingDetail(state)
        return
    }
    val functions = remember(detail.symbols, state.functionQuery, state.functionFilter) {
        val q = state.functionQuery.trim()
        detail.symbols.filter { sym ->
            if (!sym.isFunction) return@filter false
            val kindOk = when (state.functionFilter) {
                "Imported" -> sym.kind == ElfSymbolKind.IMPORTED
                "Exported" -> sym.kind == ElfSymbolKind.EXPORTED
                "Local" -> sym.kind == ElfSymbolKind.LOCAL
                else -> true
            }
            kindOk && (q.isEmpty() || sym.name.contains(q, true))
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            SearchField(state.functionQuery, "Functions खोजें") { viewModel.setFunctionQuery(it) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                listOf("All", "Imported", "Exported", "Local").forEach { filter ->
                    FilterChip(filter, state.functionFilter == filter) { viewModel.setFunctionFilter(filter) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("${functions.size} functions • tap करके disassembly खोलें", color = TextMuted, fontSize = 11.sp)
        }
        HorizontalDivider(color = Border)
        if (functions.isEmpty()) {
            EmptyState("कोई function नहीं", "Filter या search बदलें")
        } else {
            LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                items(functions, key = { "${it.table}:${it.name}:${it.address}" }) { sym ->
                    PanelCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable(enabled = sym.address != 0L) { onOpenDisassembly(sym.address) },
                        borderColor = Border
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(sym.name, color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "${hex(sym.address)} • ${sym.binding} • ${sym.type} • ${sym.table}",
                                    color = TextMuted,
                                    fontSize = 10.sp
                                )
                                if (sym.size > 0) {
                                    Text("size ${sym.size} bytes • ${sym.sectionName}", color = TextMuted, fontSize = 10.sp)
                                }
                            }
                            Badge(
                                when (sym.kind) {
                                    ElfSymbolKind.IMPORTED -> "IMPORT"
                                    ElfSymbolKind.EXPORTED -> "EXPORT"
                                    else -> "LOCAL"
                                },
                                when (sym.kind) {
                                    ElfSymbolKind.IMPORTED -> Orange
                                    ElfSymbolKind.EXPORTED -> Green
                                    else -> TextMuted
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SymbolRow(sym: ElfSymbolDetail) {
    PanelCard(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(sym.name, color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text("${hex(sym.address)} • ${sym.binding} • ${sym.type} • ${sym.visibility}", color = TextMuted, fontSize = 10.sp)
                Text("${sym.table} • section ${sym.sectionName} • size ${sym.size}", color = TextMuted, fontSize = 10.sp)
            }
            Badge(
                when (sym.kind) {
                    ElfSymbolKind.IMPORTED -> "IMPORT"
                    ElfSymbolKind.EXPORTED -> "EXPORT"
                    else -> "LOCAL"
                },
                when (sym.kind) {
                    ElfSymbolKind.IMPORTED -> Orange
                    ElfSymbolKind.EXPORTED -> Green
                    else -> TextMuted
                }
            )
        }
    }
}

@Composable
private fun DisassemblyTab(state: ElfUiState, viewModel: ElfAnalyzerViewModel) {
    val detail = state.selectedDetail
    if (detail == null) {
        LoadingDetail(state)
        return
    }
    val executable = remember(detail.sections) { detail.sections.filter { it.isExecutable } }
    val result = state.disassemblyResult
    val instructions = remember(result, state.disassemblyQuery) {
        val q = state.disassemblyQuery.trim()
        if (q.isEmpty()) result?.instructions.orEmpty()
        else result?.instructions.orEmpty().filter {
            it.mnemonic.contains(q, true) || it.operands.contains(q, true) || hex(it.address).contains(q, true)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (executable.isEmpty()) {
                Text("कोई executable section नहीं (SHF_EXECINSTR)", color = Orange, fontSize = 12.sp)
            } else {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    executable.forEach { section ->
                        FilterChip(
                            label = "${section.name} @ ${hex(section.address)}",
                            selected = state.disassemblySectionIndex == section.index,
                            onClick = { viewModel.selectSectionForDisassembly(section.index) }
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            SearchField(state.disassemblyQuery, "Instruction, register या address खोजें") { viewModel.setDisassemblyQuery(it) }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.isDisassembling) {
                    CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Disassembling...", color = TextMuted, fontSize = 11.sp)
                } else if (result != null) {
                    Text(
                        "${result.modeLabel} • ${result.sectionName} • ${instructions.size} instructions",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
                Spacer(Modifier.weight(1f))
                if (!com.decode.app.engine.elf.ElfDisassembler.isAvailable()) {
                    Badge("CAPSTONE UNAVAILABLE", Red)
                } else {
                    Badge("CAPSTONE", Green)
                }
            }
        }
        HorizontalDivider(color = Border)

        when {
            result?.error != null -> EmptyState("Disassembly उपलब्ध नहीं", result.error)
            state.isDisassembling -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent)
            }
            instructions.isEmpty() -> EmptyState("कोई instruction नहीं", "दूसरा section चुनें या search हटाएँ")
            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                items(instructions, key = { "${it.address}:${it.bytes}:${it.mnemonic}" }) { ins ->
                    InstructionRow(ins, state.disassemblyQuery)
                }
                if (result?.truncated == true) {
                    item {
                        Text(
                            "Output limit पहुँच गया — function चुनकर छोटा range देखें",
                            color = Orange,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstructionRow(instruction: DisassemblyInstruction, query: String) {
    val base = remember(instruction) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = Accent, fontFamily = FontFamily.Monospace, fontSize = 10.sp)) {
                append(hex(instruction.address).padEnd(12))
            }
            withStyle(SpanStyle(color = TextMuted, fontFamily = FontFamily.Monospace, fontSize = 9.sp)) {
                append(instruction.bytes.padEnd(26))
            }
            withStyle(
                SpanStyle(
                    color = if (instruction.mnemonic.startsWith("b")) Orange else Pink,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            ) {
                append(instruction.mnemonic.padEnd(9))
            }
            withStyle(SpanStyle(color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 11.sp)) {
                append(instruction.operands)
            }
        }
    }
    val text = if (query.isBlank()) base else {
        val ranges = Regex(Regex.escape(query), RegexOption.IGNORE_CASE)
            .findAll(base.text)
            .map { it.range }
            .toList()
        buildAnnotatedString {
            append(base)
            ranges.forEach { range ->
                addStyle(SpanStyle(background = Accent.copy(alpha = 0.35f), color = Color.White), range.first, range.last + 1)
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (instruction.mnemonic.startsWith("ret")) Panel.copy(alpha = 0.6f) else Color.Transparent)
            .padding(vertical = 2.dp)
    ) {
        Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PanelCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Border,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(11.dp))
            .border(1.dp, borderColor, RoundedCornerShape(11.dp))
            .padding(12.dp)
    ) {
        Column { content() }
    }
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = TextMuted,
            fontSize = 11.sp,
            modifier = Modifier.widthIn(min = 118.dp, max = 138.dp)
        )
        Text(
            text = value,
            color = TextMain,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun Badge(label: String, color: Color) {
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(5.dp))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(label, color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(if (selected) Accent.copy(alpha = 0.18f) else Panel, RoundedCornerShape(7.dp))
            .border(1.dp, if (selected) Accent else Border, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(label, color = if (selected) Accent else TextMuted, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun SearchField(value: String, hint: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text(hint, fontSize = 12.sp, color = TextMuted) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(17.dp)) },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear", tint = TextMuted, modifier = Modifier.size(15.dp))
                }
            }
        },
        textStyle = MaterialTheme.typography.bodySmall.copy(color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
        shape = RoundedCornerShape(8.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Panel,
            unfocusedContainerColor = Panel,
            focusedBorderColor = Accent,
            unfocusedBorderColor = Border,
            cursorColor = Accent
        )
    )
}

@Composable
private fun LoadingDetail(state: ElfUiState) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (state.isDetailLoading) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Accent)
                Spacer(Modifier.height(10.dp))
                Text("ELF details पढ़ी जा रही हैं...", color = TextMuted, fontSize = 12.sp)
            }
        } else {
            Text(state.detailError ?: "कोई library नहीं चुनी", color = TextMuted)
        }
    }
}

@Composable
private fun EmptyState(title: String, message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp)
        ) {
            Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(message, color = TextMuted, fontSize = 12.sp)
        }
    }
}

private fun hex(value: Long): String = "0x" + value.toString(16)

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
