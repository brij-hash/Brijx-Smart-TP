package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.ui.theme.MyApplicationTheme
import com.example.R
import kotlinx.coroutines.*
import java.util.Locale

class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var composeView: ComposeView? = null
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var serviceLifecycleOwner: ServiceLifecycleOwner

    private var speechRecognizer: SpeechRecognizer? = null
    private var isSpeechActive = false

    companion object {
        private const val CHANNEL_ID = "floating_teleprompter_channel"
        private const val NOTIFICATION_ID = 1001
        
        const val EXTRA_SCRIPT_TITLE = "extra_script_title"
        const val EXTRA_SCRIPT_CONTENT = "extra_script_content"
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        serviceLifecycleOwner = ServiceLifecycleOwner()
        serviceLifecycleOwner.start()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val scriptTitle = intent?.getStringExtra(EXTRA_SCRIPT_TITLE) ?: "Teleprompter Script"
        val scriptContent = intent?.getStringExtra(EXTRA_SCRIPT_CONTENT) ?: "No script loaded."

        if (composeView == null) {
            showOverlay(scriptTitle, scriptContent)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun showOverlay(title: String, content: String) {
        val density = resources.displayMetrics.density
        val defaultHeight = (360 * density).toInt()

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            defaultHeight,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (100 * density).toInt()
        }

        composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(serviceLifecycleOwner)
            setViewTreeViewModelStoreOwner(serviceLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(serviceLifecycleOwner)

            setContent {
                MyApplicationTheme {
                    FloatingTeleprompterUI(
                        title = title,
                        scriptText = content,
                        onClose = { stopSelf() },
                        onDrag = { dx, dy ->
                            params.x += dx.toInt()
                            params.y += dy.toInt()
                            try {
                                windowManager.updateViewLayout(composeView, params)
                            } catch (e: Exception) {
                                // View might be detached
                            }
                        },
                        onStartSpeech = { startSpeechListener() },
                        onStopSpeech = { stopSpeechListener() }
                    )
                }
            }
        }

        windowManager.addView(composeView, params)
    }

    private fun startSpeechListener() {
        if (speechRecognizer != null) return
        
        mainExecutor.execute {
            try {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        
                        override fun onError(error: Int) {
                            // If audio input is locked, notify the UI state to trigger fallback auto-scroll
                            isSpeechActive = false
                            speechRecognizer?.destroy()
                            speechRecognizer = null
                            sendBroadcast(Intent("com.example.teleprompter.SPEECH_ERROR"))
                        }

                        override fun onResults(results: Bundle?) {
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            if (!matches.isNullOrEmpty()) {
                                val spokenText = matches[0]
                                sendSpeechResultBroadcast(spokenText)
                            }
                            // Loop speech recognition in active mode
                            if (isSpeechActive) {
                                restartSpeech()
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            if (!matches.isNullOrEmpty()) {
                                val spokenText = matches[0]
                                sendSpeechResultBroadcast(spokenText)
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                }
                
                isSpeechActive = true
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                isSpeechActive = false
                speechRecognizer = null
                sendBroadcast(Intent("com.example.teleprompter.SPEECH_ERROR"))
            }
        }
    }

    private fun restartSpeech() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            isSpeechActive = false
        }
    }

    private fun stopSpeechListener() {
        isSpeechActive = false
        speechRecognizer?.stopListening()
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    private fun sendSpeechResultBroadcast(text: String) {
        val intent = Intent("com.example.teleprompter.SPEECH_RESULT").apply {
            putExtra("spoken_text", text)
        }
        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.app_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows overlay status"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Teleprompter Running")
            .setContentText("The floating teleprompter is active on top of other apps.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopSpeechListener()
        composeView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                // Already removed or detached
            }
        }
        serviceLifecycleOwner.stop()
    }

    // Custom LifecycleOwner, ViewModelStoreOwner, and SavedStateRegistryOwner for the ComposeView
    private class ServiceLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
        private val lifecycleRegistry = LifecycleRegistry(this)
        private val store = ViewModelStore()
        private val savedStateController = SavedStateRegistryController.create(this)

        init {
            savedStateController.performRestore(null)
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }

        fun start() {
            lifecycleRegistry.currentState = Lifecycle.State.STARTED
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
            store.clear()
        }

        override val lifecycle: Lifecycle = lifecycleRegistry
        override val viewModelStore: ViewModelStore = store
        override val savedStateRegistry: SavedStateRegistry = savedStateController.savedStateRegistry
    }
}

@Composable
fun FloatingTeleprompterUI(
    title: String,
    scriptText: String,
    onClose: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onStartSpeech: () -> Unit,
    onStopSpeech: () -> Unit
) {
    val context = LocalContext.current
    
    // States
    var isScrollingMode by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    
    var fontSize by remember { mutableStateOf(20f) }
    var scrollSpeed by remember { mutableStateOf(5f) } // 1 to 10 scale
    var bgOpacity by remember { mutableStateOf(0.7f) } // 0.1 to 0.9

    // Scrolling states
    val scrollState = rememberScrollState()
    var isVoiceTrackingEnabled by remember { mutableStateOf(false) }
    var showSpeechErrorFeedback by remember { mutableStateOf(false) }

    // Floating UI Dragging
    var lastDragOffset by remember { mutableStateOf(Offset(0f, 0f)) }

    // Listen to Speech Recognizer Broadcasts
    DisposableEffect(isVoiceTrackingEnabled, isPlaying) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    "com.example.teleprompter.SPEECH_RESULT" -> {
                        val spokenText = intent.getStringExtra("spoken_text") ?: ""
                        // Match words and scroll
                        val words = scriptText.split(" ")
                        val spokenWords = spokenText.lowercase().split(" ")
                        
                        if (spokenWords.isNotEmpty()) {
                            // Find matching word
                            val lastSpoken = spokenWords.last()
                            val index = words.indexOfFirst { it.lowercase().contains(lastSpoken) }
                            if (index != -1) {
                                val ratio = index.toFloat() / words.size.coerceAtLeast(1)
                                val targetScroll = (scrollState.maxValue * ratio).toInt()
                                CoroutineScope(Dispatchers.Main).launch {
                                    scrollState.animateScrollTo(targetScroll)
                                }
                            }
                        }
                    }
                    "com.example.teleprompter.SPEECH_ERROR" -> {
                        // Fail gracefully to auto-scroll
                        showSpeechErrorFeedback = true
                        isVoiceTrackingEnabled = false
                    }
                }
            }
        }

        val filter = android.content.IntentFilter().apply {
            addAction("com.example.teleprompter.SPEECH_RESULT")
            addAction("com.example.teleprompter.SPEECH_ERROR")
        }
        
        if (isVoiceTrackingEnabled && isPlaying) {
            onStartSpeech()
            context.registerReceiver(receiver, filter)
        } else {
            onStopSpeech()
        }

        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (e: Exception) {
                // Not registered
            }
        }
    }

    // Auto-scrolling coroutine loop
    LaunchedEffect(isPlaying, scrollSpeed, isVoiceTrackingEnabled) {
        if (isPlaying && !isVoiceTrackingEnabled) {
            while (isActive) {
                // ScrollSpeed maps to steps per frame
                val baseStep = scrollSpeed * 0.15f
                scrollState.dispatchRawDelta(baseStep)
                delay(16) // ~60fps continuous
            }
        }
    }

    // Background color with opacity
    val backgroundColor = Color.Black.copy(alpha = bgOpacity)

    Card(
        modifier = Modifier
            .fillMaxSize()
            .padding(4.dp)
            .testTag("floating_card_container"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = backgroundColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            
            // 1. Draggable Header / Drag Handle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.x, dragAmount.y)
                        }
                    }
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(vertical = 6.dp, horizontal = 12.dp)
                    .testTag("drag_handle_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Title
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )

                // Drag pill indicator
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.4f))
                )

                Spacer(modifier = Modifier.weight(1f))

                // Close Button
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("close_floating_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Teleprompter",
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 2. Script Reading Canvas Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .testTag("script_scroll_viewport")
                ) {
                    // Spacer to allow scrolling text out of bottom if needed, or starting nicely
                    Spacer(modifier = Modifier.height(30.dp))
                    Text(
                        text = scriptText,
                        color = Color.White,
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * 1.4f).sp,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(150.dp))
                }

                // Overlay target reading line indicator (Central overlay line guide)
                Divider(
                    color = Color.Cyan.copy(alpha = 0.5f),
                    thickness = 1.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                )

                // Feedback Banner if Speech recognition fails
                if (showSpeechErrorFeedback) {
                    Snackbar(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(4.dp),
                        action = {
                            TextButton(onClick = { showSpeechErrorFeedback = false }) {
                                Text("OK", color = Color.Cyan)
                            }
                        }
                    ) {
                        Text("Microphone busy - Falling back to auto-scroll", fontSize = 11.sp)
                    }
                }
            }

            // 3. UI Modes (State A vs State B)
            AnimatedVisibility(
                visible = !isScrollingMode,
                enter = fadeIn(animationSpec = tween(150)),
                exit = fadeOut(animationSpec = tween(150))
            ) {
                // State A: Configuration Mode
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.85f))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("config_panel")
                ) {
                    // Font & Speed Slider row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Font Size Slider
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Font Size", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
                                Text("${fontSize.toInt()}sp", color = Color.Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = fontSize,
                                onValueChange = { fontSize = it },
                                valueRange = 14f..36f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.Cyan,
                                    activeTrackColor = Color.Cyan
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }

                        // Speed Slider
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Speed", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
                                Text("${scrollSpeed.toInt()}", color = Color.Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = scrollSpeed,
                                onValueChange = { scrollSpeed = it },
                                valueRange = 1f..10f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.Cyan,
                                    activeTrackColor = Color.Cyan
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    // Opacity Slider row + Start button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1.2f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Opacity", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
                                Text("${(bgOpacity * 100).toInt()}%", color = Color.Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = bgOpacity,
                                onValueChange = { bgOpacity = it },
                                valueRange = 0.1f..0.9f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.Cyan,
                                    activeTrackColor = Color.Cyan
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }

                        // Voice mode toggle
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(0.8f)
                                .clickable { isVoiceTrackingEnabled = !isVoiceTrackingEnabled }
                                .padding(vertical = 2.dp)
                        ) {
                            Checkbox(
                                checked = isVoiceTrackingEnabled,
                                onCheckedChange = { isVoiceTrackingEnabled = it },
                                colors = CheckboxDefaults.colors(checkedColor = Color.Cyan, checkmarkColor = Color.Black),
                                modifier = Modifier.size(32.dp)
                            )
                            Text("Voice Follow", color = Color.White, fontSize = 10.sp)
                        }

                        // Action Start Button
                        Button(
                            onClick = {
                                isScrollingMode = true
                                isPlaying = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.Cyan),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("start_scrolling_btn")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Start", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isScrollingMode,
                enter = fadeIn(animationSpec = tween(150)),
                exit = fadeOut(animationSpec = tween(150))
            ) {
                // State B: Immersive Scrolling Controls (Highly transparent clean-up menu)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.3f))
                        .padding(vertical = 4.dp, horizontal = 16.dp)
                        .testTag("immersive_panel"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Small Mode/Status indicator
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isPlaying) Color.Green else Color.Yellow)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isVoiceTrackingEnabled) "Voice Active" else "Auto Scrolling",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Main Controls
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Play / Pause
                        IconButton(
                            onClick = { isPlaying = !isPlaying },
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.15f), CircleShape)
                                .size(36.dp)
                                .testTag("play_pause_floating_btn")
                        ) {
                            if (isPlaying) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(modifier = Modifier.width(3.dp).height(12.dp).background(Color.White))
                                    Box(modifier = Modifier.width(3.dp).height(12.dp).background(Color.White))
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Stop / Back
                        IconButton(
                            onClick = {
                                isScrollingMode = false
                                isPlaying = false
                                CoroutineScope(Dispatchers.Main).launch {
                                    scrollState.scrollTo(0)
                                }
                            },
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.15f), CircleShape)
                                .size(36.dp)
                                .testTag("stop_back_floating_btn")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .background(Color.White, RoundedCornerShape(1.dp))
                            )
                        }
                    }
                }
            }
        }
    }
}

// Inline Offset definition for dragging support inside the Composable
private data class Offset(val x: Float, val y: Float)
