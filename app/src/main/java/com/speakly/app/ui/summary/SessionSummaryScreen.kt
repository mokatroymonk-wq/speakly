package com.speakly.app.ui.summary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.speakly.app.data.AppRepository
import com.speakly.app.data.MistakeNote
import com.speakly.app.domain.ProgressCalculator
import com.speakly.app.ui.components.LtrText
import com.speakly.app.ui.components.SectionCard
import com.speakly.app.ui.components.StatCard
import com.speakly.app.ui.components.formatDay

@Composable
fun SessionSummaryScreen(
    record: com.speakly.app.data.SessionRecord,
    repo: AppRepository,
    fromChat: Boolean,
    onHome: () -> Unit,
    onNewChat: () -> Unit
) {
    var session by remember(record.id) { mutableStateOf(record) }
    var notesFeedback by remember(record.id) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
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
                text = formatDay(session.startedAt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "• ${session.mode.labelAr}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard(
                value = "${ProgressCalculator.msToMinutes(session.speakingMs)}",
                label = "دقيقة كلام",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = "${session.turns}",
                label = "ردودك",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = "${ProgressCalculator.msToMinutes(session.endedAt - session.startedAt)}",
                label = "مدة الجلسة",
                modifier = Modifier.weight(1f)
            )
        }

        SectionCard {
            Text("الملخص", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(session.summaryAr, style = MaterialTheme.typography.bodyLarge)
        }

        if (session.strengthsAr.isNotEmpty()) {
            SectionCard {
                Text("حاجات عملتها حلو 👏", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                session.strengthsAr.forEach { strength ->
                    Text(
                        text = "• $strength",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }

        if (session.notes.isNotEmpty()) {
            SectionCard {
                Text("ملاحظات بلطف", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "لو أي ملاحظة دي غلط لأن الكلام اتّفهم غلط، اضغط «ده مش كلامي» وهنشيلها فورًا.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                session.notes.forEach { note ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(
                            text = note.titleAr,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        if (note.said.isNotBlank()) {
                            Text(
                                text = "اللي اتسمع منك:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LtrText(
                                text = note.said,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (note.better.isNotBlank()) {
                            Text(
                                text = "الأصح:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LtrText(
                                text = note.better,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = note.noteAr,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = {
                                val updated = repo.dismissNote(session.id, note)
                                if (updated != null) {
                                    session = updated
                                    notesFeedback = "تمام، شيلنا الملاحظة دي. مش هتتحسب في أخطائك ولا هترجع تاني."
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
                        ) {
                            Text("الفهم غلط / ده مش كلامي")
                        }
                    }
                }
                notesFeedback?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        if (session.newWords.isNotEmpty()) {
            SectionCard {
                Text("كلمات جديدة (Live Words)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "الكلمات دي هترجع لك بكرة في جمل جديدة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                session.newWords.forEach { word ->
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

        if (session.nextFocusAr.isNotBlank()) {
            SectionCard {
                Text("الخطوة الجاية", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(session.nextFocusAr, style = MaterialTheme.typography.bodyLarge)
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
