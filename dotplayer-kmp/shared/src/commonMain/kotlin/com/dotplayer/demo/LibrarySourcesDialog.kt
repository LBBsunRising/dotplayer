package com.dotplayer.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

data class LibrarySource(val id: String, val title: String, val location: String)

@Composable
fun LibrarySourcesDialog(
    sources: List<LibrarySource>,
    accountHint: String,
    dismiss: () -> Unit,
    addLocal: () -> Unit,
    addSmb: suspend (SmbLocation, SmbLogin?) -> String?,
    remove: suspend (String) -> String?,
) {
    val scope = rememberCoroutineScope()
    var connecting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    if (connecting) {
        var path by remember { mutableStateOf("") }
        var account by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        val back = { if (!busy) { connecting = false; issue = null } }
        AlertDialog(
            onDismissRequest = back,
            title = { Text("添加 SMB 共享") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        path, { path = it; issue = null }, Modifier.fillMaxWidth(),
                        label = { Text("共享目录地址") }, placeholder = { Text("smb://nas/Media/电影") },
                        singleLine = true, enabled = !busy,
                    )
                    OutlinedTextField(
                        account, { account = it; issue = null }, Modifier.fillMaxWidth(),
                        label = { Text("账号") }, supportingText = { Text(accountHint) },
                        singleLine = true, enabled = !busy,
                    )
                    OutlinedTextField(
                        password, { password = it; issue = null }, Modifier.fillMaxWidth(),
                        label = { Text("密码") }, singleLine = true, enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(onClick = back, enabled = !busy) { Text("返回") } },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val location = SmbLocation.parse(path)
                    if (location == null) {
                        issue = "请输入服务器名或 IP 和共享目录，例如 smb://nas/Media。"
                        return@TextButton
                    }
                    val name = account.trim()
                    if ((name.isEmpty() && password.isNotEmpty()) || name.any(Char::isISOControl) || '\u0000' in password) {
                        issue = "请检查 SMB 账号和密码。"
                        return@TextButton
                    }
                    val login = name.takeIf(String::isNotEmpty)?.let { SmbLogin(it, password) }
                    busy = true
                    issue = null
                    scope.launch {
                        try {
                            issue = addSmb(location, login)
                            if (issue == null) connecting = false
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (busy) "正在连接…" else "添加到影音库") }
            },
        )
    } else {
        AlertDialog(
            onDismissRequest = { if (!busy) dismiss() },
            title = { Text("管理影音库") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = !busy, onClick = { dismiss(); addLocal() }) { Text("添加本地目录") }
                        TextButton(enabled = !busy, onClick = { connecting = true; issue = null }) { Text("添加 SMB 共享") }
                    }
                    if (sources.isEmpty()) Text("添加存放电影或剧集的目录。")
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                        for (source in sources) {
                            HorizontalDivider()
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(source.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(source.location, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(enabled = !busy, onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            issue = remove(source.id)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }) { Text("移除") }
                            }
                        }
                    }
                    issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("完成") } },
        )
    }
}
