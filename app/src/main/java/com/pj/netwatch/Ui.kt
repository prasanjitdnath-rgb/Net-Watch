@file:OptIn(ExperimentalMaterial3Api::class)

package com.pj.netwatch

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SentColor = Color(0xFFFFA64D)
private val RecvColor = Color(0xFF2DD4BF)

@Composable
fun NetWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF2DD4BF),
            onPrimary = Color(0xFF00201C),
            secondary = Color(0xFFFFA64D),
            background = Color(0xFF0B1220),
            onBackground = Color(0xFFE6EDF7),
            surface = Color(0xFF111A2E),
            onSurface = Color(0xFFE6EDF7),
            surfaceVariant = Color(0xFF172238),
            onSurfaceVariant = Color(0xFFA9B6CC)
        ),
        content = content
    )
}

fun fmtBytes(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1048576 -> String.format(Locale.US, "%.1f KB", n / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", n / 1048576.0)
}

@Composable
fun NetWatchApp(onStart: () -> Unit, onStop: () -> Unit, onExport: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("NetWatch", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = onExport) { Icon(Icons.Default.Share, "Export log") }
                    IconButton(onClick = { LogStore.clear() }) { Icon(Icons.Default.Delete, "Clear log") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    actionIconContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                listOf(
                    "Monitor" to Icons.Default.Home,
                    "Apps" to Icons.Default.Menu,
                    "Stats" to Icons.Default.Info
                ).forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(icon, label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> MonitorScreen(onStart, onStop)
                1 -> AppsScreen()
                else -> StatsScreen()
            }
        }
    }
}

@Composable
fun MonitorScreen(onStart: () -> Unit, onStop: () -> Unit) {
    val running by LogStore.running.collectAsState()
    val tick by LogStore.tick.collectAsState()
    val sel by LogStore.selected.collectAsState()
    val quic by LogStore.blockQuic.collectAsState()
    var filter by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<LogEntry?>(null) }

    val all = remember(tick) { LogStore.snapshot().asReversed() }
    val shown = remember(all, filter, query) {
        all.filter { e ->
            (filter == 0 || (filter == 1 && e.sent) || (filter == 2 && !e.sent)) &&
                (query.isBlank() || listOf(e.appName, e.remoteIp, e.domain ?: "", e.summary, e.pkg)
                    .any { it.contains(query, true) })
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (running) "Monitoring active" else "Monitoring stopped",
                        fontWeight = FontWeight.Bold,
                        color = if (running) RecvColor else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        if (sel.isEmpty()) "Scope: all apps" else "Scope: ${sel.size} selected app(s)",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { if (running) onStop() else onStart() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (running) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary,
                        contentColor = if (running) Color.White else MaterialTheme.colorScheme.onPrimary
                    )
                ) { Text(if (running) "Stop" else "Start") }
            }
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Block QUIC (shows domains for more apps)",
                    modifier = Modifier.weight(1f), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Switch(checked = quic, onCheckedChange = { LogStore.setBlockQuic(it) })
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("All" to 0, "Sent" to 1, "Received" to 2).forEach { (l, v) ->
                FilterChip(selected = filter == v, onClick = { filter = v }, label = { Text(l) })
            }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("Search app, domain, IP, text") },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
        )
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (running) "Waiting for traffic..." else "Press Start to begin monitoring",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(shown, key = { it.id }) { e -> EntryCard(e) { detail = e } }
            }
        }
    }
    detail?.let { DetailDialog(it) { detail = null } }
}

@Composable
fun EntryCard(e: LogEntry, onClick: () -> Unit) {
    val tf = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (e.sent) "\u25B2 SENT" else "\u25BC RECEIVED",
                    color = if (e.sent) SentColor else RecvColor,
                    fontWeight = FontWeight.Bold, fontSize = 12.sp
                )
                Spacer(Modifier.width(8.dp))
                Text(e.appName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tf.format(Date(e.time)), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                (if (e.sent) "To " else "From ") + (e.domain ?: e.remoteIp) + ":" + e.remotePort,
                fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                "${e.proto}  \u2022  ${fmtBytes(e.bytes)}  \u2022  ${e.summary}",
                fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun DetailDialog(e: LogEntry, onClose: () -> Unit) {
    val clip = LocalClipboardManager.current
    val tf = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }
    val text = buildString {
        append("App: ").append(e.appName).append(" (").append(e.pkg).append(")\n")
        append(if (e.sent) "Direction: SENT to\n" else "Direction: RECEIVED from\n")
        append("Destination: ").append(e.domain ?: "-").append("  ").append(e.remoteIp).append(":").append(e.remotePort).append('\n')
        append("Protocol: ").append(e.proto).append('\n')
        append("Size: ").append(fmtBytes(e.bytes)).append('\n')
        append("Time: ").append(tf.format(Date(e.time))).append("\n\n")
        append(e.summary).append("\n\n--- details / payload preview ---\n").append(e.details)
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        dismissButton = { TextButton(onClick = { clip.setText(AnnotatedString(text)) }) { Text("Copy") } },
        title = { Text(e.appName) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    )
}

class AppItem(val label: String, val pkg: String)

@Composable
fun AppsScreen() {
    val ctx = LocalContext.current
    val pm = ctx.packageManager
    val sel by LogStore.selected.collectAsState()
    val apps = remember {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(i, 0)
            .map { AppItem(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
            .filter { it.pkg != ctx.packageName }
            .sortedBy { it.label.lowercase() }
    }
    var q by remember { mutableStateOf("") }
    val list = remember(q) { apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) } }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Monitor all apps", fontWeight = FontWeight.Bold)
                    Text(
                        "Tick apps below to monitor only those. Restart monitoring to apply changes.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = sel.isEmpty(), onCheckedChange = { if (it) LogStore.setSelected(emptySet()) })
            }
        }
        OutlinedTextField(
            value = q, onValueChange = { q = it }, placeholder = { Text("Search apps") },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
        )
        LazyColumn {
            items(list, key = { it.pkg }) { app ->
                val icon = remember(app.pkg) {
                    try { pm.getApplicationIcon(app.pkg).toBitmap(88, 88).asImageBitmap() } catch (e: Exception) { null }
                }
                Row(
                    Modifier.fillMaxWidth().clickable {
                        LogStore.setSelected(if (app.pkg in sel) sel - app.pkg else sel + app.pkg)
                    }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(40.dp))
                    else Spacer(Modifier.size(40.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(app.pkg, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Checkbox(
                        checked = app.pkg in sel,
                        onCheckedChange = { c -> LogStore.setSelected(if (c) sel + app.pkg else sel - app.pkg) }
                    )
                }
            }
        }
    }
}

class Stat(val name: String) {
    var sent = 0L
    var recv = 0L
    var count = 0
    val apps = HashSet<String>()
}

@Composable
fun StatsScreen() {
    val tick by LogStore.tick.collectAsState()
    val rows = remember(tick) {
        val m = LinkedHashMap<String, Stat>()
        LogStore.snapshot().forEach { e ->
            val s = m.getOrPut(e.domain ?: e.remoteIp) { Stat(e.domain ?: e.remoteIp) }
            if (e.sent) s.sent += e.bytes else s.recv += e.bytes
            s.count++
            s.apps.add(e.appName)
        }
        m.values.sortedByDescending { it.sent + it.recv }.take(100)
    }
    val totalSent = rows.sumOf { it.sent }
    val totalRecv = rows.sumOf { it.recv }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                StatBox("Sent", fmtBytes(totalSent), SentColor)
                StatBox("Received", fmtBytes(totalRecv), RecvColor)
                StatBox("Destinations", rows.size.toString(), MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Top destinations", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rows, key = { it.name }) { s ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(s.name, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "\u25B2 ${fmtBytes(s.sent)}   \u25BC ${fmtBytes(s.recv)}   \u2022  ${s.count} events",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(s.apps.joinToString(", "), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun StatBox(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
