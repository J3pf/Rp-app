package dev.j3pf.rp.data.net

/**
 * Pure helper detecting repeated reconnect failures against ephemeral Cloudflare Quick Tunnels
 * (`*.trycloudflare.com`) in Direct Mode. Quick Tunnel URLs rotate whenever `cloudflared` restarts,
 * so consecutive failures indicate the paired URL is likely stale and needs a fresh `/rp serve` QR.
 */
object DirectTunnelHint {
    const val DEFAULT_FAILURE_THRESHOLD = 3
    private const val QUICK_TUNNEL_SUFFIX = ".trycloudflare.com"

    /**
     * Returns true when [isDirect] is true, [relayUrl] targets a `*.trycloudflare.com` host,
     * and [consecutiveFailures] has reached [threshold] (default 3).
     */
    fun isLikelyExpiredQuickTunnel(
        relayUrl: String?,
        isDirect: Boolean,
        consecutiveFailures: Int,
        threshold: Int = DEFAULT_FAILURE_THRESHOLD,
    ): Boolean {
        if (!isDirect || consecutiveFailures < threshold || threshold <= 0) return false
        val host = extractHost(relayUrl) ?: return false
        if (!host.endsWith(QUICK_TUNNEL_SUFFIX)) return false
        val subdomain = host.removeSuffix(QUICK_TUNNEL_SUFFIX)
        return subdomain.isNotEmpty() && !subdomain.startsWith('.') && !subdomain.endsWith('.')
    }

    internal fun extractHost(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val afterScheme =
            when {
                trimmed.startsWith("https://") -> trimmed.substring("https://".length)
                trimmed.startsWith("http://") -> trimmed.substring("http://".length)
                trimmed.startsWith("wss://") -> trimmed.substring("wss://".length)
                trimmed.startsWith("ws://") -> trimmed.substring("ws://".length)
                else -> return null
            }
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.isEmpty() || hostPort.startsWith("[")) return null
        val host = hostPort.substringBefore(':').trimEnd('.')
        return host.takeIf { it.isNotEmpty() }
    }
}
