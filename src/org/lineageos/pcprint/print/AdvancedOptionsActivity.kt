package org.lineageos.pcprint.print

import android.content.Intent
import android.os.Bundle
import android.print.PrintJobInfo
import android.print.PrinterInfo
import android.printservice.PrintService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.ui.text.font.FontWeight
import org.lineageos.pcprint.ui.Accent
import org.lineageos.pcprint.ui.HoverRow
import org.lineageos.pcprint.ui.IconTile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcprint.R
import org.lineageos.pcprint.core.ipp.Quality
import org.lineageos.pcprint.services
import org.lineageos.pcprint.ui.PrintTheme

/** "More options" of the print dialog: the print quality, which Android's dialog has no field for. */
class AdvancedOptionsActivity : ComponentActivity() {
    private val labels = mapOf(Quality.DRAFT to R.string.quality_draft, Quality.NORMAL to R.string.quality_normal, Quality.HIGH to R.string.quality_high)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val job = intent.getParcelableExtra(PrintService.EXTRA_PRINT_JOB_INFO, PrintJobInfo::class.java)
        val printer = intent.getParcelableExtra(PrintService.EXTRA_PRINTER_INFO, PrinterInfo::class.java)
        if (job == null) return finish()
        val description = printer?.id?.localId?.let { services.status.statusOf(it).description }
        val qualities = description?.qualities?.filter { it in labels }?.ifEmpty { null } ?: labels.keys.toList()
        val initial = job.getAdvancedIntOption(PcPrintService.OPTION_QUALITY).takeIf { it in qualities }
            ?: description?.qualityDefault?.takeIf { it in qualities } ?: Quality.NORMAL
        setContent {
            PrintTheme {
                var chosen by remember { mutableIntStateOf(initial) }
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(28.dp)) {
                    Column(Modifier.widthIn(min = 340.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            IconTile(Icons.Filled.Tune, Accent.PRIMARY, size = 44.dp, shape = CircleShape)
                            Text(stringResource(R.string.options_quality), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        }
                        qualities.forEach { q ->
                            HoverRow(onClick = { chosen = q }, isSelected = chosen == q, padding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                                RadioButton(selected = chosen == q, onClick = null)
                                Text(stringResource(labels.getValue(q)), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                            TextButton(onClick = ::finish) { Text(stringResource(R.string.action_cancel)) }
                            Button(onClick = { save(job, chosen) }) { Text(stringResource(R.string.action_done)) }
                        }
                    }
                }
            }
        }
    }

    private fun save(job: PrintJobInfo, quality: Int) {
        val updated = PrintJobInfo.Builder(job).apply { putAdvancedOption(PcPrintService.OPTION_QUALITY, quality) }.build()
        setResult(RESULT_OK, Intent().putExtra(PrintService.EXTRA_PRINT_JOB_INFO, updated))
        finish()
    }
}
