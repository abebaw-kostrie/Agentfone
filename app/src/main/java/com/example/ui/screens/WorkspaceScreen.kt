package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.VirtualizedCodeViewer
import com.example.ui.components.VirtualizedDiffViewer
import com.example.ui.theme.AmberBright
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianBorderSubtle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.viewmodel.ConsoleViewModel

@Composable
fun WorkspaceScreen(
    viewModel: ConsoleViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var activeSegment by rememberSaveable { mutableIntStateOf(0) } // 0 = Files, 1 = Changes
    var filterQuery by remember { mutableStateOf("") }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    // Close open file viewer cleanly on system back gesture
    BackHandler(enabled = activeSegment == 0 && state.viewingFilePath != null) {
        viewModel.closeFileViewer()
    }

    // Lazy-load Files or Changes only when that segment is opened
    LaunchedEffect(state.sessionId, activeSegment) {
        val sid = state.sessionId ?: return@LaunchedEffect
        if (activeSegment == 0) {
            if (state.filesEntries.isEmpty()) viewModel.loadFiles(".")
        } else {
            viewModel.loadGitDiff()
        }
    }

    val changedFilesCount = remember(state.gitDiffText) {
        if (state.gitDiffText.isBlank()) 0
        else state.gitDiffText.lineSequence().count { it.startsWith("diff --git") }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(EmeraldPrimary.copy(alpha = 0.08f), Color.Transparent),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.width * 0.9f,
                    ),
                )
            },
    ) {
        // Obsidian Header + Segmented Pill Toggle
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurface.copy(alpha = 0.85f))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (activeSegment == 0 && state.viewingFilePath != null) {
                    IconButton(
                        onClick = viewModel::closeFileViewer,
                        modifier = Modifier.size(40.dp).testTag("file_viewer_back"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to directory",
                            tint = EmeraldBright,
                        )
                    }
                } else if (activeSegment == 0 && state.filesCurrentPath != ".") {
                    IconButton(
                        onClick = {
                            val parent = state.filesCurrentPath.substringBeforeLast('/', ".")
                            viewModel.loadFiles(parent.ifBlank { "." })
                        },
                        modifier = Modifier.size(40.dp).testTag("files_up_dir"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Parent folder",
                            tint = AmberBright,
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (activeSegment == 0 && state.viewingFilePath != null) {
                            state.viewingFilePath!!.substringAfterLast('/')
                        } else {
                            "Workspace"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            state.sessionId == null -> "No active session"
                            activeSegment == 0 -> state.viewingFilePath ?: state.filesCurrentPath
                            else -> state.sessionTitle
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = if (activeSegment == 0) JetBrainsMonoFontFamily else MaterialTheme.typography.labelSmall.fontFamily,
                        color = if (activeSegment == 0) EmeraldBright else InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (activeSegment == 0 && state.sessionId != null && state.viewingFilePath == null) {
                    IconButton(
                        onClick = { showCreateFolderDialog = true },
                        modifier = Modifier.size(42.dp).testTag("files_create_folder_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CreateNewFolder,
                            contentDescription = "Create new folder on RDP",
                            tint = EmeraldBright,
                        )
                    }
                }

                IconButton(
                    onClick = {
                        if (activeSegment == 0) {
                            viewModel.loadFiles(state.filesCurrentPath)
                        } else {
                            viewModel.loadGitDiff()
                        }
                    },
                    modifier = Modifier
                        .size(42.dp)
                        .testTag(if (activeSegment == 0) "files_refresh_button" else "diff_refresh_button"),
                ) {
                    val isLoading = if (activeSegment == 0) state.isLoadingFiles else state.isLoadingDiff
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = EmeraldBright,
                        )
                    } else {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = if (activeSegment == 0) "Refresh files" else "Refresh git diff",
                            tint = InkSecondary,
                        )
                    }
                }
            }

            // Segmented Pill Bar: Files | Changes
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ObsidianCanvas,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WorkspaceSegmentPill(
                        label = "Files",
                        icon = Icons.Filled.FolderOpen,
                        badge = null,
                        selected = activeSegment == 0,
                        onClick = { activeSegment = 0 },
                        testTag = "workspace_segment_files",
                        modifier = Modifier.weight(1f),
                    )
                    WorkspaceSegmentPill(
                        label = "Changes",
                        icon = Icons.Filled.Difference,
                        badge = if (changedFilesCount > 0) changedFilesCount.toString() else null,
                        selected = activeSegment == 1,
                        onClick = { activeSegment = 1 },
                        testTag = "workspace_segment_changes",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        HorizontalDivider(color = ObsidianBorderSubtle)

        if (state.sessionId == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier.size(56.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.FolderOpen,
                                contentDescription = null,
                                tint = EmeraldBright,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    Text(
                        text = "Open a session first",
                        style = MaterialTheme.typography.titleMedium,
                        color = InkPrimary,
                    )
                    Text(
                        text = "Browse remote files and inspect live git changes for your active workspace.",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
            }
        } else if (activeSegment == 0) {
            // FILES MODE
            if (state.viewingFilePath != null && state.viewingFileContent != null) {
                val ext = state.viewingFilePath!!.substringAfterLast('.', "text")
                VirtualizedCodeViewer(
                    language = ext,
                    code = state.viewingFileContent!!,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                )
            } else {
                val filtered = remember(state.filesEntries, filterQuery) {
                    val q = filterQuery.trim().lowercase()
                    if (q.isEmpty()) state.filesEntries else state.filesEntries.filter { it.name.lowercase().contains(q) }
                }
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = { Text("Filter files in ${state.filesCurrentPath}…", color = InkMuted) },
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
                LazyColumn(
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.path }) { entry ->
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = ObsidianSurface,
                            border = BorderStroke(1.dp, ObsidianBorder.copy(alpha = 0.85f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(13.dp))
                                .clickable {
                                    if (entry.isDir) viewModel.loadFiles(entry.path) else viewModel.openFile(entry.path)
                                }
                                .testTag("file_entry_${entry.name}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .background(
                                            if (entry.isDir) ObsidianSurfaceElevated else EmeraldContainer.copy(alpha = 0.5f),
                                            RoundedCornerShape(9.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (entry.isDir) Icons.Filled.Folder else Icons.Filled.Description,
                                        contentDescription = if (entry.isDir) "Folder" else "File",
                                        tint = if (entry.isDir) AmberBright else EmeraldBright,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = InkPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!entry.isDir) {
                                    Text(
                                        text = EnvoBranding.formatFileSize(entry.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = InkMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // CHANGES / GIT DIFF MODE
            VirtualizedDiffViewer(
                diffText = state.gitDiffText.ifBlank { "Working tree clean — no changes yet." },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
            )
        }
    }

    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = {
                showCreateFolderDialog = false
                newFolderName = ""
            },
            containerColor = ObsidianSurface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Create Folder on RDP", style = MaterialTheme.typography.titleLarge, color = InkPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Inside: ${state.filesCurrentPath}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = InkSecondary,
                    )
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("Folder name") },
                        placeholder = { Text("e.g. scripts or src/utils") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = ObsidianSurfaceElevated,
                            unfocusedContainerColor = ObsidianSurfaceElevated,
                            focusedBorderColor = EmeraldPrimary,
                            unfocusedBorderColor = ObsidianBorder,
                            cursorColor = EmeraldBright,
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("workspace_mkdir_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = newFolderName.trim()
                        if (cleaned.isNotEmpty()) {
                            viewModel.createFolderInWorkspace(cleaned)
                            newFolderName = ""
                            showCreateFolderDialog = false
                        }
                    },
                    enabled = newFolderName.isNotBlank(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChatGptPrimary,
                        contentColor = ChatGptOnPrimary,
                    ),
                    modifier = Modifier.testTag("workspace_mkdir_confirm"),
                ) {
                    Text("Create", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCreateFolderDialog = false
                        newFolderName = ""
                    },
                ) {
                    Text("Cancel", color = InkSecondary)
                }
            },
        )
    }
}

@Composable
private fun WorkspaceSegmentPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) EmeraldContainer else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f)) else null,
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) EmeraldBright else InkMuted,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) EmeraldBright else InkSecondary,
            )
            if (!badge.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = CircleShape,
                    color = if (selected) EmeraldPrimary.copy(alpha = 0.25f) else ObsidianSurfaceElevated,
                ) {
                    Text(
                        text = badge,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) EmeraldBright else InkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}
