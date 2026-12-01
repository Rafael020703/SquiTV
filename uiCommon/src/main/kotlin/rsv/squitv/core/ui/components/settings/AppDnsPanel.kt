package rsv.squitv.core.ui.components.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import rsv.squitv.shared.network.AppDns
import rsv.squitv.shared.network.AppDnsMode
import rsv.squitv.shared.network.AppDnsState

@Composable
fun AppDnsPanel() {
    val state by AppDns.state.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { AppDns.measure() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("DNS do aplicativo", style = MaterialTheme.typography.headlineSmall)
            Text("Escolha como o Squi TV resolve os endereços das novas conexões.",
                style = MaterialTheme.typography.bodyMedium)
            if (state.measuring || state.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val choose: (AppDnsMode) -> Unit = { mode -> scope.launch { AppDns.select(mode) } }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AppDnsMode.AUTO, AppDnsMode.GOOGLE, AppDnsMode.CLOUDFLARE, AppDnsMode.SYSTEM).forEach { mode ->
                    AppDnsChoice(mode, state, choose)
                }
            }
            TextButton(enabled = !state.measuring && !state.saving,
                onClick = { scope.launch { AppDns.measure() } }) { Text("Medir novamente") }
            Text("A medição é do resolvedor DNS. O endereço do servidor IPTV é definido no login. Nomes locais continuam usando o DNS do aparelho.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AppDnsChoice(mode: AppDnsMode, state: AppDnsState, choose: (AppDnsMode) -> Unit) {
    val selected = state.mode == mode
    var focused by remember { mutableStateOf(false) }
    val detail = when (mode) {
        AppDnsMode.SYSTEM -> "DNS próprio desativado"
        AppDnsMode.AUTO -> state.fastest?.let { "Preferência atual: ${it.label}" }
            ?: if (state.measuring) "Medindo provedores…" else "Testa Google e Cloudflare"
        else -> "DNS sobre HTTPS"
    }
    val latency = when (mode) {
        AppDnsMode.GOOGLE, AppDnsMode.CLOUDFLARE -> when {
            state.measuring -> "Medindo…"
            mode !in state.milliseconds -> "Sem medição"
            else -> state.milliseconds[mode]?.let { "$it ms" } ?: "Sem resposta"
        }
        else -> null
    }
    Surface(
        selected = selected,
        onClick = { choose(mode) },
        enabled = !state.saving,
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus },
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (focused) 2.dp else 1.dp,
            if (focused || selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (mode == AppDnsMode.SYSTEM) "DNS do aparelho" else mode.label,
                    style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            latency?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        }
    }
}
