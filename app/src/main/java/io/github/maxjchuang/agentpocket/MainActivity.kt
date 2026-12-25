package io.github.maxjchuang.agentpocket

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // v2.9：主题由 AppState 的「外观」偏好驱动（system / light / dark）
            CodexApp()
        }
    }
}
