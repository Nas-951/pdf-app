package com.example.pdfapp.audit

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Hard decoded-byte ceiling for a single PDF content stream.
 * It probes at most one byte beyond the limit so exact-limit EOF is distinguishable
 * from an oversized stream. It never turns an over-limit stream into a clean EOF.
 */
class PdfAuditBoundedInputStream(
    input: InputStream,
    private val maxBytes: Long
) : FilterInputStream(input) {

    class LimitExceededException(val byteLimit: Long) : IOException("PDF_AUDIT_STREAM_BYTE_LIMIT")

    init {
        require(maxBytes >= 0L) { "maxBytes must be non-negative" }
    }

    var bytesDelivered: Long = 0L
        private set
    var reachedUnderlyingEof: Boolean = false
        private set
    var limitExceeded: Boolean = false
        private set

    override fun read(): Int {
        if (reachedUnderlyingEof) return -1
        if (bytesDelivered < maxBytes) {
            val value = `in`.read()
            if (value < 0) reachedUnderlyingEof = true else bytesDelivered++
            return value
        }
        val probe = `in`.read()
        if (probe < 0) {
            reachedUnderlyingEof = true
            return -1
        }
        limitExceeded = true
        throw LimitExceededException(maxBytes)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || length > buffer.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        if (reachedUnderlyingEof) return -1

        val remaining = maxBytes - bytesDelivered
        if (remaining <= 0L) return readAtLimit()

        val allowed = minOf(length.toLong(), remaining).toInt()
        val count = `in`.read(buffer, offset, allowed)
        if (count < 0) {
            reachedUnderlyingEof = true
            return -1
        }
        if (count == 0) return 0
        bytesDelivered += count.toLong()
        return count
    }

    private fun readAtLimit(): Int {
        val probe = `in`.read()
        if (probe < 0) {
            reachedUnderlyingEof = true
            return -1
        }
        limitExceeded = true
        throw LimitExceededException(maxBytes)
    }
}
