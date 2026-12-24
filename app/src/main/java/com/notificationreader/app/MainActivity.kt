package com.notificationreader.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.notificationreader.app.ui.MainScreen
import com.notificationreader.app.ui.theme.NotificationReaderTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NotificationReaderTheme {
                MainScreen()
            }
        }
    }
}
