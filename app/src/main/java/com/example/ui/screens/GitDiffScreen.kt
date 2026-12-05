package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.UnifiedDiffViewer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.viewmodel.ConsoleViewModel

@Composable
fun GitDiffScreen(
    viewModel: ConsoleViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state.sessionId) {
        if (state.sessionId != null) viewModel.loadGitDiff()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas),
    ) {
        Surface(color = ObsidianSurface, border = BorderStroke(1.dp, ObsidianBorder)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Difference, contentDescription = null, tint = EmeraldBright)
                    Column {
                        Text("Git Diff", style = MaterialTheme.typography.titleMedium)
                        Text(state.sessionTitle, style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                    }
                }
                IconButton(
                    onClick = viewModel::loadGitDiff,
                    modifier = Modifier.testTag("diff_refresh_button"),
                ) {
                    if (state.isLoadingDiff) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = EmeraldBright)
                    } else {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh git diff", tint = InkSecondary)
                    }
                }
            }
        }

        if (state.sessionId == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Select a session to inspect workspace git diffs.", color = InkMuted)
            }
        } else {
            com.example.ui.components.VirtualizedDiffViewer(
                diffText = state.gitDiffText.ifBlank { "Working tree clean — no diffs yet." },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
            )
        }
    }
}
