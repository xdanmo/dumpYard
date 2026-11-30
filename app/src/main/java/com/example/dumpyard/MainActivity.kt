package com.example.dumpyard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.dumpyard.ui.navigation.DumpYardNavHost
import com.example.dumpyard.ui.theme.DumpYardTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DumpYardTheme {
                DumpYardNavHost()
            }
        }
    }
}
