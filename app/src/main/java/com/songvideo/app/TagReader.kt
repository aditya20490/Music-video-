package com.songvideo.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/** Reads lyrics embedded in the song: MP3 (ID3 USLT) and M4A (the (c)lyr atom). */
object TagReader {

    fun lyrics(ctx: Context, uri: Uri): String {
        return try {
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return ""
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { s ->
                val ch = s.channel
                val head = readAt(ch, 0, 10)
                if (head != null && head[0] == 0x49.toByte() && head[1] == 0x44.toByte() && head[2] == 0x33.toByte()) {
                    id3(ch, head)
                } else {
                    findLyr(ch, 0L, ch.size(), 0)
                }
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun readAt(ch: FileChannel, pos: Long, len: Int): ByteArray? {
        if (len < 0 || len > 64_000_000) return null
        val bb = ByteBuffer.allocate(len)
        var p = pos
        while (bb.hasRemaining()) {
            val r = ch.read(bb, p)
            if (r < 0) return null
            p += r
        }
        return bb.array()
    }

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 255) shl 24) or ((b[o + 1].toInt() and 255) shl 16) or
            ((b[o + 2].toInt() and 255) shl 8) or (b[o + 3].toInt() and 255)

    private fun synch(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or (b[o + 3].toInt() and 0x7F)

    private fun clean(s: String): String =
        s.replace("\u0000", "").replace("\r\n", "\n").replace("\r", "\n").removePrefix("\uFEFF").trim()

    // ---------------------------------------------------------------- MP3

    private fun id3(ch: FileChannel, head: ByteArray): String {
        val ver = head[3].toInt()
        val flags = head[5].toInt()
        val size = synch(head, 6)
        if (ver < 3 || size <= 0) return ""
        val data = readAt(ch, 10, size) ?: return ""
        var pos = 0
        if (flags and 0x40 != 0 && data.size >= 4) {
            pos = if (ver == 4) synch(data, 0) else be32(data, 0) + 4
        }
        if (pos < 0) pos = 0
        while (pos + 10 <= data.size) {
            if (data[pos].toInt() == 0) break
            val id = String(data, pos, 4, Charsets.ISO_8859_1)
            val fs = if (ver == 4) synch(data, pos + 4) else be32(data, pos + 4)
            val start = pos + 10
            if (fs <= 0 || start + fs > data.size) break
            if (id == "USLT") {
                val t = usltText(data, start, fs)
                if (t.isNotBlank()) return t
            }
            pos = start + fs
        }
        return ""
    }

    private fun usltText(data: ByteArray, start: Int, fs: Int): String {
        if (fs < 5) return ""
        val enc = data[start].toInt() and 255
        val end = start + fs
        var p = start + 4 // skip encoding byte + 3 language bytes
        val cs: Charset
        val wide: Boolean
        when (enc) {
            0 -> { cs = Charsets.ISO_8859_1; wide = false }
            1 -> { cs = Charsets.UTF_16; wide = true }
            2 -> { cs = Charsets.UTF_16BE; wide = true }
            else -> { cs = Charsets.UTF_8; wide = false }
        }
        if (!wide) {
            while (p < end && data[p].toInt() != 0) p++
            p += 1
        } else {
            while (p + 1 < end && !(data[p].toInt() == 0 && data[p + 1].toInt() == 0)) p += 2
            p += 2
        }
        if (p >= end) return ""
        return clean(String(data, p, end - p, cs))
    }

    // ---------------------------------------------------------------- M4A

    private fun findLyr(ch: FileChannel, start: Long, end: Long, depth: Int): String {
        if (depth > 6) return ""
        var pos = start
        while (pos + 8 <= end) {
            val h = readAt(ch, pos, 8) ?: return ""
            var size = be32(h, 0).toLong() and 0xFFFFFFFFL
            val type = String(h, 4, 4, Charsets.ISO_8859_1)
            var hdr = 8
            if (size == 1L) {
                val e = readAt(ch, pos + 8, 8) ?: return ""
                size = ((be32(e, 0).toLong() and 0xFFFFFFFFL) shl 32) or (be32(e, 4).toLong() and 0xFFFFFFFFL)
                hdr = 16
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < hdr) return ""
            if (pos + size > end) size = end - pos
            val ps = pos + hdr
            val pe = pos + size
            when (type) {
                "moov", "udta", "ilst" -> {
                    val r = findLyr(ch, ps, pe, depth + 1)
                    if (r.isNotEmpty()) return r
                }
                "meta" -> {
                    val r = findLyr(ch, ps + 4, pe, depth + 1)
                    if (r.isNotEmpty()) return r
                }
                "\u00A9lyr" -> {
                    val inner = readAt(ch, ps, (pe - ps).toInt()) ?: return ""
                    if (inner.size < 16) return ""
                    val dsz = be32(inner, 0).coerceIn(16, inner.size)
                    return clean(String(inner, 16, dsz - 16, Charsets.UTF_8))
                }
            }
            pos = pe
        }
        return ""
    }
}
