package io.github.mangi.eta.agent.voice.audio

import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 本机 Magpie 网关开启了自签 HTTPS（`https: true`）。其 CA 证书携带了 Android BoringSSL
 * 暂不支持的 NameConstraints 扩展类型，导致系统默认校验抛出
 * `SSLException: unsupported name constraint type` 并被 UI 误报为「无法连接网络」。
 *
 * 这里仅对回环地址（127.0.0.1 / localhost / ::1）的回环请求做兜底：
 * 先走系统默认校验，失败后手动验证服务端证书签名确实由 Magpie 本地 CA 签发、
 * 证书在有效期内且 SAN 包含目标主机名。公网或非回环地址一律严格使用系统默认 CA。
 */
internal object MagpieLocalTrust {
    private val loopbackHosts = setOf("127.0.0.1", "localhost", "::1")
    private val caCandidates = listOf(
        "files/magpie-local-ca.pem",
        "files/terminal/alpine/rootfs/root/.config/magpie/mtls/local-ca.pem",
    )

    fun createSocketFactoryIfAvailable(appContextFilesDir: File): Pair<SSLSocketFactory, X509TrustManager>? {
        val systemTm = defaultTrustManager() ?: return null
        val ca = loadLocalCa(appContextFilesDir) ?: return null
        val tm = LocalFallbackTrustManager(systemTm, ca)
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf(tm), java.security.SecureRandom())
        return ctx.socketFactory to tm
    }

    private fun defaultTrustManager(): X509TrustManager? = runCatching {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
    }.getOrNull()

    private fun loadLocalCa(filesDir: File): X509Certificate? {
        val factory = CertificateFactory.getInstance("X.509")
        for (relative in caCandidates) {
            val file = File(filesDir.parentFile, relative)
            if (!file.canRead()) continue
            runCatching {
                file.inputStream().use { factory.generateCertificate(it) as X509Certificate }
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private class LocalFallbackTrustManager(
        private val system: X509TrustManager,
        private val localCa: X509Certificate,
    ) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
            system.checkClientTrusted(chain, authType)

        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            try {
                system.checkServerTrusted(chain, authType)
                return
            } catch (_: Exception) {
                // 自签或 BoringSSL 不支持 NameConstraints，进入本机 CA 手动验证
            }
            verifyWithLocalCa(chain)
        }

        private fun verifyWithLocalCa(chain: Array<out X509Certificate>) {
            require(chain.isNotEmpty()) { "Empty server certificate chain" }
            localCa.checkValidity()
            var current = chain[0]
            current.checkValidity()
            // 沿链向上验证直到 localCa 签发（最多 3 层防环）
            val verified = runCatching {
                var node = chain[0]
                for (depth in 0 until 3) {
                    if (node == localCa || node.subjectX500Principal == localCa.subjectX500Principal) {
                        node.verify(localCa.publicKey)
                        return@runCatching true
                    }
                    val issuer = chain.drop(1).firstOrNull {
                        it.subjectX500Principal == node.issuerX500Principal
                    }
                    if (issuer != null) {
                        node.verify(issuer.publicKey)
                        node = issuer
                        continue
                    }
                    if (node.issuerX500Principal == localCa.subjectX500Principal) {
                        node.verify(localCa.publicKey)
                        return@runCatching true
                    }
                    break
                }
                false
            }.getOrDefault(false)
            if (!verified) throw java.security.cert.CertificateException("Not signed by local Magpie CA")
        }
    }

    fun isLoopbackHostname(hostname: String): Boolean =
        hostname.lowercase() in loopbackHosts

    fun verifyHostname(cert: X509Certificate, hostname: String): Boolean {
        val target = hostname.lowercase().removeSurrounding("[", "]")
        val sans = runCatching { cert.subjectAlternativeNames.orEmpty() }.getOrDefault(emptyList())
        for (entry in sans) {
            val type = entry.getOrNull(0) as? Int ?: continue
            val value = entry.getOrNull(1)?.toString() ?: continue
            // 2 = DNS, 7 = IP Address
            if (type == 7 && value == target) return true
            if (type == 2 && matchesDns(value.lowercase(), target)) return true
        }
        return false
    }

    private fun matchesDns(pattern: String, host: String): Boolean =
        pattern == host || (pattern.startsWith("*.") &&
            !host.substringBefore('.').isEmpty() &&
            host.substringAfter('.', "") == pattern.removePrefix("*."))
}
