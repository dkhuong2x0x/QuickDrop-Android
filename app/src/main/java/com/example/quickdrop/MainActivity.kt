package com.example.quickdrop

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var server: FileTransferServer
    private lateinit var discovery: DiscoveryManager
    private val statusMessage = mutableStateOf("Sẵn sàng chia sẻ trong mạng Wi-Fi")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        server = FileTransferServer(this) { fileName ->
            runOnUiThread { statusMessage.value = "Đã nhận file vào Downloads: $fileName" }
        }
        discovery = DiscoveryManager(this)

        server.start(8080)
        discovery.start(8080)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    QuickDropScreen(
                        discovery = discovery,
                        server = server,
                        status = statusMessage.value,
                        onStatusChange = { statusMessage.value = it }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        discovery.stop()
        server.stop()
    }
}

@Composable
fun QuickDropScreen(
    discovery: DiscoveryManager,
    server: FileTransferServer,
    status: String,
    onStatusChange: (String) -> Unit
) {
    val mdnsPeers by discovery.peers.collectAsState()
    var scannedPeers by remember { mutableStateOf<List<PeerDevice>>(emptyList()) }
    var localIp by remember { mutableStateOf(FileTransferServer.getLocalIpAddress()) }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableFloatStateOf(0f) }
    var showFullQr by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val isValidIp = remember(localIp) { localIp.count { it == '.' } == 3 }
    val shareUrl = remember(localIp, isValidIp) { if (isValidIp) "http://$localIp:8080" else "" }
    val qrBitmap = remember(shareUrl) {
        if (shareUrl.isNotEmpty()) QrCodeGenerator.generate(shareUrl, 512) else null
    }

    val allPeers = remember(mdnsPeers, scannedPeers) {
        (mdnsPeers + scannedPeers).distinctBy { it.host }
    }

    fun triggerLanScan() {
        val currentIp = FileTransferServer.getLocalIpAddress()
        localIp = currentIp
        if (currentIp.count { it == '.' } != 3) {
            onStatusChange("Chưa kết nối Wi-Fi để quét mạng cục bộ")
            return
        }
        if (isScanning) return

        scope.launch {
            isScanning = true
            scanProgress = 0f
            scannedPeers = emptyList()
            onStatusChange("Đang quét thiết bị trong mạng LAN...")

            LanScanner.scanSubnet(
                localIp = currentIp,
                port = 8080,
                onPeerFound = { found ->
                    scannedPeers = (scannedPeers + found).distinctBy { it.host }
                },
                onProgress = { progress ->
                    scanProgress = progress
                }
            )

            isScanning = false
            val totalFound = (mdnsPeers + scannedPeers).distinctBy { it.host }.size
            onStatusChange(
                if (totalFound > 0) "Tìm thấy $totalFound thiết bị QuickDrop quanh đây"
                else "Quét xong — chưa thấy máy Android nào mở QuickDrop"
            )
        }
    }

    LaunchedEffect(Unit) {
        if (isValidIp) {
            triggerLanScan()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        selectedUri = uri
        server.sharedFileUri = uri
        if (uri != null) {
            onStatusChange("Đã chọn: ${server.getFileName(uri)}")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("QuickDrop", style = MaterialTheme.typography.headlineMedium)

        // Card chia se qua QR cho iPhone / Mac / PC
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .size(116.dp)
                            .background(Color.White, RoundedCornerShape(10.dp))
                            .clickable { showFullQr = true }
                            .padding(6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Mã QR QuickDrop",
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "Quét QR trên iPhone / PC",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        if (shareUrl.isNotEmpty()) shareUrl else localIp,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        if (qrBitmap != null) "Chạm vào mã QR để phóng to"
                        else "Kết nối Wi-Fi rồi bấm Quét lại",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Button(
            onClick = { picker.launch("*/*") },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (selectedUri == null) "Chọn file để chia sẻ" else "Đổi file khác")
        }

        Text(status, style = MaterialTheme.typography.bodyMedium)

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Thiết bị quanh đây (${allPeers.size})",
                style = MaterialTheme.typography.titleMedium
            )
            OutlinedButton(
                onClick = { triggerLanScan() },
                enabled = !isScanning
            ) {
                Text(if (isScanning) "Đang quét..." else "Quét mạng LAN")
            }
        }

        if (isScanning) {
            LinearProgressIndicator(
                progress = { scanProgress },
                modifier = Modifier.fillMaxWidth()
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(allPeers, key = { it.host }) { peer ->
                ElevatedCard(
                    onClick = {
                        val uri = selectedUri
                        if (uri == null) {
                            onStatusChange("Chọn file trước khi gửi nhé!")
                        } else {
                            scope.launch {
                                onStatusChange("Đang gửi sang ${peer.name}...")
                                val ok = server.sendFileToPeer(peer, uri)
                                onStatusChange(
                                    if (ok) "Gửi xong sang ${peer.name}!"
                                    else "Gửi thất bại sang ${peer.name}"
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(peer.name, style = MaterialTheme.typography.titleSmall)
                        Text("${peer.host}:${peer.port}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    // Phong to ma QR khi cham vao
    if (showFullQr && qrBitmap != null) {
        Dialog(onDismissRequest = { showFullQr = false }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.White
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "Mã QR phóng to",
                        modifier = Modifier.size(260.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(shareUrl, color = Color.Black, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}
