package radio.ks3ckc.ft8af.ui.ft8u

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.k1af.ft8af.GeneralVariables
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.k1af.ft8af.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import radio.bi3bju.ft8_unicode.R
import radio.bi3bju.ft8_unicode.ft8u.Ft8uRxItem
import radio.bi3bju.ft8_unicode.ft8u.Ft8uStore
import radio.bi3bju.ft8_unicode.ft8u.Ft8uTx
import radio.bi3bju.ft8_unicode.ft8u.Ft8uTxItem
import radio.ks3ckc.ft8af.theme.Accent
import radio.ks3ckc.ft8af.theme.BgApp
import radio.ks3ckc.ft8af.theme.BgSurface
import radio.ks3ckc.ft8af.theme.TextMuted
import radio.ks3ckc.ft8af.theme.TextPrimary

/**
 * FT8 Unicode tab: full-page Windows-style panel.
 * History (RX left / TX right, long-press menu), input row with merged send/stop,
 * and the 字节/帧/时间 counters below the input (sent/total like the Windows panel).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Ft8uScreen(mainViewModel: MainViewModel) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var menuRecord by remember { mutableStateOf<Ft8uRecord?>(null) }

    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }

    val txTotal = Ft8uStore.txTotalFrames.value
    val txSent = Ft8uStore.txSentFrames.value
    val useTxCounters = sending || txTotal > 0
    val bytesTotal = if (useTxCounters) Ft8uStore.txTotalBytes.value else input.toByteArray(Charsets.UTF_8).size
    val inputFrames = remember(input) { Ft8uTx.packText(input)?.count ?: 0 }
    val framesTotal = if (useTxCounters) txTotal else inputFrames
    val sentFrames = if (useTxCounters) txSent.coerceIn(0, framesTotal) else 0
    val bytesSent = if (framesTotal > 0 && sentFrames >= framesTotal) {
        bytesTotal
    } else {
        minOf(bytesTotal, 9 * sentFrames)
    }
    val timeSent = sentFrames * 15
    val timeTotal = framesTotal * 15
    val slotTime = formatSlot(Ft8uTx.nextSlotStart(now))
    val records = mergedRecords(context, Ft8uStore.items, Ft8uStore.txItems)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgApp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.ft8u_title),
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(text = "i3=6", color = TextMuted, fontSize = 12.sp)
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (records.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(text = stringResource(R.string.ft8u_waiting), color = TextMuted, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(records) { record ->
                    Ft8uRecordRow(record, onLongPress = { menuRecord = record })
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    if (!sending) {
                        Ft8uStore.txSentFrames.value = 0
                        Ft8uStore.txTotalFrames.value = 0
                        Ft8uStore.txTotalBytes.value = 0
                    }
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.ft8u_input_hint), fontSize = 13.sp) },
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = {
                    if (sending) {
                        Ft8uTx.cancel()
                    } else {
                        val text = input
                        if (text.isBlank()) {
                            status = context.getString(R.string.ft8u_enter_text)
                        } else {
                            sending = true
                            status = context.getString(R.string.ft8u_preparing)
                            scope.launch {
                                Ft8uTx.send(context, text, GeneralVariables.getBaseFrequency()) { s, active ->
                                    status = s
                                    sending = active
                                    if (!active) {
                                        if (s == "transmit_complete") {
                                            input = ""
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.size(56.dp),
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(
                    text = stringResource(if (sending) R.string.ft8u_stop else R.string.ft8u_send),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = stringResource(R.string.ft8u_bytes) + " $bytesSent/$bytesTotal", color = TextMuted, fontSize = 12.sp)
            Text(text = stringResource(R.string.ft8u_frames) + " $sentFrames/$framesTotal", color = TextMuted, fontSize = 12.sp)
            Text(text = stringResource(R.string.ft8u_time_s) + " $timeSent/$timeTotal s", color = TextMuted, fontSize = 12.sp)
            Text(text = slotTime, color = TextMuted, fontSize = 12.sp)
        }

        if (status.isNotEmpty()) {
            Text(
                text = status,
                color = Accent,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }

    menuRecord?.let { record ->
        AlertDialog(
            onDismissRequest = { menuRecord = null },
            title = { Text(stringResource(R.string.ft8u_history_actions)) },
            text = {
                Column {
                    Text(text = record.text, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(record.text))
                        menuRecord = null
                    }) { Text(stringResource(R.string.ft8u_copy)) }
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(records.joinToString("\n\n") { formatRecord(it) }))
                        menuRecord = null
                    }) { Text(stringResource(R.string.ft8u_copy_all)) }
                    TextButton(onClick = {
                        Ft8uStore.clear()
                        menuRecord = null
                    }) { Text(stringResource(R.string.ft8u_clear_history)) }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { menuRecord = null }) { Text(stringResource(R.string.ft8u_close)) }
            },
        )
    }
}

private data class Ft8uRecord(
    val outgoing: Boolean,
    val slot: Int,
    val freq: Int,
    val snr: Int,
    val state: Int,
    val stateText: String,
    val band: String,
    val text: String,
)

private fun mergedRecords(context: android.content.Context, rx: List<Ft8uRxItem>, tx: List<Ft8uTxItem>): List<Ft8uRecord> {
    val out = ArrayList<Ft8uRecord>(rx.size + tx.size)
    for (r in rx) {
        val st = when (r.state) {
            0 -> context.getString(R.string.ft8u_status_receiving)
            2 -> context.getString(R.string.ft8u_status_received_error)
            3 -> context.getString(R.string.ft8u_status_received_incomplete)
            else -> context.getString(R.string.ft8u_status_received_complete)
        }
        out.add(Ft8uRecord(false, r.slot, r.freq, r.snr, r.state, st, r.band, r.text))
    }
    for (t in tx) {
        val st = when (t.state) {
            "transmit_in_progress" -> context.getString(R.string.ft8u_status_transmitting)
            "transmit_abort" -> context.getString(R.string.ft8u_status_transmit_abort)
            else -> context.getString(R.string.ft8u_status_transmit_complete)
        }
        out.add(Ft8uRecord(true, t.slot, t.freq, 0, 1, st, t.band, t.body.ifEmpty { t.text }))
    }
    out.sortWith(compareBy({ it.slot }, { it.outgoing }))
    return out
}

private fun formatRecord(record: Ft8uRecord): String {
    return "${dateTimeText(record.slot)} ${record.band} ${record.freq}Hz ${record.stateText}\n${record.text}"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Ft8uRecordRow(record: Ft8uRecord, onLongPress: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (record.outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .background(if (record.outgoing) Accent.copy(alpha = 0.12f) else BgSurface)
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = "${dateTimeText(record.slot)} ${record.band} ${record.freq}Hz ${record.stateText}",
                color = TextMuted,
                fontSize = 11.sp,
            )
            Text(
                text = record.text,
                color = TextPrimary,
                fontSize = 15.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

private fun formatSlot(epochMs: Long): String {
    val sec = epochMs / 1000
    val hh = (sec / 3600) % 24
    val mm = (sec / 60) % 60
    val ss = sec % 60
    return String.format("%02d:%02d:%02d", hh, mm, ss)
}

private fun dateTimeText(slot: Int): String {
    val t = java.time.Instant.ofEpochSecond(slot.toLong() * 15L).atOffset(java.time.ZoneOffset.UTC)
    return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(t)
}
