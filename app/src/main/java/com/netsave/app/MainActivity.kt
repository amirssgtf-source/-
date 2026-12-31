package com.netsave.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var server by mutableStateOf<LocalPeerServer?>(null)
    private var status by mutableStateOf("آماده اتصال به شبکه محلی")
    private var address by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("NET SAVE", style = MaterialTheme.typography.headlineLarge)
                        Text("شبکه محلی؛ بدون نیاز به اینترنت", style = MaterialTheme.typography.bodyLarge)
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("وضعیت دستگاه", style = MaterialTheme.typography.titleMedium)
                                Text(status)
                                if (address.isNotBlank()) Text("نشانی محلی: $address")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { startLocalServer() }, enabled = server == null) {
                                        Text("روشن کردن")
                                    }
                                    Button(onClick = { stopLocalServer() }, enabled = server != null) {
                                        Text("خاموش کردن")
                                    }
                                }
                            }
                        }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text("مرحله اول", style = MaterialTheme.typography.titleMedium)
                                Text("دو گوشی را به یک وای‌فای وصل کنید. اینترنت مودم لازم نیست؛ فقط شبکه Wi-Fi باید فعال باشد.")
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("ارسال فایل، گفت‌وگو و رمزنگاری امن در مراحل بعدی تکمیل می‌شوند.")
                    }
                }
            }
        }
    }

    private fun startLocalServer() {
        lifecycleScope.launch {
            try {
                val peerServer = LocalPeerServer(applicationContext)
                peerServer.start()
                server = peerServer
                status = "سرویس محلی روشن است"
                address = peerServer.localAddress()
            } catch (error: Exception) {
                status = "خطا در راه‌اندازی: ${error.localizedMessage ?: "نامشخص"}"
            }
        }
    }

    private fun stopLocalServer() {
        lifecycleScope.launch {
            server?.stop()
            server = null
            address = ""
            status = "سرویس محلی خاموش است"
        }
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        super.onDestroy()
    }
}
