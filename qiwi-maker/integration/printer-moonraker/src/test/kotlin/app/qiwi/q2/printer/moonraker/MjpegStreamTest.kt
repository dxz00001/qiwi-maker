package app.qiwi.q2.printer.moonraker

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MjpegStreamTest {
    private fun jpeg(tag: Int, size: Int = 50): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(size) { ((it + tag) % 200).toByte() } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

    private fun multipart(frames: List<ByteArray>, boundary: String = "boundarydonotcross"): ByteArray {
        val o = ByteArrayOutputStream()
        for (f in frames) {
            o.write("--$boundary\r\nContent-Type: image/jpeg\r\nContent-Length: ${f.size}\r\n\r\n".toByteArray())
            o.write(f); o.write("\r\n".toByteArray())
        }
        return o.toByteArray()
    }

    @Test fun `extracts consecutive frames from multipart stream`() {
        val frames = listOf(jpeg(1), jpeg(2), jpeg(3, 500))
        val r = MjpegFrameReader(multipart(frames).inputStream())
        frames.forEach { assertContentEquals(it, r.next()) }
        assertNull(r.next())
    }

    @Test fun `oversized frame is skipped and the next one is returned`() {
        val big = jpeg(9, 10_000); val ok = jpeg(4)
        val r = MjpegFrameReader(multipart(listOf(big, ok)).inputStream(), maxFrameBytes = 1_000)
        assertContentEquals(ok, r.next())
    }

    @Test fun `truncated stream ends cleanly`() {
        val data = multipart(listOf(jpeg(1))) + byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        val r = MjpegFrameReader(data.inputStream())
        assertEquals(54, r.next()!!.size)
        assertNull(r.next())
    }

    @Test fun `camera flow reads frames over http and stops when collector stops`() = runBlocking<Unit> {
        val server = MockWebServer()
        server.enqueue(MockResponse().setHeader("Content-Type", "multipart/x-mixed-replace;boundary=boundarydonotcross")
            .setBody(Buffer().write(multipart((1..20).map { jpeg(it) }))))
        server.start()
        val got = MjpegCamera.frames(server.url("/webcam/?action=stream").toString()).take(3).toList()
        assertEquals(3, got.size)
        assertContentEquals(jpeg(2), got[1])
        server.shutdown()
    }

    @Test fun `snapshot url returns a single frame`() = runBlocking<Unit> {
        val server = MockWebServer()
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(jpeg(7))))
        server.start()
        val got = MjpegCamera.frames(server.url("/webcam/?action=snapshot").toString()).toList()
        assertEquals(1, got.size)
        server.shutdown()
    }

    @Test fun `many oversized frames in a row do not overflow the stack`() {
        val frames = List(20_000) { jpeg(it, 64) } + jpeg(1)
        val r = MjpegFrameReader(multipart(frames).inputStream(), maxFrameBytes = 32)
        assertNull(r.next(), "todos grandes demais ⇒ fim sem StackOverflowError")
    }
}
