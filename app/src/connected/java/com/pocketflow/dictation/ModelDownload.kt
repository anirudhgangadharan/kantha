package com.pocketflow.dictation

import java.io.FilterInputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal val downloadModelFile: ((ModelFile) -> java.io.InputStream)? = ::openStockDownload

private fun openStockDownload(file: ModelFile): java.io.InputStream {
    var url = URL("https://huggingface.co/TelegramMessenger/TinyASR/resolve/${StockPack.revision}/models/${file.archiveName}")
    repeat(6) {
        if (url.protocol != "https" || url.userInfo != null) throw IOException("Invalid download redirect.")
        val connection = url.openConnection() as HttpsURLConnection
        var handedOff = false
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 10_000
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            val status = connection.responseCode
            if (status in listOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("Missing download redirect.")
                url = URL(url, location)
            } else {
                if (status != 200) throw IOException("Download failed (HTTP $status).")
                val length = connection.contentLengthLong
                if (length >= 0 && length != file.archiveBytes) throw IOException("Unexpected download size.")
                val stream = object : FilterInputStream(connection.inputStream) {
                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            connection.disconnect()
                        }
                    }
                }
                handedOff = true
                return stream
            }
        } finally {
            if (!handedOff) connection.disconnect()
        }
    }
    throw IOException("Too many download redirects.")
}
