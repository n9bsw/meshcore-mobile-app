package io.github.thatsfguy.meshcore.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import io.github.thatsfguy.meshcore.android.storage.MessageEntity
import io.github.thatsfguy.meshcore.android.storage.MessageRepository
import io.github.thatsfguy.meshcore.android.ui.MeshCoreViewModel
import io.github.thatsfguy.meshcore.engine.EngineState
import java.text.DateFormat
import java.util.Date

enum class CortexStatus(val code: Char, val label: String) {
    OK('0', "OK"),
    LIMITED('1', "Limited"),
    OUT('2', "Out");

    companion object {
        fun fromChar(c: Char): CortexStatus = when (c) {
            '0' -> OK
            '1' -> LIMITED
            '2' -> OUT
            else -> throw IllegalArgumentException("Invalid status code: '$c'")
        }
    }
}

enum class CortexCategory(val shortLabel: String, val fullLabel: String) {
    WEATHER("Wthr", "Weather"),
    POWER("Powr", "Power"),
    INTERNET("Int", "Internet"),
    FOOD("Food", "Food"),
    WATER("H2O", "Water"),
    SHELTER("Shltr", "Shelter"),
    MEDICAL("Med", "Medical"),
    COMMS("Comms", "Comms"),
    FUEL("Fuel", "Fuel"),
    TRAVEL("Trvl", "Travel")
}

data class Recon9StatusReport(
    val version: String = "SR1",
    val states: List<CortexStatus> = List(10) { CortexStatus.OK },
    val remark: String = "",
    val senderName: String = "Local",
    val hopsLabel: String = "direct",
    val timestampLabel: String = "now"
) {
    init {
        require(states.size == 10) { "Expected 10 category states, got ${states.size}" }
    }

    fun encode(): String {
        val digits = states.joinToString(separator = "") { it.code.toString() }
        val cleanRemark = remark.trim()
        return if (cleanRemark.isEmpty()) "$version $digits" else "$version $digits $cleanRemark"
    }

    companion object {
        private val MESSAGE_REGEX = Regex("""^(SR\d+)\s+([012]{10})(?:\s+(.*))?$""")

        fun decode(
            raw: String,
            senderName: String = "Mesh Node",
            hopsLabel: String = "1 hop",
            timestampLabel: String = "just now"
        ): Recon9StatusReport? {
            val match = MESSAGE_REGEX.matchEntire(raw.trim()) ?: return null
            val version = match.groupValues[1]
            if (version != "SR1") return null
            val digits = match.groupValues[2]
            val remark = match.groupValues.getOrElse(3) { "" }.trim()
            return Recon9StatusReport(
                version = version,
                states = digits.map { CortexStatus.fromChar(it) },
                remark = remark,
                senderName = senderName,
                hopsLabel = hopsLabel,
                timestampLabel = timestampLabel
            )
        }

        fun fromMessageEntity(m: MessageEntity, selfName: String?): Recon9StatusReport? {
            val sender = if (m.outgoing) {
                selfName?.takeIf { it.isNotBlank() } ?: "You"
            } else {
                m.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            }
            val hopsStr = when (val h = m.hops) {
                null -> "direct"
                0 -> "0 hops"
                1 -> "1 hop"
                else -> "$h hops"
            }
            val timeMillis = if (m.timestamp > 0) m.timestamp * 1000 else m.receivedAt
            val timeStr = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timeMillis))
            return decode(
                raw = m.text,
                senderName = sender,
                hopsLabel = hopsStr,
                timestampLabel = timeStr
            )
        }
    }
}

private val GreenBg = Color(0xFF1B5E20)
private val GreenFg = Color(0xFFE8F5E9)
private val YellowBg = Color(0xFFF57F17)
private val YellowFg = Color(0xFFFFF8E1)
private val RedBg = Color(0xFFB71C1C)
private val RedFg = Color(0xFFFFEBEE)

private fun statusContainerColor(status: CortexStatus): Color = when (status) {
    CortexStatus.OK -> GreenBg
    CortexStatus.LIMITED -> YellowBg
    CortexStatus.OUT -> RedBg
}

private fun statusContentColor(status: CortexStatus): Color = when (status) {
    CortexStatus.OK -> GreenFg
    CortexStatus.LIMITED -> YellowFg
    CortexStatus.OUT -> RedFg
}

@Composable
fun Recon9CortexScreen(
    vm: MeshCoreViewModel,
    nav: NavController,
    channelIdx: Int? = null,
    modifier: Modifier = Modifier
) {
    val channels by vm.dbChannels.collectAsState()
    val engineState by vm.engineState.collectAsState()
    val selfName = vm.selfInfo.collectAsState().value?.name

    val targetChannelIdx = channelIdx ?: channels.firstOrNull { ch ->
        val clean = ch.name.removePrefix("#").trim()
        clean.equals("recon9cortex", ignoreCase = true)
    }?.idx

    var autoJoinAttempted by remember { mutableStateOf(false) }
    LaunchedEffect(targetChannelIdx, engineState) {
        if (targetChannelIdx == null && engineState == EngineState.Ready && !autoJoinAttempted) {
            autoJoinAttempted = true
            vm.joinHashtagChannel("recon9cortex")
        }
    }

    val messages by remember(targetChannelIdx) {
        if (targetChannelIdx != null) {
            vm.threadPaged(MessageRepository.KIND_CHANNEL, targetChannelIdx.toString(), 100)
        } else {
            kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        }
    }.collectAsState()

    val decodedReports = remember(messages, selfName) {
        messages.mapNotNull { msg ->
            Recon9StatusReport.fromMessageEntity(msg, selfName)
        }
    }

    val draftStates = remember { mutableStateListOf(*Array(10) { CortexStatus.OK }) }
    var remark by remember { mutableStateOf("") }

    val draftReport = Recon9StatusReport(
        version = "SR1",
        states = draftStates.toList(),
        remark = remark
    )
    val encodedPreview = draftReport.encode()
    val byteCount = encodedPreview.toByteArray(Charsets.UTF_8).size

    val statusText = when {
        targetChannelIdx != null -> "#recon9cortex (Ch $targetChannelIdx)"
        engineState == EngineState.Ready -> "Creating #recon9cortex…"
        else -> "Connect radio to create #recon9cortex"
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0F141A)),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF18202A)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Send Status Report",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = statusText,
                                color = Color(0xFF64B5F6),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }

                        OutlinedButton(
                            onClick = { nav.popBackStack() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Back", fontSize = 12.sp, color = Color(0xFFE0E0E0))
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    CortexCategory.entries.forEachIndexed { index, category ->
                        CategoryStatusRow(
                            category = category,
                            current = draftStates[index],
                            onSelect = { chosen -> draftStates[index] = chosen }
                        )
                        if (index < CortexCategory.entries.lastIndex) {
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = remark,
                        onValueChange = { if (it.length <= 100) remark = it },
                        label = { Text("Remark (optional)") },
                        placeholder = { Text("e.g. lines down on SR 135") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = encodedPreview,
                            color = Color(0xFFCFD8DC),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "$byteCount/141 bytes",
                            color = if (byteCount <= 141) Color(0xFF90A4AE) else Color(0xFFEF5350),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                targetChannelIdx?.let { idx ->
                                    vm.sendChannelMessage(idx, encodedPreview)
                                    remark = ""
                                }
                            },
                            enabled = targetChannelIdx != null && byteCount <= 141,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE65100)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Send report", fontWeight = FontWeight.SemiBold)
                        }

                        OutlinedButton(
                            onClick = {
                                for (i in draftStates.indices) draftStates[i] = CortexStatus.OK
                            }
                        ) {
                            Text("All green", color = Color(0xFFE0E0E0))
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Status Reports (${decodedReports.size})",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        items(decodedReports) { report ->
            DecodedStatusRowCard(report = report)
        }
    }
}

@Composable
private fun CategoryStatusRow(
    category: CortexCategory,
    current: CortexStatus,
    onSelect: (CortexStatus) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = category.fullLabel,
            color = Color(0xFFE0E0E0),
            fontSize = 13.sp,
            modifier = Modifier.width(86.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CortexStatus.entries.forEach { option ->
                val selected = option == current
                val bg = if (selected) statusContainerColor(option) else Color(0xFF232D3B)
                val fg = if (selected) statusContentColor(option) else Color(0xFF90A4AE)
                val borderColor = if (selected) fg.copy(alpha = 0.7f) else Color(0xFF37474F)

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(bg)
                        .border(1.dp, borderColor, RoundedCornerShape(6.dp))
                        .clickable { onSelect(option) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = option.label,
                        color = fg,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun DecodedStatusRowCard(report: Recon9StatusReport) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF18202A)),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = report.senderName,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
                Text(
                    text = "${report.timestampLabel} • ${report.hopsLabel}",
                    color = Color(0xFF90A4AE),
                    fontSize = 11.sp
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CortexCategory.entries.forEachIndexed { idx, cat ->
                    val st = report.states[idx]
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(4.dp))
                            .background(statusContainerColor(st))
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = cat.shortLabel,
                            color = statusContentColor(st),
                            fontSize = 9.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = st.code.toString(),
                            color = statusContentColor(st),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            if (report.remark.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = report.remark,
                    color = Color(0xFFCFD8DC),
                    fontSize = 12.sp
                )
            }
        }
    }
}