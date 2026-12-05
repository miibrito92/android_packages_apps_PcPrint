package org.lineageos.pcprint.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.lineageos.pcprint.AppDialog
import org.lineageos.pcprint.DeviceError
import org.lineageos.pcprint.MainViewModel
import org.lineageos.pcprint.MenuRequest
import org.lineageos.pcprint.MenuTarget
import org.lineageos.pcprint.R
import org.lineageos.pcprint.ScanBusy
import org.lineageos.pcprint.ScannerState
import org.lineageos.pcprint.Texts
import org.lineageos.pcprint.core.AppCommand
import org.lineageos.pcprint.core.AreaPreset
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.SaveFormat
import org.lineageos.pcprint.core.ScanChoices
import org.lineageos.pcprint.core.ScanPlanner
import org.lineageos.pcprint.core.ScannerEntry
import org.lineageos.pcprint.core.Selection
import org.lineageos.pcprint.core.Shortcuts
import org.lineageos.pcprint.core.escl.ColorMode
import org.lineageos.pcprint.core.escl.InputCaps
import org.lineageos.pcprint.core.escl.ScanSource
import org.lineageos.pcprint.scan.Images
import org.lineageos.pcprint.scan.ScanPage

private const val SETTINGS_WIDTH = 320
private const val PAGES_HEIGHT = 232
private const val LARGE_PAGE = 1800

private val SOURCE_NAMES: Map<ScanSource, Int> = mapOf(
    ScanSource.FLATBED to R.string.source_flatbed,
    ScanSource.FEEDER to R.string.source_feeder,
    ScanSource.FEEDER_DUPLEX to R.string.source_feeder_duplex,
)
private val COLOR_NAMES: Map<ColorMode, Int> = mapOf(
    ColorMode.COLOR to R.string.color_color,
    ColorMode.GRAY to R.string.color_gray,
    ColorMode.BLACK_WHITE to R.string.color_black_white,
)
private val AREA_NAMES: Map<AreaPreset, Int> = mapOf(
    AreaPreset.FULL to R.string.area_full,
    AreaPreset.A4 to R.string.area_a4,
    AreaPreset.LETTER to R.string.area_letter,
    AreaPreset.A5 to R.string.area_a5,
    AreaPreset.PHOTO_10X15 to R.string.area_photo,
    AreaPreset.CUSTOM to R.string.area_custom,
)
private val FORMAT_NAMES: Map<SaveFormat, Int> = mapOf(
    SaveFormat.PDF to R.string.save_pdf,
    SaveFormat.JPEG to R.string.save_jpeg,
    SaveFormat.PNG to R.string.save_png,
)
private val BUSY_TEXTS: Map<ScanBusy, Int> = mapOf(
    ScanBusy.CAPABILITIES to R.string.busy_connecting,
    ScanBusy.PREVIEW to R.string.busy_preview,
    ScanBusy.SCAN to R.string.busy_scanning,
    ScanBusy.SAVE to R.string.busy_saving,
    ScanBusy.SHARE to R.string.busy_sharing,
)

private const val WIDE_PANE = 940
private const val NARROW_GLASS_HEIGHT = 380

/** A scanner: its settings on the left, the glass with the preview and the area, the scanned pages below. */
@Composable
fun ScannerPane(vm: MainViewModel, entry: ScannerEntry) {
    val state = vm.stateOf(entry)
    LaunchedEffect(entry.id) { if (state.caps == null && state.busy == null) vm.loadScanner(entry) }
    val caps = state.caps
    if (caps == null) return ScannerProblem(vm, entry, state)
    val choices = state.choices ?: return ScannerProblem(vm, entry, state)
    val input = caps.sources[choices.source] ?: return ScannerProblem(vm, entry, state)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= WIDE_PANE.dp) WideScanner(vm, entry, state, choices, input) else NarrowScanner(vm, entry, state, choices, input)
    }
}

@Composable
private fun WideScanner(vm: MainViewModel, entry: ScannerEntry, state: ScannerState, choices: ScanChoices, input: InputCaps) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PAGE_MAX_WIDTH).fillMaxSize().padding(PAGE_PADDING), verticalArrangement = Arrangement.spacedBy(GAP)) {
            ScannerHeader(vm, entry, state)
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                ScanSettingsCard(vm, entry, state, choices, input, Modifier.width(SETTINGS_WIDTH.dp).fillMaxHeight(), isScrolling = true)
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(GAP)) {
                    GlassCard(vm, entry, state, choices, input, Modifier.weight(1f))
                    PagesCard(vm, entry, state)
                }
            }
        }
    }
}

@Composable
private fun NarrowScanner(vm: MainViewModel, entry: ScannerEntry, state: ScannerState, choices: ScanChoices, input: InputCaps) {
    ScrollingPage {
        ScannerHeader(vm, entry, state)
        ScanSettingsCard(vm, entry, state, choices, input, Modifier, isScrolling = false)
        GlassCard(vm, entry, state, choices, input, Modifier.height(NARROW_GLASS_HEIGHT.dp))
        PagesCard(vm, entry, state)
    }
}

@Composable
private fun ScannerHeader(vm: MainViewModel, entry: ScannerEntry, state: ScannerState) {
    val colors = statusColors()
    val dot = if (state.error != null) colors.error else colors.ok.takeIf { state.caps != null } ?: colors.unknown
    PageHeader(
        entry.name,
        entry.model.ifBlank { null }?.takeIf { it != entry.name },
        leading = {
            DeviceIcon(Icons.Filled.Usb.takeIf { entry.origin == Origin.USB } ?: Icons.Filled.DocumentScanner, dot, Accent.PRIMARY)
        },
        actions = { HeaderActions(vm, null) },
    )
}

@Composable
private fun ScannerProblem(vm: MainViewModel, entry: ScannerEntry, state: ScannerState) {
    val error = state.error ?: return LoadingState(stringResource(R.string.busy_connecting))
    val key = state.certificateKey
    val isCertificate = error == DeviceError.CERTIFICATE_CHANGED
    ScrollingPage {
        ScannerHeader(vm, entry, state)
        ContentCard {
            EmptyState(
                Icons.Filled.Lock.takeIf { isCertificate } ?: Icons.Filled.WifiOff,
                stringResource(Texts.DEVICE_ERRORS.getValue(error)),
                accent = Accent.ERROR,
            ) {
                FilledTonalButton(
                    onClick = { key.takeIf { isCertificate }?.let { vm.dialog = AppDialog.TrustCertificate(it, entry.name) } ?: vm.loadScanner(entry) },
                ) { Text(stringResource(R.string.action_trust.takeIf { isCertificate && key != null } ?: R.string.action_try_again)) }
            }
        }
    }
}

// Settings.

@Composable
private fun ScanSettingsCard(
    vm: MainViewModel,
    entry: ScannerEntry,
    state: ScannerState,
    choices: ScanChoices,
    input: InputCaps,
    modifier: Modifier,
    isScrolling: Boolean,
) {
    val caps = state.caps ?: return
    val isFree = state.busy == null
    val scroll = Modifier.verticalScroll(rememberScrollState()).takeIf { isScrolling } ?: Modifier
    Surface(modifier, shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.then(scroll).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CardHeader(stringResource(R.string.section_scan_settings), icon = Icons.Filled.Tune, accent = Accent.SECONDARY)
            val sources = ScanSource.entries.filter { it in caps.sources }
            ChoiceField(stringResource(R.string.field_source), choices.source, sources, { stringResource(SOURCE_NAMES.getValue(it)) }, isFree) {
                vm.setChoices(entry, choices.copy(source = it))
            }
            ChoiceField(stringResource(R.string.field_color), choices.colorMode, input.colorModes, { stringResource(COLOR_NAMES.getValue(it)) }, isFree) {
                vm.setChoices(entry, choices.copy(colorMode = it))
            }
            ChoiceField(stringResource(R.string.field_resolution), choices.resolution, input.resolutions, { stringResource(R.string.resolution_dpi, it) }, isFree) {
                vm.setChoices(entry, choices.copy(resolution = it))
            }
            val areas = AreaPreset.entries.filter { it != AreaPreset.CUSTOM || choices.area == AreaPreset.CUSTOM }
            ChoiceField(stringResource(R.string.field_area), choices.area, areas, { stringResource(AREA_NAMES.getValue(it)) }, isFree) {
                vm.setChoices(entry, choices.copy(area = it, selection = Selection.ALL))
            }
            ChoiceField(stringResource(R.string.field_save_as), choices.saveFormat, SaveFormat.entries, { stringResource(FORMAT_NAMES.getValue(it)) }, isFree) {
                vm.setChoices(entry, choices.copy(saveFormat = it))
            }
            if (choices.source != ScanSource.FLATBED && state.feederHasPaper == false) {
                Text(stringResource(R.string.scan_feeder_empty_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { vm.preview(entry) },
                enabled = isFree && ScanSource.FLATBED in caps.sources,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Icon(Icons.Filled.Preview, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_preview))
            }
            Button(onClick = { vm.scan(entry) }, enabled = isFree, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Filled.DocumentScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (state.pages.isEmpty) R.string.action_scan else R.string.action_scan_more))
            }
            Text(
                stringResource(R.string.scan_shortcut_hint, Shortcuts.labelFor(AppCommand.SCAN).orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// The glass.

@Composable
private fun GlassCard(vm: MainViewModel, entry: ScannerEntry, state: ScannerState, choices: ScanChoices, input: InputCaps, modifier: Modifier) {
    Surface(modifier.fillMaxWidth(), shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize().padding(16.dp)) { GlassArea(vm, entry, state, choices, input) }
    }
}

@Composable
private fun GlassArea(vm: MainViewModel, entry: ScannerEntry, state: ScannerState, choices: ScanChoices, input: InputCaps) {
    val selectedPage = state.selectedPage?.let { state.pages.pages.getOrNull(it) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (selectedPage != null) {
            LargePage(vm, entry, state, selectedPage)
        } else {
            Glass(vm, entry, state, choices, input)
        }
        state.busy?.let { BusyOverlay(vm, it) }
    }
}

@Composable
private fun Glass(vm: MainViewModel, entry: ScannerEntry, state: ScannerState, choices: ScanChoices, input: InputCaps) {
    val colors = MaterialTheme.colorScheme
    val aspect = input.maxWidth.toFloat() / input.maxHeight
    val shape = RoundedCornerShape(12.dp)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val boxAspect = maxWidth.value / maxHeight.value
        val width = if (boxAspect > aspect) maxHeight * aspect else maxWidth
        val height = if (boxAspect > aspect) maxHeight else maxWidth / aspect
        Box(Modifier.size(width, height).clip(shape).background(colors.surfaceContainerLow).border(1.dp, colors.outlineVariant, shape)) {
            val preview = state.preview
            if (preview != null) {
                Image(preview.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            } else {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    IconTile(Icons.Filled.Preview, Accent.NEUTRAL, size = 64.dp, shape = CircleShape)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.glass_hint), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            SelectionOverlay(vm, entry, choices, input, enabled = state.busy == null)
        }
    }
}

/** The area that will be scanned, dimmed around; dragging on the glass marks a new one. */
@Composable
private fun SelectionOverlay(vm: MainViewModel, entry: ScannerEntry, choices: ScanChoices, input: InputCaps, enabled: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    val region = ScanPlanner.regionFor(input, choices)
    val shown = Selection(
        region.x.toFloat() / input.maxWidth, region.y.toFloat() / input.maxHeight,
        (region.x + region.width).toFloat() / input.maxWidth, (region.y + region.height).toFloat() / input.maxHeight,
    )
    var dragging by remember { mutableStateOf<Selection?>(null) }
    val current = dragging ?: shown
    val stroke = with(LocalDensity.current) { 2.dp.toPx() }
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxSize().pointerInput(enabled) {
            if (!enabled) return@pointerInput
            var start = Offset.Zero
            detectDragGestures(
                onDragStart = { start = it },
                onDrag = { change, _ ->
                    val at = change.position
                    dragging = Selection(start.x / size.width, start.y / size.height, at.x / size.width, at.y / size.height).normalized()
                },
                onDragEnd = {
                    dragging?.let { vm.setSelection(entry, it) }
                    dragging = null
                },
                onDragCancel = { dragging = null },
            )
        },
    ) {
        val left = current.left * size.width
        val top = current.top * size.height
        val right = current.right * size.width
        val bottom = current.bottom * size.height
        val dim = Color.Black.copy(alpha = 0.35f)
        drawRect(dim, Offset.Zero, Size(size.width, top))
        drawRect(dim, Offset(0f, bottom), Size(size.width, size.height - bottom))
        drawRect(dim, Offset(0f, top), Size(left, bottom - top))
        drawRect(dim, Offset(right, top), Size(size.width - right, bottom - top))
        drawRect(primary, Offset(left, top), Size(right - left, bottom - top), style = Stroke(stroke))
    }
}

@Composable
private fun LargePage(vm: MainViewModel, entry: ScannerEntry, state: ScannerState, page: ScanPage) {
    val image by produceState<Bitmap?>(initialValue = null, page.id, page.rotation) {
        value = withContext(Dispatchers.IO) { Images.decodeScaled(page.file, LARGE_PAGE)?.let { Images.rotate(it, page.rotation) } }
    }
    val index = state.selectedPage ?: 0
    Box(Modifier.fillMaxSize()) {
        val shown = image ?: Images.rotate(page.thumbnail, page.rotation)
        Image(shown.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(top = 40.dp))
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.page_of, index + 1, state.pages.pages.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            TextButton(onClick = { vm.selectPage(entry, null) }) { Text(stringResource(R.string.action_show_glass)) }
        }
    }
}

@Composable
private fun BusyOverlay(vm: MainViewModel, busy: ScanBusy) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 6.dp, tonalElevation = 2.dp) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            Spacer(Modifier.width(16.dp))
            Text(stringResource(BUSY_TEXTS.getValue(busy)), style = MaterialTheme.typography.bodyLarge)
            if (busy == ScanBusy.SCAN) {
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = vm::cancelScan) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    }
}

// Pages.

@Composable
private fun PagesCard(vm: MainViewModel, entry: ScannerEntry, state: ScannerState) {
    val colors = MaterialTheme.colorScheme
    val pages = state.pages.pages
    val isFree = state.busy == null
    Surface(Modifier.fillMaxWidth().height(PAGES_HEIGHT.dp), shape = CARD_SHAPE, color = colors.surface) {
        Column(Modifier.padding(start = 20.dp, top = 14.dp, end = 20.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (pages.isEmpty()) stringResource(R.string.pages_none) else pluralStringResource(R.plurals.pages_count, pages.size, pages.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.dialog = AppDialog.ClearPages(entry) }, enabled = pages.isNotEmpty() && isFree) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_clear_pages))
                }
                OutlinedButton(onClick = { vm.share(entry) }, enabled = pages.isNotEmpty() && isFree) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_share))
                }
                Button(onClick = { vm.save(entry) }, enabled = pages.isNotEmpty() && isFree) {
                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_save))
                }
            }
            Spacer(Modifier.height(10.dp))
            if (pages.isEmpty()) {
                Box(Modifier.fillMaxSize().clip(TILE_SHAPE).background(colors.surfaceContainerLow), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.pages_hint), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
                }
                return@Column
            }
            val listState = rememberLazyListState()
            LaunchedEffect(pages.size) { listState.animateScrollToItem(pages.lastIndex) }
            LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
                    PageThumb(vm, entry, page, index, isSelected = state.selectedPage == index)
                }
            }
        }
    }
}

@Composable
private fun PageThumb(vm: MainViewModel, entry: ScannerEntry, page: ScanPage, index: Int, isSelected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val image = remember(page.id, page.rotation) { Images.rotate(page.thumbnail, page.rotation).asImageBitmap() }
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.fillMaxHeight().width(130.dp).clip(shape)
            .background(if (isSelected) colors.secondaryContainer else colors.surfaceContainerLow)
            .border(if (isSelected) 2.dp else 0.dp, if (isSelected) colors.primary else Color.Transparent, shape)
            .hoverable(interaction)
            .clickable { vm.selectPage(entry, if (isSelected) null else index) }
            .onRightClick { vm.menu = MenuRequest(MenuTarget.Page(entry, index), it) }
            .padding(8.dp),
    ) {
        Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(bottom = 4.dp))
        Box(
            Modifier.align(Alignment.BottomStart).size(26.dp).clip(CircleShape).background(colors.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text("${index + 1}", style = MaterialTheme.typography.labelMedium, color = colors.onPrimary, fontWeight = FontWeight.SemiBold)
        }
        if (isHovered || isSelected) {
            Row(Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHighest.copy(alpha = 0.92f))) {
                IconButton(onClick = { vm.rotatePage(entry, index) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = stringResource(R.string.action_rotate), modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { vm.deletePage(entry, index) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete_page), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
