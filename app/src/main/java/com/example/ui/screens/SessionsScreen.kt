package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.SessionEntity
import com.example.data.remote.WsConnectionState
import com.example.ui.components.ConnectionStatusPill
import androidx.compose.foundation.BorderStroke
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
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
import com.example.ui.viewmodel.SessionsViewModel

@Composable
fun SessionsScreen(
    viewModel: SessionsViewModel,
    connectionState: WsConnectionState,
    onOpenSession: (String) -> Unit,
    onGoToSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state.isConfigured) {
        if (state.isConfigured) viewModel.refreshSessions()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = ObsidianCanvas,
        floatingActionButton = {
            if (state.isConfigured) {
                ExtendedFloatingActionButton(
                    onClick = viewModel::openCreateDialog,
                    shape = CircleShape,
                    containerColor = ChatGptPrimary,
                    contentColor = ChatGptOnPrimary,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("New Chat", fontWeight = FontWeight.Bold) },
                    modifier = Modifier.testTag("create_session_fab"),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(EmeraldPrimary.copy(alpha = 0.08f), Color.Transparent),
                            center = Offset(size.width * 0.5f, 0f),
                            radius = size.width * 0.9f,
                        ),
                    )
                }
                .padding(innerPadding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            // Clean Minimal Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Chats",
                    style = MaterialTheme.typography.displaySmall,
                    color = InkPrimary,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConnectionStatusPill(state = connectionState)
                    IconButton(
                        onClick = viewModel::refreshSessions,
                        modifier = Modifier
                            .size(44.dp)
                            .background(ObsidianSurface, CircleShape)
                            .testTag("sessions_refresh_button"),
                    ) {
                        if (state.isRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = EmeraldBright)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh sessions", tint = InkSecondary)
                        }
                    }
                }
            }

            // Show search only when there are chats to filter
            if (state.sessions.isNotEmpty() || state.searchQuery.isNotBlank()) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::onSearchChanged,
                    placeholder = { Text("Search chats…", color = InkMuted) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = InkSecondary) },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ObsidianSurface,
                        unfocusedContainerColor = ObsidianSurface,
                        focusedBorderColor = EmeraldPrimary,
                        unfocusedBorderColor = ObsidianBorder,
                        cursorColor = EmeraldBright,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("sessions_search_input"),
                )
            }

            state.errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = AmberContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(err, style = MaterialTheme.typography.bodySmall, color = AmberBright, modifier = Modifier.padding(14.dp))
                }
            }

            if (!state.isConfigured) {
                AiryEmptyState(
                    title = "Connect your server",
                    subtitle = "Add your RDP URL and token once to start coding from anywhere.",
                    ctaLabel = "Connect Now",
                    onCta = onGoToSetup,
                )
            } else if (state.sessions.isEmpty()) {
                AiryEmptyState(
                    title = "Ready to build?",
                    subtitle = "Start a new chat to pick a folder on your RDP workstation and code together.",
                    ctaLabel = "Start First Chat",
                    onCta = viewModel::openCreateDialog,
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(state.sessions, key = { it.id }) { session ->
                        SessionCard(
                            session = session,
                            onClick = { onOpenSession(session.id) },
                            onDelete = { viewModel.deleteSession(session.id) },
                        )
                    }
                }
            }
        }
    }

    if (state.showCreateDialog) {
        CreateSessionDialog(
            currentPath = state.browseCurrentPath,
            folders = state.browseFolders.map { it.name to it.path },
            isBrowsing = state.isBrowsing,
            isCreatingFolder = state.isCreatingFolder,
            folderError = state.folderError,
            onBrowse = viewModel::browseFolder,
            onCreateFolder = { parent, name, onDone ->
                viewModel.createWorkspaceFolder(parent, name, onDone)
            },
            onDismiss = viewModel::dismissCreateDialog,
            onCreate = { title, subdir, mode ->
                viewModel.createSession(title, subdir, mode, onOpenSession)
            },
        )
    }
}

@Composable
private fun SessionCard(
    session: SessionEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("session_card_${session.id}"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(EmeraldContainer.copy(alpha = 0.72f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Terminal, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = session.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val folderLabel = if (session.workspaceSubdir == ".") "workspace" else session.workspaceSubdir
                val modelLabel = EnvoBranding.displayModelName(session.model)
                Text(
                    text = "$modelLabel · $folderLabel · ${session.permissionMode}",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val totalTok = session.totalPromptTokens + session.totalCompletionTokens
                if (totalTok > 0) {
                    Text(
                        text = "$totalTok tokens",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_session_${session.id}"),
            ) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete session", tint = InkMuted)
            }
        }
    }
}

@Composable
private fun AiryEmptyState(
    title: String,
    subtitle: String,
    ctaLabel: String,
    onCta: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 56.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = EmeraldContainer,
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f)),
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(32.dp))
                }
            }
            Text(title, style = MaterialTheme.typography.headlineMedium, color = InkPrimary, textAlign = TextAlign.Center)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = InkSecondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onCta,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = ChatGptPrimary, contentColor = ChatGptOnPrimary),
                modifier = Modifier.height(50.dp).testTag("empty_sessions_cta"),
            ) {
                Text(ctaLabel, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}

@Composable
private fun CreateSessionDialog(
    currentPath: String,
    folders: List<Pair<String, String>>,
    isBrowsing: Boolean,
    isCreatingFolder: Boolean,
    folderError: String?,
    onBrowse: (String) -> Unit,
    onCreateFolder: (parentPath: String, folderName: String, onDone: (String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onCreate: (title: String, subdir: String, mode: String) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf("ask") }
    var showNewFolderRow by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    val modes = listOf("ask", "plan", "auto")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("New Chat", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (optional)") },
                    placeholder = { Text("Build login API") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ObsidianSurfaceElevated,
                        unfocusedContainerColor = ObsidianSurfaceElevated,
                        focusedBorderColor = ObsidianBorder,
                        unfocusedBorderColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("new_session_title_input"),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "RDP Folder: $currentPath",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = CircleShape,
                        color = ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .clickable { showNewFolderRow = !showNewFolderRow }
                            .testTag("new_session_create_folder_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CreateNewFolder,
                                contentDescription = "Create new folder on RDP",
                                tint = EmeraldBright,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "New Folder",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkPrimary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                if (showNewFolderRow) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = { newFolderName = it },
                            placeholder = { Text("e.g. my-app", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = ObsidianSurfaceElevated,
                                unfocusedContainerColor = ObsidianSurfaceElevated,
                                focusedBorderColor = EmeraldBright,
                                unfocusedBorderColor = ObsidianBorder,
                            ),
                            modifier = Modifier.weight(1f).testTag("create_folder_name_input"),
                        )
                        Button(
                            onClick = {
                                val cleaned = newFolderName.trim()
                                if (cleaned.isNotEmpty()) {
                                    onCreateFolder(currentPath, cleaned) { createdPath ->
                                        if (title.isBlank()) {
                                            title = createdPath.substringAfterLast('/').ifBlank { cleaned }
                                        }
                                        newFolderName = ""
                                        showNewFolderRow = false
                                    }
                                }
                            },
                            enabled = !isCreatingFolder && newFolderName.isNotBlank(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ChatGptPrimary,
                                contentColor = ChatGptOnPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("confirm_create_folder_button"),
                        ) {
                            if (isCreatingFolder) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = ChatGptOnPrimary,
                                )
                            } else {
                                Text("Create", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        IconButton(
                            onClick = {
                                showNewFolderRow = false
                                newFolderName = ""
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Close folder input", tint = InkMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (!folderError.isNullOrBlank()) {
                    Text(
                        text = folderError,
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberBright,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ObsidianSurfaceElevated,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                ) {
                    if (isBrowsing) {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = InkPrimary)
                        }
                    } else {
                        LazyColumn(Modifier.padding(6.dp)) {
                            if (currentPath != ".") {
                                item {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val parent = currentPath.substringBeforeLast('/', ".")
                                                onBrowse(parent.ifBlank { "." })
                                            }
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Filled.Folder, contentDescription = null, tint = AmberBright, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(".. (Back)", style = MaterialTheme.typography.bodySmall, color = AmberBright)
                                    }
                                }
                            }
                            items(folders) { (name, path) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onBrowse(path) }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Folder, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(name, style = MaterialTheme.typography.bodySmall, color = InkPrimary)
                                }
                            }
                            if (folders.isEmpty()) {
                                item {
                                    Text("Working directory: $currentPath", style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.padding(10.dp))
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    modes.forEach { m ->
                        FilterChip(
                            selected = selectedMode == m,
                            onClick = { selectedMode = m },
                            label = { Text(m, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(title.ifBlank { "Chat ($currentPath)" }, currentPath, selectedMode) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = ChatGptPrimary, contentColor = ChatGptOnPrimary),
                modifier = Modifier.testTag("confirm_create_session_button"),
            ) {
                Text("Start", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = InkSecondary) }
        },
    )
}
