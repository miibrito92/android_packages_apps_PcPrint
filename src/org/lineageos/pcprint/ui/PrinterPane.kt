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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    Box(Modifier.fillMaxSize()) {
        ScrollingPage {
            PrinterHeader(vm, entry, status)
            PrinterActions(vm, entry, status)
            ProblemBanners(vm, entry, status)
            PrinterStats(entry, status)
            status.description?.let { description ->
                val cards = buildList<@Composable () -> Unit> {
                    if (description.supplies.isNotEmpty()) add { SuppliesCard(description.supplies) }
                    add { QueueCard(vm, entry, status.jobs) }
                    add { FeaturesCard(entry, description) }
                }
                CardColumns(cards)
            }
        }
        if (status.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
    }
}

@Composable
private fun PrinterHeader(vm: MainViewModel, entry: PrinterEntry, status: PrinterStatus) {
    val description = status.description
    val model = description?.makeAndModel?.ifBlank { null } ?: entry.model
    val location = description?.location?.ifBlank { null } ?: entry.location
    val subtitle = listOf(model.takeIf { it != entry.name }, location).filter { !it.isNullOrBlank() }.joinToString(" · ")
    PageHeader(
        entry.name,
        subtitle.ifBlank { null },
        leading = { DeviceIcon(Icons.Filled.Usb.takeIf { entry.origin == Origin.USB } ?: Icons.Filled.Print, printerDot(status), LEVEL_ACCENTS.getValue(printerLevelOf(status))) },
        actions = { HeaderActions(vm, entry) },
    )
}

@Composable
private fun PrinterActions(vm: MainViewModel, entry: PrinterEntry, status: PrinterStatus) {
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

// Summary.

@Composable
private fun PrinterStats(entry: PrinterEntry, status: PrinterStatus) {
    val connection = connectionOf(entry)
    StatGrid(
        listOf<@Composable (Modifier) -> Unit>(
            { modifier ->
                StatCard(
                    stringResource(R.string.stat_status),
                    stateText(status),
                    Icons.Filled.Print,
                    LEVEL_ACCENTS.getValue(printerLevelOf(status)),
                    modifier,
                )
            },
            { modifier ->
                StatCard(
                    stringResource(R.string.section_queue),
                    "${status.jobs.size}",
                    Icons.Filled.Inbox,
                    Accent.SECONDARY,
                    modifier,
                    caption = stringResource(R.string.queue_empty).takeIf { status.jobs.isEmpty() && status.description != null },
                )
            },
            { modifier ->
                StatCard(
                    stringResource(R.string.feature_connection),
                    connection.first,
                    Icons.Filled.Usb.takeIf { entry.origin == Origin.USB } ?: Icons.Filled.Wifi,
                    Accent.TERTIARY,
                    modifier,
                    caption = connection.second,
                )
            },
        ),
    )
}

/** The short state of the summary card; the full problem text is in the banners below. */
@Composable
private fun stateText(status: PrinterStatus): String {
    if (status.error != null) return stringResource(R.string.state_offline)
    val description = status.description ?: return stringResource(R.string.state_checking)
    return stringResource(Texts.PRINTER_STATES.getValue(description.state))
}

@Composable
private fun ProblemBanners(vm: MainViewModel, entry: PrinterEntry, status: PrinterStatus) {
    val error = status.error
    if (error == DeviceError.CERTIFICATE_CHANGED) {
        val key = status.certificateKey
        Banner(Icons.Filled.Lock, stringResource(R.string.error_certificate), action = {
            BannerAction(stringResource(R.string.action_trust)) { key?.let { vm.dialog = AppDialog.TrustCertificate(it, entry.name) } }
        })
        return
    }
    if (error != null) {
        Banner(Icons.Filled.WifiOff, stringResource(Texts.DEVICE_ERRORS.getValue(error)), action = {
            BannerAction(stringResource(R.string.action_try_again)) { vm.refreshPrinter(entry) }
        })
        return
    }
    val description = status.description ?: return
    if (!description.isAcceptingJobs) Banner(Icons.Filled.Error, stringResource(R.string.problem_not_accepting))
    StateReasons.issuesOf(description.stateReasons).forEach { issue ->
        val text = stringResource(Texts.PROBLEMS.getValue(issue.problem))
        if (issue.isError) Banner(Icons.Filled.Error, text)
        else Banner(Icons.Filled.Warning, text, accent = Accent.TERTIARY)
    }
    if (description.stateMessage.isNotBlank() && description.stateReasons.isNotEmpty()) {
        Text(description.stateMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

// Supplies.

@Composable
private fun SuppliesCard(supplies: List<Supply>) {
    SectionCard(stringResource(R.string.section_supplies), icon = Icons.Filled.Print, accent = Accent.SECONDARY) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) { supplies.forEach { SupplyRow(it) } }
    }
}

@Composable
private fun SupplyRow(supply: Supply) {
    val colors = MaterialTheme.colorScheme
    val swatch = supply.colors.map { Color(0xFF000000 or it.toLong()) }.ifEmpty { listOf(colors.outline) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(32.dp).clip(CircleShape)
                .background(if (swatch.size == 1) Brush.linearGradient(listOf(swatch[0], swatch[0])) else Brush.sweepGradient(swatch + swatch.first()))
                .border(1.dp, colors.outlineVariant, CircleShape),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(supply.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(levelText(supply), style = MaterialTheme.typography.bodyMedium.tabular(), color = levelColor(supply), fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            LevelBar(supply, swatch.first())
        }
    }
}

@Composable
private fun LevelBar(supply: Supply, color: Color) {
    val colors = MaterialTheme.colorScheme
    val level = supply.level
    Box(Modifier.fillMaxWidth().height(10.dp).clip(PILL_SHAPE).background(colors.surfaceContainerHighest)) {
        if (level != null && level > 0) {
            val barColor = if (color.luminanceOrDark() > 0.9f) colors.outline else color
            Box(Modifier.fillMaxWidth(level / 100f).fillMaxHeight().clip(PILL_SHAPE).background(barColor))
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

private val JOB_ACCENTS: Map<Int, Accent> = mapOf(
    JobState.PROCESSING to Accent.PRIMARY,
    JobState.ABORTED to Accent.ERROR,
    JobState.CANCELED to Accent.NEUTRAL,
    JobState.COMPLETED to Accent.SECONDARY,
)

@Composable
private fun QueueCard(vm: MainViewModel, entry: PrinterEntry, jobs: List<JobStatus>) {
    SectionCard(
        stringResource(R.string.section_queue),
        icon = Icons.Filled.Inbox,
        trailing = {
            if (jobs.isNotEmpty()) TonalLabel(pluralStringResource(R.plurals.jobs_count, jobs.size, jobs.size), Accent.NEUTRAL)
        },
    ) {
        if (jobs.isEmpty()) {
            EmptyState(Icons.Filled.Inbox, stringResource(R.string.queue_empty), isCompact = true)
        }
        jobs.forEach { job -> JobRow(vm, entry, job) }
    }
}

@Composable
private fun JobRow(vm: MainViewModel, entry: PrinterEntry, job: JobStatus) {
    val accent = JOB_ACCENTS[job.state] ?: Accent.TERTIARY
    HoverRow(Modifier.onRightClick { vm.menu = MenuRequest(MenuTarget.Job(entry, job), it) }) {
        IconTile(Icons.Filled.Description, accent, size = 40.dp, shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f)) {
            Text(job.name.ifBlank { stringResource(R.string.job_untitled, job.id) }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(
                job.user.ifBlank { null },
                job.impressions.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.job_pages_done, it, it) },
            )
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (job.state == JobState.PROCESSING) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp).clip(PILL_SHAPE))
        }
        TonalLabel(stringResource(Texts.JOB_STATES[job.state] ?: R.string.job_pending), accent)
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
    SectionCard(stringResource(R.string.section_features), icon = Icons.Filled.Print, accent = Accent.TERTIARY) {
        val connection = connectionOf(entry)
        FactRow(stringResource(R.string.feature_connection), listOfNotNull(connection.first, connection.second).joinToString(" · "))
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

/** How the printer is reached: the kind ("USB", "Network") and, on the network, its address. */
@Composable
private fun connectionOf(entry: PrinterEntry): Pair<String, String?> {
    val endpoint = entry.preferredEndpoints.firstOrNull() ?: return "-" to null
    if (endpoint is Endpoint.Usb) return stringResource(R.string.connection_usb) to null
    val network = endpoint as Endpoint.Network
    val kind = stringResource(if (network.isTls) R.string.connection_network_secure else R.string.connection_network)
    return kind to PrinterAddress.display(network)
}
