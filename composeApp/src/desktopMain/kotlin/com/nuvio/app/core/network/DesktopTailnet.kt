package com.nuvio.app.core.network

import com.brafit.tailnet.HOST
import com.nuvio.app.core.storage.DesktopStorage
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Desktop
import java.awt.KeyboardFocusManager
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

private const val PORT = 9445

private fun HttpUrl.isAddon() = isHttps && host == HOST && port == PORT

internal val desktopTailnet by lazy {
    if (!System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) return@lazy null
    val resources = System.getProperty("compose.application.resources.dir") ?: return@lazy null
    val helper = Path.of(resources).resolve("../../MacOS/nuviots").normalize()
    if (!Files.isExecutable(helper)) return@lazy null
    DesktopTailnet(helper, DesktopStorage.rootDir.resolve("tailnet"))
}

internal class DesktopTailnet(
    private val helper: Path,
    private val state: Path,
    private val direct: () -> Boolean = {
        try {
            Socket(Proxy.NO_PROXY).use { it.connect(InetSocketAddress(HOST, PORT), 1500) }
            true
        } catch (_: IOException) {
            false
        }
    },
    private val requestLogin: (URI) -> Boolean = ::confirmLogin,
    private val system: ProxySelector? = ProxySelector.getDefault(),
) : ProxySelector() {
    private class Session(val process: Process) {
        val token = UUID.randomUUID().toString()
        @Volatile var ready = CompletableFuture<Proxy?>()
        @Volatile var proxy: Proxy? = null
    }

    @Volatile private var session: Session? = null
    @Volatile private var deferred = false

    fun configure(builder: OkHttpClient.Builder) {
        builder.proxySelector(this).proxyAuthenticator { route, response ->
            val request = response.request
            val current = session
            if (request.method == "CONNECT" && request.url.isAddon() &&
                current?.proxy != null && route?.proxy == current.proxy && current.process.isAlive &&
                response.header("Proxy-Authenticate") == "OkHttp-Preemptive"
            ) request.newBuilder().header("Proxy-Authorization", "Bearer ${current.token}").build()
            else null
        }
    }

    override fun select(uri: URI): List<Proxy> {
        if (uri.scheme != "https" || uri.host != HOST || uri.port != PORT) {
            return system?.select(uri) ?: listOf(Proxy.NO_PROXY)
        }
        if (direct()) return listOf(Proxy.NO_PROXY)
        val current = start()
        val proxy = try {
            current.ready.get(60, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
        return listOf(proxy ?: throw IOException("Tailscale no está conectado"))
    }

    override fun connectFailed(uri: URI, address: SocketAddress, e: IOException) {
        if (address != session?.proxy?.address()) system?.connectFailed(uri, address, e)
    }

    @Synchronized
    private fun start(): Session {
        if (deferred) throw IOException("Vinculación de Tailscale aplazada")
        session?.let { if (it.process.isAlive) return it }
        val process = ProcessBuilder(helper.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val current = Session(process)
        session = current
        thread(isDaemon = true, name = "nuvio-tailnet") {
            try {
                // Keep stdin open for the entire session. EOF also stops the helper if Nuvio exits.
                process.outputStream.use { input ->
                    input.write("$state\n$HOST:$PORT\n${current.token}\n".toByteArray())
                    input.flush()
                    process.inputStream.bufferedReader().useLines { events ->
                        for (event in events) {
                            when {
                                event.startsWith("PORT ") -> {
                                    val port = event.drop(5).toIntOrNull()?.takeIf { it in 1..65535 } ?: break
                                    current.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
                                }
                                event.startsWith("LOGIN ") -> {
                                    val url = loginUri(event.drop(6)) ?: break
                                    // The helper can request a new login after an existing session expires.
                                    if (current.ready.isDone) current.ready = CompletableFuture()
                                    SwingUtilities.invokeLater {
                                        if (session === current && process.isAlive && !current.ready.isDone &&
                                            !requestLogin(url)
                                        ) {
                                            deferred = true
                                            current.ready.complete(null)
                                            runCatching { input.close() }
                                        }
                                    }
                                }
                                event == "READY" -> current.ready.complete(current.proxy ?: break)
                                else -> break
                            }
                        }
                    }
                }
            } catch (_: IOException) {
                // Never include helper output or login URLs in diagnostics.
            } finally {
                current.ready.complete(null)
                if (process.isAlive && !process.waitFor(3, TimeUnit.SECONDS)) process.destroy()
            }
        }
        return current
    }

    // Only resolve redirects on the private origin. mpv opens the CDN URL directly.
    fun playbackUrl(value: String, headers: Map<String, String>, client: OkHttpClient): String {
        var url = value.toHttpUrlOrNull() ?: return value
        if (!url.isAddon() || direct()) return value
        val resolver = client.newBuilder().followRedirects(false).build()
        repeat(8) {
            val request = Request.Builder().url(url).apply {
                headers.forEach { (name, value) ->
                    if (!name.equals("Proxy-Authorization", true) && !name.equals("Host", true)) header(name, value)
                }
                header("Range", "bytes=0-0")
            }.build()
            val next = resolver.newCall(request).execute().use { response ->
                if (response.isRedirect) response.header("Location")?.let(url::resolve) else null
            } ?: throw IOException("AIOStreams no ha devuelto un enlace de reproducción")
            if (!next.isHttps) throw IOException("Redirección de reproducción no segura")
            if (!next.isAddon()) return next.toString()
            url = next
        }
        throw IOException("Demasiadas redirecciones de AIOStreams")
    }
}

internal fun loginUri(value: String): URI? =
    runCatching { URI(value) }.getOrNull()?.takeIf {
        value.startsWith("https://login.tailscale.com/") && it.rawAuthority == "login.tailscale.com"
    }

private fun confirmLogin(uri: URI): Boolean {
    val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    val choice = JOptionPane.showOptionDialog(
        window,
        "No hay conexión directa con AIOStreams. ¿Quieres abrir el navegador para vincular Nuvio con Tailscale?",
        "Vincular Nuvio", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE, null,
        arrayOf("Vincular", "Más tarde"), "Más tarde",
    )
    if (choice != JOptionPane.YES_OPTION) return false
    return runCatching { Desktop.getDesktop().browse(uri) }.onFailure {
        JOptionPane.showMessageDialog(window, "No se pudo abrir el navegador para vincular Nuvio.")
    }.isSuccess
}
