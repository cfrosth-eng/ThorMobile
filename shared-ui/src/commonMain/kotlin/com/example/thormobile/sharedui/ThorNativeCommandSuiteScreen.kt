package com.example.thormobile.sharedui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ThorNativeCommandSuiteScreen(
    valhallaSource: ValhallaDataSource,
    expensesSource: MonthlyExpensesDataSource,
    jukeboxiSource: JukeboxiDataSource? = null,
    jukeboxiPlayer: JukeboxiPlayerController? = null,
    obdSource: ObdTelemetryDataSource? = null,
    onSaveObdExport: ((String, String) -> String)? = null,
    onPickAudioFiles: ((List<Pair<String, String>>) -> Unit) -> Unit = {},
    platformLabel: String,
    initialTab: String = "obd",
) {
    var activeTab by remember { mutableStateOf(initialTab) }
    ThorNorseTheme {
        Column(modifier = Modifier.fillMaxSize().background(ThorNorsePalette.ObsidianBg)) {
            Surface(
                color = Color(0xFF0C111C),
                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "PROJECT THOR NATIVE",
                        color = ThorNorsePalette.GoldBright,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                        letterSpacing = 1.2.sp,
                    )
                    if (obdSource != null) {
                        SuiteTabBtn("OBD2 TELEMETRY", activeTab == "obd", ThorNorsePalette.EmeraldVerified) { activeTab = "obd" }
                    }
                    if (jukeboxiSource != null && jukeboxiPlayer != null) {
                        SuiteTabBtn("JUKEBOXI", activeTab == "jukeboxi", ThorNorsePalette.AmberReopened) { activeTab = "jukeboxi" }
                    }
                    SuiteTabBtn("MONTHLY BILLS", activeTab == "expenses", ThorNorsePalette.GoldChiseled) { activeTab = "expenses" }
                    SuiteTabBtn("VALHALLA LOGBOOK", activeTab == "valhalla", ThorNorsePalette.BifrostCyan) { activeTab = "valhalla" }
                }
            }
            when (activeTab) {
                "obd" -> if (obdSource != null) {
                    ObdTelemetryScreen(dataSource = obdSource, platformLabel = platformLabel, onSaveExport = onSaveObdExport)
                } else {
                    ValhallaLogbookScreen(dataSource = valhallaSource, platformLabel = platformLabel)
                }
                "jukeboxi" -> if (jukeboxiSource != null && jukeboxiPlayer != null) {
                    JukeboxiScreen(dataSource = jukeboxiSource, player = jukeboxiPlayer, platformLabel = platformLabel, onPickAudioFiles = onPickAudioFiles)
                } else {
                    MonthlyExpensesScreen(dataSource = expensesSource, platformLabel = platformLabel)
                }
                "expenses" -> MonthlyExpensesScreen(dataSource = expensesSource, platformLabel = platformLabel)
                else -> ValhallaLogbookScreen(dataSource = valhallaSource, platformLabel = platformLabel)
            }
        }
    }
}

@Composable
private fun SuiteTabBtn(label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    if (selected) {
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0A0D14)),
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp),
            shape = RoundedCornerShape(8.dp),
        ) { Text(label, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
    } else {
        OutlinedButton(
            onClick = onClick,
            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp),
            shape = RoundedCornerShape(8.dp),
        ) { Text(label, color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
    }
}
