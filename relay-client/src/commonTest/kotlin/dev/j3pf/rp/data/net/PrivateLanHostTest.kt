package dev.j3pf.rp.data.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrivateLanHostTest {
    @Test
    fun matchesStrictRfc1918PrivateIpv4Ranges() {
        // 10.0.0.0/8
        assertTrue(isRfc1918PrivateIpv4("10.0.0.0"))
        assertTrue(isRfc1918PrivateIpv4("10.0.2.2"))
        assertTrue(isRfc1918PrivateIpv4("10.255.255.255"))

        // 172.16.0.0/12
        assertTrue(isRfc1918PrivateIpv4("172.16.0.0"))
        assertTrue(isRfc1918PrivateIpv4("172.20.10.2"))
        assertTrue(isRfc1918PrivateIpv4("172.31.255.255"))

        // 192.168.0.0/16
        assertTrue(isRfc1918PrivateIpv4("192.168.0.0"))
        assertTrue(isRfc1918PrivateIpv4("192.168.1.50"))
        assertTrue(isRfc1918PrivateIpv4("192.168.255.255"))
    }

    @Test
    fun rejectsPublicIpsLoopbackAndMalformedHosts() {
        // Adjacent non-RFC1918 boundary IPs
        assertFalse(isRfc1918PrivateIpv4("9.255.255.255"))
        assertFalse(isRfc1918PrivateIpv4("11.0.0.0"))
        assertFalse(isRfc1918PrivateIpv4("172.15.255.255"))
        assertFalse(isRfc1918PrivateIpv4("172.32.0.0"))
        assertFalse(isRfc1918PrivateIpv4("192.167.255.255"))
        assertFalse(isRfc1918PrivateIpv4("192.169.0.0"))
        assertFalse(isRfc1918PrivateIpv4("8.8.8.8"))
        assertFalse(isRfc1918PrivateIpv4("127.0.0.1"))
        assertFalse(isRfc1918PrivateIpv4("169.254.1.1"))
        assertFalse(isRfc1918PrivateIpv4("100.64.0.1"))

        // Malformed octets, leading zeros, hostnames, IPv6
        assertFalse(isRfc1918PrivateIpv4(""))
        assertFalse(isRfc1918PrivateIpv4("localhost"))
        assertFalse(isRfc1918PrivateIpv4("::1"))
        assertFalse(isRfc1918PrivateIpv4("192.168.1.256"))
        assertFalse(isRfc1918PrivateIpv4("192.168.01.1"))
        assertFalse(isRfc1918PrivateIpv4("010.0.0.1"))
        assertFalse(isRfc1918PrivateIpv4("10.0.0"))
        assertFalse(isRfc1918PrivateIpv4("10.0.0.1.2"))
        assertFalse(isRfc1918PrivateIpv4("192.168.1.1."))
        assertFalse(isRfc1918PrivateIpv4(".192.168.1.1"))
        assertFalse(isRfc1918PrivateIpv4("192.168.1.1.evil.com"))
        assertFalse(isRfc1918PrivateIpv4("192.168.1.-1"))
        assertFalse(isRfc1918PrivateIpv4("192.168.1.1a"))
    }
}
