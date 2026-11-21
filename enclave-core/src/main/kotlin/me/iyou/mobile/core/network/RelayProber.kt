package me.iyou.mobile.core.network

import me.iyou.mobile.core.domain.state.RelayStatus
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

interface RelayProber {
    suspend fun probe(relayUrl: String): RelayStatus
    suspend fun probeAll(relayUrls: List<String>): List<Pair<String, RelayStatus>> {
        return relayUrls.map { it to probe(it) }
    }
}

class DefaultRelayProber : RelayProber {
    override suspend fun probe(relayUrl: String): RelayStatus {
        val httpUrlStr = when {
            relayUrl.startsWith("wss://") -> "https://" + relayUrl.removePrefix("wss://")
            relayUrl.startsWith("ws://") -> "http://" + relayUrl.removePrefix("ws://")
            else -> relayUrl
        }

        val startTime = System.currentTimeMillis()
        return try {
            val url = URL(httpUrlStr)
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 4000
                readTimeout = 4000
            }
            val code = connection.responseCode
            val elapsed = (System.currentTimeMillis() - startTime).toDouble()

            if (code in 200..399 || code == 426) {
                if (elapsed < 300.0) {
                    RelayStatus.Connected(elapsed)
                } else {
                    RelayStatus.Degraded(elapsed)
                }
            } else {
                RelayStatus.Degraded(elapsed)
            }
        } catch (e: Exception) {
            RelayStatus.Offline(e.message ?: "Connection failed")
        }
    }
}

class DeterministicMockRelayProber(
    var mockStatus: RelayStatus = RelayStatus.Connected(42.0)
) : RelayProber {
    override suspend fun probe(relayUrl: String): RelayStatus {
        return mockStatus
    }
}
