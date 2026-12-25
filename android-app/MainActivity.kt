package com.tarke4618.lilyflower

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.VideoLibrary

// Lilyflower Red Colors
val RedPrimary = Color(0xFFD32F2F)
val RedDark = Color(0xFFB71C1C)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LilyflowerTheme {
                MainScreen()
            }
        }
    }
}

@Composable
fun LilyflowerTheme(content: @Composable () -> Unit) {
    val colorScheme = lightColorScheme(
        primary = RedPrimary,
        secondary = RedDark,
        background = Color(0xFFF8F9FA),
        surface = Color.White
    )
    MaterialTheme(colorScheme = colorScheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    var selectedTab by remember { mutableStateOf(0) }
    
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Lilyflower Gallery", color = RedPrimary) })
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Photo, "Photos") },
                    label = { Text("Photos") },
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 }
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Default.VideoLibrary, "Videos") },
                    label = { Text("Videos") },
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (selectedTab == 0) {
                Text("Photos Grid (Kotlin/Compose Implementation)", modifier = Modifier.padding(16.dp))
            } else {
                Text("Videos Grid (Kotlin/Compose Implementation)", modifier = Modifier.padding(16.dp))
            }
        }
    }
}
