package org.lineageos.pcprint.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.lineageos.pcprint.AppDialog
import org.lineageos.pcprint.DeviceError
import org.lineageos.pcprint.MainViewModel
import org.lineageos.pcprint.MenuRequest
import org.lineageos.pcprint.MenuTarget
import org.lineageos.pcprint.PrinterStatus
import org.lineageos.pcprint.R
import org.lineageos.pcprint.Texts
import org.lineageos.pcprint.core.Endpoint
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.PrinterAddress
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.ipp.DocumentFormat
import org.lineageos.pcprint.core.ipp.JobState
import org.lineageos.pcprint.core.ipp.JobStatus
import org.lineageos.pcprint.core.ipp.MediaNames
import org.lineageos.pcprint.core.ipp.PrinterDescription
import org.lineageos.pcprint.core.ipp.StateReasons
import org.lineageos.pcprint.core.ipp.Supply

private const val PANE_WIDTH = 920
private const val POLL_MS = 5000L
private const val MAX_PAPER_NAMES = 8

/** A printer in detail: state, problems, ink or toner, the queue and what it can do. */
@Composable
fun PrinterPane(vm: MainViewModel, entry: PrinterEntry) {
    val states by vm.services.status.states.collectAsState()
    val status = states[entry.id] ?: PrinterStatus()
    LaunchedEffect(entry.id) {
        while (true) {
            vm.refreshPrinter(entry)
            delay(POLL_MS)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (status.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        Column(
            Modifier.widthIn(max = PANE_WIDTH.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PrinterHeader(vm, entry, status)
            ProblemBanners(vm, entry, status)
            status.description?.let { description ->
                if (description.supplies.isNotEmpty()) SuppliesCard(description.supplies)
                QueueCard(vm, entry, status.jobs)
                FeaturesCard(entry, description)
            }
        }
    }
}

@Composable
private fun PrinterHeader(vm: MainViewModel, entry: PrinterEntry, status: PrinterStatus) {
    val description = status.description
    HeaderBlock {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(if (entry.origin == Origin.USB) Icons.Filled.Usb else Icons.Filled.Print, size = 72)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val model = description?.makeAndModel?.ifBlank { null } ?: entry.model
                if (model.isNotBlank() && model != entry.name) Text(model, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val location = description?.location?.ifBlank { null } ?: entry.location
                if (location.isNotBlank()) Text(location, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                StatusChip(status)
            }
        }
        Spacer(Modifier.height(16.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { vm.sendTestPage(entry) }, enabled = !vm.isSendingTestPage && status.error == null) {
                Icon(Icons.Filled.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (vm.isSendingTestPage) R.string.action_test_page_sending else R.string.action_test_page))
            }
            vm.webPageOf(entry)?.let { url ->
                OutlinedButton(onClick = { vm.openWebPage(url) }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_web_page))
                }
            }
            if (entry.origin in MainViewModel.REMOVABLE) {
                OutlinedButton(onClick = { vm.dialog = AppDialog.RemovePrinter(entry) }) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_remove))
                }
            }
        }
    }
}

/** The header's tonal block. */
@Composable
private fun HeaderBlock(content: @Composable () -> Unit) {
    androidx.compose.material3.Surface(Modifier.fillMaxWidth(), shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(24.dp)) { content() }
    }
}

@Composable
private fun StatusChip(status: PrinterStatus) {
    AssistChip(
        onClick = {},
        label = { Text(printerSubtitle(status)) },
        leadingIcon = { StatusDot(printerDot(status)) },
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = null,
    )
}

@Composable
private fun ProblemBanners(vm: MainViewModel, entry: PrinterEntry, status: PrinterStatus) {
    val colors = MaterialTheme.colorScheme
    val error = status.error
    if (error == DeviceError.CERTIFICATE_CHANGED) {
        val key = status.certificateKey
        Banner(Icons.Filled.Lock, stringResource(R.string.error_certificate), colors.errorContainer, colors.onErrorContainer, stringResource(R.string.action_trust)) {
            key?.let { vm.dialog = AppDialog.TrustCertificate(it, entry.name) }
        }
        return
    }
    if (error != null) {
        Banner(Icons.Filled.WifiOff, stringResource(Texts.DEVICE_ERRORS.getValue(error)), colors.errorContainer, colors.onErrorContainer, stringResource(R.string.action_try_again)) {
            vm.refreshPrinter(entry)
        }
        return
    }
    val description = status.description ?: return
    if (!description.isAcceptingJobs) Banner(Icons.Filled.Error, stringResource(R.string.problem_not_accepting), colors.errorContainer, colors.onErrorContainer)
    StateReasons.issuesOf(description.stateReasons).forEach { issue ->
        val text = stringResource(Texts.PROBLEMS.getValue(issue.problem))
        if (issue.isError) Banner(Icons.Filled.Error, text, colors.errorContainer, colors.onErrorContainer)
        else Banner(Icons.Filled.Warning, text, colors.tertiaryContainer, colors.onTertiaryContainer)
    }
    if (description.stateMessage.isNotBlank() && description.stateReasons.isNotEmpty()) {
        Text(description.stateMessage, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

// Supplies.

@Composable
private fun SuppliesCard(supplies: List<Supply>) {
    SectionCard(stringResource(R.string.section_supplies)) {
        supplies.forEach { SupplyRow(it) }
    }
}

@Composable
private fun SupplyRow(supply: Supply) {
    val colors = MaterialTheme.colorScheme
    val swatch = supply.colors.map { Color(0xFF000000 or it.toLong()) }.ifEmpty { listOf(colors.outline) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(CircleShape)
                .background(if (swatch.size == 1) Brush.linearGradient(listOf(swatch[0], swatch[0])) else Brush.sweepGradient(swatch + swatch.first()))
                .border(1.dp, colors.outlineVariant, CircleShape),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(supply.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(levelText(supply), style = MaterialTheme.typography.bodyMedium, color = levelColor(supply), fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(6.dp))
            LevelBar(supply, swatch.first())
        }
    }
}

@Composable
private fun LevelBar(supply: Supply, color: Color) {
    val colors = MaterialTheme.colorScheme
    val level = supply.level
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.surfaceContainerHighest)) {
        if (level != null && level > 0) {
            val barColor = if (color.luminanceOrDark() > 0.9f) colors.outline else color
            Box(Modifier.fillMaxWidth(level / 100f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(barColor))
        }
    }
}

/** White or nearly white marker colors would not show on the bar. */
private fun Color.luminanceOrDark(): Float = (red * 0.299f + green * 0.587f + blue * 0.114f)

@Composable
private fun levelText(supply: Supply): String {
    val level = supply.level ?: return stringResource(R.string.supply_unknown)
    if (supply.isEmpty) return stringResource(R.string.supply_empty)
    if (supply.isLow) return stringResource(R.string.supply_low, level)
    return stringResource(R.string.supply_level, level)
}

@Composable
private fun levelColor(supply: Supply): Color {
    val status = statusColors()
    if (supply.isEmpty) return status.error
    if (supply.isLow) return status.warning
    return MaterialTheme.colorScheme.onSurfaceVariant
}

// Queue.

@Composable
private fun QueueCard(vm: MainViewModel, entry: PrinterEntry, jobs: List<JobStatus>) {
    SectionCard(stringResource(R.string.section_queue), trailing = {
        if (jobs.isNotEmpty()) Text(pluralStringResource(R.plurals.jobs_count, jobs.size, jobs.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }) {
        if (jobs.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Inbox, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.queue_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        jobs.forEach { job -> JobRow(vm, entry, job) }
    }
}

@Composable
private fun JobRow(vm: MainViewModel, entry: PrinterEntry, job: JobStatus) {
    Row(
        Modifier.fillMaxWidth().clip(FIELD_SHAPE).onRightClick { vm.menu = MenuRequest(MenuTarget.Job(entry, job), it) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(job.name.ifBlank { stringResource(R.string.job_untitled, job.id) }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(
                stringResource(Texts.JOB_STATES[job.state] ?: R.string.job_pending),
                job.user.ifBlank { null },
                job.impressions.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.job_pages_done, it, it) },
            )
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (job.state == JobState.PROCESSING) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        if (!JobState.isFinished(job.state)) {
            IconButton(onClick = { vm.dialog = AppDialog.CancelJob(entry, job) }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_cancel_job))
            }
        }
    }
}

// What it can do.

private val FORMAT_NAMES: Map<DocumentFormat, Int> = mapOf(
    DocumentFormat.PDF to R.string.format_pdf,
    DocumentFormat.PWG_RASTER to R.string.format_pwg,
    DocumentFormat.URF to R.string.format_urf,
)

@Composable
private fun FeaturesCard(entry: PrinterEntry, d: PrinterDescription) {
    SectionCard(stringResource(R.string.section_features)) {
        FactRow(stringResource(R.string.feature_connection), connectionText(entry))
        FactRow(stringResource(R.string.feature_color), stringResource(if (d.isColor) R.string.feature_color_yes else R.string.feature_color_no))
        FactRow(stringResource(R.string.feature_duplex), stringResource(if (d.isDuplex) R.string.feature_duplex_yes else R.string.feature_duplex_no))
        val papers = d.media.map(MediaNames::labelOf).distinct()
        val shown = papers.take(MAX_PAPER_NAMES).joinToString(", ") + if (papers.size > MAX_PAPER_NAMES) ", …" else ""
        FactRow(stringResource(R.string.feature_paper), shown.ifBlank { "-" })
        val formats = DocumentFormat.entries.filter { it.mime in d.formats || (it == DocumentFormat.URF && d.urf.isNotEmpty()) }
        FactRow(stringResource(R.string.feature_formats), formats.map { stringResource(FORMAT_NAMES.getValue(it)) }.joinToString(", ").ifBlank { "-" })
        val dpis = (d.resolutions + d.rasterResolutions).map { it.dpi }.distinct().sorted()
        if (dpis.isNotEmpty()) FactRow(stringResource(R.string.feature_resolution), dpis.joinToString(", ") { "$it dpi" })
        if (d.copiesMax > 1) FactRow(stringResource(R.string.feature_copies), "${d.copiesMax}")
        d.uuid?.let { FactRow(stringResource(R.string.feature_id), it) }
    }
}

@Composable
private fun connectionText(entry: PrinterEntry): String {
    val endpoint = entry.preferredEndpoints.firstOrNull() ?: return "-"
    if (endpoint is Endpoint.Usb) return stringResource(R.string.connection_usb)
    val network = endpoint as Endpoint.Network
    val kind = stringResource(if (network.isTls) R.string.connection_network_secure else R.string.connection_network)
    return "$kind · ${PrinterAddress.display(network)}"
}
