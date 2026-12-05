package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.remote.BackgroundTaskPayload
import com.example.data.remote.CheckpointDto
import com.example.data.remote.TodoItemPayload
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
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
import com.example.ui.theme.OnEmerald
import com.example.ui.viewmodel.PendingApprovalUi
import com.example.ui.viewmodel.PendingPlanUi
import com.example.ui.viewmodel.SubagentUi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalBottomSheet(
    approval: PendingApprovalUi,
    onDecision: (decision: String, pattern: String?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var patternText by remember(approval.approvalId) { mutableStateOf(approval.suggestedPattern) }

    val (riskBg, riskFg) = when (approval.risk.uppercase()) {
        "HIGH" -> CrimsonContainer to CrimsonError
        "MEDIUM" -> AmberContainer to AmberBright
        else -> EmeraldContainer to EmeraldBright
    }

    ModalBottomSheet(
        onDismissRequest = { onDecision("deny", null) },
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = InkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Security, contentDescription = "Approval gate", tint = AmberBright)
                    Text("Approve Tool Execution", style = MaterialTheme.typography.headlineSmall)
                }
                Surface(shape = RoundedCornerShape(6.dp), color = riskBg) {
                    Text(
                        text = "${approval.risk} RISK",
                        style = MaterialTheme.typography.labelSmall,
                        color = riskFg,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ObsidianCanvas,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(approval.tool, style = MaterialTheme.typography.titleSmall, color = EmeraldBright)
                    Text(
                        approval.argsSummary,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
            }

            if (!approval.diffPreview.isNullOrBlank()) {
                Text("Unified Diff Preview", style = MaterialTheme.typography.labelLarge, color = AmberBright)
                Box(modifier = Modifier.heightIn(max = 240.dp)) {
                    UnifiedDiffViewer(diffText = approval.diffPreview)
                }
            }

            OutlinedTextField(
                value = patternText,
                onValueChange = { patternText = it },
                label = { Text("Rule pattern (if saving to .envo/settings.json)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onDecision("deny", null) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonError),
                    border = BorderStroke(1.dp, CrimsonError),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("approval_deny_button"),
                ) {
                    Text("Deny")
                }
                Button(
                    onClick = { onDecision("approve", null) },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = OnEmerald),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("approval_approve_button"),
                ) {
                    Text("Approve")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onDecision("allow_session", null) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("approval_session_button"),
                ) {
                    Text("Allow Session", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onDecision("allow_pattern", patternText) },
                    border = BorderStroke(1.dp, AmberSecondary),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberBright),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("approval_pattern_button"),
                ) {
                    Text("Allow Pattern", maxLines = 1)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanReviewSheet(
    plan: PendingPlanUi,
    onDecision: (decision: String, feedback: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editFeedback by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = { onDecision("reject", "Dismissed") },
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = InkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Plan Review", style = MaterialTheme.typography.labelLarge, color = AmberBright)
            Text(plan.title, style = MaterialTheme.typography.headlineSmall)
            if (plan.summary.isNotBlank()) {
                Text(plan.summary, style = MaterialTheme.typography.bodyMedium, color = InkSecondary)
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ObsidianCanvas,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    plan.steps.forEachIndexed { idx, step ->
                        Text(
                            text = "${idx + 1}. $step",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary,
                        )
                    }
                }
            }
            if (plan.filesToTouch.isNotEmpty()) {
                Text(
                    text = "Files: ${plan.filesToTouch.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldBright,
                )
            }

            OutlinedTextField(
                value = editFeedback,
                onValueChange = { editFeedback = it },
                label = { Text("Optional feedback to revise plan") },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onDecision("reject", editFeedback) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonError),
                    border = BorderStroke(1.dp, CrimsonError),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("plan_reject_button"),
                ) { Text("Reject") }

                OutlinedButton(
                    onClick = { onDecision("edit", editFeedback.ifBlank { "Please refine the plan." }) },
                    border = BorderStroke(1.dp, AmberSecondary),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberBright),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("plan_edit_button"),
                ) { Text("Edit") }

                Button(
                    onClick = { onDecision("approve", "") },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = OnEmerald),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("plan_approve_button"),
                ) { Text("Approve") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodosBottomSheet(
    todos: List<TodoItemPayload>,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = ObsidianSurface) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val doneCount = todos.count { it.status == "completed" }
            val progress = if (todos.isEmpty()) 0f else doneCount.toFloat() / todos.size
            Text("Live Agent Checklist ($doneCount/${todos.size})", style = MaterialTheme.typography.headlineSmall)
            LinearProgressIndicator(
                progress = { progress },
                color = EmeraldPrimary,
                trackColor = ObsidianSurfaceElevated,
                modifier = Modifier.fillMaxWidth(),
            )
            if (todos.isEmpty()) {
                Text("No active multi-step todos yet.", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            } else {
                todos.forEach { item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    ) {
                        val icon = if (item.status == "completed") Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked
                        val tint = when (item.status) {
                            "completed" -> EmeraldPrimary
                            "in_progress" -> AmberBright
                            else -> InkMuted
                        }
                        Icon(icon, contentDescription = item.status, tint = tint, modifier = Modifier.size(18.dp))
                        Text(item.content, style = MaterialTheme.typography.bodyMedium, color = InkPrimary, modifier = Modifier.weight(1f))
                        Text(item.status.uppercase(), style = MaterialTheme.typography.labelSmall, color = tint)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksAndSubagentsSheet(
    tasks: List<BackgroundTaskPayload>,
    subagents: List<SubagentUi>,
    isTurnRunning: Boolean = false,
    onStopTurn: () -> Unit = {},
    onKillTask: (String) -> Unit,
    onKillAllTasks: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val hasRunningBg = tasks.any { it.status == "running" }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = ObsidianSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isTurnRunning) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CrimsonContainer,
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Active Shell / Turn Running", style = MaterialTheme.typography.titleSmall, color = CrimsonError)
                            Text("Force-stop the current command and reset shell", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = onStopTurn,
                            colors = ButtonDefaults.buttonColors(containerColor = CrimsonError, contentColor = InkPrimary),
                            modifier = Modifier.testTag("sheet_stop_active_shell"),
                        ) {
                            Icon(Icons.Filled.StopCircle, contentDescription = "Stop active shell", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Stop")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Background Shell Tasks", style = MaterialTheme.typography.headlineSmall)
                if (hasRunningBg) {
                    OutlinedButton(
                        onClick = onKillAllTasks,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonError),
                        border = BorderStroke(1.dp, CrimsonError),
                        modifier = Modifier.testTag("kill_all_tasks_button"),
                    ) {
                        Icon(Icons.Filled.StopCircle, contentDescription = "Stop all tasks", modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop All")
                    }
                }
            }
            if (tasks.isEmpty()) {
                Text("No background shell tasks started.", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            } else {
                tasks.forEach { task ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ObsidianCanvas,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Terminal, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(task.command, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                if (task.status == "running") {
                                    OutlinedButton(
                                        onClick = { onKillTask(task.id) },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonError),
                                        border = BorderStroke(1.dp, CrimsonError),
                                        modifier = Modifier.testTag("kill_task_${task.id}"),
                                    ) {
                                        Icon(Icons.Filled.StopCircle, contentDescription = "Stop task", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Stop")
                                    }
                                }
                            }
                            Text("Status: ${task.status} | Exit: ${task.exitCode ?: "running"}", style = MaterialTheme.typography.labelSmall, color = AmberBright)
                            if (task.tail.isNotBlank()) {
                                Text(task.tail, fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ObsidianBorder)
            Text("Research Subagents", style = MaterialTheme.typography.headlineSmall)
            if (subagents.isEmpty()) {
                Text("No subagents spawned in this session.", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            } else {
                subagents.forEach { sub ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ObsidianCanvas,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${sub.id} • ${sub.status.uppercase()}", style = MaterialTheme.typography.labelSmall, color = EmeraldBright)
                            Text(sub.task, style = MaterialTheme.typography.bodyMedium, color = InkPrimary)
                            if (sub.summary.isNotBlank()) {
                                Text(sub.summary, style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UndoCheckpointSheet(
    checkpoints: List<CheckpointDto>,
    onSelectCheckpoint: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = ObsidianSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.History, contentDescription = null, tint = AmberBright)
                Text("Rewind Checkpoint (/undo)", style = MaterialTheme.typography.headlineSmall)
            }
            if (checkpoints.isEmpty()) {
                Text("Checkpoints are automatically created before each turn.", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            } else {
                checkpoints.forEach { cp ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ObsidianCanvas,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Turn #${cp.turnIndex} • ${cp.label}", style = MaterialTheme.typography.titleMedium)
                                Text("${cp.strategy} • ${cp.diffSummary}", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                            }
                            OutlinedButton(
                                onClick = {
                                    onSelectCheckpoint(cp.id)
                                    onDismiss()
                                },
                                border = BorderStroke(1.dp, AmberSecondary),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberBright),
                                modifier = Modifier.testTag("undo_cp_${cp.id}"),
                            ) {
                                Text("Rewind")
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RdpWslGuideSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = ObsidianSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Windows RDP + WSL2 Bash Setup", style = MaterialTheme.typography.headlineSmall)
                OutlinedButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close guide", modifier = Modifier.size(16.dp))
                }
            }

            Text("1. 24/7 Always-On Windows RDP Service (Recommended)", style = MaterialTheme.typography.titleMedium, color = EmeraldBright)
            CodeBlockCard(
                language = "powershell",
                code = """# Open Administrator PowerShell in the server folder:
cd server
.\install_24_7_windows.ps1

# Check live status & logs anytime:
.\logs_windows.ps1 -Follow

# Remove background service if needed:
.\uninstall_24_7_windows.ps1""",
            )

            Text("2. Foreground Mode (Manual PowerShell)", style = MaterialTheme.typography.titleMedium, color = AmberBright)
            CodeBlockCard(
                language = "powershell",
                code = """cd server
Copy-Item .env.example .env
# Edit .env with LLM_API_KEY and ENVO_AUTH_TOKEN
.\start_windows.ps1""",
            )

            Text("3. Linux / WSL2 Ubuntu Server", style = MaterialTheme.typography.titleMedium, color = AmberBright)
            CodeBlockCard(
                language = "powershell",
                code = """# Install Ubuntu WSL2 (Administrator PowerShell):
wsl --install -d Ubuntu-24.04

# Inside Ubuntu Bash:
sudo apt update && sudo apt install -y python3 python3-venv git ripgrep
cd server && chmod +x start_linux.sh && ./start_linux.sh""",
            )

            Text("4. Encrypted HTTPS Tunnel via Tailscale Serve (No Open Ports)", style = MaterialTheme.typography.titleMedium, color = EmeraldBright)
            CodeBlockCard(
                language = "powershell",
                code = """# Install Tailscale on RDP & Android, then run:
tailscale serve --bg http://127.0.0.1:8765
# Paste the resulting https://<host>.ts.net URL into Setup!""",
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
