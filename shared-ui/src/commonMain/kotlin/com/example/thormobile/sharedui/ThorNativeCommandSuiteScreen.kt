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
    platformLabel: String,
    initialTab: String = "expenses",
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "PROJECT THOR NATIVE",
                        color = ThorNorsePalette.GoldBright,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                        letterSpacing = 1.2.sp,
                    )
                    if (activeTab == "expenses") {
                        Button(
                            onClick = { activeTab = "expenses" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ThorNorsePalette.GoldChiseled,
                                contentColor = Color(0xFF0A0D14),
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) { Text("MONTHLY BILLS", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                    } else {
                        OutlinedButton(
                            onClick = { activeTab = "expenses" },
                            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) { Text("MONTHLY BILLS", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    }
                    if (activeTab == "valhalla") {
                        Button(
                            onClick = { activeTab = "valhalla" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ThorNorsePalette.BifrostCyan,
                                contentColor = Color(0xFF06131A),
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) { Text("VALHALLA LOGBOOK", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                    } else {
                        OutlinedButton(
                            onClick = { activeTab = "valhalla" },
                            border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) { Text("VALHALLA LOGBOOK", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            if (activeTab == "expenses") {
                MonthlyExpensesScreen(dataSource = expensesSource, platformLabel = platformLabel, onBack = null)
            } else {
                ValhallaLogbookScreen(dataSource = valhallaSource, platformLabel = platformLabel, onBack = null)
            }
        }
    }
}
