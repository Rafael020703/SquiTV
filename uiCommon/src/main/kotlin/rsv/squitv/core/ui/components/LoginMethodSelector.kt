package rsv.squitv.core.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp

@Composable
fun LoginMethodSelector(
    onIptv: () -> Unit,
    onAccount: () -> Unit,
    onLocal: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: String? = null,
    title: String = "Entrar no Squi TV",
    iptv: String = "Servidor IPTV",
    account: String = "Conta Squi TV",
    local: String = "Rede local",
) {
    val first = remember { FocusRequester() }
    Box(modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 440.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 3.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val buttons = listOf(Triple(iptv, Icons.Rounded.Dns, onIptv),
                    Triple(account, Icons.Rounded.Person, onAccount), Triple(local, Icons.Rounded.Wifi, onLocal))
                buttons.forEachIndexed { index, (label, icon, onClick) ->
                    OutlinedButton(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)) {
                        Icon(icon, null, Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
    LaunchedEffect(enabled) {
        if (enabled) {
            withFrameNanos {}
            runCatching { first.requestFocus() }
        }
    }
}
