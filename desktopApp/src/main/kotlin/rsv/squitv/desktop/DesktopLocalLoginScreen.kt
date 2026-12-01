package rsv.squitv.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import rsv.squitv.data.pairing.LocalPairingServer
import rsv.squitv.data.pairing.PairingSession
import rsv.squitv.data.pairing.PairingState
import rsv.squitv.core.ui.components.PairingInvitation
import rsv.squitv.shared.account.AccountPilot

@Composable
internal fun DesktopLocalLoginScreen(controller: DesktopController, modifier: Modifier) {
    var session by remember { mutableStateOf(PairingSession.generate()) }
    key(session.sessionId) {
        val active = session
        var address by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val connection by controller.state.collectAsState()
        val listener = remember { java.util.concurrent.atomic.AtomicReference<LocalPairingServer?>() }
        val hosting = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

        suspend fun connect(username: String, password: String, linked: AccountPilot.LinkedLogin? = null): LocalPairingServer.LoginResult =
            withContext(Dispatchers.Main) {
                val current = controller.state.value
                if (active.isExpired() || current.page != DesktopPage.LOCAL_LOGIN || current.busy)
                    return@withContext LocalPairingServer.LoginResult.Error("Esta tela já está verificando outro acesso ou foi encerrada.")
                controller.connect("", username, password, remember = true, linkedLogin = linked)
                try {
                    val result = controller.state.first { it.account != null || !it.busy }
                    if (result.account != null) {
                        active.isUsed.set(true)
                        LocalPairingServer.LoginResult.Success
                    } else LocalPairingServer.LoginResult.Error(result.error ?: "Não foi possível entrar. Tente novamente.")
                } finally {
                    if (!active.isUsed.get() && controller.state.value.busy) controller.cancelConnection()
                }
            }

        fun stopWhenReplied() {
            val server = listener.getAndSet(null) ?: return
            if (active.isUsed.get() || controller.state.value.account != null) {
                hosting.launch {
                    delay(LocalPairingServer.SUCCESS_REPLY_WINDOW_MS)
                    server.stop()
                    hosting.cancel()
                }
            } else {
                server.stop()
                hosting.cancel()
            }
        }

        DisposableEffect(Unit) { onDispose { stopWhenReplied() } }
        LaunchedEffect(Unit) {
            val ip = withContext(Dispatchers.IO) { LocalPairingServer.getLocalIpAddress() }
            if (ip == "127.0.0.1") {
                error = "Nenhum endereço de rede local disponível."
                return@LaunchedEffect
            }
            val server = LocalPairingServer(
                bindAddress = ip,
                getSessionStatus = { active },
                getPairingState = { if (controller.state.value.busy) PairingState.AUTHENTICATING else PairingState.WAITING },
                onLoginSubmitted = { user, pass, _ -> connect(user, pass) },
                onLinkedLogin = { linked, _ -> connect(linked.username, linked.password, linked) },
            )
            listener.set(server)
            try {
                server.start()
                address = active.invitationUrl(ip)
                delay((active.expirationTime - System.currentTimeMillis()).coerceAtLeast(0))
                error = "O link expirou. Gere um novo para continuar."
                address = null
                stopWhenReplied()
            } catch (cancelled: CancellationException) {
                if (listener.get() === server) stopWhenReplied()
                throw cancelled
            } catch (failure: Exception) {
                error = if (failure is java.net.BindException) "A porta 1234 está ocupada neste aparelho."
                    else "Não foi possível iniciar o login pela rede local."
                stopWhenReplied()
            }
        }
        Box(modifier.padding(20.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 550.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                tonalElevation = 3.dp) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Entrar pela rede local", style = MaterialTheme.typography.headlineSmall)
                    Text("Escaneie o QR code com um aparelho na mesma rede ou abra o link copiado.",
                        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    address?.let {
                        PairingInvitation(it)
                    }
                    if (connection.busy || address == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    connection.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (error != null) Button({ session = PairingSession.generate() }, enabled = !connection.busy) {
                        Text("Gerar novo link")
                    }
                    TextButton({
                        if (connection.busy) controller.cancelConnection()
                        controller.home()
                    }) { Text("Métodos de entrada") }
                }
            }
        }
    }
}
