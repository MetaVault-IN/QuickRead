package org.quickread

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM file encryption, fully offline.
 * File layout: "QRAES1" | mode(1) | salt(16) | iv(12) | ciphertext+tag
 * mode 0 = password (PBKDF2-SHA256), mode 1 = random 64-character key (hashed with SHA-256 into a 256-bit key).
 */
object AesVault {
    const val MAX_BYTES = 100L * 1024 * 1024
    private val MAGIC = "QRAES1".toByteArray()   // old files (one block)
    private val MAGIC2 = "QRAES2".toByteArray()  // new files (1 MB blocks, safe for big files)
    private const val CHUNK = 1024 * 1024
    private const val ITER = 120_000
    private val rnd = SecureRandom()

    // 42 easy-to-read characters: capital letters, digits and symbols (no O, I, 0, 1)
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789!@#$%&*+=?"

    /** 64 random characters (capitals, numbers and symbols), about 345 bits of randomness. */
    fun randomKey(): String {
        val sb = StringBuilder()
        repeat(64) { sb.append(ALPHABET[rnd.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }

    /** 4 rows x 4 groups of 4 characters. */
    fun rows(key: String): List<String> = key.chunked(16).map { it.chunked(4).joinToString(" ") }

    fun cleanKey(s: String): String = s.filter { !it.isWhitespace() }.uppercase()

    fun isValidKey(s: String): Boolean = cleanKey(s).let { it.length == 64 && it.all { c -> ALPHABET.indexOf(c) >= 0 } }

    private fun deriveKey(secret: String, useKey: Boolean, salt: ByteArray): SecretKeySpec {
        if (useKey) {
            val h = java.security.MessageDigest.getInstance("SHA-256").digest(cleanKey(secret).toByteArray(Charsets.UTF_8))
            return SecretKeySpec(h, "AES")
        }
        val spec = PBEKeySpec(secret.toCharArray(), salt, ITER, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(raw, "AES")
    }

    /** Returns 0 = password, 1 = key, or -1 when this is not a QuickRead .aes file. */
    fun modeOf(f: File): Int = try {
        f.inputStream().use { i ->
            val h = ByteArray(MAGIC.size + 1)
            if (i.read(h) != h.size) -1
            else if (!h.copyOf(MAGIC.size).contentEquals(MAGIC) && !h.copyOf(MAGIC.size).contentEquals(MAGIC2)) -1
            else h[MAGIC.size].toInt()
        }
    } catch (e: Exception) { -1 }

    private fun chunkIv(base: ByteArray, n: Long): ByteArray {
        val iv = base.copyOf()
        for (k in 0 until 8) iv[11 - k] = (iv[11 - k].toInt() xor ((n shr (8 * k)) and 0xFF).toInt()).toByte()
        return iv
    }

    private fun chunkAad(n: Long, last: Boolean): ByteArray {
        val a = ByteArray(9)
        for (k in 0 until 8) a[k] = ((n shr (8 * (7 - k))) and 0xFF).toByte()
        a[8] = if (last) 1 else 0
        return a
    }

    private fun readFully(i: java.io.InputStream, b: ByteArray, len: Int): Int {
        var t = 0
        while (t < len) {
            val n = i.read(b, t, len - t)
            if (n < 0) break
            t += n
        }
        return t
    }

    fun encrypt(ctx: Context, src: File, secret: String, useKey: Boolean, progress: Progress): ToolResult {
        if (src.length() > MAX_BYTES) throw ToolException("This file is bigger than 100 MB. Choose a smaller file.")
        if (useKey && !isValidKey(secret)) throw ToolException("The key must be exactly 64 characters (capital letters, numbers and symbols).")
        if (!useKey && secret.isEmpty()) throw ToolException("Please type a password.")
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val key = deriveKey(secret, useKey, salt)
        progress(0.1f)
        val out = PdfTools.uniqueFile(PdfTools.outDir(ctx), src.name, "aes")
        try {
            BufferedOutputStream(FileOutputStream(out), 256 * 1024).use { o ->
                o.write(MAGIC2); o.write(if (useKey) 1 else 0); o.write(salt); o.write(iv)
                val total = src.length().coerceAtLeast(1)
                var done = 0L
                var n = 0L
                src.inputStream().use { i ->
                    val buf = ByteArray(CHUNK)
                    var got = readFully(i, buf, CHUNK)
                    while (true) {
                        // read ahead one byte-block to know if this is the last block
                        val next = ByteArray(CHUNK)
                        val nextGot = if (got == CHUNK) readFully(i, next, CHUNK) else 0
                        val last = nextGot == 0
                        val c = Cipher.getInstance("AES/GCM/NoPadding")
                        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, chunkIv(iv, n)))
                        c.updateAAD(chunkAad(n, last))
                        val enc = c.doFinal(buf, 0, got)
                        o.write(byteArrayOf((enc.size ushr 24).toByte(), (enc.size ushr 16).toByte(), (enc.size ushr 8).toByte(), enc.size.toByte()))
                        o.write(enc)
                        done += got
                        n++
                        progress(0.1f + 0.9f * done / total)
                        if (last) break
                        System.arraycopy(next, 0, buf, 0, nextGot)
                        got = nextGot
                    }
                }
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
        return ToolResult(listOf(out), "Encrypted with AES-256")
    }

    fun decrypt(ctx: Context, src: File, secret: String, progress: Progress): ToolResult {
        if (src.length() > MAX_BYTES + 1024 * 1024) throw ToolException("This file is bigger than 100 MB.")
        val mode = modeOf(src)
        if (mode < 0) throw ToolException("This is not a QuickRead encrypted (.aes) file.")
        val useKey = mode == 1
        if (useKey && !isValidKey(secret)) throw ToolException("The key must be exactly 64 characters (capital letters, numbers and symbols).")
        if (!useKey && secret.isEmpty()) throw ToolException("Please type the password.")
        val isV2 = src.inputStream().use { i ->
            val h = ByteArray(MAGIC.size)
            i.read(h)
            h.contentEquals(MAGIC2)
        }
        val name = src.name.removeSuffix(".aes").ifBlank { "decrypted" }
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) name.substringAfterLast('.') else "bin"
        val out = PdfTools.uniqueFile(PdfTools.outDir(ctx), base, ext)
        val wrong = if (useKey) "Wrong key, or the file was changed." else "Wrong password, or the file was changed."
        try {
            BufferedInputStream(src.inputStream(), 256 * 1024).use { i ->
                val head = ByteArray(MAGIC.size + 1)
                i.read(head)
                val salt = ByteArray(16); val iv = ByteArray(12)
                if (i.read(salt) != 16 || i.read(iv) != 12) throw ToolException("This file is damaged.")
                progress(0.1f)
                val key = deriveKey(secret, useKey, salt)
                progress(0.3f)
                if (isV2) {
                    val total = src.length().coerceAtLeast(1)
                    var done = 0L
                    var n = 0L
                    FileOutputStream(out).use { o ->
                        val lenB = ByteArray(4)
                        while (true) {
                            if (readFully(i, lenB, 4) != 4) throw ToolException("This file is damaged or cut short.")
                            val len = ((lenB[0].toInt() and 0xFF) shl 24) or ((lenB[1].toInt() and 0xFF) shl 16) or
                                ((lenB[2].toInt() and 0xFF) shl 8) or (lenB[3].toInt() and 0xFF)
                            if (len < 16 || len > CHUNK + 16) throw ToolException("This file is damaged.")
                            val enc = ByteArray(len)
                            if (readFully(i, enc, len) != len) throw ToolException("This file is damaged or cut short.")
                            val last = i.available() <= 0 && run { i.mark(1); val b = i.read(); if (b >= 0) { i.reset(); false } else true }
                            val c = Cipher.getInstance("AES/GCM/NoPadding")
                            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, chunkIv(iv, n)))
                            c.updateAAD(chunkAad(n, last))
                            o.write(c.doFinal(enc))
                            done += len + 4
                            n++
                            progress(0.3f + 0.7f * done / total)
                            if (last) break
                        }
                    }
                } else {
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    CipherInputStream(i, c).use { ci ->
                        FileOutputStream(out).use { o ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = ci.read(buf)
                                if (r < 0) break
                                o.write(buf, 0, r)
                            }
                        }
                    }
                }
            }
        } catch (e: ToolException) {
            out.delete(); throw e
        } catch (e: java.io.IOException) {
            out.delete()
            throw ToolException(wrong)
        } catch (e: GeneralSecurityException) {
            out.delete()
            throw ToolException(wrong)
        } catch (e: OutOfMemoryError) {
            out.delete()
            throw ToolException("Not enough memory for this file.")
        } catch (e: Throwable) {
            out.delete(); throw e
        }
        return ToolResult(listOf(out), "Decrypted")
    }
}
