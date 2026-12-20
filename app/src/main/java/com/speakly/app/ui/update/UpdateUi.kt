package com.speakly.app.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.speakly.app.updates.UpdateManager
import com.speakly.app.updates.UpdateState

/** A small card on the home screen when a newer version exists. */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by UpdateManager.state.collectAsState()

    when (val current = state) {
        is UpdateState.Available -> Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "فيه تحديث جديد ${current.info.versionName}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    text = "التنزيل بيشتغل في الخلفية ويكمّل حتى لو قفلت الشاشة. بعد ما يخلص، اضغط «ثبّت الآن». بياناتك هتفضل زي ما هي.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { UpdateManager.download(context, current.info) },
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text("تحديث")
                    }
                    TextButton(onClick = { UpdateManager.dismiss() }) {
                        Text("بعدين")
                    }
                }
            }
        }

        is UpdateState.Downloading -> Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("بننزّل التحديث ${current.percent}٪", style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(
                    progress = { current.percent / 100f },
                    modifier = Modifier.fillMaxWidth().height(8.dp)
                )
                TextButton(onClick = { UpdateManager.cancel(context) }) {
                    Text("إلغاء التنزيل")
                }
            }
        }

        is UpdateState.Failed -> Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = current.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current.signatureMismatch) {
                        TextButton(onClick = { UpdateManager.openReleasePage(context) }) {
                            Text("افتح صفحة التحميل")
                        }
                    }
                    TextButton(onClick = { UpdateManager.dismiss() }) {
                        Text("تمام")
                    }
                }
            }
        }

        else -> Unit
    }
}

/** The updates card inside settings. */
@Composable
fun UpdateSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    var permissionHint by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("التحديثات", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            when (val current = state) {
                is UpdateState.Checking -> Text("بنتأكد من التحديثات…", style = MaterialTheme.typography.bodyMedium)
                is UpdateState.UpToDate -> Text(
                    text = "التطبيق محدث لآخر نسخة ✓",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )

                is UpdateState.Available -> {
                    Text(
                        text = "فيه نسخة جديدة ${current.info.versionName}.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(
                        onClick = { UpdateManager.download(context, current.info) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Text("نزّل التحديث")
                    }
                }

                is UpdateState.Downloading -> {
                    Text("جاري التنزيل: ${current.percent}٪", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(
                        progress = { current.percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(8.dp)
                    )
                    TextButton(onClick = { UpdateManager.cancel(context) }) { Text("إلغاء") }
                }

                is UpdateState.Ready -> {
                    Text(
                        text = "النسخة ${current.info.versionName} نزلت وجاهزة.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Button(
                        onClick = { permissionHint = !UpdateManager.install(context) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Text("ثبّت الآن")
                    }
                    if (permissionHint) {
                        Text(
                            text = "فعّل «تثبيت تطبيقات غير معروفة» لـSpeakly، وبعدها ارجع ودوس «ثبّت الآن» تاني.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                is UpdateState.Failed -> {
                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    if (current.signatureMismatch) {
                        TextButton(onClick = { UpdateManager.openReleasePage(context) }) {
                            Text("افتح صفحة التحميل")
                        }
                    }
                }

                else -> Text(
                    text = "التطبيق بيتأكد من التحديثات لوحده كل يوم.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state !is UpdateState.Downloading) {
                TextButton(onClick = { UpdateManager.checkNow(context) }) {
                    Text("اتأكد من التحديثات دلوقتي")
                }
            }
        }
    }
}

/** The download/install dialogs shown above every screen. */
@Composable
fun UpdateDialogs() {
    val context = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    var permissionHint by remember { mutableStateOf(false) }

    when (val current = state) {
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("بننزّل النسخة الجديدة") },
            text = {
                Column {
                    Text("${current.percent}٪")
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { current.percent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "التنزيل هيكمل حتى لو قفلت الشاشة. تقدر تلغي في أي وقت.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { UpdateManager.cancel(context) }) { Text("إلغاء") }
            }
        )

        is UpdateState.Ready -> AlertDialog(
            onDismissRequest = {},
            title = { Text("النسخة الجديدة نزلت") },
            text = {
                Column {
                    Text("دوس «ثبّت الآن»، وبعدها دوس «تحديث» في شاشة التسطيب. بياناتك هتفضل زي ما هي.")
                    if (permissionHint) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "فعّل «تثبيت تطبيقات غير معروفة» لـSpeakly، وبعدها ارجع ودوس «ثبّت الآن» تاني.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    permissionHint = !UpdateManager.install(context)
                }) { Text("ثبّت الآن") }
            },
            dismissButton = {
                TextButton(onClick = { UpdateManager.dismiss() }) { Text("بعدين") }
            }
        )

        else -> Unit
    }
}
