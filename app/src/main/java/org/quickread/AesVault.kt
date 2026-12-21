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
    const val MAX_BYTES = 30L * 1024 * 1024
    private val MAGIC = "QRAES1".toByteArray()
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
            else if (!h.copyOf(MAGIC.size).contentEquals(MAGIC)) -1
            else h[MAGIC.size].toInt()
        }
    } catch (e: Exception) { -1 }

    fun encrypt(ctx: Context, src: File, secret: String, useKey: Boolean, progress: Progress): ToolResult {
        if (src.length() > MAX_BYTES) throw ToolException("This file is bigger than 30 MB. Choose a smaller file.")
        if (useKey && !isValidKey(secret)) throw ToolException("The key must be exactly 64 characters (capital letters, numbers and symbols).")
        if (!useKey && secret.isEmpty()) throw ToolException("Please type a password.")
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val key = deriveKey(secret, useKey, salt)
        progress(0.2f)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val out = PdfTools.uniqueFile(PdfTools.outDir(ctx), src.name, "aes")
        try {
            BufferedOutputStream(FileOutputStream(out)).use { o ->
                o.write(MAGIC); o.write(if (useKey) 1 else 0); o.write(salt); o.write(iv)
                val co = CipherOutputStream(o, c)
                val total = src.length().coerceAtLeast(1)
                var done = 0L
                src.inputStream().use { i ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        co.write(buf, 0, n)
                        done += n
                        progress(0.2f + 0.8f * done / total)
                    }
                }
                co.close()
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
        return ToolResult(listOf(out), "Encrypted with AES-256")
    }

    fun decrypt(ctx: Context, src: File, secret: String, progress: Progress): ToolResult {
        if (src.length() > MAX_BYTES + 1024) throw ToolException("This file is bigger than 30 MB.")
        val mode = modeOf(src)
        if (mode < 0) throw ToolException("This is not a QuickRead encrypted (.aes) file.")
        val useKey = mode == 1
        if (useKey && !isValidKey(secret)) throw ToolException("The key must be exactly 64 characters (capital letters, numbers and symbols).")
        if (!useKey && secret.isEmpty()) throw ToolException("Please type the password.")
        val name = src.name.removeSuffix(".aes").ifBlank { "decrypted" }
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) name.substringAfterLast('.') else "bin"
        val out = PdfTools.uniqueFile(PdfTools.outDir(ctx), base, ext)
        try {
            BufferedInputStream(src.inputStream()).use { i ->
                val head = ByteArray(MAGIC.size + 1)
                i.read(head)
                val salt = ByteArray(16); val iv = ByteArray(12)
                if (i.read(salt) != 16 || i.read(iv) != 12) throw ToolException("This file is damaged.")
                progress(0.1f)
                val key = deriveKey(secret, useKey, salt)
                progress(0.3f)
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                CipherInputStream(i, c).use { ci ->
                    FileOutputStream(out).use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ci.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                        }
                    }
                }
            }
        } catch (e: ToolException) {
            out.delete(); throw e
        } catch (e: java.io.IOException) {
            out.delete()
            // a wrong password / key or a changed file fails the integrity check
            throw ToolException(if (useKey) "Wrong key, or the file was changed." else "Wrong password, or the file was changed.")
        } catch (e: GeneralSecurityException) {
            out.delete()
            throw ToolException(if (useKey) "Wrong key, or the file was changed." else "Wrong password, or the file was changed.")
        } catch (e: Throwable) {
            out.delete(); throw e
        }
        return ToolResult(listOf(out), "Decrypted")
    }
}
