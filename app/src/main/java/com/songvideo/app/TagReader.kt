package com.songvideo.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/**
 * Reads things embedded in the song by reading the file itself (no size limit):
 * lyrics (MP3 ID3 USLT, M4A (c)lyr atom) and the cover picture (MP3 ID3 APIC, M4A covr atom).
 */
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

    // ---------------------------------------------------------------- cover picture

    /**
     * The embedded cover picture exactly as stored in the file (original JPEG/PNG bytes, nothing re-compressed),
     * or null when there is none. Works for huge covers (Android's own reader fails on some of them).
     */
    fun cover(ctx: Context, uri: Uri): ByteArray? {
        return try {
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return null
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { s ->
                val ch = s.channel
                val head = readAt(ch, 0, 10)
                if (head != null && head[0] == 0x49.toByte() && head[1] == 0x44.toByte() && head[2] == 0x33.toByte()) {
                    id3Cover(ch, head)
                } else {
                    findCovr(ch, 0L, ch.size(), 0)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private class Pic(val type: Int, val bytes: ByteArray?, val off: Long, val len: Int)

    private fun loadPic(ch: FileChannel, p: Pic): ByteArray? = p.bytes ?: readAt(ch, p.off, p.len)

    /** Undo ID3 "unsynchronisation": every FF 00 becomes FF. */
    private fun deUnsync(b: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            val v = b[i]
            out.write(v.toInt())
            if (v == 0xFF.toByte() && i + 1 < b.size && b[i + 1].toInt() == 0) i++
            i++
        }
        return out.toByteArray()
    }

    /** Looks at the start of an APIC frame. Returns [pictureType, offsetWhereImageBytesStart] or null. */
    private fun apicHead(b: ByteArray, n: Int): IntArray? {
        if (n < 4) return null
        val enc = b[0].toInt() and 255
        var i = 1
        while (i < n && b[i].toInt() != 0) i++
        if (i >= n) return null
        val mime = String(b, 1, i - 1, Charsets.ISO_8859_1)
        if (mime == "-->") return null // link to a picture elsewhere, not an embedded one
        i++ // mime terminator
        if (i >= n) return null
        val type = b[i].toInt() and 255
        i++
        if (enc == 1 || enc == 2) {
            while (i + 1 < n && !(b[i].toInt() == 0 && b[i + 1].toInt() == 0)) i += 2
            i += 2
        } else {
            while (i < n && b[i].toInt() != 0) i++
            i += 1
        }
        return if (i < n) intArrayOf(type, i) else null
    }

    private fun id3Cover(ch: FileChannel, head: ByteArray): ByteArray? {
        val ver = head[3].toInt()
        val flags = head[5].toInt()
        val tagEnd = 10L + synch(head, 6)
        if (ver < 3 || tagEnd <= 10L) return null
        var pos = 10L
        if ((flags and 0x40) != 0) {
            val e = readAt(ch, pos, 4) ?: return null
            pos += if (ver == 4) synch(e, 0).toLong() else be32(e, 0).toLong() + 4
        }
        var first: Pic? = null
        while (pos + 10 <= tagEnd) {
            val h = readAt(ch, pos, 10) ?: break
            if (h[0].toInt() == 0) break
            val id = String(h, 0, 4, Charsets.ISO_8859_1)
            val fs = if (ver == 4) synch(h, 4) else be32(h, 4)
            val start = pos + 10
            if (fs <= 0 || start + fs > tagEnd) break
            if (id == "APIC") {
                val fl = h[9].toInt() and 255
                val unsync = (flags and 0x80) != 0 || (ver == 4 && (fl and 0x02) != 0)
                val skip = if (ver == 4) (fl and 0x0C) != 0 else (fl and 0xC0) != 0 // compressed or encrypted
                val lenInd = if (ver == 4 && (fl and 0x01) != 0) 4 else 0
                if (!skip && fs > lenInd) {
                    var pic: Pic? = null
                    if (unsync) {
                        val raw = readAt(ch, start + lenInd, fs - lenInd)
                        if (raw != null) {
                            val b = deUnsync(raw)
                            val hd = apicHead(b, minOf(b.size, 600))
                            if (hd != null) pic = Pic(hd[0], b.copyOfRange(hd[1], b.size), 0L, 0)
                        }
                    } else {
                        val n = minOf(fs - lenInd, 600)
                        val pre = readAt(ch, start + lenInd, n)
                        val hd = if (pre != null) apicHead(pre, n) else null
                        if (hd != null) pic = Pic(hd[0], null, start + lenInd + hd[1], fs - lenInd - hd[1])
                    }
                    if (pic != null) {
                        if (pic.type == 3) return loadPic(ch, pic) // "front cover" = the main one
                        if (first == null) first = pic
                    }
                }
            }
            pos = start + fs
        }
        return first?.let { loadPic(ch, it) }
    }

    private fun findCovr(ch: FileChannel, start: Long, end: Long, depth: Int): ByteArray? {
        if (depth > 6) return null
        var pos = start
        while (pos + 8 <= end) {
            val h = readAt(ch, pos, 8) ?: return null
            var size = be32(h, 0).toLong() and 0xFFFFFFFFL
            val type = String(h, 4, 4, Charsets.ISO_8859_1)
            var hdr = 8
            if (size == 1L) {
                val e = readAt(ch, pos + 8, 8) ?: return null
                size = ((be32(e, 0).toLong() and 0xFFFFFFFFL) shl 32) or (be32(e, 4).toLong() and 0xFFFFFFFFL)
                hdr = 16
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < hdr) return null
            if (pos + size > end) size = end - pos
            val ps = pos + hdr
            val pe = pos + size
            when (type) {
                "moov", "udta", "ilst" -> {
                    val r = findCovr(ch, ps, pe, depth + 1)
                    if (r != null) return r
                }
                "meta" -> {
                    val r = findCovr(ch, ps + 4, pe, depth + 1)
                    if (r != null) return r
                }
                "covr" -> {
                    // covr > data: 4 size, 4 'data', 4 flags, 4 locale, then the image bytes
                    val d = readAt(ch, ps, 16) ?: return null
                    val dsz = (be32(d, 0).toLong() and 0xFFFFFFFFL).coerceAtMost(pe - ps)
                    if (dsz <= 16) return null
                    return readAt(ch, ps + 16, (dsz - 16).toInt())
                }
            }
            pos = pe
        }
        return null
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
