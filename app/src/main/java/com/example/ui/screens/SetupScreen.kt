package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.security.BiometricAvailability
import com.example.security.BiometricUnlockHelper
import com.example.ui.components.RdpWslGuideSheet
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.OnEmerald
import com.example.ui.viewmodel.SetupViewModel

@Composable
fun SetupScreen(
    viewModel: SetupViewModel,
    onContinueToSessions: () -> Unit,
    signedInDisplayName: String = "",
    signedInEmail: String = "",
    onSignOutAndLock: () -> Unit = {},
    onReplayOnboarding: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showToken by remember { mutableStateOf(false) }
    var showGuideSheet by remember { mutableStateOf(false) }
    var showMoreOptions by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = ObsidianSurfaceElevated,
        unfocusedContainerColor = ObsidianSurfaceElevated,
        focusedBorderColor = EmeraldPrimary,
        unfocusedBorderColor = ObsidianBorder,
        cursorColor = EmeraldBright,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(EmeraldPrimary.copy(alpha = 0.09f), Color.Transparent),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.width * 0.9f,
                    ),
                )
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Simple Top Header + Signed-in Chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Connect",
                        style = MaterialTheme.typography.displaySmall,
                        color = InkPrimary,
                    )
                    if (signedInEmail.isNotBlank() || signedInDisplayName.isNotBlank()) {
                        Text(
                            text = signedInEmail.ifBlank { signedInDisplayName },
                            style = MaterialTheme.typography.bodySmall,
                            color = EmeraldBright,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("setup_signed_in_account_card"),
                        )
                    } else {
                        Text(
                            text = "Link your Windows RDP or WSL2 server",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkSecondary,
                        )
                    }
                }

                IconButton(
                    onClick = onSignOutAndLock,
                    modifier = Modifier
                        .size(48.dp)
                        .background(ObsidianSurface, CircleShape)
                        .testTag("setup_sign_out_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = stringResource(R.string.login_sign_out),
                        tint = CrimsonError,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Main Clean Connection Card (Only the 2 essential fields)
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = ObsidianSurface,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Server Details",
                            style = MaterialTheme.typography.titleMedium,
                            color = InkPrimary,
                        )
                        Surface(
                            shape = CircleShape,
                            color = ObsidianSurfaceElevated,
                            modifier = Modifier
                                .clickable {
                                    val clipText = clipboard.getText()?.text.orEmpty()
                                    viewModel.importPairingText(clipText)
                                }
                                .testTag("setup_paste_pair_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = null, tint = AmberBright, modifier = Modifier.size(14.dp))
                                Text("Paste Link", style = MaterialTheme.typography.labelSmall, color = AmberBright)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.serverUrl,
                        onValueChange = viewModel::onServerUrlChanged,
                        label = { Text("Server URL") },
                        placeholder = { Text("https://my-rdp.ts.net") },
                        leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null, tint = EmeraldBright) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = fieldColors,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth().testTag("setup_server_url_input"),
                    )

                    OutlinedTextField(
                        value = state.authToken,
                        onValueChange = viewModel::onAuthTokenChanged,
                        label = { Text("Auth Token") },
                        placeholder = { Text("Paste ENVO_AUTH_TOKEN") },
                        leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null, tint = CyanTertiary) },
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showToken) "Hide token" else "Show token",
                                    tint = InkSecondary,
                                )
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = fieldColors,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("setup_token_input"),
                    )

                    Spacer(Modifier.height(2.dp))

                    Button(
                        onClick = { viewModel.saveAndContinue(onContinueToSessions) },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChatGptPrimary,
                            contentColor = ChatGptOnPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("setup_save_button"),
                    ) {
                        Text(
                            text = "Save & Open Chats",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    FilledTonalButton(
                        onClick = viewModel::testConnection,
                        enabled = !state.isTesting,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ObsidianSurfaceElevated,
                            contentColor = InkPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("setup_test_button"),
                    ) {
                        if (state.isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = EmeraldBright,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Testing…")
                        } else {
                            Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.setup_test_button))
                        }
                    }
                }
            }

            // Status / Error / Online Pill Feedback
            state.errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CrimsonContainer,
                    modifier = Modifier.fillMaxWidth().testTag("setup_error_banner"),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonError,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            state.testSuccessHealth?.let { health ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = EmeraldContainer,
                    modifier = Modifier.fillMaxWidth().testTag("setup_health_card"),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Connected (${state.testLatencyMs ?: 0}ms)",
                                style = MaterialTheme.typography.titleSmall,
                                color = EmeraldBright,
                            )
                            Text(
                                text = "${EnvoBranding.displayModelName(health.fastModel)} · ${health.shell}",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkPrimary,
                            )
                        }
                    }
                }
            }

            state.savedBanner?.takeIf { state.testSuccessHealth == null }?.let { banner ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = EmeraldContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(banner, style = MaterialTheme.typography.bodySmall, color = EmeraldBright, modifier = Modifier.padding(14.dp))
                }
            }

            // Clean Setup Guide Quick Pill
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = ObsidianSurface,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showGuideSheet = true }
                    .testTag("setup_guide_button"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Filled.MenuBook, contentDescription = null, tint = AmberBright, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Windows & WSL2 Setup Guide", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                        Text("Step-by-step commands to launch your RDP server", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                    }
                }
            }

            // Expandable More Options (keeps the main UI super simple!)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = ObsidianSurface,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showMoreOptions = !showMoreOptions }
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("More Options", style = MaterialTheme.typography.titleMedium, color = InkSecondary)
                        Icon(
                            imageVector = if (showMoreOptions) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "Toggle more options",
                            tint = InkSecondary,
                        )
                    }

                    AnimatedVisibility(visible = showMoreOptions) {
                        Column(
                            modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (state.savedProfiles.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Saved Hosts", style = MaterialTheme.typography.labelMedium, color = InkSecondary)
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        state.savedProfiles.forEach { profile ->
                                            val selected = profile.id == state.activeProfileId
                                            Surface(
                                                shape = CircleShape,
                                                color = if (selected) EmeraldContainer else ObsidianSurfaceElevated,
                                                modifier = Modifier.clickable { viewModel.selectProfile(profile) },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Icon(Icons.Filled.Dns, contentDescription = null, tint = if (selected) EmeraldBright else InkSecondary, modifier = Modifier.size(15.dp))
                                                    Text(profile.name, style = MaterialTheme.typography.labelMedium, color = InkPrimary)
                                                    Icon(
                                                        Icons.Filled.Close,
                                                        contentDescription = "Remove profile",
                                                        tint = InkMuted,
                                                        modifier = Modifier
                                                            .size(14.dp)
                                                            .clickable { viewModel.deleteProfile(profile.id) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = state.profileName,
                                onValueChange = viewModel::onProfileNameChanged,
                                label = { Text("Host Label") },
                                placeholder = { Text("Work RDP") },
                                leadingIcon = { Icon(Icons.Filled.Badge, contentDescription = null, tint = InkSecondary) },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth().testTag("setup_profile_name_input"),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = EmeraldBright)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Biometric Lock", style = MaterialTheme.typography.titleSmall)
                                    Text("Fingerprint, face, or device PIN", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                                }
                                Switch(
                                    checked = state.biometricLockEnabled,
                                    onCheckedChange = { enable ->
                                        if (!enable) {
                                            viewModel.onToggleBiometricLock(false)
                                        } else {
                                            when (val avail = BiometricUnlockHelper.checkAvailability(context)) {
                                                is BiometricAvailability.Unavailable -> {
                                                    viewModel.onBiometricError(avail.reason)
                                                }
                                                BiometricAvailability.Available -> {
                                                    BiometricUnlockHelper.authenticate(
                                                        context = context,
                                                        title = "Enable Biometric Lock",
                                                        subtitle = "Verify your identity to protect ${EnvoBranding.APP_BRAND_NAME}",
                                                        onSuccess = { viewModel.onToggleBiometricLock(true) },
                                                        onError = { err -> viewModel.onBiometricError(err) },
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    colors = SwitchDefaults.colors(checkedThumbColor = OnEmerald, checkedTrackColor = EmeraldPrimary),
                                    modifier = Modifier.testTag("setup_biometric_switch"),
                                )
                            }

                            if (state.isDebugBuild) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Security, contentDescription = null, tint = AmberBright)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("Allow Debug HTTP", style = MaterialTheme.typography.titleSmall, color = AmberBright)
                                        Text("Local LAN testing only", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                                    }
                                    Switch(
                                        checked = state.allowDebugCleartext,
                                        onCheckedChange = viewModel::onToggleDebugCleartext,
                                        colors = SwitchDefaults.colors(checkedTrackColor = AmberSecondary),
                                        modifier = Modifier.testTag("setup_cleartext_switch"),
                                    )
                                }
                            }

                            TextButton(
                                onClick = onReplayOnboarding,
                                modifier = Modifier.align(Alignment.Start),
                            ) {
                                Text("Replay Intro Tour", color = InkSecondary)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showGuideSheet) {
        RdpWslGuideSheet(onDismiss = { showGuideSheet = false })
    }
}
