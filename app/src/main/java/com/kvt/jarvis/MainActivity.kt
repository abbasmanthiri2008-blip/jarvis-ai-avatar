package com.kvt.jarvis

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import com.kvt.jarvis.ui.screens.AvatarStudioScreen
import com.kvt.jarvis.ui.screens.ChatScreen
import com.kvt.jarvis.ui.screens.ModelHubScreen
import com.kvt.jarvis.ui.screens.SystemScreen
import com.kvt.jarvis.ui.screens.VideoCallScreen
import com.kvt.jarvis.ui.theme.JarvisColors
import com.kvt.jarvis.ui.theme.JarvisTheme

private enum class JarvisTab(val label: String, val icon: ImageVector) {
    CALL("Call", Icons.Default.VideoCall),
    CHAT("Chat", Icons.Default.Chat),
    MODELS("Models", Icons.Default.Memory),
    STUDIO("Studio", Icons.Default.AutoFixHigh),
    SYSTEM("System", Icons.Default.Tune)
}

class MainActivity : ComponentActivity() {
    private val viewModel: JarvisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashLogRecorder()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            JarvisTheme {
                JarvisAppRoot(viewModel)
            }
        }
    }

    private fun installCrashLogRecorder() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev?.javaClass?.name?.startsWith("com.kvt.jarvis") == true) return
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val trace = java.io.StringWriter().also { sw ->
                    throwable.printStackTrace(java.io.PrintWriter(sw))
                }.toString()
                val header = "Time: ${java.util.Date()}\nThread: ${thread.name}\n\n"
                java.io.File(filesDir, "last_crash.txt").writeText((header + trace).take(6000))
            } catch (_: Throwable) {}
            prev?.uncaughtException(thread, throwable)
        }
    }
}

@Composable
private fun JarvisAppRoot(vm: JarvisViewModel) {
    val state by vm.state.collectAsState()
    var activeTab by remember { mutableStateOf(JarvisTab.CALL) }
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val imeVisible = imeBottomPx > 0

    Scaffold(
        containerColor = JarvisColors.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            // Hide bottom NavigationBar while keyboard is open (exact ChatGPT / Gemini feel!)
            AnimatedVisibility(
                visible = !imeVisible,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                NavigationBar(containerColor = JarvisColors.Surface) {
                    JarvisTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = JarvisColors.Cyan,
                                selectedTextColor = JarvisColors.Cyan,
                                indicatorColor = JarvisColors.SurfaceElevated,
                                unselectedIconColor = JarvisColors.TextSecondary,
                                unselectedTextColor = JarvisColors.TextSecondary
                            )
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
        ) {
            when (activeTab) {
                JarvisTab.CALL -> VideoCallScreen(
                    state = state,
                    vm = vm,
                    onOpenStudio = { activeTab = JarvisTab.STUDIO }
                )
                JarvisTab.CHAT -> ChatScreen(
                    state = state,
                    vm = vm,
                    onJumpToAvatar = { activeTab = JarvisTab.CALL },
                    onOpenAiSettings = { activeTab = JarvisTab.MODELS }
                )
                JarvisTab.MODELS -> ModelHubScreen(
                    state = state,
                    vm = vm,
                    onOpenGeminiSettings = { activeTab = JarvisTab.SYSTEM }
                )
                JarvisTab.STUDIO -> AvatarStudioScreen(state = state, vm = vm)
                JarvisTab.SYSTEM -> SystemScreen(state = state, vm = vm)
            }
        }
    }

    // Explicit user confirmation dialog for Android automation actions
    state.pendingConfirmationActionId?.let { actionId ->
        val action = vm.automation.availableActions().firstOrNull { it.id == actionId }
        AlertDialog(
            onDismissRequest = { vm.dismissAutomationConfirmation() },
            title = { Text("Confirm Action") },
            text = {
                Text("Allow JARVIS to execute: ${action?.title ?: actionId}?\n${action?.tamilSubtitle.orEmpty()}")
            },
            confirmButton = {
                Button(onClick = { vm.confirmAutomationAction() }) { Text("Confirm") }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissAutomationConfirmation() }) { Text("Cancel") }
            }
        )
    }
}
