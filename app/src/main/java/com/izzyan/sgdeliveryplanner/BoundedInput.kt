package com.izzyan.sgdeliveryplanner

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Bound bytes while streaming, including responses without a trustworthy Content-Length. */
internal fun InputStream.readBoundedUtf8(maxBytes: Int, description: String): String {
    require(maxBytes >= 0)
    val output = ByteArrayOutputStream(minOf(maxBytes, 8192))
    val buffer = ByteArray(8192)
    while (true) {
        // At most one extra byte is needed to distinguish a full response from overflow.
        val count = minOf(buffer.size.toLong(), maxBytes.toLong() - output.size() + 1L).toInt()
        val n = read(buffer, 0, count)
        if (n < 0) break
        if (n == 0) {
            val next = read()
            if (next < 0) break
            if (output.size() == maxBytes) throw IOException("$description exceeds $maxBytes bytes")
            output.write(next)
        } else {
            if (n > maxBytes - output.size()) throw IOException("$description exceeds $maxBytes bytes")
            output.write(buffer, 0, n)
        }
    }
    return output.toString(Charsets.UTF_8.name())
}
