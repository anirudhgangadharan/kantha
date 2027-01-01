package com.pocketflow.dictation

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Authenticated encryption for app-private data. Each write uses a fresh GCM nonce.
internal class PrivateFile(
    context: Context,
    name: String,
    private val alias: String,
    private val testKey: SecretKey? = null,
) {
    private val file = AtomicFile(File(context.noBackupFilesDir, name))

    fun read(): ByteArray? {
        val blob = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return null }
        if (blob.size < 30 || blob[0] != 1.toByte()) throw IOException("Invalid encrypted file.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, blob.copyOfRange(1, 13)))
        cipher.updateAAD(alias.toByteArray())
        return cipher.doFinal(blob, 13, blob.size - 13)
    }

    fun write(bytes: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(alias.toByteArray())
        check(cipher.iv.size == 12)
        val encrypted = cipher.doFinal(bytes)
        val output = file.startWrite()
        try {
            output.write(1)
            output.write(cipher.iv)
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    fun delete() = file.delete()

    private fun key(create: Boolean): SecretKey {
        testKey?.let { return it }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) throw IOException("Encryption key is unavailable.")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }
}
