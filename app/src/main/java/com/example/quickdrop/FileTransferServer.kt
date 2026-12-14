package com.example.quickdrop

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.http.content.streamProvider
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface

class FileTransferServer(
    private val context: Context,
    private val onFileReceived: (String) -> Unit
) {
    private var server: ApplicationEngine? = null
    private val httpClient = OkHttpClient()
    @Volatile
    var sharedFileUri: Uri? = null

    fun start(port: Int = 8080) {
        CoroutineScope(Dispatchers.IO).launch {
            server = embeddedServer(CIO, port = port) {
                routing {
                    get("/") {
                        val fileName = sharedFileUri?.let { getFileName(it) }
                        val downloadBlock = if (fileName != null) {
                            """<p>File đang chia sẻ: <b>$fileName</b></p>
                               <a href="/download"><button style="padding:12px 20px;font-size:16px;">Tải về máy</button></a>"""
                        } else {
                            "<p>Máy Android chưa chọn file để gửi.</p>"
                        }

                        val html = """
                            <!DOCTYPE html>
                            <html>
                            <head>
                                <meta charset="utf-8">
                                <meta name="viewport" content="width=device-width, initial-scale=1">
                                <title>QuickDrop</title>
                            </head>
                            <body style="font-family:sans-serif;padding:24px;max-width:480px;margin:auto;">
                                <h2>QuickDrop LAN</h2>
                                $downloadBlock
                                <hr style="margin:24px 0;">
                                <h3>Gửi file sang Android</h3>
                                <form action="/upload" method="post" enctype="multipart/form-data">
                                    <input type="file" name="file" required /><br><br>
                                    <button type="submit" style="padding:12px 20px;font-size:16px;">Gửi ngay</button>
                                </form>
                            </body>
                            </html>
                        """.trimIndent()
                        call.respondText(html, ContentType.Text.Html)
                    }

                    get("/download") {
                        val uri = sharedFileUri ?: return@get call.respond(HttpStatusCode.NotFound, "Chưa chọn file")
                        val name = getFileName(uri)
                        call.response.header(
                            HttpHeaders.ContentDisposition,
                            ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, name).toString()
                        )
                        call.respondOutputStream {
                            this@FileTransferServer.context.contentResolver.openInputStream(uri)?.use { input ->
                                input.copyTo(this)
                            }
                        }
                    }

                    post("/upload") {
                        val multipart = call.receiveMultipart()
                        var savedName = ""
                        multipart.forEachPart { part ->
                            if (part is PartData.FileItem) {
                                val name = part.originalFileName ?: "quickdrop_${System.currentTimeMillis()}"
                                saveToDownloads(name) { output ->
                                    part.streamProvider().use { input -> input.copyTo(output) }
                                }
                                savedName = name
                            }
                            part.dispose()
                        }
                        if (savedName.isNotEmpty()) {
                            onFileReceived(savedName)
                            call.respondText("Đã gửi thành công: $savedName", ContentType.Text.Plain)
                        } else {
                            call.respond(HttpStatusCode.BadRequest, "Không tìm thấy file")
                        }
                    }
                }
            }.start(wait = false)
        }
    }

    suspend fun sendFileToPeer(peer: PeerDevice, fileUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val fileName = getFileName(fileUri)
        val mimeType = context.contentResolver.getType(fileUri) ?: "application/octet-stream"

        val streamBody = object : RequestBody() {
            override fun contentType() = mimeType.toMediaType()
            override fun writeTo(sink: BufferedSink) {
                context.contentResolver.openInputStream(fileUri)?.use { input ->
                    sink.writeAll(input.source())
                }
            }
        }

        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, streamBody)
            .build()

        val request = Request.Builder()
            .url("http://${peer.host}:${peer.port}/upload")
            .post(multipart)
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun saveToDownloads(fileName: String, writer: (OutputStream) -> Unit) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        context.contentResolver.openOutputStream(uri)?.use(writer)
    }

    fun getFileName(uri: Uri): String {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && idx >= 0) return cursor.getString(idx)
        }
        return "shared_file"
    }

    fun stop() {
        runCatching { server?.stop(500, 1000) }
    }

    companion object {
        fun getLocalIpAddress(): String {
            return runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                    ?.hostAddress
            }.getOrNull() ?: "Chưa kết nối Wi-Fi"
        }
    }
}
