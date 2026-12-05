package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.security.BiometricUnlockHelper
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.ChatGptSecondarySurface
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.DocxBlue
import com.example.ui.theme.DocxContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.PdfContainer
import com.example.ui.theme.PdfRed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class OnboardingSlide(
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val accent: Color,
)

private val ONBOARDING_SLIDES = listOf(
    OnboardingSlide(
        eyebrow = "MEET AGENTFONE",
        title = "Your workstation,\nright in your pocket.",
        subtitle = "Talk like you would to a senior teammate. Agentfone reads your repos, writes clean code, fixes bugs, and runs real commands directly on your machine.",
        accent = EmeraldPrimary,
    ),
    OnboardingSlide(
        eyebrow = "ALWAYS ON · 24/7",
        title = "Lock your phone.\nIt keeps shipping.",
        subtitle = "Long builds, servers, and deep fixes keep running safely on your RDP even when you close the app or lose Wi-Fi. Pick up right where it finished.",
        accent = CyanTertiary,
    ),
    OnboardingSlide(
        eyebrow = "VISION & DOCUMENTS",
        title = "Drop a screenshot.\nAsk for any file.",
        subtitle = "Send photos, PDFs, code, or spreadsheets straight from your phone. Need a polished PDF, Word doc, Excel sheet, or slide deck? Just ask.",
        accent = DocxBlue,
    ),
    OnboardingSlide(
        eyebrow = "BUILT FOR YOUR CONTROL",
        title = "Fast when you want.\nCareful when it counts.",
        subtitle = "Flip between instant replies and deep thinking in one tap, review diffs before edits land, and rewind anytime with checkpoints.",
        accent = EmeraldBright,
    ),
)

@Composable
fun OnboardingScreen(
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(pageCount = { ONBOARDING_SLIDES.size })
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val currentSlide = ONBOARDING_SLIDES[pagerState.currentPage]

    val ambientAccent by animateColorAsState(
        targetValue = currentSlide.accent,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "ambient_accent",
    )

    val breathingTransition = rememberInfiniteTransition(label = "bg_breathe")
    val glowPulse by breathingTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glow_pulse",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ambientAccent.copy(alpha = 0.16f),
                            ambientAccent.copy(alpha = 0.04f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.30f),
                        radius = size.minDimension * 0.78f * glowPulse,
                    ),
                    radius = size.minDimension * 0.82f * glowPulse,
                    center = Offset(size.width * 0.5f, size.height * 0.30f),
                )
            }
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top Brand Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ChatGptPrimary,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = ChatGptOnPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = EnvoBranding.APP_BRAND_NAME,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                    )
                }

                TextButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onFinish()
                    },
                    modifier = Modifier.testTag("onboarding_skip_button"),
                ) {
                    Text("Skip", color = InkSecondary, style = MaterialTheme.typography.labelLarge)
                }
            }

            // Animated Story Pager
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { pageIndex ->
                val slide = ONBOARDING_SLIDES[pageIndex]
                val pageOffset = (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
                val absOffset = abs(pageOffset).coerceIn(0f, 1f)
                val isSettled = pagerState.currentPage == pageIndex

                val textAlpha by animateFloatAsState(
                    targetValue = if (isSettled) 1f else 0.35f,
                    animationSpec = tween(320),
                    label = "slide_text_alpha_$pageIndex",
                )
                val textShift by animateDpAsState(
                    targetValue = if (isSettled) 0.dp else 14.dp,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
                    label = "slide_text_shift_$pageIndex",
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Bespoke Live Animated Hero Stage per slide
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .graphicsLayer {
                                val scale = 1f - (absOffset * 0.10f)
                                scaleX = scale
                                scaleY = scale
                                alpha = 1f - (absOffset * 0.45f)
                                translationX = -pageOffset * 44f
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (pageIndex) {
                            0 -> LiveTerminalHeroAnimation()
                            1 -> AlwaysOnBridgeAnimation()
                            2 -> FloatingFilesStackAnimation()
                            else -> ControlAndCheckpointsAnimation()
                        }
                    }

                    Spacer(Modifier.height(22.dp))

                    // Eyebrow pill
                    Surface(
                        shape = CircleShape,
                        color = slide.accent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, slide.accent.copy(alpha = 0.32f)),
                        modifier = Modifier
                            .offset(y = textShift)
                            .alpha(textAlpha),
                    ) {
                        Text(
                            text = slide.eyebrow,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.1.sp,
                            color = slide.accent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    Text(
                        text = slide.title,
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontSize = 30.sp,
                            lineHeight = 36.sp,
                            letterSpacing = (-0.5).sp,
                        ),
                        fontWeight = FontWeight.Bold,
                        color = InkPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .offset(y = textShift)
                            .alpha(textAlpha),
                    )

                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = slide.subtitle,
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                        color = InkSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .offset(y = textShift)
                            .alpha(textAlpha),
                    )
                }
            }

            // Bottom Navigation & Interactive Dots
            Column(
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(ONBOARDING_SLIDES.size) { idx ->
                        val active = pagerState.currentPage == idx
                        val pillWidth by animateDpAsState(
                            targetValue = if (active) 28.dp else 8.dp,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                            label = "dot_width_$idx",
                        )
                        val dotColor by animateColorAsState(
                            targetValue = if (active) ChatGptPrimary else ObsidianBorder,
                            animationSpec = tween(250),
                            label = "dot_color_$idx",
                        )
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .height(8.dp)
                                .width(pillWidth)
                                .clip(CircleShape)
                                .background(dotColor)
                                .clickable {
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                },
                        )
                    }
                }

                val isLast = pagerState.currentPage == ONBOARDING_SLIDES.lastIndex
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedVisibility(visible = pagerState.currentPage > 0) {
                        Surface(
                            shape = CircleShape,
                            color = ObsidianSurfaceElevated,
                            border = BorderStroke(1.dp, ObsidianBorder),
                            modifier = Modifier.size(54.dp),
                        ) {
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                                },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Previous slide",
                                    tint = InkPrimary,
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (isLast) {
                                onFinish()
                            } else {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            }
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChatGptPrimary,
                            contentColor = ChatGptOnPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("onboarding_next_button"),
                    ) {
                        AnimatedContent(
                            targetState = if (isLast) "Start Building" else "Continue",
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                            label = "cta_label",
                        ) { label ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Live Animated Hero Visuals for Each Onboarding Slide
// -----------------------------------------------------------------------------

@Composable
private fun LiveTerminalHeroAnimation() {
    val promptFull = "Fix the checkout crash & run tests"
    var visibleChars by remember { mutableStateOf(0) }
    var phase by remember { mutableStateOf(0) } // 0 = typing, 1 = editing, 2 = tests green

    LaunchedEffect(Unit) {
        while (true) {
            phase = 0
            visibleChars = 0
            for (i in 1..promptFull.length) {
                visibleChars = i
                delay(42)
            }
            delay(380)
            phase = 1
            delay(850)
            phase = 2
            delay(1800)
        }
    }

    val infinite = rememberInfiniteTransition(label = "term_cursor")
    val cursorAlpha by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 0.1f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "cursor_blink",
    )
    val floatY by infinite.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "card_float",
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .offset(y = floatY.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Window dots + model pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(CrimsonError.copy(alpha = 0.7f)))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(AmberBright.copy(alpha = 0.7f)))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(EmeraldBright.copy(alpha = 0.8f)))
                }
                Surface(
                    shape = CircleShape,
                    color = EmeraldContainer,
                ) {
                    Text(
                        text = EnvoBranding.DEFAULT_MODEL_DISPLAY,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = EmeraldBright,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            // User prompt bubble with live typing
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ObsidianSurfaceElevated,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = promptFull.take(visibleChars),
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkPrimary,
                    )
                    if (phase == 0) {
                        Box(
                            modifier = Modifier
                                .padding(start = 2.dp)
                                .width(2.dp)
                                .height(16.dp)
                                .alpha(cursorAlpha)
                                .background(EmeraldBright),
                        )
                    }
                }
            }

            // Agent steps animating in
            AnimatedVisibility(visible = phase >= 1) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ObsidianCanvas,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Code, contentDescription = null, tint = CyanTertiary, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Edited checkout.py · null guard added",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            color = InkSecondary,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = phase >= 2) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = EmeraldContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(16.dp))
                        Text(
                            text = "pytest passed · 14/14 green in 1.2s",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = EmeraldBright,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlwaysOnBridgeAnimation() {
    val infinite = rememberInfiniteTransition(label = "bridge_anim")
    val packetProgress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart),
        label = "packet",
    )
    val radarPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "radar",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .height(210.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Connecting animated pulse lines & radar rings
        Canvas(modifier = Modifier.fillMaxSize()) {
            val leftX = size.width * 0.22f
            val rightX = size.width * 0.78f
            val midY = size.height * 0.5f

            // Expanding radar rings around RDP workstation node
            for (ring in 0..1) {
                val p = (radarPhase + ring * 0.5f) % 1f
                drawCircle(
                    color = CyanTertiary.copy(alpha = (1f - p) * 0.35f),
                    radius = 36.dp.toPx() + p * 54.dp.toPx(),
                    center = Offset(rightX, midY),
                    style = Stroke(width = 1.6.dp.toPx()),
                )
            }

            // Dashed encrypted link line
            drawLine(
                color = ObsidianBorder,
                start = Offset(leftX + 34.dp.toPx(), midY),
                end = Offset(rightX - 38.dp.toPx(), midY),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), phase = -packetProgress * 44f),
                cap = StrokeCap.Round,
            )

            // Glowing traveling data packet
            val startX = leftX + 36.dp.toPx()
            val endX = rightX - 40.dp.toPx()
            val curX = startX + (endX - startX) * packetProgress
            drawCircle(
                color = CyanTertiary.copy(alpha = 0.28f),
                radius = 12.dp.toPx(),
                center = Offset(curX, midY),
            )
            drawCircle(
                color = EmeraldBright,
                radius = 4.5.dp.toPx(),
                center = Offset(curX, midY),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Phone node
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 18.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = ObsidianSurfaceElevated,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier.size(66.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Smartphone, contentDescription = null, tint = InkPrimary, modifier = Modifier.size(30.dp))
                    }
                }
                Text("Your Phone", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
            }

            // Workstation node
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(end = 14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = CyanContainer,
                    border = BorderStroke(1.5.dp, CyanTertiary.copy(alpha = 0.65f)),
                    modifier = Modifier.size(74.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Computer, contentDescription = null, tint = CyanTertiary, modifier = Modifier.size(34.dp))
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = EmeraldContainer,
                ) {
                    Text(
                        text = "24/7 ONLINE",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldBright,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingFilesStackAnimation() {
    val infinite = rememberInfiniteTransition(label = "files_float")
    val wave by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )

    val items = listOf(
        Triple("PDF", PdfRed, PdfContainer) to Icons.Filled.PictureAsPdf,
        Triple("DOCX", DocxBlue, DocxContainer) to Icons.Filled.Description,
        Triple("XLSX", EmeraldBright, EmeraldContainer) to Icons.Filled.TableChart,
        Triple("VISION", CyanTertiary, CyanContainer) to Icons.Filled.Image,
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items.take(2).forEachIndexed { i, (meta, icon) ->
                    val dy = sin(wave + i * 1.4f) * 6f
                    FloatingDocBadge(
                        label = meta.first,
                        tint = meta.second,
                        bg = meta.third,
                        icon = icon,
                        offsetY = dy,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items.drop(2).forEachIndexed { i, (meta, icon) ->
                    val dy = cos(wave + i * 1.4f) * 6f
                    FloatingDocBadge(
                        label = meta.first,
                        tint = meta.second,
                        bg = meta.third,
                        icon = icon,
                        offsetY = dy,
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingDocBadge(
    label: String,
    tint: Color,
    bg: Color,
    icon: ImageVector,
    offsetY: Float,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier
            .width(126.dp)
            .offset(y = offsetY.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(bg, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Text(
                text = label,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = InkPrimary,
            )
        }
    }
}

@Composable
private fun ControlAndCheckpointsAnimation() {
    var fastMode by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1700)
            fastMode = !fastMode
        }
    }

    val pillColor by animateColorAsState(
        targetValue = if (fastMode) AmberContainer else EmeraldContainer,
        animationSpec = tween(350),
        label = "mode_bg",
    )
    val pillTint by animateColorAsState(
        targetValue = if (fastMode) AmberBright else EmeraldBright,
        animationSpec = tween(350),
        label = "mode_tint",
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth(0.90f),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Animated Fast / Think mode indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Mode Switch", style = MaterialTheme.typography.labelMedium, color = InkSecondary)
                Surface(
                    shape = CircleShape,
                    color = pillColor,
                    border = BorderStroke(1.dp, pillTint.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (fastMode) Icons.Filled.Bolt else Icons.Filled.Psychology,
                            contentDescription = null,
                            tint = pillTint,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (fastMode) "Fast Mode" else "Deep Think",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = pillTint,
                        )
                    }
                }
            }

            // Diff preview lines
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ObsidianCanvas,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "- timeout = 5",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp,
                        color = CrimsonError,
                    )
                    Text(
                        text = "+ timeout = 30  # safe retry",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp,
                        color = EmeraldBright,
                    )
                }
            }

            // Checkpoint + Shield row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ObsidianSurfaceElevated,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(16.dp))
                        Text("Approve Edits", style = MaterialTheme.typography.labelSmall, color = InkPrimary)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ObsidianSurfaceElevated,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.History, contentDescription = null, tint = CyanTertiary, modifier = Modifier.size(16.dp))
                        Text("Undo Anytime", style = MaterialTheme.typography.labelSmall, color = InkPrimary)
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Biometric Lock Screen (Guards Envo Code on launch & after backgrounding)
// -----------------------------------------------------------------------------

@Composable
fun BiometricLockScreen(
    onUnlocked: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun triggerPrompt() {
        errorMessage = null
        BiometricUnlockHelper.authenticate(
            context = context,
            title = "Unlock ${EnvoBranding.APP_BRAND_NAME}",
            subtitle = "Confirm with fingerprint, face, or device PIN",
            onSuccess = onUnlocked,
            onError = { err -> errorMessage = err },
        )
    }

    LaunchedEffect(Unit) {
        delay(180)
        triggerPrompt()
    }

    val pulseTransition = rememberInfiniteTransition(label = "bio_pulse")
    val ringScale by pulseTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bio_ring",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(116.dp)) {
                Box(
                    modifier = Modifier
                        .size(112.dp)
                        .graphicsLayer {
                            scaleX = ringScale
                            scaleY = ringScale
                        }
                        .clip(CircleShape)
                        .background(EmeraldPrimary.copy(alpha = 0.14f)),
                )
                Surface(
                    shape = CircleShape,
                    color = ObsidianSurfaceElevated,
                    border = BorderStroke(1.5.dp, EmeraldBright.copy(alpha = 0.55f)),
                    modifier = Modifier.size(84.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Fingerprint,
                            contentDescription = "Biometric unlock",
                            tint = EmeraldBright,
                            modifier = Modifier.size(44.dp),
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = InkSecondary, modifier = Modifier.size(16.dp))
                    Text(
                        text = "${EnvoBranding.APP_BRAND_NAME} is locked",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                    )
                }
                Text(
                    text = "Use your fingerprint, face, or device PIN to access your workstation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSecondary,
                    textAlign = TextAlign.Center,
                )
            }

            errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = AmberContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberBright,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Button(
                onClick = ::triggerPrompt,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChatGptPrimary,
                    contentColor = ChatGptOnPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("biometric_unlock_button"),
            ) {
                Icon(Icons.Filled.Fingerprint, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Unlock Now", fontWeight = FontWeight.Bold)
            }

            TextButton(
                onClick = onSignOut,
                modifier = Modifier.testTag("biometric_sign_out_button"),
            ) {
                Text("Sign Out", color = InkMuted)
            }
        }
    }
}
