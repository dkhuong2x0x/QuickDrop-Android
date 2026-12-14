package com.example.quickdrop

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
                        localIp = remember { FileTransferServer.getLocalIpAddress() },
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
    localIp: String,
    discovery: DiscoveryManager,
    server: FileTransferServer,
    status: String,
    onStatusChange: (String) -> Unit
) {
    val peers by discovery.peers.collectAsState()
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    val scope = rememberCoroutineScope()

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
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("QuickDrop", style = MaterialTheme.typography.headlineMedium)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Mở trên Safari (iPhone / Mac / PC):", style = MaterialTheme.typography.labelLarge)
                Text("http://$localIp:8080", style = MaterialTheme.typography.titleMedium)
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
        Text("Thiết bị Android quanh đây (${peers.size}):", style = MaterialTheme.typography.titleMedium)

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(peers) { peer ->
                ElevatedCard(
                    onClick = {
                        val uri = selectedUri
                        if (uri == null) {
                            onStatusChange("Chọn file trước khi gửi nhé!")
                        } else {
                            scope.launch {
                                onStatusChange("Đang gửi sang ${peer.name}...")
                                val ok = server.sendFileToPeer(peer, uri)
                                onStatusChange(if (ok) "Gửi xong sang ${peer.name}!" else "Gửi thất bại")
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
}
