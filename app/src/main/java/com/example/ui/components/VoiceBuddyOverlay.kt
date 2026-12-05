package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.PreviewItemDto
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.viewmodel.LiveActivityUi
import com.example.voice.VoiceBuddyPhase
import com.example.voice.VoiceBuddyState

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Full-screen Hands-Free Voice Coding Buddy ("Envo Voice") overlay.
 * Keeps the screen awake beside your RDP monitor, visualizes live audio/AI state
 * with a reactive Studio Aura Orb, streams TTS sentence-by-sentence, and auto-resumes listening.
 */
@Composable
fun VoiceBuddyOverlay(
    voiceState: VoiceBuddyState,
    liveActivity: LiveActivityUi?,
    isTurnRunning: Boolean,
    activePreviews: List<PreviewItemDto>,
    modelDisplayName: String,
    onInterruptAndListen: () -> Unit,
    onPause: () -> Unit,
    onStopTurn: () -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleAutoContinue: () -> Unit,
    onToggleAnnounceProgress: () -> Unit,
    onOpenPreview: (PreviewItemDto) -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    // Keep screen awake on your desk while hands-free voice coding buddy is active
    DisposableEffect(Unit) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    BackHandler {
        onExit()
    }

    val accentColor = when (voiceState.phase) {
        VoiceBuddyPhase.LISTENING -> EmeraldBright
        VoiceBuddyPhase.THINKING -> AmberBright
        VoiceBuddyPhase.SPEAKING -> CyanTertiary
        VoiceBuddyPhase.PAUSED -> InkMuted
        VoiceBuddyPhase.OFF -> InkMuted
    }

    val secondaryColor = when (voiceState.phase) {
        VoiceBuddyPhase.LISTENING -> CyanTertiary
        VoiceBuddyPhase.THINKING -> EmeraldPrimary
        VoiceBuddyPhase.SPEAKING -> EmeraldBright
        VoiceBuddyPhase.PAUSED -> ObsidianBorder
        VoiceBuddyPhase.OFF -> ObsidianBorder
    }

    val phaseHeadline = when (voiceState.phase) {
        VoiceBuddyPhase.LISTENING -> "Listening…"
        VoiceBuddyPhase.THINKING -> liveActivity?.label?.ifBlank { "Working on your RDP…" } ?: "Working on your RDP…"
        VoiceBuddyPhase.SPEAKING -> "Agentfone is speaking"
        VoiceBuddyPhase.PAUSED -> "Voice paused"
        VoiceBuddyPhase.OFF -> "Voice off"
    }

    val phaseHint = when (voiceState.phase) {
        VoiceBuddyPhase.LISTENING -> "Speak naturally · say \"stop\" to cancel · \"exit voice\" to close"
        VoiceBuddyPhase.THINKING -> "Tap orb to stop or wait for Agentfone's spoken answer"
        VoiceBuddyPhase.SPEAKING -> "Tap orb anytime to interrupt and speak"
        VoiceBuddyPhase.PAUSED -> "Tap the orb below to resume hands-free coding"
        VoiceBuddyPhase.OFF -> ""
    }

    val speedLabel = "${"%.1f".format(voiceState.speechRate)}x"

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("voice_buddy_overlay"),
        color = ObsidianCanvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 1. Sleek Top Controls Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(
                                Brush.linearGradient(listOf(EmeraldPrimary, CyanTertiary)),
                                RoundedCornerShape(10.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = ObsidianCanvas,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "Agentfone Voice",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InkPrimary,
                        )
                        Text(
                            text = "$modelDisplayName · Hands-free buddy",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Speech Speed Chip
                    Surface(
                        shape = CircleShape,
                        color = ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCycleSpeed()
                            }
                            .testTag("voice_speed_chip"),
                    ) {
                        Text(
                            text = speedLabel,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = CyanTertiary,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                    }

                    IconButton(
                        onClick = onExit,
                        modifier = Modifier
                            .size(44.dp)
                            .background(ObsidianSurfaceElevated, CircleShape)
                            .testTag("voice_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Exit hands-free voice mode",
                            tint = InkPrimary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 2. Quick Hands-Free Preference Pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (voiceState.autoContinue) EmeraldContainer else ObsidianSurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (voiceState.autoContinue) EmeraldBright.copy(alpha = 0.5f) else ObsidianBorder,
                    ),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleAutoContinue()
                        }
                        .testTag("voice_auto_loop_toggle"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AllInclusive,
                            contentDescription = null,
                            tint = if (voiceState.autoContinue) EmeraldBright else InkMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (voiceState.autoContinue) "Auto-Listen ON" else "Tap-to-Talk",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (voiceState.autoContinue) EmeraldBright else InkSecondary,
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = if (voiceState.announceProgress) CyanContainer else ObsidianSurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (voiceState.announceProgress) CyanTertiary.copy(alpha = 0.5f) else ObsidianBorder,
                    ),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleAnnounceProgress()
                        }
                        .testTag("voice_callouts_toggle"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = if (voiceState.announceProgress) Icons.Filled.Campaign else Icons.Filled.VolumeOff,
                            contentDescription = null,
                            tint = if (voiceState.announceProgress) CyanTertiary else InkMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (voiceState.announceProgress) "RDP Callouts ON" else "Replies Only",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (voiceState.announceProgress) CyanTertiary else InkSecondary,
                        )
                    }
                }
            }

            // 3. Center Reactive Studio Aura Orb
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    ReactiveVoiceOrb(
                        phase = voiceState.phase,
                        micLevel = voiceState.micLevel,
                        primaryColor = accentColor,
                        secondaryColor = secondaryColor,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            when (voiceState.phase) {
                                VoiceBuddyPhase.SPEAKING, VoiceBuddyPhase.PAUSED -> onInterruptAndListen()
                                VoiceBuddyPhase.LISTENING -> onPause()
                                VoiceBuddyPhase.THINKING -> if (isTurnRunning) onStopTurn() else onInterruptAndListen()
                                VoiceBuddyPhase.OFF -> onInterruptAndListen()
                            }
                        },
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        AnimatedContent(
                            targetState = phaseHeadline,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                            label = "voice_headline",
                        ) { title ->
                            Text(
                                text = title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = InkPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = phaseHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                            textAlign = TextAlign.Center,
                        )
                    }

                    // Live Transcript / Caption / RDP Status Card
                    val displayCardText = when {
                        !voiceState.errorText.isNullOrBlank() -> voiceState.errorText
                        voiceState.phase == VoiceBuddyPhase.LISTENING && voiceState.partialTranscript.isNotBlank() ->
                            "\"${voiceState.partialTranscript}\""
                        voiceState.phase == VoiceBuddyPhase.SPEAKING && voiceState.lastSpokenCaption.isNotBlank() ->
                            voiceState.lastSpokenCaption
                        voiceState.phase == VoiceBuddyPhase.THINKING && voiceState.lastUserUtterance.isNotBlank() ->
                            "You: \"${voiceState.lastUserUtterance}\""
                        voiceState.lastSpokenCaption.isNotBlank() -> voiceState.lastSpokenCaption
                        else -> "Ask me to inspect code, fix bugs, run tests, or launch a live web preview."
                    }

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = ObsidianSurface,
                        border = BorderStroke(
                            1.dp,
                            if (!voiceState.errorText.isNullOrBlank()) CrimsonError.copy(alpha = 0.55f)
                            else accentColor.copy(alpha = 0.35f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 460.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = when {
                                        !voiceState.errorText.isNullOrBlank() -> "NOTICE"
                                        voiceState.phase == VoiceBuddyPhase.LISTENING -> "LIVE TRANSCRIPT"
                                        voiceState.phase == VoiceBuddyPhase.SPEAKING -> "AGENTFONE VOICE"
                                        voiceState.phase == VoiceBuddyPhase.THINKING -> "RDP AGENT ACTIVE"
                                        else -> "READY"
                                    },
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!voiceState.errorText.isNullOrBlank()) CrimsonError else accentColor,
                                )
                            }
                            Text(
                                text = displayCardText,
                                style = MaterialTheme.typography.bodyMedium,
                                lineHeight = 22.sp,
                                color = InkPrimary,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // One-tap Live Preview launch right from Voice Buddy if a server is running!
                    val latestPreview = activePreviews.firstOrNull()
                    AnimatedVisibility(visible = latestPreview != null) {
                        if (latestPreview != null) {
                            Surface(
                                shape = CircleShape,
                                color = EmeraldContainer,
                                border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onOpenPreview(latestPreview) }
                                    .testTag("voice_open_preview_chip"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Language,
                                        contentDescription = null,
                                        tint = EmeraldBright,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "Open Preview · ${latestPreview.title}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = EmeraldBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Bottom Tactile Hands-Free Control Deck
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp, top = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Pause / Mute button
                Surface(
                    shape = CircleShape,
                    color = if (voiceState.phase == VoiceBuddyPhase.PAUSED) AmberContainer else ObsidianSurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (voiceState.phase == VoiceBuddyPhase.PAUSED) AmberBright.copy(alpha = 0.6f) else ObsidianBorder,
                    ),
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (voiceState.phase == VoiceBuddyPhase.PAUSED) onInterruptAndListen() else onPause()
                        }
                        .testTag("voice_pause_button"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (voiceState.phase == VoiceBuddyPhase.PAUSED) Icons.Filled.MicOff else Icons.Filled.Pause,
                            contentDescription = if (voiceState.phase == VoiceBuddyPhase.PAUSED) "Resume microphone" else "Pause hands-free mode",
                            tint = if (voiceState.phase == VoiceBuddyPhase.PAUSED) AmberBright else InkPrimary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                // Big Primary Center Action Button (Listen / Interrupt / Stop)
                Surface(
                    shape = CircleShape,
                    color = accentColor,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            when (voiceState.phase) {
                                VoiceBuddyPhase.SPEAKING, VoiceBuddyPhase.PAUSED -> onInterruptAndListen()
                                VoiceBuddyPhase.THINKING -> if (isTurnRunning) onStopTurn() else onInterruptAndListen()
                                VoiceBuddyPhase.LISTENING -> onPause()
                                VoiceBuddyPhase.OFF -> onInterruptAndListen()
                            }
                        }
                        .testTag("voice_primary_action_button"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when (voiceState.phase) {
                                VoiceBuddyPhase.LISTENING -> Icons.Filled.Mic
                                VoiceBuddyPhase.THINKING -> Icons.Filled.Stop
                                VoiceBuddyPhase.SPEAKING -> Icons.Filled.RecordVoiceOver
                                else -> Icons.Filled.Mic
                            },
                            contentDescription = "Primary voice control",
                            tint = ObsidianCanvas,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                // End Voice Session Button
                Surface(
                    shape = CircleShape,
                    color = CrimsonContainer,
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onExit()
                        }
                        .testTag("voice_end_button"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "End voice buddy session",
                            tint = CrimsonError,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReactiveVoiceOrb(
    phase: VoiceBuddyPhase,
    micLevel: Float,
    primaryColor: Color,
    secondaryColor: Color,
    onClick: () -> Unit,
) {
    val smoothMic by animateFloatAsState(
        targetValue = if (phase == VoiceBuddyPhase.LISTENING) micLevel else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "smooth_mic_level",
    )

    val infinite = rememberInfiniteTransition(label = "voice_orb_anim")
    val breath by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (phase == VoiceBuddyPhase.SPEAKING) 950 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orb_breath",
    )
    val sweepAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_sweep",
    )

    Box(
        modifier = Modifier
            .size(220.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag("voice_reactive_orb"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.28f
            val reactiveBoost = when (phase) {
                VoiceBuddyPhase.LISTENING -> (smoothMic * 26f) + (breath * 8f)
                VoiceBuddyPhase.SPEAKING -> (breath * 22f) + 8f
                VoiceBuddyPhase.THINKING -> breath * 10f
                else -> 0f
            }

            // Outer ambient halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = if (phase == VoiceBuddyPhase.PAUSED) 0.08f else 0.28f),
                        secondaryColor.copy(alpha = 0.08f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = baseRadius * 1.9f + reactiveBoost,
                ),
                radius = baseRadius * 1.9f + reactiveBoost,
                center = center,
            )

            // Reactive concentric wave rings
            if (phase == VoiceBuddyPhase.LISTENING || phase == VoiceBuddyPhase.SPEAKING) {
                drawCircle(
                    color = primaryColor.copy(alpha = 0.35f),
                    radius = baseRadius * 1.25f + reactiveBoost,
                    center = center,
                    style = Stroke(width = 2.5f),
                )
                drawCircle(
                    color = secondaryColor.copy(alpha = 0.22f),
                    radius = baseRadius * 1.5f + reactiveBoost * 1.2f,
                    center = center,
                    style = Stroke(width = 1.5f),
                )
            }

            // Orbital progress arc while RDP agent is thinking/executing
            if (phase == VoiceBuddyPhase.THINKING) {
                val arcRadius = baseRadius * 1.35f
                drawArc(
                    brush = Brush.sweepGradient(listOf(Color.Transparent, primaryColor, secondaryColor)),
                    startAngle = sweepAngle,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(width = 5f, cap = StrokeCap.Round),
                )
            }

            // Solid studio core orb
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(primaryColor, secondaryColor),
                    start = Offset(center.x - baseRadius, center.y - baseRadius),
                    end = Offset(center.x + baseRadius, center.y + baseRadius),
                ),
                radius = baseRadius + (reactiveBoost * 0.25f),
                center = center,
            )
        }

        Icon(
            imageVector = when (phase) {
                VoiceBuddyPhase.LISTENING -> Icons.Filled.Mic
                VoiceBuddyPhase.THINKING -> Icons.Filled.AutoAwesome
                VoiceBuddyPhase.SPEAKING -> Icons.Filled.GraphicEq
                else -> Icons.Filled.MicOff
            },
            contentDescription = "Voice buddy state",
            tint = ObsidianCanvas,
            modifier = Modifier.size(38.dp),
        )
    }
}
