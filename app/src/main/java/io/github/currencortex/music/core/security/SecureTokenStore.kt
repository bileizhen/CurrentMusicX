package io.github.currencortex.music.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface TokenStore {
    fun read(): String?
    fun write(token: String)
    fun clear()
}
class TokenCipher(private val key: SecretKey) {
    fun encrypt(token: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
    }
    fun decrypt(bytes: ByteArray): String {
        require(bytes.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }
}
class SecureTokenStore(context: Context, storageSuffix: String = "") : TokenStore {
    private val file = File(context.noBackupFilesDir, "session$storageSuffix.aes")
    private val cipher by lazy { synchronized(keyLock) {
        // All session files share one alias. Concurrent first-time stores must not
        // generate competing keys and leave one account encrypted with the replaced key.
        val alias = "CurrentMusic.Session"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
        TokenCipher(key)
    } }
    @Synchronized override fun read(): String? {
        val bytes = try { android.util.AtomicFile(file).readFully() }
        catch (e: java.io.FileNotFoundException) {
            // openRead also reports access errors as FileNotFoundException; do not treat an
            // existing but unreadable vault as an empty one and overwrite it on the next save.
            if (file.exists()) throw e
            return null
        }
        return cipher.decrypt(bytes)
    }
    @Synchronized override fun write(token: String) {
        val atomic = android.util.AtomicFile(file)
        val out = atomic.startWrite()
        try { out.write(cipher.encrypt(token)); atomic.finishWrite(out) }
        catch (e: Exception) { atomic.failWrite(out); throw e }
    }
    /** Preserve the original ciphertext before the user rebuilds an unreadable library. */
    @Synchronized internal fun backupCiphertext() {
        android.util.AtomicFile(file).openRead().use { input ->
            val backup = File.createTempFile("${file.name}.recovery-", ".aes", file.parentFile)
            try { backup.outputStream().use { out -> input.copyTo(out); out.fd.sync() } }
            catch (error: Exception) { backup.delete(); throw error }
        }
    }
    @Synchronized override fun clear() { android.util.AtomicFile(file).delete() }
    private companion object { val keyLock = Any() }
}
