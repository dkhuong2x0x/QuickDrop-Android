package com.example.quickdrop

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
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
    context: Context,
    private val onFileReceived: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private var server: ApplicationEngine? = null
    private val httpClient = OkHttpClient()

    @Volatile
    var sharedFileUri: Uri? = null

    fun start(port: Int = 8080) {
        CoroutineScope(Dispatchers.IO).launch {
            server = embeddedServer(CIO, port = port) {
                routing {
                    // Endpoint de may khac quet mang LAN nhan dien thiet bi QuickDrop
                    get("/ping") {
                        call.respondText("QUICKDROP|${Build.MODEL}", ContentType.Text.Plain)
                    }

                    // Trang web mo nhanh bang cach quet ma QR tren iPhone / PC
                    get("/") {
                        val fileName = sharedFileUri?.let { getFileName(it) }
                        val downloadBlock = if (fileName != null) {
                            """<p>File đang chia sẻ: <b>$fileName</b></p>
                               <a href="/download"><button style="width:100%;padding:14px;font-size:16px;background:#1A73E8;color:#fff;border:none;border-radius:10px;">Tải về máy</button></a>"""
                        } else {
                            "<p style='color:#666;'>Máy Android chưa chọn file để gửi.</p>"
                        }

                        val html = """
                            <!DOCTYPE html>
                            <html>
                            <head>
                                <meta charset="utf-8">
                                <meta name="viewport" content="width=device-width, initial-scale=1">
                                <title>QuickDrop</title>
                            </head>
                            <body style="font-family:-apple-system,sans-serif;padding:24px;max-width:480px;margin:auto;background:#f8f9fa;">
                                <div style="background:#fff;padding:20px;border-radius:14px;box-shadow:0 2px 8px rgba(0,0,0,0.08);">
                                    <h2 style="margin-top:0;">QuickDrop (${Build.MODEL})</h2>
                                    $downloadBlock
                                    <hr style="margin:24px 0;border:none;border-top:1px solid #eee;">
                                    <h3 style="margin-top:0;">Gửi file sang Android</h3>
                                    <form action="/upload" method="post" enctype="multipart/form-data">
                                        <input type="file" name="file" required style="width:100%;margin-bottom:14px;" />
                                        <button type="submit" style="width:100%;padding:14px;font-size:16px;background:#188038;color:#fff;border:none;border-radius:10px;">Gửi ngay</button>
                                    </form>
                                </div>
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
                            val out = this
                            appContext.contentResolver.openInputStream(uri)?.use { input ->
                                input.copyTo(out)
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
        val mimeType = appContext.contentResolver.getType(fileUri) ?: "application/octet-stream"

        val streamBody = object : RequestBody() {
            override fun contentType() = mimeType.toMediaType()
            override fun writeTo(sink: BufferedSink) {
                appContext.contentResolver.openInputStream(fileUri)?.use { input ->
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
        val uri = appContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        appContext.contentResolver.openOutputStream(uri)?.use(writer)
    }

    fun getFileName(uri: Uri): String {
        appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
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
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback }

                val preferred = interfaces.filter { iface ->
                    val n = iface.name.lowercase()
                    n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("eth")
                }

                val candidates = preferred + interfaces
                candidates
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                    ?.hostAddress
            }.getOrNull() ?: "Chưa kết nối Wi-Fi"
        }
    }
}
