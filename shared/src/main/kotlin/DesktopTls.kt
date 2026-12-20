package io.github.currencortex.music.data.lx

import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

// The JRE bundled on macOS does not automatically include system trust anchors.
private val platformTrust by lazy {
    runCatching {
        val factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val roots=KeyStore.getInstance(KeyStore.getDefaultType()).apply{load(null,null)}
        val defaults=factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        defaults.acceptedIssuers.forEachIndexed{i,cert->roots.setCertificateEntry("jdk-$i",cert)}
        val native=KeyStore.getInstance(if(System.getProperty("os.name").startsWith("Mac"))"KeychainStore" else "Windows-ROOT")
        native.load(null,null)
        native.aliases().asSequence().filter{native.isCertificateEntry(it)}.forEachIndexed{i,alias->
            val cert=native.getCertificate(alias) as? java.security.cert.X509Certificate
            if(cert!=null&&cert.basicConstraints>=0)roots.setCertificateEntry("platform-$i",cert)
        }
        factory.init(roots)
        factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }.getOrNull()
}
internal fun OkHttpClient.Builder.desktopTrust()=apply{
    platformTrust?.let{trust->
        val context=SSLContext.getInstance("TLS")
        context.init(null,arrayOf(trust),null)
        sslSocketFactory(context.socketFactory,trust)
    }
}
