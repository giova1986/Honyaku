package eu.kanade.tachiyomi.data.sync

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException

/**
 * The files Honyaku keeps in the hidden app folder of the user's Google Drive, which no other app can see.
 */
@Inject
class GoogleDrive(
    private val context: Context,
    private val networkHelper: NetworkHelper,
    private val json: Json,
) {

    /** Thrown when Google needs the user to pick an account or grant access again. */
    class NeedsConsent : IOException("Google Drive access needs to be granted")

    @Serializable
    data class DriveFile(val id: String, val name: String, val modifiedTime: String)

    @Serializable
    private data class FileList(val files: List<DriveFile> = emptyList())

    private val client get() = networkHelper.client

    private var token: String? = null

    suspend fun find(name: String): DriveFile? {
        val url = FILES_URL.toHttpUrl().newBuilder()
            .addQueryParameter("spaces", APP_FOLDER)
            .addQueryParameter("q", "name = '$name' and trashed = false")
            .addQueryParameter("fields", "files(id,name,modifiedTime)")
            .addQueryParameter("orderBy", "modifiedTime desc")
            .build()
        return call { Request.Builder().url(url).get() }.use {
            json.decodeFromString<FileList>(it.body.string()).files.firstOrNull()
        }
    }

    suspend fun download(file: DriveFile, to: File) {
        call { Request.Builder().url("$FILES_URL/${file.id}?alt=media").get() }.use { response ->
            to.outputStream().use { response.body.byteStream().copyTo(it) }
        }
    }

    suspend fun downloadText(file: DriveFile): String {
        return call { Request.Builder().url("$FILES_URL/${file.id}?alt=media").get() }.use { it.body.string() }
    }

    /** Replaces the content of [existing], or creates the file when there is none yet. */
    suspend fun upload(name: String, existing: DriveFile?, content: RequestBody): DriveFile {
        val response = if (existing != null) {
            call {
                Request.Builder()
                    .url("$UPLOAD_URL/${existing.id}?uploadType=media&fields=id,name,modifiedTime")
                    .patch(content)
            }
        } else {
            val metadata = """{"name":"$name","parents":["$APP_FOLDER"]}"""
            val body = MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metadata.toRequestBody(JSON))
                .addPart(content)
                .build()
            call {
                Request.Builder()
                    .url("$UPLOAD_URL?uploadType=multipart&fields=id,name,modifiedTime")
                    .post(body)
            }
        }
        return response.use { json.decodeFromString<DriveFile>(it.body.string()) }
    }

    fun fileBody(file: File): RequestBody = file.asRequestBody(BINARY)

    fun textBody(text: String): RequestBody = text.toRequestBody(JSON)

    /**
     * Asks Google for Drive access without any UI. Fails with [NeedsConsent] when the user has to pick an
     * account or agree first.
     */
    suspend fun authorize(): String {
        val result = Identity.getAuthorizationClient(context).authorize(request).await()
        if (result.hasResolution()) throw NeedsConsent()
        return result.accessToken ?: throw NeedsConsent()
    }

    private suspend fun call(build: () -> Request.Builder): Response {
        repeat(2) { attempt ->
            val current = token ?: authorize().also { token = it }
            val response = client.newCall(build().header("Authorization", "Bearer $current").build()).await()
            if (response.isSuccessful) return response
            response.close()
            // An access token Google has already expired is still handed out from the local cache until cleared
            if (response.code == 401 && attempt == 0) {
                token = null
                runCatching {
                    Identity.getAuthorizationClient(context)
                        .clearToken(ClearTokenRequest.builder().setToken(current).build())
                        .await()
                }
            } else {
                throw IOException("Google Drive HTTP ${response.code}")
            }
        }
        throw IOException("Google Drive HTTP 401")
    }

    companion object {
        private const val APP_FOLDER = "appDataFolder"
        private const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private val JSON = "application/json; charset=UTF-8".toMediaType()
        private val BINARY = "application/octet-stream".toMediaType()

        val request: AuthorizationRequest = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata")))
            .build()
    }
}
