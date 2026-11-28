package app.qiwi.q2.domain.io

import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BoundedStreamsTest {
    @Test fun preservesBytesBeyondTheLimit() {
        val input = ByteArrayInputStream("abcde".toByteArray())
        assertContentEquals("abc".toByteArray(), input.readNBytesCompat(3))
        assertEquals('d'.code, input.read())
    }

    @Test fun handlesShortReadsAndEarlyEof() {
        val input = object : FilterInputStream(ByteArrayInputStream("abcde".toByteArray())) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 2))
        }
        assertContentEquals("abcde".toByteArray(), input.readNBytesCompat(20))
    }

    @Test fun zeroLengthBulkReadsCannotStallTheReader() {
        val input = object : FilterInputStream(ByteArrayInputStream("abcde".toByteArray())) {
            override fun read(b: ByteArray, off: Int, len: Int) = 0
        }
        assertContentEquals("abc".toByteArray(), input.readNBytesCompat(3))
        assertEquals('d'.code, input.read())
    }

    @Test fun zeroLimitDoesNotConsumeInputAndNegativeLimitIsRejected() {
        val input = ByteArrayInputStream("abc".toByteArray())
        assertContentEquals(byteArrayOf(), input.readNBytesCompat(0))
        assertEquals('a'.code, input.read())
        assertFailsWith<IllegalArgumentException> { input.readNBytesCompat(-1) }
    }
}
