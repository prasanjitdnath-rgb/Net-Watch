package com.pj.netwatch

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : ComponentActivity() {

    private val vpnLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) startVpnService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LogStore.init(applicationContext)
        setContent {
            NetWatchTheme {
                NetWatchApp(onStart = ::requestVpn, onStop = ::stopVpn, onExport = ::exportLog)
            }
        }
    }

    private fun requestVpn() {
        val i = VpnService.prepare(this)
        if (i != null) vpnLauncher.launch(i) else startVpnService()
    }

    private fun startVpnService() {
        startService(Intent(this, MonitorVpnService::class.java))
    }

    private fun stopVpn() {
        startService(Intent(this, MonitorVpnService::class.java).setAction(MonitorVpnService.ACTION_STOP))
    }

    private fun exportLog() {
        val dir = File(cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, "netwatch_log.csv")
        f.writeText(LogStore.toCsv())
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Export NetWatch log"))
    }
}
