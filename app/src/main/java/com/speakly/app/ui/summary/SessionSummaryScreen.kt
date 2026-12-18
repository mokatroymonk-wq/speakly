package com.speakly.app.ui.summary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.speakly.app.data.SessionRecord
import com.speakly.app.domain.ProgressCalculator
import com.speakly.app.ui.components.LtrText
import com.speakly.app.ui.components.SectionCard
import com.speakly.app.ui.components.StatCard
import com.speakly.app.ui.components.formatDay

@Composable
fun SessionSummaryScreen(
    record: SessionRecord,
    fromChat: Boolean,
    onHome: () -> Unit,
    onNewChat: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 18.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = if (fromChat) "ملخص الجلسة" else "جلسة سابقة",
            style = MaterialTheme.typography.headlineMedium
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = formatDay(record.startedAt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "• ${record.mode.labelAr}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard(
                value = "${ProgressCalculator.msToMinutes(record.speakingMs)}",
                label = "دقيقة كلام",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = "${record.turns}",
                label = "ردودك",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = "${ProgressCalculator.msToMinutes(record.endedAt - record.startedAt)}",
                label = "مدة الجلسة",
                modifier = Modifier.weight(1f)
            )
        }

        SectionCard {
            Text("الملخص", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(record.summaryAr, style = MaterialTheme.typography.bodyLarge)
        }

        if (record.strengthsAr.isNotEmpty()) {
            SectionCard {
                Text("حاجات عملتها حلو 👏", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                record.strengthsAr.forEach { strength ->
                    Text(
                        text = "• $strength",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }

        if (record.notes.isNotEmpty()) {
            SectionCard {
                Text("ملاحظات بلطف", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                record.notes.forEach { note ->
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(
                            text = note.titleAr,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = note.noteAr,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (record.newWords.isNotEmpty()) {
            SectionCard {
                Text("كلمات جديدة (Live Words)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "الكلمات دي هترجع لك بكرة في جمل جديدة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                record.newWords.forEach { word ->
                    Column(Modifier.padding(bottom = 10.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            LtrText(
                                text = word.word,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (word.meaningAr.isNotBlank()) {
                                Text(
                                    text = " — ${word.meaningAr}",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                        if (word.example.isNotBlank()) {
                            LtrText(
                                text = word.example,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (record.nextFocusAr.isNotBlank()) {
            SectionCard {
                Text("الخطوة الجاية", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(record.nextFocusAr, style = MaterialTheme.typography.bodyLarge)
            }
        }

        Spacer(Modifier.height(4.dp))
        if (fromChat) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onHome,
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Text("الرئيسية", fontSize = 16.sp)
                }
                Button(
                    onClick = onNewChat,
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Text("محادثة جديدة", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Button(
                onClick = onHome,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(22.dp)
            ) {
                Text("الرئيسية", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
