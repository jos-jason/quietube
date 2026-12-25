package com.babymechanical.quiettube

import android.net.Uri

/** Which requests are only there to fetch or count ads. */
object AdFilter {
    private val hosts = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
    )
    private val paths = listOf("/pagead/", "/api/stats/ads", "/get_midroll_")

    fun isAd(url: Uri): Boolean {
        val host = url.host ?: return false
        if (hosts.any { host == it || host.endsWith(".$it") }) return true
        val path = url.path ?: return false
        return (host == "youtube.com" || host.endsWith(".youtube.com") ||
            host.endsWith(".youtube-nocookie.com")) && paths.any { path.startsWith(it) }
    }
}
