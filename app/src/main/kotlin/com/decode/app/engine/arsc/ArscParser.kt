package com.decode.app.engine.arsc

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class ArscParser {

    data class ArscResult(
        val idToRef: Map<Int, String>,
        val valuesXmlFiles: Map<String, String>
    )

    private val libraryResourcePrefixes = listOf(
        "abc_",
        "mtrl_",
        "m3_",
        "design_",
        "material_",
        "androidx_",
        "notification_",
        "status_bar_",
        "appcompat_",
        "cardview_",
        "recyclerview_",
        "fastscroll_",
        "item_touch_helper_",
        "view_tree_",
        "nav_controller_",
        "common_google_play_services_",
        "fcm_",
        "firebase_",
        "gms_",
        "google_",
        "googleg_",
        "exo_",
        "ucrop_",
        "glide_",
        "coil_",
        "tooltip_",
        "switch_thumb_",
        "highlighted_text_",
        "dim_foreground_",
        "bright_foreground_",
        "ripple_material_",
        "secondary_text_",
        "primary_text_",
        "primary_dark_material_",
        "primary_material_",
        "accent_material_",
        "background_floating_material_",
        "background_material_",
        "button_material_",
        "error_color_material_",
        "foreground_material_",
        "hint_foreground_material_"
    )

    private val libraryExactNames = setOf(
        "config_tooltipAnimTime",
        "status_bar_notification_info_maxnum",
        "status_bar_notification_info_overflow",
        "cancel_button_image_alpha",
        "app_bar_elevation_anim_duration",
        "bottom_sheet_slide_duration",
        "hide_password_duration",
        "show_password_duration",
        "error_stroke_color",
        "focused_stroke_color",
        "default_stroke_color"
    )

    private val libraryStylePrefixes = listOf(
        "Base.",
        "Platform.",
        "Widget.AppCompat",
        "Widget.MaterialComponents",
        "Widget.Material3",
        "Widget.Design",
        "Widget.Support",
        "TextAppearance.AppCompat",
        "TextAppearance.MaterialComponents",
        "TextAppearance.Material3",
        "TextAppearance.Design",
        "TextAppearance.Compat",
        "Theme.AppCompat",
        "Theme.MaterialComponents",
        "Theme.Material3",
        "ThemeOverlay.AppCompat",
        "ThemeOverlay.MaterialComponents",
        "ThemeOverlay.Material3",
        "ShapeAppearance.",
        "ShapeAppearanceOverlay.",
        "Animation.AppCompat",
        "Animation.Design",
        "AlertDialog.AppCompat",
        "RtlOverlay.",
        "CardView",
        "Preference"
    )

    private val libraryAttrPrefixes = listOf(
        "abc_", "mtrl_", "m3_", "material", "design", "actionBar", "actionMenu",
        "actionMode", "actionOverflow", "actionViewClass", "activityChooser",
        "alertDialog", "allowStacking", "alpha", "altSrc", "ambientEnabled",
        "animate", "appBar", "applyMotionScene", "arcMode", "arrowHeadLength",
        "arrowShaftLength", "attributeName", "autoComplete", "autoShowKeyboard",
        "autoSize", "autoTransition", "background", "badge", "barLength",
        "barrier", "behavior_", "borderWidth", "borderlessButtonStyle",
        "bottomAppBar", "bottomNavigation", "bottomSheet", "boxBackground",
        "boxCollapsed", "boxCornerRadius", "boxStroke", "brightness",
        "buttonBar", "buttonCompat", "buttonGravity", "buttonIconDimen",
        "buttonPanelSideLayout", "buttonSize", "buttonStyle", "buttonTint",
        "camera", "cardBackgroundColor", "cardCornerRadius", "cardElevation",
        "cardMaxElevation", "cardPreventCornerOverlap", "cardUseCompatPadding",
        "carousel_", "chainUseRtl", "checkMark", "checkboxStyle", "checkedButton",
        "checkedChip", "checkedIcon", "checkedState", "chip", "circleRadius",
        "circularflow_", "clearTop", "clickAction", "clockFace", "clockHand",
        "clockNumber", "closeIcon", "closeItemLayout", "collapseContentDescription",
        "collapseIcon", "collapsedSize", "collapsedTitle", "collapsingToolbar",
        "colorAccent", "colorBackground", "colorButtonNormal", "colorContainer",
        "colorControl", "colorError", "colorOn", "colorOutline", "colorPrimary",
        "colorSecondary", "colorSurface", "colorSwitchThumbNormal", "commitIcon",
        "compatShadowEnabled", "constraint", "contentDescription", "contentInset",
        "contentPadding", "contentScrim", "contrast", "controlBackground",
        "coordinatorLayoutStyle", "cornerFamily", "cornerRadius", "cornerSize",
        "counter", "crossfade", "currentState", "curveFit", "customBoolean",
        "customColor", "customDimension", "customFloat", "customInteger",
        "customPixelDimension", "customReference", "customString", "dayInvalidStyle",
        "daySelectedStyle", "dayStyle", "dayTodayStyle", "defaultDuration",
        "defaultNavHost", "defaultQueryHint", "defaultState", "deltaPolar",
        "deriveConstraintsFrom", "dialogCornerRadius", "dialogPreferredPadding",
        "dialogTheme", "direction", "displayOptions", "divider", "dragDirection",
        "dragScale", "dragThreshold", "drawPath", "drawerArrowStyle",
        "drawerLayoutStyle", "dropDown", "dropdown", "duration", "editText",
        "elevation", "emojiCompatEnabled", "enableEdgeToEdge", "enabled",
        "endIcon", "enforceMaterialTheme", "enforceTextAppearance",
        "ensureMinTouchTargetSize", "enterAnim", "errorAccessibilityLabel",
        "errorContentDescription", "errorEnabled", "errorIcon", "errorShown",
        "errorText", "exitAnim", "expandActivityOverflow", "expanded",
        "extendMotionSpec", "extendedFloatingActionButton", "fabAlignmentMode",
        "fabAnimationMode", "fabCradle", "fabCustomSize", "fabSize", "fastScroll",
        "firstBaselineToTopHeight", "floatingActionButton", "flow_", "font",
        "foregroundInsidePadding", "framePosition", "gapBetweenBars",
        "gestureInsetBottomIgnored", "goIcon", "graph", "guidelineUseRtl",
        "haloColor", "haloRadius", "headerLayout", "height", "helperText",
        "hideAnimationBehavior", "hideMotionSpec", "hideOnContentScroll",
        "hideOnScroll", "hintAnimationEnabled", "hintEnabled", "hintText",
        "homeAsUpIndicator", "homeLayout", "hoveredFocusedTranslationZ", "icon",
        "imageAspectRatio", "imageButtonStyle", "indeterminateProgressStyle",
        "indicatorColor", "indicatorDirection", "indicatorInset", "indicatorSize",
        "initialActivityCount", "insetForeground", "isLightTheme", "isMaterial3",
        "itemActiveIndicator", "itemBackground", "itemFillColor",
        "itemHorizontal", "itemIcon", "itemMaxLines", "itemMinHeight",
        "itemPadding", "itemRippleColor", "itemShape", "itemSpacing",
        "itemStroke", "itemText", "itemVerticalPadding", "keyPositionType",
        "keyboardIcon", "keylines", "lStar", "labelBehavior", "labelStyle",
        "labelVisibilityMode", "lastBaselineToBottomHeight", "latLngBounds",
        "layoutDescription", "layoutDuringTransition", "layoutManager", "layout_",
        "liftOnScroll", "limitBoundsTo", "lineHeight", "lineSpacing",
        "listChoice", "listDivider", "listItemLayout", "listLayout",
        "listMenuViewStyle", "listPopupWindowStyle", "listPreferredItem",
        "logo", "lottie_", "mapType", "marginHorizontal", "marginLeftSystem",
        "marginRightSystem", "marginTopSystem", "maxAcceleration",
        "maxActionInlineWidth", "maxButtonHeight", "maxCharacterCount",
        "maxHeight", "maxImageSize", "maxLines", "maxVelocity", "maxWidth",
        "measureWithLargestChild", "menu", "minHeight", "minHideDelay",
        "minSeparation", "minTouchTargetSize", "minWidth", "mock_", "motion",
        "moveWhenScrollAtTop", "multiChoiceItemLayout", "navGraph",
        "navigationContentDescription", "navigationIcon", "navigationMode",
        "navigationRailStyle", "navigationViewStyle", "nestedScroll", "nullable",
        "number", "numericModifiers", "onCross", "onHide", "onNegativeCross",
        "onPositiveCross", "onShow", "onTouchUp", "ordering", "overlapAnchor",
        "overlay", "paddingBottom", "paddingEnd", "paddingLeft", "paddingRight",
        "paddingStart", "paddingTop", "panelBackground", "panelMenuList",
        "passwordToggle", "pathMotionArc", "percentHeight", "percentWidth",
        "percentX", "percentY", "perpendicularPath_", "pivotAnchor",
        "placeholderActivityName", "placeholderText", "popEnterAnim",
        "popExitAnim", "popUpTo", "popupMenu", "popupTheme", "popupWindowStyle",
        "prefixText", "preserveIconSpacing", "pressedTranslationZ", "progressBar",
        "queryBackground", "queryHint", "queryPatterns", "radioButtonStyle",
        "rangeFillColor", "ratingBarStyle", "recyclerViewStyle", "region_",
        "removeEmbeddedFabElevation", "reverseLayout", "rippleColor",
        "rotationCenterId", "round", "saturation", "scaleFromTextSize",
        "scopeUris", "scrimAnimationDuration", "scrimBackground",
        "scrimVisibleHeightTrigger", "searchHintIcon", "searchIcon",
        "searchViewStyle", "secondaryActivity", "seekBarStyle",
        "selectableItemBackground", "selectionRequired", "shapeAppearance",
        "shortcutMatchRequired", "showAnimationBehavior", "showAsAction",
        "showDivider", "showMotionSpec", "showPaths", "showText", "showTitle",
        "shrinkMotionSpec", "simpleItemLayout", "simpleItems",
        "singleChoiceItemLayout", "singleLine", "singleSelection", "sizePercent",
        "sliderStyle", "snackbar", "spanCount", "spinBars", "spinnerDropDown",
        "spinnerStyle", "splitLayoutDirection", "splitMin", "splitRatio",
        "splitTrack", "srcCompat", "stackFromEnd", "startIcon", "state_",
        "statusBarBackground", "statusBarForeground", "statusBarScrim",
        "strokeColor", "strokeWidth", "subMenuArrow", "submitBackground",
        "subtitle", "suffixText", "suggestionRowLayout", "swipeRefreshLayout",
        "switchMinWidth", "switchPadding", "switchStyle", "switchText",
        "tabBackground", "tabContentStart", "tabGravity", "tabIconTint",
        "tabIndicator", "tabInlineLabel", "tabMaxWidth", "tabMinWidth",
        "tabMode", "tabPadding", "tabRippleColor", "tabSelectedText",
        "tabStyle", "tabText", "tabUnboundedRipple", "targetId", "targetPackage",
        "textAllCaps", "textAppearance", "textColorAlertDialog",
        "textColorSearchUrl", "textEndPadding", "textInput", "textLocale",
        "textOutline", "textStartPadding", "theme", "thickness", "thumbColor",
        "thumbElevation", "thumbIcon", "thumbRadius", "thumbStroke",
        "thumbTextPadding", "thumbTint", "tickColor", "tickMark", "tickVisible",
        "tint", "title", "toolbarId", "toolbarNavigationButtonStyle",
        "toolbarStyle", "tooltip", "topInsetScrimEnabled", "touchAnchor",
        "touchRegionId", "track", "transitionDisable", "transitionEasing",
        "transitionPathRotate", "ttcIndex", "uiCompass", "uiMapToolbar",
        "uiRotateGestures", "uiScrollGestures", "uiTiltGestures",
        "uiZoomControls", "uiZoomGestures", "uri", "useCompatPadding",
        "useMaterialThemeColors", "useViewLifecycle", "valueFrom", "valueTo",
        "valueType", "values", "verticalOffset", "viewInflaterClass",
        "visibilityMode", "voiceIcon", "warmth", "waveDecay", "waveOffset",
        "wavePeriod", "wavePhase", "waveShape", "windowActionBar",
        "windowActionModeOverlay", "windowFixedHeight", "windowFixedWidth",
        "windowMinWidth", "windowNoTitle", "yearSelectedStyle", "yearStyle",
        "yearTodayStyle", "zOrderOnTop", "SharedValue", "SharedValueId"
    )

    private val androidFrameworkAttrs = mapOf(
        0x01010000 to "android:theme",
        0x01010001 to "android:label",
        0x01010002 to "android:icon",
        0x01010003 to "android:name",
        0x0101000e to "android:enabled",
        0x0101000f to "android:debuggable",
        0x01010010 to "android:exported",
        0x01010030 to "android:colorForeground",
        0x01010031 to "android:colorBackground",
        0x01010054 to "android:windowBackground",
        0x01010056 to "android:windowNoTitle",
        0x01010057 to "android:windowIsFloating",
        0x01010058 to "android:windowIsTranslucent",
        0x0101005e to "android:windowFullscreen",
        0x01010095 to "android:textSize",
        0x01010096 to "android:typeface",
        0x01010097 to "android:textStyle",
        0x01010098 to "android:textColor",
        0x010100af to "android:gravity",
        0x010100c4 to "android:orientation",
        0x010100d0 to "android:id",
        0x010100d4 to "android:background",
        0x010100d5 to "android:padding",
        0x010100d6 to "android:paddingLeft",
        0x010100d7 to "android:paddingTop",
        0x010100d8 to "android:paddingRight",
        0x010100d9 to "android:paddingBottom",
        0x010100dc to "android:visibility",
        0x010100e5 to "android:clickable",
        0x010100f4 to "android:layout_width",
        0x010100f5 to "android:layout_height",
        0x010100f6 to "android:layout_margin",
        0x010100f7 to "android:layout_marginLeft",
        0x010100f8 to "android:layout_marginTop",
        0x010100f9 to "android:layout_marginRight",
        0x010100fa to "android:layout_marginBottom",
        0x01010119 to "android:src",
        0x0101014f to "android:text",
        0x01010150 to "android:hint",
        0x01010181 to "android:layout_weight",
        0x0101020d to "android:windowAnimationStyle",
        0x0101021f to "android:windowActionBar",
        0x010103af to "android:hardwareAccelerated",
        0x010103f2 to "android:fontFamily",
        0x01010433 to "android:colorPrimary",
        0x01010434 to "android:colorPrimaryDark",
        0x01010435 to "android:colorAccent",
        0x01010451 to "android:statusBarColor",
        0x01010452 to "android:navigationBarColor",
        0x010104ec to "android:roundIcon"
    )

    private val androidFrameworkRefs = mapOf(
        0x0106000b to "@android:color/white",
        0x0106000c to "@android:color/black",
        0x0106000d to "@android:color/transparent",
        0x0106000e to "@android:color/background_dark",
        0x0106000f to "@android:color/background_light",
        0x01040000 to "@android:string/cancel",
        0x0104000a to "@android:string/ok",
        0x0104000e to "@android:string/yes",
        0x01040009 to "@android:string/no",
        0x01030005 to "@android:style/Theme",
        0x01030006 to "@android:style/Theme.NoTitleBar",
        0x01030007 to "@android:style/Theme.NoTitleBar.Fullscreen",
        0x0103000a to "@android:style/Theme.Dialog",
        0x01030010 to "@android:style/Theme.Translucent",
        0x01030011 to "@android:style/Theme.Translucent.NoTitleBar",
        0x0103006b to "@android:style/Theme.Holo",
        0x0103006e to "@android:style/Theme.Holo.Light",
        0x01030128 to "@android:style/Theme.DeviceDefault",
        0x01030224 to "@android:style/Theme.Material",
        0x01030237 to "@android:style/Theme.Material.Light"
    )

    private data class RawComplexEntry(
        val typeName: String,
        val keyName: String,
        val parentId: Int,
        val items: List<Triple<Int, Int, Int>> // (nameId, valType, valData)
    )

    fun parse(bytes: ByteArray): ArscResult {
        val idToRef = HashMap<Int, String>(androidFrameworkRefs)
        val stringsXml = linkedMapOf<String, String>()
        val colorsXml = linkedMapOf<String, String>()
        val boolsXml = linkedMapOf<String, String>()
        val integersXml = linkedMapOf<String, String>()
        val dimensXml = linkedMapOf<String, String>()
        val fractionsXml = linkedMapOf<String, String>()
        val idsXml = linkedSetOf<String>()
        val customAttrsFormat = linkedMapOf<String, String>()
        val rawComplexEntries = mutableListOf<RawComplexEntry>()
        val seenComplexKeys = HashSet<String>()
        var globalStrings: List<String> = emptyList()

        try {
            if (bytes.size < 12) return ArscResult(idToRef, emptyMap())
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val rootType = buf.getShort(0).toInt() and 0xFFFF
            if (rootType != 0x0002) return ArscResult(idToRef, emptyMap())

            val rootHeaderSize = buf.getShort(2).toInt() and 0xFFFF
            val totalSize = buf.getInt(4).coerceAtMost(bytes.size)
            var offset = rootHeaderSize

            while (offset + 8 <= totalSize) {
                val chunkType = buf.getShort(offset).toInt() and 0xFFFF
                val headerSize = buf.getShort(offset + 2).toInt() and 0xFFFF
                val chunkSize = buf.getInt(offset + 4)
                if (chunkSize < 8 || offset + chunkSize > totalSize) break

                when (chunkType) {
                    0x0001 -> {
                        globalStrings = parseStringPool(bytes, offset, chunkSize)
                    }
                    0x0200 -> {
                        if (offset + 284 <= totalSize) {
                            val pkgId = buf.getInt(offset + 8)
                            val typeStringsRel = buf.getInt(offset + 268)
                            val keyStringsRel = buf.getInt(offset + 276)

                            val typeStrings = if (typeStringsRel > 0 && offset + typeStringsRel + 8 <= offset + chunkSize) {
                                val tSize = buf.getInt(offset + typeStringsRel + 4)
                                parseStringPool(bytes, offset + typeStringsRel, tSize)
                            } else emptyList()

                            val keyStrings = if (keyStringsRel > 0 && offset + keyStringsRel + 8 <= offset + chunkSize) {
                                val kSize = buf.getInt(offset + keyStringsRel + 4)
                                parseStringPool(bytes, offset + keyStringsRel, kSize)
                            } else emptyList()

                            var subOffset = offset + headerSize
                            val pkgEnd = offset + chunkSize
                            while (subOffset + 8 <= pkgEnd) {
                                val subType = buf.getShort(subOffset).toInt() and 0xFFFF
                                val subHeader = buf.getShort(subOffset + 2).toInt() and 0xFFFF
                                val subSize = buf.getInt(subOffset + 4)
                                if (subSize < 8 || subOffset + subSize > pkgEnd) break

                                if (subType == 0x0201 && subOffset + 20 <= pkgEnd) {
                                    val typeId = bytes[subOffset + 8].toInt() and 0xFF
                                    val typeFlags = bytes[subOffset + 9].toInt() and 0xFF
                                    val isSparse = (typeFlags and 0x01) != 0
                                    val isOffset16 = (typeFlags and 0x02) != 0

                                    val entryCount = buf.getInt(subOffset + 12)
                                    val entriesStartRel = buf.getInt(subOffset + 16)
                                    val typeName = typeStrings.getOrNull(typeId - 1) ?: "type_$typeId"
                                    val offsetsBase = subOffset + subHeader
                                    val entriesBase = subOffset + entriesStartRel
                                    val subEnd = subOffset + subSize

                                    val safeCount = entryCount.coerceIn(0, 150000)
                                    for (i in 0 until safeCount) {
                                        val entryIdx: Int
                                        val entryRel: Int

                                        if (isSparse) {
                                            // Sparse encoding: [uint16 entryIndex, uint16 offsetDiv4]
                                            if (offsetsBase + i * 4 + 4 > subEnd) break
                                            entryIdx = buf.getShort(offsetsBase + i * 4).toInt() and 0xFFFF
                                            val off16 = buf.getShort(offsetsBase + i * 4 + 2).toInt() and 0xFFFF
                                            if (off16 == 0xFFFF) continue
                                            entryRel = off16 * 4
                                        } else if (isOffset16) {
                                            // Offset16 encoding: [uint16 offsetDiv4]
                                            if (offsetsBase + i * 2 + 2 > subEnd) break
                                            entryIdx = i
                                            val off16 = buf.getShort(offsetsBase + i * 2).toInt() and 0xFFFF
                                            if (off16 == 0xFFFF) continue
                                            entryRel = off16 * 4
                                        } else {
                                            // Standard 32-bit offset
                                            if (offsetsBase + i * 4 + 4 > subEnd) break
                                            entryIdx = i
                                            entryRel = buf.getInt(offsetsBase + i * 4)
                                            if (entryRel == -1) continue
                                        }

                                        val entryPos = entriesBase + entryRel
                                        if (entryPos < entriesBase || entryPos + 8 > subEnd) continue

                                        val firstWord = buf.getShort(entryPos).toInt() and 0xFFFF
                                        val entryFlags = buf.getShort(entryPos + 2).toInt() and 0xFFFF
                                        val isCompact = (entryFlags and 0x0008) != 0

                                        val keyIdx: Int
                                        val isComplex: Boolean
                                        val valType: Int
                                        val valData: Int
                                        val entryHeaderSize: Int

                                        if (isCompact) {
                                            // Compact entry (8 bytes total): keyIdx in firstWord, value in +4..+8
                                            keyIdx = firstWord
                                            isComplex = false
                                            entryHeaderSize = 8
                                            valType = (entryFlags shr 8) and 0xFF
                                            valData = buf.getInt(entryPos + 4)
                                        } else {
                                            entryHeaderSize = firstWord
                                            keyIdx = buf.getInt(entryPos + 4)
                                            isComplex = (entryFlags and 0x0001) != 0
                                            if (!isComplex && entryPos + 16 <= subEnd) {
                                                valType = bytes[entryPos + 11].toInt() and 0xFF
                                                valData = buf.getInt(entryPos + 12)
                                            } else {
                                                valType = 0
                                                valData = 0
                                            }
                                        }

                                        val rawKey = keyStrings.getOrNull(keyIdx) ?: "res_${typeName}_$entryIdx"
                                        val cleanKey = sanitizeResourceName(rawKey, entryIdx)
                                        val resId = (pkgId shl 24) or (typeId shl 16) or (entryIdx and 0xFFFF)

                                        if (!idToRef.containsKey(resId)) {
                                            idToRef[resId] = "@$typeName/$cleanKey"
                                        }

                                        if (isLibraryResource(cleanKey, typeName)) {
                                            continue
                                        }

                                        if (!isComplex && (isCompact || entryPos + 16 <= subEnd)) {
                                            when (typeName) {
                                                "string" -> {
                                                    if (valType == 0x03 && !stringsXml.containsKey(cleanKey)) {
                                                        stringsXml[cleanKey] = globalStrings.getOrNull(valData) ?: ""
                                                    }
                                                }
                                                "color" -> {
                                                    if (valType in 0x1C..0x1F && !colorsXml.containsKey(cleanKey)) {
                                                        colorsXml[cleanKey] = formatColor(valType, valData)
                                                    } else if (valType == 0x01 && !colorsXml.containsKey(cleanKey)) {
                                                        colorsXml[cleanKey] = idToRef[valData] ?: String.format("@0x%08x", valData)
                                                    }
                                                }
                                                "bool" -> {
                                                    if (valType == 0x12 && !boolsXml.containsKey(cleanKey)) {
                                                        boolsXml[cleanKey] = if (valData != 0) "true" else "false"
                                                    }
                                                }
                                                "integer" -> {
                                                    if ((valType == 0x10 || valType == 0x11) && !integersXml.containsKey(cleanKey)) {
                                                        integersXml[cleanKey] = if (valType == 0x11) {
                                                            String.format("0x%x", valData)
                                                        } else {
                                                            valData.toString()
                                                        }
                                                    }
                                                }
                                                "dimen" -> {
                                                    if (valType == 0x05 && !dimensXml.containsKey(cleanKey)) {
                                                        dimensXml[cleanKey] = decodeComplexValue(valData, isFraction = false)
                                                    } else if (valType == 0x04 && !dimensXml.containsKey(cleanKey)) {
                                                        dimensXml[cleanKey] = "${java.lang.Float.intBitsToFloat(valData)}dp"
                                                    }
                                                }
                                                "fraction" -> {
                                                    if (valType == 0x06 && !fractionsXml.containsKey(cleanKey)) {
                                                        fractionsXml[cleanKey] = decodeComplexValue(valData, isFraction = true)
                                                    }
                                                }
                                                "id" -> {
                                                    idsXml.add(cleanKey)
                                                }
                                                "attr" -> {
                                                    if (!customAttrsFormat.containsKey(cleanKey)) {
                                                        customAttrsFormat[cleanKey] = decodeAttrFormat(valData)
                                                    }
                                                }
                                            }
                                        } else if (isComplex && entryPos + entryHeaderSize + 8 <= subEnd) {
                                            val complexKey = "$typeName:$cleanKey"
                                            if (seenComplexKeys.add(complexKey)) {
                                                val parentId = buf.getInt(entryPos + entryHeaderSize)
                                                val bagCount = buf.getInt(entryPos + entryHeaderSize + 4)
                                                    .coerceIn(0, 10000)
                                                var bagPos = entryPos + entryHeaderSize + 8
                                                val bagItems = ArrayList<Triple<Int, Int, Int>>(bagCount)

                                                for (b in 0 until bagCount) {
                                                    if (bagPos + 12 > subEnd) break
                                                    val itemNameId = buf.getInt(bagPos)
                                                    val itemValType = bytes[bagPos + 7].toInt() and 0xFF
                                                    val itemValData = buf.getInt(bagPos + 8)
                                                    bagItems.add(Triple(itemNameId, itemValType, itemValData))
                                                    bagPos += 12
                                                }

                                                rawComplexEntries.add(
                                                    RawComplexEntry(
                                                        typeName = typeName,
                                                        keyName = cleanKey,
                                                        parentId = parentId,
                                                        items = bagItems
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                                subOffset += subSize
                            }
                        }
                    }
                }
                offset += chunkSize
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        val valuesXmlFiles = buildValuesXmlFiles(
            stringsXml = stringsXml,
            colorsXml = colorsXml,
            boolsXml = boolsXml,
            integersXml = integersXml,
            dimensXml = dimensXml,
            fractionsXml = fractionsXml,
            idsXml = idsXml,
            customAttrsFormat = customAttrsFormat,
            rawComplexEntries = rawComplexEntries,
            globalStrings = globalStrings,
            idToRef = idToRef
        )

        return ArscResult(
            idToRef = idToRef,
            valuesXmlFiles = valuesXmlFiles
        )
    }

    private fun buildValuesXmlFiles(
        stringsXml: Map<String, String>,
        colorsXml: Map<String, String>,
        boolsXml: Map<String, String>,
        integersXml: Map<String, String>,
        dimensXml: Map<String, String>,
        fractionsXml: Map<String, String>,
        idsXml: Set<String>,
        customAttrsFormat: Map<String, String>,
        rawComplexEntries: List<RawComplexEntry>,
        globalStrings: List<String>,
        idToRef: Map<Int, String>
    ): Map<String, String> {
        val result = linkedMapOf<String, String>()

        if (stringsXml.isNotEmpty()) {
            result["res/values/strings.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((k, v) in stringsXml) {
                    append("    <string name=\"$k\">${escapeStringXmlValue(v)}</string>\n")
                }
                append("</resources>\n")
            }
        }

        if (colorsXml.isNotEmpty()) {
            result["res/values/colors.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((k, v) in colorsXml) {
                    append("    <color name=\"$k\">$v</color>\n")
                }
                append("</resources>\n")
            }
        }

        if (boolsXml.isNotEmpty()) {
            result["res/values/bools.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((k, v) in boolsXml) {
                    append("    <bool name=\"$k\">$v</bool>\n")
                }
                append("</resources>\n")
            }
        }

        if (integersXml.isNotEmpty()) {
            result["res/values/integers.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((k, v) in integersXml) {
                    append("    <integer name=\"$k\">$v</integer>\n")
                }
                append("</resources>\n")
            }
        }

        if (dimensXml.isNotEmpty()) {
            result["res/values/dimens.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((k, v) in dimensXml) {
                    append("    <dimen name=\"$k\">$v</dimen>\n")
                }
                append("</resources>\n")
            }
        }

        if (fractionsXml.isNotEmpty()) {
            result["res/values/fractions.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((k, v) in fractionsXml) {
                    append("    <fraction name=\"$k\">$v</fraction>\n")
                }
                append("</resources>\n")
            }
        }

        if (idsXml.isNotEmpty()) {
            result["res/values/ids.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for (idName in idsXml) {
                    append("    <item type=\"id\" name=\"$idName\" />\n")
                }
                append("</resources>\n")
            }
        }

        // Complex entries को अलग-अलग फाइलों में बाँटें
        val styles = rawComplexEntries.filter { it.typeName == "style" }
        if (styles.isNotEmpty()) {
            result["res/values/styles.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for (style in styles) {
                    val parentAttr = if (style.parentId != 0) {
                        val parentRef = resolveReferenceForStyleParent(style.parentId, idToRef)
                        if (parentRef.isNotEmpty()) " parent=\"$parentRef\"" else ""
                    } else ""
                    append("    <style name=\"${style.keyName}\"$parentAttr>\n")
                    for ((nameId, vType, vData) in style.items) {
                        val itemName = resolveAttrItemName(nameId, idToRef)
                        val itemVal = formatAnyTypedValue(vType, vData, globalStrings, idToRef)
                        append("        <item name=\"$itemName\">${escapeXmlText(itemVal)}</item>\n")
                    }
                    append("    </style>\n")
                }
                append("</resources>\n")
            }
        }

        val arrays = rawComplexEntries.filter { it.typeName == "array" }
        if (arrays.isNotEmpty()) {
            result["res/values/arrays.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for (arr in arrays) {
                    val allStrings = arr.items.isNotEmpty() && arr.items.all { it.second == 0x03 }
                    val allInts = arr.items.isNotEmpty() && arr.items.all { it.second == 0x10 || it.second == 0x11 }
                    val tag = when {
                        allStrings -> "string-array"
                        allInts -> "integer-array"
                        else -> "array"
                    }
                    append("    <$tag name=\"${arr.keyName}\">\n")
                    for ((_, vType, vData) in arr.items) {
                        val itemVal = formatAnyTypedValue(vType, vData, globalStrings, idToRef)
                        append("        <item>${escapeXmlText(itemVal)}</item>\n")
                    }
                    append("    </$tag>\n")
                }
                append("</resources>\n")
            }
        }

        val plurals = rawComplexEntries.filter { it.typeName == "plurals" }
        if (plurals.isNotEmpty()) {
            result["res/values/plurals.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for (pl in plurals) {
                    append("    <plurals name=\"${pl.keyName}\">\n")
                    for ((qId, vType, vData) in pl.items) {
                        val quantity = when (qId) {
                            0x01000004 -> "other"
                            0x01000005 -> "zero"
                            0x01000006 -> "one"
                            0x01000007 -> "two"
                            0x01000008 -> "few"
                            0x01000009 -> "many"
                            else -> "other"
                        }
                        val itemVal = formatAnyTypedValue(vType, vData, globalStrings, idToRef)
                        append("        <item quantity=\"$quantity\">${escapeStringXmlValue(itemVal)}</item>\n")
                    }
                    append("    </plurals>\n")
                }
                append("</resources>\n")
            }
        }

        val complexAttrs = rawComplexEntries.filter { it.typeName == "attr" }
        if (customAttrsFormat.isNotEmpty() || complexAttrs.isNotEmpty()) {
            result["res/values/attrs.xml"] = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((attrName, fmt) in customAttrsFormat) {
                    if (complexAttrs.none { it.keyName == attrName }) {
                        val fmtAttr = if (fmt.isNotEmpty()) " format=\"$fmt\"" else ""
                        append("    <attr name=\"$attrName\"$fmtAttr />\n")
                    }
                }
                for (cAttr in complexAttrs) {
                    val formatItem = cAttr.items.firstOrNull { it.first == 0x01000000 }
                    val fmtStr = if (formatItem != null) decodeAttrFormat(formatItem.third) else ""
                    val fmtAttr = if (fmtStr.isNotEmpty()) " format=\"$fmtStr\"" else ""
                    val enumOrFlags = cAttr.items.filter { it.first != 0x01000000 }
                    if (enumOrFlags.isEmpty()) {
                        append("    <attr name=\"${cAttr.keyName}\"$fmtAttr />\n")
                    } else {
                        val isFlag = (formatItem?.third ?: 0) and 0x0002 != 0
                        val childTag = if (isFlag) "flag" else "enum"
                        append("    <attr name=\"${cAttr.keyName}\"$fmtAttr>\n")
                        for ((childId, _, childVal) in enumOrFlags) {
                            val childName = idToRef[childId]?.substringAfter('/') ?: String.format("val_%x", childId)
                            append("        <$childTag name=\"$childName\" value=\"$childVal\" />\n")
                        }
                        append("    </attr>\n")
                    }
                }
                append("</resources>\n")
            }
        }

        return result
    }

    private fun parseStringPool(bytes: ByteArray, chunkStart: Int, chunkSize: Int): List<String> {
        if (chunkStart + 28 > bytes.size) return emptyList()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val stringCount = buf.getInt(chunkStart + 8).coerceIn(0, 300000)
        val flags = buf.getInt(chunkStart + 16)
        val stringsStartRel = buf.getInt(chunkStart + 20)
        val isUtf8 = (flags and 0x00000100) != 0

        val offsetsBase = chunkStart + 28
        val dataBase = chunkStart + stringsStartRel
        val chunkEnd = (chunkStart + chunkSize).coerceAtMost(bytes.size)
        val list = ArrayList<String>(stringCount)

        for (i in 0 until stringCount) {
            if (offsetsBase + i * 4 + 4 > chunkEnd) break
            val rel = buf.getInt(offsetsBase + i * 4)
            var pos = dataBase + rel
            if (pos < dataBase || pos >= chunkEnd) {
                list.add("")
                continue
            }

            try {
                if (isUtf8) {
                    // 1) UTF-16 char length (1 या 2 बाइट)
                    val u16 = bytes[pos++].toInt() and 0xFF
                    if ((u16 and 0x80) != 0 && pos < chunkEnd) pos++

                    // 2) असली UTF-8 byte length (1 या 2 बाइट)
                    if (pos >= chunkEnd) {
                        list.add("")
                        continue
                    }
                    var byteLen = bytes[pos++].toInt() and 0xFF
                    if ((byteLen and 0x80) != 0 && pos < chunkEnd) {
                        byteLen = ((byteLen and 0x7F) shl 8) or (bytes[pos++].toInt() and 0xFF)
                    }

                    if (byteLen <= 0 || pos + byteLen > chunkEnd) {
                        list.add("")
                    } else {
                        list.add(String(bytes, pos, byteLen, Charsets.UTF_8))
                    }
                } else {
                    if (pos + 2 > chunkEnd) {
                        list.add("")
                        continue
                    }
                    var charLen = buf.getShort(pos).toInt() and 0xFFFF
                    pos += 2
                    if ((charLen and 0x8000) != 0 && pos + 2 <= chunkEnd) {
                        charLen = ((charLen and 0x7FFF) shl 16) or (buf.getShort(pos).toInt() and 0xFFFF)
                        pos += 2
                    }
                    val byteLen = charLen * 2
                    if (byteLen <= 0 || pos + byteLen > chunkEnd) {
                        list.add("")
                    } else {
                        list.add(String(bytes, pos, byteLen, Charsets.UTF_16LE))
                    }
                }
            } catch (_: Exception) {
                list.add("")
            }
        }
        return list
    }

    private fun isLibraryResource(name: String, typeName: String): Boolean {
        if (name in libraryExactNames) return true
        if (libraryResourcePrefixes.any { name.startsWith(it) }) return true
        if (typeName == "style" && libraryStylePrefixes.any { name.startsWith(it) }) return true
        if (typeName == "attr" && libraryAttrPrefixes.any { name.startsWith(it) }) return true
        return false
    }

    private fun sanitizeResourceName(raw: String, fallbackIdx: Int): String {
        if (raw.isBlank()) return "res_$fallbackIdx"
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                if (ch.isLetterOrDigit() || ch == '_' || ch == '.') append(ch) else append('_')
            }
        }
        return when {
            cleaned.isEmpty() -> "res_$fallbackIdx"
            cleaned.first().isDigit() -> "_$cleaned"
            else -> cleaned
        }
    }

    private fun formatColor(valType: Int, valData: Int): String {
        return when (valType) {
            0x1d -> String.format(Locale.US, "#%06X", valData and 0xFFFFFF)
            0x1f -> String.format(Locale.US, "#%03X", valData and 0xFFF)
            else -> String.format(Locale.US, "#%08X", valData)
        }
    }

    private fun decodeComplexValue(data: Int, isFraction: Boolean): String {
        val radixShifts = intArrayOf(23, 16, 8, 0)
        val mantissa = (data and 0xFFFFFF00.toInt()).toFloat() / (1 shl radixShifts[(data shr 4) and 0x3])
        val unitIdx = data and 0xF
        val unit = if (isFraction) {
            if (unitIdx == 1) "%p" else "%"
        } else {
            when (unitIdx) {
                0 -> "px"
                1 -> "dp"
                2 -> "sp"
                3 -> "pt"
                4 -> "in"
                5 -> "mm"
                else -> "dp"
            }
        }
        val num = if (mantissa % 1.0f == 0f) mantissa.toInt().toString() else String.format(Locale.US, "%.2f", mantissa)
        return "$num$unit"
    }

    private fun decodeAttrFormat(flags: Int): String {
        val parts = mutableListOf<String>()
        if ((flags and 0x0001) != 0) parts.add("reference")
        if ((flags and 0x0002) != 0) parts.add("string")
        if ((flags and 0x0004) != 0) parts.add("integer")
        if ((flags and 0x0008) != 0) parts.add("boolean")
        if ((flags and 0x0010) != 0) parts.add("color")
        if ((flags and 0x0020) != 0) parts.add("float")
        if ((flags and 0x0040) != 0) parts.add("dimension")
        if ((flags and 0x0080) != 0) parts.add("fraction")
        if ((flags and 0x00010000) != 0) parts.add("enum")
        if ((flags and 0x00020000) != 0) parts.add("flag")
        return parts.joinToString("|")
    }

    private fun resolveReferenceForStyleParent(parentId: Int, idToRef: Map<Int, String>): String {
        val ref = idToRef[parentId] ?: return ""
        return ref.removePrefix("@")
    }

    private fun resolveAttrItemName(nameId: Int, idToRef: Map<Int, String>): String {
        androidFrameworkAttrs[nameId]?.let { return it }
        val ref = idToRef[nameId]
        if (ref != null) {
            return if (ref.startsWith("@android:")) {
                "android:${ref.substringAfter('/')}"
            } else {
                ref.substringAfter('/')
            }
        }
        return String.format(Locale.US, "attr_%08x", nameId)
    }

    private fun formatAnyTypedValue(
        vType: Int,
        vData: Int,
        globalStrings: List<String>,
        idToRef: Map<Int, String>
    ): String {
        return when (vType) {
            0x01 -> idToRef[vData] ?: String.format(Locale.US, "@0x%08x", vData)
            0x02 -> (idToRef[vData]?.replaceFirst('@', '?')) ?: String.format(Locale.US, "?0x%08x", vData)
            0x03 -> globalStrings.getOrNull(vData) ?: ""
            0x04 -> java.lang.Float.intBitsToFloat(vData).toString()
            0x05 -> decodeComplexValue(vData, isFraction = false)
            0x06 -> decodeComplexValue(vData, isFraction = true)
            0x10 -> vData.toString()
            0x11 -> String.format(Locale.US, "0x%x", vData)
            0x12 -> if (vData != 0) "true" else "false"
            0x1c, 0x1d, 0x1e, 0x1f -> formatColor(vType, vData)
            else -> String.format(Locale.US, "0x%08x", vData)
        }
    }

    private fun escapeXmlText(text: String): String {
        return buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    else -> if (ch.code >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') append(ch)
                }
            }
        }
    }

    private fun escapeStringXmlValue(text: String): String {
        return buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("\\\"")
                    '\'' -> append("\\'")
                    '\n' -> append("\\n")
                    '\r' -> append("")
                    '\t' -> append("\\t")
                    else -> if (ch.code >= 0x20) append(ch)
                }
            }
        }
    }
}
