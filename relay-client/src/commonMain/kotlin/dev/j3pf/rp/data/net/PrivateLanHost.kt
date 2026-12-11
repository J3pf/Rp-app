package dev.j3pf.rp.data.net

/**
 * Returns true if [host] is a canonical RFC1918 private IPv4 literal (`10.0.0.0/8`,
 * `172.16.0.0/12`, or `192.168.0.0/16`). Rejects malformed addresses, non-decimal/octal
 * leading-zero octets, out-of-range octets, public IPs, and hostnames.
 */
fun isRfc1918PrivateIpv4(host: String): Boolean {
    if (host.isEmpty()) return false
    val parts = host.split('.')
    if (parts.size != 4) return false

    val octets = IntArray(4)
    for (i in 0 until 4) {
        val part = parts[i]
        if (part.isEmpty() || part.length > 3) return false
        if (part.length > 1 && part[0] == '0') return false
        var value = 0
        for (ch in part) {
            if (ch !in '0'..'9') return false
            value = value * 10 + (ch - '0')
        }
        if (value > 255) return false
        octets[i] = value
    }

    val first = octets[0]
    val second = octets[1]
    return when (first) {
        10 -> true
        172 -> second in 16..31
        192 -> second == 168
        else -> false
    }
}
