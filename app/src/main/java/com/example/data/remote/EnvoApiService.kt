package com.example.data.remote

import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface EnvoApiService {
    @GET("health")
    suspend fun health(): HealthResponse

    @GET("workspace/browse")
    suspend fun browseWorkspace(@Query("path") path: String = "."): BrowseWorkspaceResponse

    @POST("workspace/mkdir")
    suspend fun createWorkspaceFolder(@Body body: CreateFolderRequest): CreateFolderResponse

    @GET("sessions")
    suspend fun listSessions(): SessionsListResponse

    @POST("sessions")
    suspend fun createSession(@Body body: CreateSessionRequest): CreateSessionResponse

    @GET("sessions/{id}")
    suspend fun getSession(@Path("id") id: String): SessionDetailResponse

    @DELETE("sessions/{id}")
    suspend fun deleteSession(@Path("id") id: String)

    @GET("sessions/{id}/diff")
    suspend fun getSessionDiff(@Path("id") id: String): DiffResponse

    @GET("sessions/{id}/checkpoints")
    suspend fun getCheckpoints(@Path("id") id: String): CheckpointsResponse

    @POST("sessions/{id}/undo")
    suspend fun undo(@Path("id") id: String, @Body body: UndoRequest): UndoResponse

    @GET("sessions/{id}/files")
    suspend fun listFiles(
        @Path("id") id: String,
        @Query("path") path: String = ".",
    ): FilesListResponse

    @POST("sessions/{id}/mkdir")
    suspend fun createSessionFolder(
        @Path("id") id: String,
        @Body body: CreateFolderRequest,
    ): CreateFolderResponse

    @GET("sessions/{id}/file")
    suspend fun readFile(
        @Path("id") id: String,
        @Query("path") path: String,
    ): FileContentResponse

    @Multipart
    @POST("sessions/{id}/upload")
    suspend fun uploadFile(
        @Path("id") id: String,
        @Part file: MultipartBody.Part,
    ): UploadResponse

    @Streaming
    @GET("sessions/{id}/download")
    suspend fun downloadFile(
        @Path("id") id: String,
        @Query("path") path: String,
    ): ResponseBody

    @GET("sessions/{id}/previews")
    suspend fun getPreviews(@Path("id") id: String): PreviewListResponse

    @POST("sessions/{id}/preview/open")
    suspend fun openPreview(
        @Path("id") id: String,
        @Body body: OpenPreviewRequest,
    ): OpenPreviewResponse

    @DELETE("sessions/{id}/previews/{previewId}")
    suspend fun closePreview(
        @Path("id") id: String,
        @Path("previewId") previewId: String,
    ): ClosePreviewResponse

    @GET("sessions/{id}/memory")
    suspend fun getMemory(@Path("id") id: String): MemoryResponse

    @PUT("sessions/{id}/memory")
    suspend fun saveMemory(
        @Path("id") id: String,
        @Body body: UpdateMemoryRequest,
    ): MemoryResponse

    @POST("sessions/{id}/memory/init")
    suspend fun initMemory(@Path("id") id: String): MemoryResponse

    @GET("sessions/{id}/commands")
    suspend fun getCustomCommands(@Path("id") id: String): CustomCommandsResponse

    @GET("sessions/{id}/context")
    suspend fun getContextBreakdown(@Path("id") id: String): ContextBreakdownResponse

    @GET("sessions/{id}/mcp/servers")
    suspend fun getMcpServers(@Path("id") id: String): McpServersResponse

    @POST("sessions/{id}/mcp/servers")
    suspend fun upsertMcpServer(
        @Path("id") id: String,
        @Body body: UpsertMcpServerRequest,
    ): McpServersResponse

    @DELETE("sessions/{id}/mcp/servers/{name}")
    suspend fun deleteMcpServer(
        @Path("id") id: String,
        @Path("name") name: String,
    ): McpServersResponse

    @POST("sessions/{id}/mcp/servers/{name}/toggle")
    suspend fun toggleMcpServer(
        @Path("id") id: String,
        @Path("name") name: String,
        @Body body: ToggleMcpServerRequest,
    ): McpServersResponse

    @POST("sessions/{id}/mcp/reload")
    suspend fun reloadMcpServers(@Path("id") id: String): McpServersResponse
}
