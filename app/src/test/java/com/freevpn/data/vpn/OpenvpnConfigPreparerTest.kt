package com.freevpn.data.vpn

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural validation of published Base64 OpenVPN configurations.
 * Fixtures are synthetic: real configs are never used, and nothing is ever
 * connected or executed.
 */
class OpenvpnConfigPreparerTest {

    private fun encode(vararg lines: String): String =
        Base64.getEncoder().encodeToString(lines.joinToString("\n").toByteArray())

    @Test
    fun `valid config with a remote is available with endpoint and port`() {
        val result = OpenvpnConfigPreparer.prepare(
            encode("client", "proto udp", "remote 203.0.113.10 1194", "cipher aes-256-cbc")
        )

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertEquals("203.0.113.10", result.remoteEndpoint)
        assertEquals(1194, result.remotePort)
        assertNotNull(result.configuration)
        assertTrue(result.configuration!!.contains("remote 203.0.113.10 1194"))
    }

    @Test
    fun `null config is missing`() {
        assertEquals(ConfigPreparationStatus.Missing, OpenvpnConfigPreparer.prepare(null).status)
    }

    @Test
    fun `blank config is missing`() {
        assertEquals(ConfigPreparationStatus.Missing, OpenvpnConfigPreparer.prepare("   ").status)
    }

    @Test
    fun `base64 with wrong length is invalid`() {
        val status = OpenvpnConfigPreparer.prepare("abc").status
        assertTrue(status is ConfigPreparationStatus.Invalid)
    }

    @Test
    fun `base64 with invalid symbols is invalid`() {
        val status = OpenvpnConfigPreparer.prepare("!!!not-base64!!").status
        assertTrue(status is ConfigPreparationStatus.Invalid)
    }

    @Test
    fun `padding outside the final group is invalid`() {
        val status = OpenvpnConfigPreparer.prepare("QUJD=RGh").status
        assertTrue(status is ConfigPreparationStatus.Invalid)
    }

    @Test
    fun `config decoding to blank text is invalid`() {
        val status = OpenvpnConfigPreparer.prepare(encode(" ")).status
        assertTrue(status is ConfigPreparationStatus.Invalid)
    }

    @Test
    fun `value without any known directive is invalid`() {
        val status = OpenvpnConfigPreparer.prepare(encode("hello", "world", "nothing-vpn-here")).status
        assertTrue(status is ConfigPreparationStatus.Invalid)
    }

    @Test
    fun `known config without a remote is unsupported but keeps the text`() {
        val result = OpenvpnConfigPreparer.prepare(encode("client", "proto udp", "cipher aes-256-cbc"))

        assertTrue(result.status is ConfigPreparationStatus.Unsupported)
        assertNotNull(result.configuration)
        assertNull(result.remoteEndpoint)
        assertNull(result.remotePort)
    }

    @Test
    fun `the first published remote wins over later duplicates`() {
        val result = OpenvpnConfigPreparer.prepare(
            encode("remote 10.0.0.1 1194", "remote 10.0.0.2 443")
        )

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertEquals("10.0.0.1", result.remoteEndpoint)
        assertEquals(1194, result.remotePort)
    }

    @Test
    fun `remote without a port leaves the port null`() {
        val result = OpenvpnConfigPreparer.prepare(encode("remote 10.0.0.1"))

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertEquals("10.0.0.1", result.remoteEndpoint)
        assertNull(result.remotePort)
    }

    @Test
    fun `remote with a non-numeric port leaves the port null`() {
        val result = OpenvpnConfigPreparer.prepare(encode("remote 10.0.0.1 abc"))

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertNull(result.remotePort)
    }

    @Test
    fun `comments and blank lines are ignored when parsing directives`() {
        val result = OpenvpnConfigPreparer.prepare(
            encode("# a comment", "", "; another comment", "client", "remote 10.0.0.1 1194")
        )

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertEquals("10.0.0.1", result.remoteEndpoint)
    }

    @Test
    fun `whitespace inside the published base64 is tolerated`() {
        val encoded = encode("client", "remote 10.0.0.1 1194")
        val result = OpenvpnConfigPreparer.prepare(encoded.replace(" ", "\n "))

        assertEquals(ConfigPreparationStatus.Available, result.status)
    }

    @Test
    fun `valid base64 of arbitrary bytes without directives is invalid`() {
        val status = OpenvpnConfigPreparer.prepare(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4, 5))).status
        assertTrue(status is ConfigPreparationStatus.Invalid)
    }

    @Test
    fun `legacy singular cipher is passed through verbatim`() {
        val result = OpenvpnConfigPreparer.prepare(
            encode("client", "proto udp", "remote 198.51.100.7 1194", "cipher AES-256-CBC", "comp-lzo")
        )

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertEquals("198.51.100.7", result.remoteEndpoint)
        assertEquals(1194, result.remotePort)

        val config = result.configuration!!
        // Verbatim passthrough: the singular `cipher` directive is preserved as-is.
        assertTrue(config.contains("cipher AES-256-CBC"))
        assertTrue(config.contains("remote 198.51.100.7 1194"))
        assertTrue(config.contains("comp-lzo"))
        // No directive is rewritten or invented.
        assertTrue(config.lineSequence().none { it.trim() == "data-ciphers AES-256-CBC" })
    }

    @Test
    fun `singular data-cipher alias is passed through verbatim`() {
        val result = OpenvpnConfigPreparer.prepare(
            encode("client", "remote 198.51.100.8 1194", "data-cipher AES-256-GCM")
        )

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertTrue(result.configuration!!.contains("data-cipher AES-256-GCM"))
        assertTrue(result.configuration!!.lineSequence().none { it.trim() == "data-ciphers AES-256-GCM" })
    }

    @Test
    fun `existing plural data-ciphers directive is left untouched`() {
        val result = OpenvpnConfigPreparer.prepare(
            encode("client", "remote 198.51.100.9 1194", "data-ciphers AES-256-GCM")
        )

        assertEquals(ConfigPreparationStatus.Available, result.status)
        assertTrue(result.configuration!!.contains("data-ciphers AES-256-GCM"))
    }

    @Test
    fun `vpngate-shaped config without a remote is unsupported`() {
        val result = OpenvpnConfigPreparer.prepare(
            encode("client", "dev tun", "proto udp", "cipher AES-256-CBC", "comp-lzo", "auth-user-pass")
        )

        assertTrue(result.status is ConfigPreparationStatus.Unsupported)
        assertNotNull(result.configuration)
        assertNull(result.remoteEndpoint)
        assertNull(result.remotePort)
    }
}