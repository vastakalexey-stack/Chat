package com.aiduo.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.RouteInfo
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class WifiDiagnosticReport(
    val connectedToWifi: Boolean,
    val networkName: String?,
    val gateway: String?,
    val dnsServers: List<String>,
    val localAddresses: List<String>,
    val routerReachable: Boolean?,
    val internetAvailable: Boolean,
    val publicCheckDetail: String,
    val notes: List<String>
) {
    fun asReadableText(): String = buildString {
        appendLine(if (connectedToWifi) "Подключение Wi-Fi: активно" else "Подключение Wi-Fi: не обнаружено")
        networkName?.let { appendLine("Сеть: $it") }
        appendLine("Шлюз роутера: ${gateway ?: "не определён"}")
        appendLine("DNS: ${dnsServers.ifEmpty { listOf("не получены") }.joinToString()}")
        appendLine("Адреса телефона в локальной сети: ${localAddresses.ifEmpty { listOf("не получены") }.joinToString()}")
        appendLine("Доступность панели/служб роутера: ${routerReachable?.let { if (it) "есть ответ" else "нет ответа на проверенных портах" } ?: "не проверялась"}")
        appendLine("Интернет: ${if (internetAvailable) "доступен" else "не подтверждён"}")
        appendLine(publicCheckDetail)
        notes.forEach { appendLine("• $it") }
    }
}

internal class WifiDiagnostics(private val context: Context) {
    suspend fun inspect(): WifiDiagnosticReport = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val links = network?.let { cm.getLinkProperties(it) }
        val gateway = links?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway != null }
            ?.gateway?.hostAddress
        val dns = links?.dnsServers?.mapNotNull { it.hostAddress }?.distinct().orEmpty()
        val addresses = links?.linkAddresses?.mapNotNull { it.address.hostAddress }?.distinct().orEmpty()
        val routerReachable = if (isWifi && gateway != null) {
            listOf(80, 443, 53).any { port -> canConnect(gateway, port, 900) }
        } else null

        var internet = false
        var detail = "Проверка HTTPS-доступа не выполнена."
        try {
            val connection = (URL("https://connectivitycheck.gstatic.com/generate_204").openConnection() as HttpURLConnection)
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connect()
            val code = connection.responseCode
            internet = code == 204 || (code in 200..299)
            detail = "Проверка внешнего HTTPS-соединения: HTTP $code."
            connection.disconnect()
        } catch (e: Exception) {
            detail = "Проверка внешнего HTTPS-соединения не прошла: ${e.javaClass.simpleName}."
        }

        val notes = buildList {
            if (!isWifi) add("Телефон сейчас не использует Wi-Fi. Проверка относится к активному подключению.")
            if (isWifi && gateway == null) add("Android не сообщил адрес шлюза. Проверьте сведения о сети в настройках Wi-Fi.")
            if (isWifi && routerReachable == false) add("Это не доказывает неисправность роутера: веб-панель может быть отключена, а порты закрыты.")
            if (!internet) add("Если другие устройства тоже без интернета, вероятна проблема WAN/провайдера или DNS.")
            add("Проверка выполняется только чтением сетевых параметров и короткими соединениями; настройки роутера не меняются.")
        }

        WifiDiagnosticReport(
            connectedToWifi = isWifi,
            networkName = null,
            gateway = gateway,
            dnsServers = dns,
            localAddresses = addresses,
            routerReachable = routerReachable,
            internetAvailable = internet,
            publicCheckDetail = detail,
            notes = notes
        )
    }

    private fun canConnect(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
