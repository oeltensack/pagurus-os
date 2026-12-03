package de.pagurus.gast

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * HTTP-Abruf. Alte Tablets (Android < 7.1) kennen die Let's-Encrypt-Wurzel ISRG Root X1 nicht –
 * deshalb liegen ISRG X1/X2 in res/raw und werden zusaetzlich zu den System-Zertifikaten akzeptiert.
 */
object Net {
    private var factory: SSLSocketFactory? = null

    fun init(ctx: Context) {
        if (factory != null) return
        factory = try {
            val sys = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().first()
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            val cf = CertificateFactory.getInstance("X.509")
            ctx.resources.openRawResource(R.raw.isrg_roots).use { s ->
                cf.generateCertificates(s).forEachIndexed { i, c -> ks.setCertificateEntry("isrg$i", c) }
            }
            val extra = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(ks) }.trustManagers.filterIsInstance<X509TrustManager>().first()
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = sys.checkClientTrusted(c, a)
                override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {
                    try { sys.checkServerTrusted(c, a) } catch (e: Exception) { extra.checkServerTrusted(c, a) }
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = sys.acceptedIssuers + extra.acceptedIssuers
            }
            SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }.socketFactory
        } catch (e: Exception) { null }
    }

    fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        if (c is HttpsURLConnection) factory?.let { c.sslSocketFactory = it }
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "PagurusGast/" + BuildConfig.VERSION_NAME)
        c.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally { c.disconnect() }
    }
}
