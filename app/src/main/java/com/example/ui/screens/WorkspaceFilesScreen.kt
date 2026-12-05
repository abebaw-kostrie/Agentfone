package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.CodeBlockCard
import com.example.ui.theme.AmberBright
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.viewmodel.ConsoleViewModel

@Composable
fun WorkspaceFilesScreen(
    viewModel: ConsoleViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var filterQuery by remember { mutableStateOf("") }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    LaunchedEffect(state.sessionId) {
        if (state.sessionId != null && state.filesEntries.isEmpty()) {
            viewModel.loadFiles(".")
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas),
    ) {
        Surface(color = ObsidianSurface, border = BorderStroke(1.dp, ObsidianBorder)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.viewingFilePath != null) {
                    IconButton(onClick = viewModel::closeFileViewer, modifier = Modifier.testTag("file_viewer_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to directory", tint = EmeraldBright)
                    }
                } else if (state.filesCurrentPath != ".") {
                    IconButton(
                        onClick = {
                            val parent = state.filesCurrentPath.substringBeforeLast('/', ".")
                            viewModel.loadFiles(parent.ifBlank { "." })
                        },
                        modifier = Modifier.testTag("files_up_dir"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Parent folder", tint = AmberBright)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("Workspace Explorer", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                    Text(
                        text = state.viewingFilePath ?: state.filesCurrentPath,
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldBright,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.sessionId != null && state.viewingFilePath == null) {
                    IconButton(
                        onClick = { showCreateFolderDialog = true },
                        modifier = Modifier.testTag("files_create_folder_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CreateNewFolder,
                            contentDescription = "Create new folder on RDP",
                            tint = EmeraldBright,
                        )
                    }
                }
                IconButton(
                    onClick = { viewModel.loadFiles(state.filesCurrentPath) },
                    modifier = Modifier.testTag("files_refresh_button"),
                ) {
                    if (state.isLoadingFiles) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = EmeraldBright)
                    } else {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh files", tint = InkSecondary)
                    }
                }
            }
        }

        if (state.sessionId == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Open a session first to browse remote workspace files.", color = InkMuted)
            }
        } else if (state.viewingFilePath != null && state.viewingFileContent != null) {
            val ext = state.viewingFilePath!!.substringAfterLast('.', "text")
            com.example.ui.components.VirtualizedCodeViewer(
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
                    focusedBorderColor = ObsidianBorder,
                    unfocusedBorderColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            )
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(filtered, key = { it.path }) { entry ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ObsidianSurface,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entry.isDir) viewModel.loadFiles(entry.path) else viewModel.openFile(entry.path)
                            }
                            .testTag("file_entry_${entry.name}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (entry.isDir) Icons.Filled.Folder else Icons.Filled.Description,
                                contentDescription = if (entry.isDir) "Folder" else "File",
                                tint = if (entry.isDir) AmberBright else EmeraldBright,
                                modifier = Modifier.size(20.dp),
                            )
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
                                    color = InkMuted,
                                )
                            }
                        }
                    }
                }
            }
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
                            focusedBorderColor = EmeraldBright,
                            unfocusedBorderColor = ObsidianBorder,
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
