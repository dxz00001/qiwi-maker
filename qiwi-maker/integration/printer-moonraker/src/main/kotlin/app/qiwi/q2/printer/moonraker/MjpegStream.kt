package app.qiwi.q2.printer.moonraker

import app.qiwi.q2.model.AppText

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Leitor de vídeo MJPEG (`multipart/x-mixed-replace`), formato do mjpg-streamer/ustreamer usado
 * com Klipper. Extrai cada JPEG pelos marcadores SOI (FFD8) / EOI (FFD9), o que funciona com ou
 * sem cabeçalhos de parte e com boundary mal formado. Memória limitada por [maxFrameBytes].
 */
class MjpegFrameReader(input: InputStream, private val maxFrameBytes: Int = 4 * 1024 * 1024) {
    private val inp = if (input is BufferedInputStream) input else BufferedInputStream(input, 64 * 1024)

    /** Próximo quadro JPEG completo, ou null no fim do fluxo. Quadros grandes demais são descartados. */
    fun next(): ByteArray? {
        while (true) {
            // Procura SOI (FFD8).
            var prev = -1
            while (true) {
                val b = inp.read()
                if (b < 0) return null
                if (prev == 0xFF && b == 0xD8) break
                prev = b
            }
            val out = ByteArrayOutputStream(64 * 1024)
            out.write(0xFF); out.write(0xD8)
            prev = 0xD8
            var tooBig = false
            while (true) {
                val b = inp.read()
                if (b < 0) return null
                if (!tooBig) { if (out.size() >= maxFrameBytes) tooBig = true else out.write(b) }
                if (prev == 0xFF && b == 0xD9) break
                prev = b
            }
            if (!tooBig) return out.toByteArray()
            // quadro grande demais: descarta e tenta o próximo (laço, sem recursão)
        }
    }
}

/** Fluxo de quadros da câmera. Encerra ao cancelar a coleta; erros de rede propagam como IOException. */
object MjpegCamera {
    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun frames(url: String, client: OkHttpClient = defaultClient(), maxFrameBytes: Int = 4 * 1024 * 1024): Flow<ByteArray> = flow {
        val call = client.newCall(Request.Builder().url(url).get().build())
        val resp = call.execute()
        resp.use { r ->
            if (!r.isSuccessful) throw IOException(AppText.get("Câmera respondeu {0}", r.code))
            val type = r.header("Content-Type").orEmpty().lowercase()
            val body = r.body ?: throw IOException(AppText.get("Câmera sem conteúdo"))
            val reader = MjpegFrameReader(body.byteStream(), maxFrameBytes)
            if (type.startsWith("image/")) {
                // Snapshot simples: um quadro só.
                reader.next()?.let { emit(it) }
                return@use
            }
            while (currentCoroutineContext().isActive) {
                val frame = reader.next() ?: break
                emit(frame)
            }
        }
    }.flowOn(Dispatchers.IO)
}
