package rsv.squitv.data.pairing

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlinx.coroutines.sync.Mutex
import rsv.squitv.shared.account.AccountPilot
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Semaphore

class LocalPairingServer(
    private val port: Int = DEFAULT_PAIRING_PORT,
    private val onLoginSubmitted: suspend (username: String, password: String, token: String) -> LoginResult,
    private val getSessionStatus: () -> PairingSession?,
    private val getPairingState: () -> PairingState = { PairingState.WAITING },
    private val onLinkedLogin: (suspend (AccountPilot.LinkedLogin, String) -> LoginResult)? = null,
    private val bindAddress: String? = null,
) {
    private var serverSocket: ServerSocket? = null
    private val isRunning = AtomicBoolean(false)
    private var serverJob: Job? = null
    private val serverScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val clients = Semaphore(12)
    private val loginMutex = Mutex()
    private val accountMutex = Mutex()
    @Volatile private var accountJob: Job? = null
    @Volatile private var accountSelection: AccountPilot.LoginResult.Choose? = null
    @Volatile private var accountError: String? = null
    var actualPort: Int = 0
        private set
    val isBound: Boolean get() = serverSocket?.isBound == true && serverSocket?.isClosed == false

    sealed interface LoginResult {
        data object Success : LoginResult
        data class Error(val message: String) : LoginResult
    }

    suspend fun start(): Int = try {
        withContext(Dispatchers.IO) { bindListener() }
    } catch (cancelled: CancellationException) {
        stop()
        throw cancelled
    }

    @Synchronized
    private fun bindListener(): Int {
        if (isRunning.get()) return actualPort
        val listener = ServerSocket()
        try {
            listener.reuseAddress = true
            listener.bind(if (bindAddress == null) InetSocketAddress(port) else InetSocketAddress(bindAddress, port))
        } catch (failure: Exception) {
            runCatching { listener.close() }
            throw failure
        }
        require(listener.isBound && !listener.isClosed && (port == 0 || listener.localPort == port))
        serverSocket = listener
        actualPort = listener.localPort
        isRunning.set(true)
        serverJob = serverScope.launch {
            while (isRunning.get() && !listener.isClosed) {
                try {
                    val client = listener.accept()
                    // Admitted requests can finish their reply when successful login closes the screen.
                    // Read/authentication deadlines bound their lifetime; the repository checks session identity.
                    if (clients.tryAcquire()) {
                        serverScope.launch {
                            try { handleClient(client) } finally { clients.release() }
                        }
                    } else client.close()
                } catch (_: java.io.IOException) {
                    break
                }
            }
        }
        return actualPort
    }

    @Synchronized
    fun stop() {
        if (!isRunning.getAndSet(false)) return
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        serverJob?.cancel()
        accountJob?.cancel()
        accountSelection = null
        actualPort = 0
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 5000
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()
            try {
                val request = readLine(input)?.split(" ") ?: return
                require(request.size >= 2)
                val method = request[0].uppercase()
                val target = request[1]
                val path = target.substringBefore('?')
                var length = 0
                var statusToken: String? = null
                var count = 0
                while (true) {
                    val line = readLine(input) ?: return
                    if (line.isEmpty()) break
                    require(++count <= 50)
                    if (line.startsWith("Content-Length:", true)) length = line.substringAfter(':').trim().toInt()
                    if (line.startsWith("X-Squi-Pairing:", true)) statusToken = line.substringAfter(':').trim()
                }
                when {
                    method == "GET" && path == "/" -> respond(output, 200, "text/html", LocalPairingPage.render(getSessionStatus(), onLinkedLogin != null))
                    method == "GET" && path == "/pair/status" -> {
                        val session = getSessionStatus()
                        val status = when {
                            session == null || statusToken != session.token -> "EXPIRED"
                            session.isUsed.get() -> "SUCCESS"
                            session.isExpired() -> "EXPIRED"
                            getPairingState() == PairingState.AUTHENTICATING -> "AUTHENTICATING"
                            else -> "WAITING"
                        }
                        json(output, 200, buildJsonObject {
                            put("status", status)
                            if (session != null && statusToken == session.token && status == "WAITING") {
                                accountError?.let { put("accountError", it) }
                                accountSelection?.let { selection ->
                                    putJsonArray("choices") {
                                        selection.choices.forEach { choice ->
                                            add(buildJsonObject {
                                                put("slot", choice.slot)
                                                put("username", choice.username)
                                            })
                                        }
                                    }
                                }
                            }
                        })
                    }
                    method == "POST" && path in setOf("/pair/login", "/pair/account", "/pair/link") -> {
                        require(length in 1..16384)
                        val bytes = ByteArray(length)
                        var offset = 0
                        while (offset < length) {
                            val read = input.read(bytes, offset, length - offset)
                            require(read > 0)
                            offset += read
                        }
                        val params = parseUrlEncoded(String(bytes, Charsets.UTF_8))
                        val session = getSessionStatus()
                        val token = params["token"].orEmpty()
                        val username = params["username"].orEmpty().trim()
                        val password = params["password"].orEmpty()
                        when {
                            session == null || session.isExpired() -> error(output, 410, "Sessão expirada. Abra um novo login no aparelho.")
                            token.isBlank() || session.token != token -> error(output, 403, "Sessão inválida. Confira o endereço exibido no aparelho.")
                            session.isUsed.get() -> error(output, 409, "Este aparelho já foi conectado.")
                            path == "/pair/account" -> startAccount(output, session)
                            path == "/pair/link" -> selectAccount(output, session, params["slot"]?.toIntOrNull())
                            username.isBlank() || password.isBlank() || username.length > 512 || password.length > 512 ->
                                error(output, 400, "Preencha o usuário e a senha.")
                            else -> {
                                val result = submit(session) { onLoginSubmitted(username, password, token) }
                                reply(output, result)
                            }
                        }
                    }
                    method !in setOf("GET", "POST") -> error(output, 405, "Método não permitido.")
                    else -> error(output, 404, "Página não encontrada.")
                }
            } catch (_: TimeoutCancellationException) {
                error(output, 504, "A verificação demorou. Confira o aparelho antes de tentar novamente.")
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                error(output, 400, "Requisição inválida.")
            } catch (_: java.io.IOException) { /* The other device closed the local connection. */ }
        }
    }

    private suspend fun startAccount(output: OutputStream, session: PairingSession) {
        if (onLinkedLogin == null) return error(output, 404, "Método não disponível.")
        if (!accountMutex.tryLock()) return error(output, 409, "Aguarde a autorização anterior.")
        try {
            if (accountJob?.isActive == true) return error(output, 409, "A autorização já está em andamento.")
            accountSelection = null
            val grant = try {
                AccountPilot.begin()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return error(output, 400, "A Conta Squi TV está indisponível. Tente entrar com IPTV.")
            }
            if (getSessionStatus() != session || session.isExpired() || !isRunning.get())
                return error(output, 410, "Sessão encerrada.")
            accountError = null
            accountJob = serverScope.launch {
                try {
                    when (val result = AccountPilot.awaitLinkedLogin(grant)) {
                        is AccountPilot.LoginResult.Choose -> accountSelection = result
                        is AccountPilot.LoginResult.Connected -> when (val login = finishAccount(result.credentials, session)) {
                            is LoginResult.Error -> accountError = login.message
                            LoginResult.Success -> Unit
                        }
                        null -> accountError = "A autorização expirou ou foi recusada."
                    }
                } catch (timeout: TimeoutCancellationException) {
                    accountError = "A conexão ao IPTV demorou. Tente novamente."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    accountError = "Não foi possível entrar pela Conta Squi TV. Tente novamente."
                }
            }
            json(output, 200, buildJsonObject {
                put("url", grant.browserUrl)
                put("userCode", grant.userCode)
            })
        } finally { accountMutex.unlock() }
    }

    private suspend fun selectAccount(output: OutputStream, session: PairingSession, slot: Int?) {
        val selection = accountSelection ?: return error(output, 400, "Abra uma nova autorização.")
        if (slot == null || selection.choices.none { it.slot == slot }) return error(output, 400, "Vínculo inválido.")
        val result = try {
            submit(session) {
                val linked = AccountPilot.selectLink(selection, slot)
                requireNotNull(onLinkedLogin)(linked, session.token)
            }
        } catch (_: AccountPilot.LinkSelectionExpired) {
            accountSelection = null
            val message = "A escolha expirou. Abra uma nova autorização."
            accountError = message
            LoginResult.Error(message)
        } catch (_: AccountPilot.LoginRejected) {
            LoginResult.Error("Não foi possível abrir o vínculo. Tente novamente.")
        }
        reply(output, result)
    }

    private suspend fun finishAccount(linked: AccountPilot.LinkedLogin, session: PairingSession): LoginResult =
        submit(session) { requireNotNull(onLinkedLogin)(linked, session.token) }

    private suspend fun submit(session: PairingSession, action: suspend () -> LoginResult): LoginResult {
        if (!loginMutex.tryLock()) return LoginResult.Error("Uma verificação já está em andamento.")
        return try {
            if (getSessionStatus() != session || session.isExpired() || session.isUsed.get())
                LoginResult.Error("Sessão encerrada. Abra um novo login no aparelho.")
            else withTimeout(45_000L) { action() }
        } finally { loginMutex.unlock() }
    }

    private fun reply(output: OutputStream, result: LoginResult) = when (result) {
        LoginResult.Success -> json(output, 200, buildJsonObject { put("success", true) })
        is LoginResult.Error -> error(output, 400, result.message)
    }

    private fun readLine(input: BufferedInputStream): String? {
        val bytes = ArrayList<Byte>()
        while (bytes.size <= 8192) {
            val value = input.read()
            if (value == -1) return if (bytes.isEmpty()) null else String(bytes.toByteArray(), Charsets.US_ASCII).trimEnd('\r')
            if (value == 10) return String(bytes.toByteArray(), Charsets.US_ASCII).trimEnd('\r')
            bytes.add(value.toByte())
        }
        throw IllegalArgumentException("HTTP line too long")
    }

    private fun parseUrlEncoded(body: String): Map<String, String> =
        body.split('&').mapNotNull { pair ->
            val index = pair.indexOf('=')
            if (index <= 0) null else URLDecoder.decode(pair.substring(0, index), "UTF-8") to
                URLDecoder.decode(pair.substring(index + 1), "UTF-8")
        }.toMap()

    private fun error(output: OutputStream, code: Int, message: String) =
        json(output, code, buildJsonObject { put("success", false); put("error", message) })

    private fun json(output: OutputStream, code: Int, body: JsonObject) =
        respond(output, code, "application/json", body.toString())

    private fun respond(output: OutputStream, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 409 -> "Conflict"; 410 -> "Gone"; 504 -> "Gateway Timeout"
            else -> "Error"
        }
        val headers = "HTTP/1.1 $code $reason\r\nContent-Type: $contentType; charset=UTF-8\r\n" +
            "Content-Length: " + bytes.size + "\r\nCache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    companion object {
        const val DEFAULT_PAIRING_PORT = 1234
        const val SUCCESS_REPLY_WINDOW_MS = 20_000L
        fun getLocalIpAddress(): String {
            try {
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                for (network in interfaces) {
                    if (!network.isUp || network.isLoopback) continue
                    for (address in Collections.list(network.inetAddresses)) {
                        if (!address.isLoopbackAddress && address is Inet4Address) {
                            address.hostAddress?.takeIf { !it.startsWith("169.254") }?.let { return it }
                        }
                    }
                }
            } catch (_: java.net.SocketException) {}
            return "127.0.0.1"
        }
    }
}
