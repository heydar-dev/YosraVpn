package com.yosra.vpn.engine.tor

import android.content.Context

internal object WebTunnelBridgeCatalog {
    const val ASSET_PATH = "tor/bridges-webtunnel.txt"
    const val DEFAULT_ASSET_PATH = "tor/bridges-default.txt"

    /** Bundled bridges from every source asset (WebTunnel + Tor Browser defaults). */
    fun loadBundled(context: Context): List<TorBridge> =
        loadAsset(context, ASSET_PATH) + loadAsset(context, DEFAULT_ASSET_PATH)

    private fun loadAsset(context: Context, path: String): List<TorBridge> {
        val text = runCatching {
            context.assets.open(path).bufferedReader().use { it.readText() }
        }.getOrDefault("")
        return TorBridgeParser.parseAll(text)
    }

    /**
     * Last-good first, then pasted lines, then bridges refreshed through Tor, then the
     * bundled list (always included so a stale paste never strands the user).
     * All sources may mix transports; duplicates collapse by identity.
     */
    fun merge(
        userLines: String,
        lastGoodRaw: String,
        bundled: List<TorBridge>,
        refreshed: List<TorBridge> = emptyList(),
    ): List<TorBridge> {
        val configured = TorBridgeParser.parseAll(userLines)
        val lastGood = TorBridgeParser.parseLine(lastGoodRaw)
        return buildList {
            if (lastGood != null) add(lastGood)
            addAll(configured)
            addAll(refreshed.shuffled())
            addAll(bundled.shuffled())
        }.distinctBy { it.identity }
    }
}
