package io.lakio.dorsal.protocol.e2ee

import org.bouncycastle.crypto.macs.Poly1305
import org.bouncycastle.crypto.params.KeyParameter

// The Salsa20 core and the NaCl secretbox built on it, ported from tweetnacl's core(),
// crypto_stream_xsalsa20 and crypto_secretbox — the reference Orca seals with. BouncyCastle has no
// HSalsa20 and its XSalsa20 engine takes no nonce through its public API, so both live here. The
// state is [sigma0 | key 0..3 | sigma1 | input 0..3 | sigma2 | key 4..7 | sigma3]; the secretbox
// takes the Poly1305 key from the first 32 stream bytes and encrypts the message from stream byte
// 32. Pinned by the tweetnacl vectors in the tests.

private val SALSA20_SIGMA = "expand 32-byte k".toByteArray(Charsets.UTF_8)
private const val SALSA20_ROUNDS = 20
private const val SECRETBOX_MAC_LENGTH = 16

private fun salsa20Rounds(words: IntArray) {
    val round = IntArray(16)
    val t = IntArray(4)
    repeat(SALSA20_ROUNDS) {
        for (j in 0..3) {
            for (m in 0..3) t[m] = words[(5 * j + 4 * m) % 16]
            t[1] = t[1] xor Integer.rotateLeft(t[0] + t[3], 7)
            t[2] = t[2] xor Integer.rotateLeft(t[1] + t[0], 9)
            t[3] = t[3] xor Integer.rotateLeft(t[2] + t[1], 13)
            t[0] = t[0] xor Integer.rotateLeft(t[3] + t[2], 18)
            for (m in 0..3) round[4 * j + (j + m) % 4] = t[m]
        }
        round.copyInto(words)
    }
}

private fun loadState(input: ByteArray, key: ByteArray): IntArray {
    val words = IntArray(16)
    words[0] = load32(SALSA20_SIGMA, 0)
    for (i in 0..3) words[1 + i] = load32(key, 4 * i)
    words[5] = load32(SALSA20_SIGMA, 4)
    for (i in 0..3) words[6 + i] = load32(input, 4 * i)
    words[10] = load32(SALSA20_SIGMA, 8)
    for (i in 0..3) words[11 + i] = load32(key, 16 + 4 * i)
    words[15] = load32(SALSA20_SIGMA, 12)
    return words
}

// The HSalsa20 hash mode: the loaded state transformed and added back to itself, the constant and
// input words subtracted out, and words 0, 5, 10, 15, 6, 7, 8, 9 as the 32-byte output. The core
// reads the first 16 input bytes only (tweetnacl's core): box.before passes a 32-byte zero input,
// the XSalsa20 subkey the nonce's first 16 bytes.
internal fun hsalsa20(input: ByteArray, key: ByteArray): ByteArray {
    require(input.size >= 16) { "input: expected at least 16 bytes, got ${input.size}" }
    require(key.size == 32) { "key: expected 32 bytes, got ${key.size}" }
    val words = loadState(input, key)
    val original = words.copyOf()
    salsa20Rounds(words)
    for (i in 0..15) words[i] += original[i]
    for (i in 0..3) {
        words[5 * i] -= load32(SALSA20_SIGMA, 4 * i)
        words[6 + i] -= load32(input, 4 * i)
    }
    val out = ByteArray(32)
    for (i in 0..3) {
        store32(out, 4 * i, words[5 * i])
        store32(out, 16 + 4 * i, words[6 + i])
    }
    return out
}

// One 64-byte salsa20 block: the input block transformed and added to itself.
private fun salsa20Block(out: ByteArray, input: ByteArray, key: ByteArray) {
    val words = loadState(input, key)
    val original = words.copyOf()
    salsa20Rounds(words)
    for (i in 0..15) store32(out, 4 * i, words[i] + original[i])
}

// The XSalsa20 keystream: the subkey is HSalsa20 of the first 16 nonce bytes under the key, and
// the stream runs over the last 8 nonce bytes with a 64-bit counter from 0.
internal fun xsalsa20Stream(nonce: ByteArray, key: ByteArray, length: Int): ByteArray {
    require(nonce.size == 24) { "nonce: expected 24 bytes, got ${nonce.size}" }
    require(key.size == 32) { "key: expected 32 bytes, got ${key.size}" }
    require(length >= 0) { "length must not be negative: $length" }
    val subkey = hsalsa20(nonce.copyOfRange(0, 16), key)
    val counterBlock = ByteArray(16)
    nonce.copyInto(counterBlock, 0, 16, 24)
    val out = ByteArray(length)
    val block = ByteArray(64)
    var offset = 0
    while (offset < length) {
        salsa20Block(block, counterBlock, subkey)
        val chunk = minOf(64, length - offset)
        for (i in 0 until chunk) out[offset + i] = block[i]
        offset += chunk
        incrementCounter(counterBlock, 8)
    }
    return out
}

// The NaCl secretbox seal: the Poly1305 key is the first 32 stream bytes with r clamped per
// tweetnacl, the message is encrypted from stream byte 32, and the box is the MAC then the
// ciphertext.
internal fun xsalsa20SecretboxSeal(message: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray {
    val stream = xsalsa20Stream(nonce, key, 32 + message.size)
    val ciphertext = ByteArray(message.size)
    for (i in message.indices) ciphertext[i] = (message[i].toInt() xor stream[32 + i].toInt()).toByte()
    return poly1305Tag(ciphertext, stream) + ciphertext
}

// The NaCl secretbox open: null for a box whose MAC does not verify.
internal fun xsalsa20SecretboxOpen(box: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray? {
    if (box.size < SECRETBOX_MAC_LENGTH) return null
    val ciphertext = box.copyOfRange(SECRETBOX_MAC_LENGTH, box.size)
    val stream = xsalsa20Stream(nonce, key, 32 + ciphertext.size)
    val tag = poly1305Tag(ciphertext, stream)
    if (!constantTimeEquals(tag, box.copyOfRange(0, SECRETBOX_MAC_LENGTH))) return null
    val plaintext = ByteArray(ciphertext.size)
    for (i in ciphertext.indices) plaintext[i] = (ciphertext[i].toInt() xor stream[32 + i].toInt()).toByte()
    return plaintext
}

private fun poly1305Tag(data: ByteArray, stream: ByteArray): ByteArray {
    val polyKey = stream.copyOfRange(0, 32)
    // tweetnacl's clamp on the r bytes (crypto_onetimeauth); idempotent with BouncyCastle's own.
    polyKey[3] = (polyKey[3].toInt() and 0x0f).toByte()
    polyKey[4] = (polyKey[4].toInt() and 0xfc).toByte()
    polyKey[7] = (polyKey[7].toInt() and 0x0f).toByte()
    polyKey[8] = (polyKey[8].toInt() and 0xfc).toByte()
    polyKey[11] = (polyKey[11].toInt() and 0x0f).toByte()
    polyKey[12] = (polyKey[12].toInt() and 0xfc).toByte()
    polyKey[15] = (polyKey[15].toInt() and 0x0f).toByte()
    val mac = Poly1305()
    mac.init(KeyParameter(polyKey))
    mac.update(data, 0, data.size)
    val tag = ByteArray(mac.macSize)
    mac.doFinal(tag, 0)
    return tag
}

private fun incrementCounter(block: ByteArray, offset: Int) {
    var carry = 1
    for (i in offset..15) {
        val sum = (block[i].toInt() and 0xff) + carry
        block[i] = sum.toByte()
        carry = sum ushr 8
    }
}

internal fun constantTimeEquals(left: ByteArray, right: ByteArray): Boolean {
    if (left.size != right.size) return false
    var difference = 0
    for (index in left.indices) {
        difference = difference or (left[index].toInt() xor right[index].toInt())
    }
    return difference == 0
}

private fun load32(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xff) or
        ((bytes[offset + 1].toInt() and 0xff) shl 8) or
        ((bytes[offset + 2].toInt() and 0xff) shl 16) or
        ((bytes[offset + 3].toInt() and 0xff) shl 24)

private fun store32(bytes: ByteArray, offset: Int, value: Int) {
    bytes[offset] = value.toByte()
    bytes[offset + 1] = (value ushr 8).toByte()
    bytes[offset + 2] = (value ushr 16).toByte()
    bytes[offset + 3] = (value ushr 24).toByte()
}
