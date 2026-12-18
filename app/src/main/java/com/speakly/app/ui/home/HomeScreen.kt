package com.speakly.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.speakly.app.data.AppRepository
import com.speakly.app.data.SessionRecord
import com.speakly.app.data.UserProfile
import com.speakly.app.domain.LiveWords
import com.speakly.app.domain.MistakeTags
import com.speakly.app.domain.ProgressCalculator
import com.speakly.app.ui.components.LtrText
import com.speakly.app.ui.components.SectionCard
import com.speakly.app.ui.components.StatCard
import com.speakly.app.ui.components.formatDay

@Composable
fun HomeScreen(
    repo: AppRepository,
    refreshKey: Int,
    onStartChat: () -> Unit,
    onSettings: () -> Unit,
    onOpenSession: (SessionRecord) -> Unit
) {
    val now = remember(refreshKey) { System.currentTimeMillis() }
    val profile = remember(refreshKey) { repo.loadProfile() ?: UserProfile() }
    val sessions = remember(refreshKey) { repo.loadSessions().sortedByDescending { it.startedAt } }
    val words = remember(refreshKey) { repo.loadWords() }
    val hasKey = remember(refreshKey) { repo.hasApiKey() }
    val stats = remember(sessions, now) { ProgressCalculator.compute(sessions, now) }
    val dueWords = remember(words, now) { LiveWords.due(words, now, 5) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Speakly",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, contentDescription = "الإعدادات")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("أهلًا بيك 👋", style = MaterialTheme.typography.titleLarge)
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = "مستواك: ${profile.cefrLevel.labelAr}",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        if (!hasKey) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "محتاج مفتاح Gemini المجاني",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "عشان أتكلم معاك وأصحح لك، ضيف المفتاح من الإعدادات. الخطوات بسيطة وموجودة هناك.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Button(
                        onClick = onSettings,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Text("افتح الإعدادات")
                    }
                }
            }
        }

        Button(
            onClick = onStartChat,
            modifier = Modifier
                .fillMaxWidth()
                .height(78.dp),
            shape = RoundedCornerShape(26.dp)
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "ابدأ محادثة",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
        }

        SectionCard {
            Text("تقدمك الأسبوع ده", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${stats.weeklySpeakingMinutes} من ${stats.weeklyGoalMinutes} دقيقة كلام",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${stats.weeklySessions} جلسات",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(8.dp))
            val progress = if (stats.weeklyGoalMinutes > 0) {
                (stats.weeklySpeakingMinutes.toFloat() / stats.weeklyGoalMinutes).coerceIn(0f, 1f)
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(8.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primaryContainer
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "أيام اتكلمت فيها الأسبوع ده: ${stats.activeDaysThisWeek}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard(
                value = "${stats.totalSpeakingMinutes}",
                label = "دقيقة كلام",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = "${stats.totalSessions}",
                label = "جلسة",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = "${stats.longestSessionMinutes}",
                label = "أطول جلسة (دقيقة)",
                modifier = Modifier.weight(1f)
            )
        }

        if (dueWords.isNotEmpty()) {
            SectionCard {
                Text("كلمات النهارده (Live Words)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "كلمات ظهرت في محادثات قبل كده. هستخدمها معاك في جمل جديدة في المحادثة الجاية.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                dueWords.forEach { word ->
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

        if (stats.topMistakes.isNotEmpty()) {
            SectionCard {
                Text("أكتر حاجة بتتكرر", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                stats.topMistakes.forEach { (tag, count) ->
                    Row(
                        modifier = Modifier.padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = MistakeTags.titleFor(tag),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "$count مرة",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }

        if (sessions.isNotEmpty()) {
            Text("آخر الجلسات", style = MaterialTheme.typography.titleMedium)
            sessions.take(3).forEach { session ->
                SectionCard(modifier = Modifier.clickable { onOpenSession(session) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatDay(session.startedAt),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = session.mode.labelAr,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = session.summaryAr,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            SectionCard {
                Text(
                    text = "لسه مفيش جلسات. اضغط «ابدأ محادثة» واتكلم بحرية، وأنا هسجل تقدمك هنا.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
