package com.example.data

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.local.ArtifactEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ConnectionSettingsDataStore
import com.example.data.local.EnvoDao
import com.example.data.local.PromptPresetEntity
import com.example.data.local.SessionEntity
import com.example.data.local.ToolCallEntity
import com.example.data.remote.ArtifactDto
import com.example.data.remote.BrowseWorkspaceResponse
import com.example.data.remote.CheckpointDto
import com.example.data.remote.ContextBreakdownResponse
import com.example.data.remote.CreateFolderRequest
import com.example.data.remote.CreateFolderResponse
import com.example.data.remote.CreateSessionRequest
import com.example.data.remote.CustomCommandDto
import com.example.data.remote.DiffResponse
import com.example.data.remote.EnvoApiService
import com.example.data.remote.EnvoWebSocketClient
import com.example.data.remote.FileContentResponse
import com.example.data.remote.FilesListResponse
import com.example.data.remote.HealthResponse
import com.example.data.remote.McpServersResponse
import com.example.data.remote.MemoryResponse
import com.example.data.remote.OpenPreviewRequest
import com.example.data.remote.PreviewItemDto
import com.example.data.remote.PreviewListResponse
import com.example.data.remote.SessionDto
import com.example.data.remote.SessionScopedEvent
import com.example.data.remote.ToggleMcpServerRequest
import com.example.data.remote.UndoRequest
import com.example.data.remote.UpdateMemoryRequest
import com.example.data.remote.UploadResponse
import com.example.data.remote.UpsertMcpServerRequest
import com.example.data.remote.WsConnectionState
import com.example.security.SecureCredentialStore
import com.example.security.ServerConfig
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class LocalAttachmentMeta(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val kind: String,
)

class EnvoRepository(
    private val context: Context,
    private val credentialStore: SecureCredentialStore,
    private val connectionSettingsDataStore: ConnectionSettingsDataStore,
    private val dao: EnvoDao,
) {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val baseOkHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(18, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .build()

    @Volatile
    private var cachedApiKey: String = ""

    @Volatile
    private var cachedApiService: EnvoApiService? = null

    @Volatile
    private var cachedHealthKey: String = ""

    @Volatile
    private var cachedHealth: HealthResponse? = null

    @Volatile
    private var cachedHealthAtMs: Long = 0L

    val webSocketClient = EnvoWebSocketClient(baseOkHttp)
    val wsConnectionState: StateFlow<WsConnectionState> = webSocketClient.connectionState
    val wsEvents: Flow<SessionScopedEvent> = webSocketClient.events
    val serverConfigFlow: Flow<ServerConfig> = connectionSettingsDataStore.connectionSettingsFlow

    init {
        registerNetworkHandoverCallback()
    }

    private fun registerNetworkHandoverCallback() {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        webSocketClient.onNetworkAvailable()
                    }
                },
            )
        }
    }

    suspend fun loadConfigAsync(): ServerConfig {
        val fromDataStore = connectionSettingsDataStore.getConnectionSettings()
        if (fromDataStore.serverUrl.isNotBlank() || fromDataStore.authToken.isNotBlank()) {
            return fromDataStore
        }
        val legacy = credentialStore.load()
        if (legacy.serverUrl.isNotBlank() || legacy.authToken.isNotBlank()) {
            connectionSettingsDataStore.saveConfig(legacy)
            return legacy
        }
        return fromDataStore
    }

    suspend fun saveConfigAsync(config: ServerConfig) {
        connectionSettingsDataStore.saveConfig(config)
        credentialStore.save(config)
    }

    suspend fun updateLastSessionAsync(sessionId: String) {
        connectionSettingsDataStore.updateLastSession(sessionId)
        credentialStore.updateLastSession(sessionId)
    }

    suspend fun clearConnectionCredentials() {
        connectionSettingsDataStore.clearCredentials()
        credentialStore.clearToken()
    }

    private fun buildApi(baseUrl: String, token: String): EnvoApiService {
        val normalized = SecureCredentialStore.normalizeUrl(baseUrl)
        val cacheKey = "$normalized|$token"
        val existing = cachedApiService
        if (existing != null && cachedApiKey == cacheKey) {
            return existing
        }
        val authedClient = baseOkHttp.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Authorization", "Bearer $token")
                    .build()
                chain.proceed(req)
            }
            .build()

        val created = Retrofit.Builder()
            .baseUrl("$normalized/")
            .client(authedClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(EnvoApiService::class.java)
        cachedApiKey = cacheKey
        cachedApiService = created
        return created
    }

    private suspend fun currentApi(): EnvoApiService {
        val cfg = loadConfigAsync()
        val urlError = SecureCredentialStore.validateServerUrl(cfg.serverUrl, cfg.allowDebugCleartext)
        if (urlError != null) throw IllegalStateException(urlError)
        return buildApi(cfg.serverUrl, cfg.authToken)
    }

    suspend fun testConnection(baseUrl: String, token: String, allowDebugCleartext: Boolean): Result<Pair<HealthResponse, Long>> =
        withContext(Dispatchers.IO) {
            val urlErr = SecureCredentialStore.validateServerUrl(baseUrl, allowDebugCleartext)
            if (urlErr != null) return@withContext Result.failure(IllegalArgumentException(urlErr))
            if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter your ENVO_AUTH_TOKEN."))
            val started = System.currentTimeMillis()
            runCatching {
                val resp = buildApi(baseUrl, token.trim()).health()
                val cacheKey = "${SecureCredentialStore.normalizeUrl(baseUrl)}|${token.trim()}"
                cachedHealthKey = cacheKey
                cachedHealth = resp
                cachedHealthAtMs = System.currentTimeMillis()
                resp to (System.currentTimeMillis() - started)
            }
        }

    suspend fun getCachedOrFetchHealth(
        baseUrl: String,
        token: String,
        allowDebugCleartext: Boolean,
        maxAgeMs: Long = 30_000L,
    ): Result<HealthResponse> {
        val normalized = runCatching { SecureCredentialStore.normalizeUrl(baseUrl) }.getOrDefault(baseUrl)
        val key = "$normalized|${token.trim()}"
        val hit = cachedHealth
        if (hit != null && cachedHealthKey == key && (System.currentTimeMillis() - cachedHealthAtMs) < maxAgeMs) {
            return Result.success(hit)
        }
        return testConnection(baseUrl, token, allowDebugCleartext).map { it.first }
    }

    // --- Sessions (Room-backed offline cache + Server sync) ---

    fun observeCachedSessions(): Flow<List<SessionEntity>> = dao.observeSessions()

    fun observeCachedSession(sessionId: String): Flow<SessionEntity?> = dao.observeSession(sessionId)

    suspend fun getCachedSession(sessionId: String): SessionEntity? = dao.getSession(sessionId)

    /**
     * Guarantees the parent session row exists in local SQLite with a unique `sessionUid`
     * before any child message, tool call, or artifact is inserted under FK constraints.
     */
    suspend fun ensureSessionInDb(sessionId: String): String {
        val existingUid = dao.getSessionUid(sessionId)
        if (!existingUid.isNullOrBlank()) return existingUid
        val generatedUid = UUID.randomUUID().toString()
        val nowSec = System.currentTimeMillis() / 1000.0
        dao.insertSessionIgnore(
            SessionEntity(
                id = sessionId,
                sessionUid = generatedUid,
                title = "Session",
                workspaceSubdir = ".",
                model = "",
                permissionMode = "ask",
                status = "idle",
                totalPromptTokens = 0,
                totalCompletionTokens = 0,
                estCost = 0.0,
                createdAt = nowSec,
                updatedAt = nowSec,
                lastSeq = 0L,
            ),
        )
        return dao.getSessionUid(sessionId) ?: generatedUid
    }

    suspend fun syncSessions(): Result<List<SessionEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val remote = currentApi().listSessions().sessions
            val remoteIds = remote.map { it.id }.toSet()
            val staleIds = dao.getAllSessionIds().filter { it !in remoteIds }
            staleIds.forEach { staleId ->
                dao.deleteSession(staleId)
            }
            val currentLast = loadConfigAsync().lastSessionId
            if (currentLast.isNotBlank() && currentLast !in remoteIds) {
                updateLastSessionAsync("")
                webSocketClient.disconnect()
            }
            val entities = remote.map { dto ->
                val existing = dao.getSession(dto.id)
                dto.toEntity(
                    lastSeq = existing?.lastSeq ?: 0L,
                    sessionUid = existing?.sessionUid ?: UUID.randomUUID().toString(),
                )
            }
            if (entities.isNotEmpty()) {
                dao.upsertSessions(entities)
            }
            entities
        }
    }

    suspend fun browseWorkspaceFolders(path: String = "."): Result<BrowseWorkspaceResponse> =
        withContext(Dispatchers.IO) {
            runCatching { currentApi().browseWorkspace(path) }
        }

    suspend fun createWorkspaceFolder(parentPath: String, folderName: String): Result<CreateFolderResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                currentApi().createWorkspaceFolder(
                    CreateFolderRequest(
                        parentPath = parentPath.ifBlank { "." },
                        folderName = folderName.trim(),
                    ),
                )
            }
        }

    suspend fun createSession(title: String, workspaceSubdir: String, permissionMode: String = "ask"): Result<SessionEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val created = currentApi().createSession(
                    CreateSessionRequest(
                        title = title.ifBlank { "Coding Session" },
                        workspaceSubdir = workspaceSubdir.ifBlank { "." },
                        permissionMode = permissionMode,
                    ),
                ).session
                val existing = dao.getSession(created.id)
                val entity = created.toEntity(
                    lastSeq = existing?.lastSeq ?: 0L,
                    sessionUid = existing?.sessionUid ?: UUID.randomUUID().toString(),
                )
                dao.upsertSession(entity)
                entity
            }
        }

    suspend fun deleteSession(sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            currentApi().deleteSession(sessionId)
            dao.deleteSession(sessionId)
            dao.clearMessages(sessionId)
            dao.clearToolCalls(sessionId)
            dao.clearArtifacts(sessionId)
            if (webSocketClient.currentSessionId() == sessionId) {
                webSocketClient.disconnect()
            }
            if (loadConfigAsync().lastSessionId == sessionId) {
                updateLastSessionAsync("")
            }
        }
    }

    suspend fun purgeLocalSession(sessionId: String) = withContext(Dispatchers.IO) {
        if (webSocketClient.currentSessionId() == sessionId) {
            webSocketClient.disconnect()
        }
        dao.deleteSession(sessionId)
        dao.clearMessages(sessionId)
        dao.clearToolCalls(sessionId)
        dao.clearArtifacts(sessionId)
        if (loadConfigAsync().lastSessionId == sessionId) {
            updateLastSessionAsync("")
        }
    }

    suspend fun syncSessionDetail(sessionId: String): Result<List<CheckpointDto>> = withContext(Dispatchers.IO) {
        runCatching {
            val detail = currentApi().getSession(sessionId)
            val existing = dao.getSession(sessionId)
            val syncedSeq = maxOf(existing?.lastSeq ?: 0L, detail.latestSeq)
            val sessionUid = existing?.sessionUid ?: UUID.randomUUID().toString()
            dao.upsertSession(detail.session.toEntity(syncedSeq, sessionUid))

            // Always sync server artifacts (preserving already-downloaded localUri)
            if (detail.artifacts.isNotEmpty()) {
                cacheArtifacts(sessionId, detail.artifacts)
            }

            val remoteVisible = detail.messages.filter { msg ->
                (msg.role == "user" || msg.role == "assistant") &&
                    (msg.content.isNotBlank() || msg.thinking.isNotBlank())
            }
            val localMsgs = dao.getMessagesForSession(sessionId)
            if (localMsgs.isEmpty()) {
                var lastTs = 0L
                val mapped = remoteVisible.map { msg ->
                    val rawTs = (msg.createdAt * 1000.0).toLong().coerceAtLeast(1L)
                    val ts = if (rawTs <= lastTs) lastTs + 1L else rawTs
                    lastTs = ts
                    ChatMessageEntity(
                        id = "${sessionId}_srv_${msg.id}",
                        sessionId = sessionId,
                        sessionUid = sessionUid,
                        role = msg.role,
                        content = msg.content,
                        thinking = msg.thinking,
                        turnIndex = msg.turnIndex,
                        createdAt = ts,
                    )
                }
                if (mapped.isNotEmpty()) {
                    dao.upsertMessages(mapped)
                }
            } else if (remoteVisible.isNotEmpty()) {
                // Reconcile assistant replies that completed on the 24/7 server while the phone was closed or offline
                val localSignatures = localMsgs.map { "${it.role}:${it.content.trim().take(180)}" }.toSet()
                val latestLocalTs = localMsgs.maxOfOrNull { it.createdAt } ?: 0L
                val missing = remoteVisible.filter { msg ->
                    msg.role == "assistant" &&
                        "${msg.role}:${msg.content.trim().take(180)}" !in localSignatures &&
                        ((msg.createdAt * 1000.0).toLong() >= latestLocalTs - 30_000L || remoteVisible.last().id == msg.id)
                }
                if (missing.isNotEmpty()) {
                    var cursorTs = latestLocalTs
                    val toInsert = missing.map { msg ->
                        val rawTs = (msg.createdAt * 1000.0).toLong().coerceAtLeast(1L)
                        cursorTs = maxOf(cursorTs + 1L, rawTs)
                        ChatMessageEntity(
                            id = "${sessionId}_srv_${msg.id}",
                            sessionId = sessionId,
                            sessionUid = sessionUid,
                            role = msg.role,
                            content = msg.content,
                            thinking = msg.thinking,
                            turnIndex = msg.turnIndex,
                            createdAt = cursorTs,
                        )
                    }
                    dao.upsertMessages(toInsert)
                }
            }
            detail.checkpoints
        }.onFailure { err ->
            if (err is retrofit2.HttpException && err.code() == 404) {
                purgeLocalSession(sessionId)
            }
        }
    }

    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>> = dao.observeMessages(sessionId)

    fun observeToolCalls(sessionId: String): Flow<List<ToolCallEntity>> = dao.observeToolCalls(sessionId)

    fun observeArtifacts(sessionId: String): Flow<List<ArtifactEntity>> = dao.observeArtifacts(sessionId)

    suspend fun getToolCall(sessionId: String, id: String): ToolCallEntity? = dao.getToolCallById(sessionId, id)

    suspend fun cacheMessage(message: ChatMessageEntity) {
        val uid = ensureSessionInDb(message.sessionId)
        dao.upsertMessage(
            if (message.sessionUid.isBlank()) message.copy(sessionUid = uid) else message,
        )
    }

    suspend fun cacheToolCall(toolCall: ToolCallEntity) {
        val uid = ensureSessionInDb(toolCall.sessionId)
        dao.upsertToolCall(
            if (toolCall.sessionUid.isBlank()) toolCall.copy(sessionUid = uid) else toolCall,
        )
    }

    suspend fun cacheArtifact(sessionId: String, dto: ArtifactDto) {
        val uid = ensureSessionInDb(sessionId)
        val existing = dao.getArtifactById(sessionId, dto.id)
        val ts = if (dto.createdAt > 0.0) (dto.createdAt * 1000.0).toLong() else System.currentTimeMillis()
        dao.upsertArtifact(
            ArtifactEntity(
                id = dto.id,
                sessionId = sessionId,
                sessionUid = uid,
                path = dto.path,
                filename = dto.filename.ifBlank { dto.path.substringAfterLast('/') },
                mimeType = dto.mimeType.ifBlank { "application/octet-stream" },
                sizeBytes = dto.sizeBytes,
                title = dto.title.ifBlank { dto.filename },
                localUri = existing?.localUri.orEmpty(),
                createdAt = existing?.createdAt ?: ts,
            ),
        )
    }

    suspend fun cacheArtifacts(sessionId: String, dtos: List<ArtifactDto>) {
        dtos.forEach { cacheArtifact(sessionId, it) }
    }

    suspend fun markRunningToolCallsStopped(
        sessionId: String,
        note: String = "Process stopped.",
    ) = dao.markRunningToolCallsStopped(sessionId = sessionId, newStatus = "stopped", note = note)

    suspend fun markToolCallStopped(
        sessionId: String,
        id: String,
        note: String = "Stopped manually by user.",
    ) = dao.markToolCallStopped(sessionId = sessionId, id = id, newStatus = "stopped", note = note)

    suspend fun updateSessionLastSeq(sessionId: String, seq: Long) = dao.updateLastSeq(sessionId, seq)

    suspend fun updateSessionModel(sessionId: String, model: String) = dao.updateSessionModel(sessionId, model)

    suspend fun clearLocalSessionHistory(sessionId: String) {
        dao.clearMessages(sessionId)
        dao.clearToolCalls(sessionId)
        dao.clearArtifacts(sessionId)
    }

    // --- WebSocket Connection ---

    suspend fun connectToSession(sessionId: String) {
        val cfg = loadConfigAsync()
        val urlErr = SecureCredentialStore.validateServerUrl(cfg.serverUrl, cfg.allowDebugCleartext)
        if (urlErr != null || cfg.authToken.isBlank()) return
        val lastSeq = dao.getSession(sessionId)?.lastSeq ?: 0L
        updateLastSessionAsync(sessionId)
        webSocketClient.connect(cfg.serverUrl, cfg.authToken, sessionId, startAfterSeq = lastSeq)
    }

    fun disconnectSession() = webSocketClient.disconnect()

    // --- Diff, Undo, Files, Uploads ---

    suspend fun fetchDiff(sessionId: String): Result<DiffResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().getSessionDiff(sessionId) }
    }

    suspend fun fetchCheckpoints(sessionId: String): Result<List<CheckpointDto>> = withContext(Dispatchers.IO) {
        runCatching { currentApi().getCheckpoints(sessionId).checkpoints }
    }

    suspend fun undoToCheckpoint(sessionId: String, checkpointId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val res = currentApi().undo(sessionId, UndoRequest(checkpointId))
            dao.clearMessages(sessionId)
            syncSessionDetail(sessionId)
            res.message
        }
    }

    suspend fun listFiles(sessionId: String, path: String = "."): Result<FilesListResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().listFiles(sessionId, path) }
    }

    suspend fun createSessionFolder(
        sessionId: String,
        parentPath: String,
        folderName: String,
    ): Result<CreateFolderResponse> = withContext(Dispatchers.IO) {
        runCatching {
            currentApi().createSessionFolder(
                sessionId,
                CreateFolderRequest(
                    parentPath = parentPath.ifBlank { "." },
                    folderName = folderName.trim(),
                ),
            )
        }
    }

    suspend fun readFile(sessionId: String, path: String): Result<FileContentResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().readFile(sessionId, path) }
    }

    suspend fun inspectLocalUri(uri: Uri): LocalAttachmentMeta = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var displayName = "attachment_${System.currentTimeMillis()}"
        var sizeBytes = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) displayName = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) sizeBytes = c.getLong(sizeIdx)
            }
        }
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val kind = when {
            mimeType.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "gif") -> "image"
            mimeType == "application/pdf" || ext == "pdf" -> "pdf"
            mimeType.contains("wordprocessingml") || ext == "docx" -> "docx"
            mimeType.contains("spreadsheetml") || ext in setOf("xlsx", "xlsm") -> "xlsx"
            mimeType.contains("presentationml") || ext == "pptx" -> "pptx"
            mimeType == "text/csv" || ext in setOf("csv", "tsv") -> "csv"
            mimeType == "application/zip" || ext == "zip" -> "zip"
            mimeType == "text/html" || ext in setOf("html", "htm") -> "html"
            ext in setOf("py", "kt", "java", "js", "ts", "tsx", "go", "rs", "c", "cpp", "json", "xml", "yaml", "yml", "sh", "ps1", "sql", "css", "md") -> "code"
            else -> "file"
        }
        LocalAttachmentMeta(
            uri = uri,
            displayName = displayName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            kind = kind,
        )
    }

    suspend fun uploadUri(sessionId: String, uri: Uri): Result<UploadResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val meta = inspectLocalUri(uri)
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Unable to read selected file.")
            val body = bytes.toRequestBody(meta.mimeType.toMediaTypeOrNull())
            val part = MultipartBody.Part.createFormData("file", meta.displayName, body)
            val resp = currentApi().uploadFile(sessionId, part)
            resp.copy(
                name = resp.name.ifBlank { meta.displayName },
                mimeType = resp.mimeType.ifBlank { meta.mimeType },
                kind = resp.kind.ifBlank { meta.kind },
            )
        }
    }

    /**
     * Streams a server-generated PDF/DOCX into Downloads/Envo via MediaStore (API 29+)
     * or app external downloads + FileProvider (API 24-28), requiring ZERO storage permissions.
     */
    suspend fun downloadArtifactToDevice(
        sessionId: String,
        artifact: ArtifactEntity,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val responseBody = currentApi().downloadFile(sessionId, artifact.path)
            val safeName = artifact.filename.ifBlank { artifact.path.substringAfterLast('/') }
            val savedUriStr: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, artifact.mimeType.ifBlank { "application/octet-stream" })
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Agentfone")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Unable to create file in Downloads/Agentfone.")
                try {
                    resolver.openOutputStream(itemUri)?.use { out ->
                        responseBody.byteStream().use { input -> input.copyTo(out) }
                    } ?: throw IllegalStateException("Unable to open output stream for download.")
                    val doneValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(itemUri, doneValues, null, null)
                } catch (t: Throwable) {
                    resolver.delete(itemUri, null, null)
                    throw t
                }
                itemUri.toString()
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: context.cacheDir
                dir.mkdirs()
                val outFile = File(dir, safeName)
                outFile.outputStream().use { out ->
                    responseBody.byteStream().use { input -> input.copyTo(out) }
                }
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    outFile,
                ).toString()
            }
            dao.updateArtifactLocalUri(sessionId, artifact.id, savedUriStr)
            savedUriStr
        }
    }

    suspend fun getPreviews(sessionId: String): Result<PreviewListResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().getPreviews(sessionId) }
    }

    suspend fun openPreview(
        sessionId: String,
        port: Int? = null,
        path: String? = null,
        title: String? = null,
    ): Result<PreviewItemDto> = withContext(Dispatchers.IO) {
        runCatching {
            currentApi().openPreview(
                sessionId,
                OpenPreviewRequest(port = port, path = path, title = title),
            ).preview
        }
    }

    suspend fun closePreview(sessionId: String, previewId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            currentApi().closePreview(sessionId, previewId)
            Unit
        }
    }

    suspend fun buildFullPreviewUrl(urlPath: String): String {
        val cfg = loadConfigAsync()
        val base = SecureCredentialStore.normalizeUrl(cfg.serverUrl).trimEnd('/')
        val cleanPath = if (urlPath.startsWith("/")) urlPath else "/$urlPath"
        return "$base$cleanPath"
    }

    suspend fun getMemory(sessionId: String): Result<MemoryResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().getMemory(sessionId) }
    }

    suspend fun saveMemory(sessionId: String, content: String): Result<MemoryResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().saveMemory(sessionId, UpdateMemoryRequest(content = content)) }
    }

    suspend fun initMemory(sessionId: String): Result<MemoryResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().initMemory(sessionId) }
    }

    suspend fun getCustomCommands(sessionId: String): Result<List<CustomCommandDto>> = withContext(Dispatchers.IO) {
        runCatching { currentApi().getCustomCommands(sessionId).commands }
    }

    suspend fun getContextBreakdown(sessionId: String): Result<ContextBreakdownResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().getContextBreakdown(sessionId) }
    }

    // --- MCP Tools Management ---

    suspend fun getMcpServers(sessionId: String): Result<McpServersResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().getMcpServers(sessionId) }
    }

    suspend fun upsertMcpServer(
        sessionId: String,
        request: UpsertMcpServerRequest,
    ): Result<McpServersResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().upsertMcpServer(sessionId, request) }
    }

    suspend fun deleteMcpServer(sessionId: String, name: String): Result<McpServersResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().deleteMcpServer(sessionId, name) }
    }

    suspend fun toggleMcpServer(
        sessionId: String,
        name: String,
        enabled: Boolean,
    ): Result<McpServersResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().toggleMcpServer(sessionId, name, ToggleMcpServerRequest(enabled)) }
    }

    suspend fun reloadMcpServers(sessionId: String): Result<McpServersResponse> = withContext(Dispatchers.IO) {
        runCatching { currentApi().reloadMcpServers(sessionId) }
    }

    // --- Project Presets & Quick Prompts (Room) ---

    fun observePromptPresets(): Flow<List<PromptPresetEntity>> = dao.observePromptPresets()

    suspend fun savePromptPreset(preset: PromptPresetEntity) = withContext(Dispatchers.IO) {
        dao.upsertPromptPreset(preset)
    }

    suspend fun deletePromptPreset(id: String) = withContext(Dispatchers.IO) {
        dao.deletePromptPreset(id)
    }

    suspend fun resolveAuthEndpoint(relativePath: String): Pair<String, String> {
        val cfg = loadConfigAsync()
        val base = SecureCredentialStore.normalizeUrl(cfg.serverUrl).trimEnd('/')
        val cleanPath = if (relativePath.startsWith("/")) relativePath else "/$relativePath"
        return "$base$cleanPath" to cfg.authToken
    }

    private fun SessionDto.toEntity(
        lastSeq: Long,
        sessionUid: String = UUID.randomUUID().toString(),
    ) = SessionEntity(
        id = id,
        sessionUid = sessionUid,
        title = title,
        workspaceSubdir = workspaceSubdir,
        model = model,
        permissionMode = permissionMode,
        status = status,
        totalPromptTokens = totalPromptTokens,
        totalCompletionTokens = totalCompletionTokens,
        estCost = estCost,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastSeq = lastSeq,
    )
}
