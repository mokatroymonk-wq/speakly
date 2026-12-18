package com.speakly.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.speakly.app.ui.SpeaklyRoot
import com.speakly.app.ui.theme.SpeaklyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SpeaklyTheme {
                SpeaklyRoot()
            }
        }
    }
}
