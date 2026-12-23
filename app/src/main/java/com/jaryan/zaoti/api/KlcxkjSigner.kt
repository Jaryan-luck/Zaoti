package com.jaryan.zaoti.api

import java.security.MessageDigest

object KlcxkjSigner {

    private const val OUTER_KEY = "&key=sign-kailu-855c74a88b8b494187c99b08b8c9a744"

    fun signParams(sessionKey: String, raw: String): String? {
        if (sessionKey.isEmpty()) return null
        return try {
            val inner = md5Hex(raw + "&key=" + sessionKey)
            md5Hex(inner + OUTER_KEY)
        } catch (_: Throwable) {
            null
        }
    }

    fun md5Hex(s: String): String =
        MessageDigest.getInstance("MD5")
            .digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
