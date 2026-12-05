package com.example.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.McpServerStatusDto
import com.example.data.remote.McpTemplateDto
import com.example.data.remote.UpsertMcpServerRequest
import com.example.ui.theme.AmberBright
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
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
import com.example.ui.theme.ObsidianBorderSubtle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.OnEmerald

/**
 * Full MCP Tools Manager sheet letting users plug in databases, browsers, GitHub, docs,
 * and custom Stdio or HTTP/SSE MCP servers from mobile with live health & tool counts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpManagerSheet(
    servers: List<McpServerStatusDto>,
    templates: List<McpTemplateDto>,
    isLoading: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onSaveServer: (UpsertMcpServerRequest) -> Unit,
    onDeleteServer: (String) -> Unit,
    onToggleServer: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editingTemplate by remember { mutableStateOf<McpTemplateDto?>(null) }
    var showCustomDialog by remember { mutableStateOf(false) }

    val totalTools = remember(servers) { servers.sumOf { it.toolCount } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Extension, contentDescription = null, tint = CyanTertiary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "MCP Tools",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                    )
                    Text(
                        text = "${servers.size} server${if (servers.size == 1) "" else "s"} · $totalTools active tool${if (totalTools == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                    )
                }
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = CyanTertiary)
                } else {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("mcp_refresh_button"),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh MCP servers", tint = InkSecondary)
                    }
                }
                Button(
                    onClick = { showCustomDialog = true },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = ChatGptPrimary, contentColor = ChatGptOnPrimary),
                    modifier = Modifier.testTag("mcp_add_custom_button"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close MCP manager", tint = InkSecondary)
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CrimsonContainer,
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.45f)),
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = CrimsonError,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                    )
                }
            }

            // Starter Templates Horizontal Strip
            if (templates.isNotEmpty()) {
                Text(
                    text = "ONE-TAP INTEGRATIONS",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkMuted,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    templates.forEach { tpl ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ObsidianSurfaceElevated,
                            border = BorderStroke(1.dp, ObsidianBorder),
                            modifier = Modifier
                                .width(156.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { editingTemplate = tpl }
                                .testTag("mcp_template_${tpl.id}"),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = tpl.title.ifBlank { tpl.name },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = tpl.category.uppercase(),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 9.sp,
                                        color = CyanTertiary,
                                    )
                                }
                                Text(
                                    text = tpl.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ObsidianBorderSubtle)

            // Configured Servers List
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (servers.isEmpty() && !isLoading) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ObsidianCanvas,
                            border = BorderStroke(1.dp, ObsidianBorderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "No MCP servers configured yet. Pick a starter integration above (GitHub, Playwright, SQLite, Postgres, Context7) or tap + Add to connect any stdio or HTTP/SSE MCP server.",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkMuted,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                } else {
                    items(servers, key = { it.name }) { srv ->
                        McpServerCard(
                            server = srv,
                            onToggle = { enabled -> onToggleServer(srv.name, enabled) },
                            onDelete = { onDeleteServer(srv.name) },
                        )
                    }
                }
            }
        }
    }

    editingTemplate?.let { tpl ->
        McpServerFormDialog(
            initialName = tpl.name,
            initialTransport = tpl.transport,
            initialCommand = tpl.command.joinToString(" "),
            initialUrl = tpl.url,
            envHints = tpl.envHints,
            dialogTitle = "Connect ${tpl.title}",
            onSave = { req ->
                onSaveServer(req)
                editingTemplate = null
            },
            onDismiss = { editingTemplate = null },
        )
    }

    if (showCustomDialog) {
        McpServerFormDialog(
            initialName = "",
            initialTransport = "stdio",
            initialCommand = "",
            initialUrl = "",
            envHints = emptyList(),
            dialogTitle = "Add Custom MCP Server",
            onSave = { req ->
                onSaveServer(req)
                showCustomDialog = false
            },
            onDismiss = { showCustomDialog = false },
        )
    }
}

@Composable
private fun McpServerCard(
    server: McpServerStatusDto,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val statusColor = when (server.status) {
        "connected" -> EmeraldBright
        "error" -> CrimsonError
        "disabled" -> InkMuted
        else -> AmberBright
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mcp_server_card_${server.name}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = server.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = InkPrimary,
                        )
                        Surface(
                            shape = CircleShape,
                            color = CyanContainer.copy(alpha = 0.7f),
                        ) {
                            Text(
                                text = server.transport.uppercase(),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 9.sp,
                                color = CyanTertiary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    val meta = buildString {
                        append(server.status)
                        append(" · ${server.toolCount} tools")
                        if (server.latencyMs > 0) append(" · ${server.latencyMs}ms")
                    }
                    Text(
                        text = meta,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        color = InkSecondary,
                    )
                }
                Switch(
                    checked = server.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("mcp_toggle_${server.name}"),
                )
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("mcp_delete_${server.name}"),
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete ${server.name}", tint = CrimsonError, modifier = Modifier.size(18.dp))
                }
            }

            if (server.error.isNotBlank()) {
                Text(
                    text = server.error,
                    style = MaterialTheme.typography.labelSmall,
                    color = CrimsonError,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (server.tools.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (expanded) "Hide tools" else "Show ${server.tools.size} discovered tools",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanTertiary,
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = CyanTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ObsidianCanvas)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        server.tools.forEach { tool ->
                            Text(
                                text = "• ${tool.name}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = EmeraldBright,
                            )
                            if (tool.description.isNotBlank()) {
                                Text(
                                    text = tool.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun McpServerFormDialog(
    initialName: String,
    initialTransport: String,
    initialCommand: String,
    initialUrl: String,
    envHints: List<String>,
    dialogTitle: String,
    onSave: (UpsertMcpServerRequest) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var transport by remember { mutableStateOf(if (initialTransport == "http") "http" else "stdio") }
    var commandText by remember { mutableStateOf(initialCommand) }
    var urlText by remember { mutableStateOf(initialUrl) }
    var envText by remember {
        mutableStateOf(envHints.joinToString("\n") { "$it=" })
    }

    val canSubmit = name.isNotBlank() && if (transport == "http") urlText.isNotBlank() else commandText.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurfaceElevated,
        title = { Text(dialogTitle, color = InkPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Server name") },
                    placeholder = { Text("e.g. github, postgres, docs") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = transport == "stdio",
                        onClick = { transport = "stdio" },
                        label = { Text("Stdio (CLI)") },
                    )
                    FilterChip(
                        selected = transport == "http",
                        onClick = { transport = "http" },
                        label = { Text("HTTP / SSE") },
                    )
                }
                if (transport == "stdio") {
                    OutlinedTextField(
                        value = commandText,
                        onValueChange = { commandText = it },
                        label = { Text("Command & arguments") },
                        placeholder = { Text("npx -y @modelcontextprotocol/server-github") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = urlText,
                        onValueChange = { urlText = it },
                        label = { Text("Server Endpoint URL") },
                        placeholder = { Text("https://mcp.example.com/mcp") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = envText,
                    onValueChange = { envText = it },
                    label = { Text("Environment variables (KEY=VALUE per line)") },
                    placeholder = { Text("GITHUB_PERSONAL_ACCESS_TOKEN=ghp_...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val envMap = envText.lines()
                        .map { it.trim() }
                        .filter { it.contains("=") }
                        .associate { line ->
                            val k = line.substringBefore("=").trim()
                            val v = line.substringAfter("=").trim()
                            k to v
                        }
                        .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
                    val cmdParts = commandText.trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotBlank() }
                    onSave(
                        UpsertMcpServerRequest(
                            name = name.trim(),
                            transport = transport,
                            command = if (transport == "stdio") cmdParts else emptyList(),
                            url = if (transport == "http") urlText.trim() else null,
                            env = envMap,
                            enabled = true,
                        ),
                    )
                },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = OnEmerald),
            ) {
                Text("Connect & Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = InkSecondary)
            }
        },
    )
}
