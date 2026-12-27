package com.lostf1sh.pixelplayeross.presentation.screens

import java.net.URI

internal enum class SpotifyLinkType { TRACK, ALBUM, UNSUPPORTED }

internal data class SpotifyLink(
    val url: String,
    val type: SpotifyLinkType,
    val spotifyId: String
)

internal fun parseSupportedSpotifyLink(value: String): SpotifyLink? {
    val uri = parseSpotifyUri(value) ?: return null
    if (!uri.host.equals("open.spotify.com", ignoreCase = true)) return null

    val segments = uri.path.split('/').filter(String::isNotBlank)
    val contentSegments = if (segments.firstOrNull()?.matches(Regex("intl-[a-zA-Z-]{2,16}")) == true) {
        segments.drop(1)
    } else {
        segments
    }
    if (contentSegments.size != 2) return null

    val type = when (contentSegments[0].lowercase()) {
        "track" -> SpotifyLinkType.TRACK
        "album" -> SpotifyLinkType.ALBUM
        else -> return null
    }
    val spotifyId = contentSegments[1]
    if (!spotifyId.matches(Regex("[A-Za-z0-9]{22}"))) return null

    return SpotifyLink(
        url = "https://open.spotify.com/${contentSegments[0].lowercase()}/$spotifyId",
        type = type,
        spotifyId = spotifyId
    )
}

internal fun canonicalSpotifyUrl(value: String): String? {
    val uri = parseSpotifyUri(value) ?: return null
    val host = uri.host.lowercase()
    val path = uri.rawPath.orEmpty().trimEnd('/')
    if (path.isBlank()) return null
    return "https://$host$path"
}

private fun parseSpotifyUri(value: String): URI? {
    val candidate = value.trim().trimEnd('.', ',', ';', ')', ']', '}')
    val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    val spotifyHost = host == "spotify.com" ||
        host.endsWith(".spotify.com") ||
        host == "spotify.link" ||
        host.endsWith(".spotify.link")
    if (!spotifyHost ||
        !uri.scheme.equals("https", ignoreCase = true) ||
        uri.userInfo != null ||
        (uri.port != -1 && uri.port != 443)
    ) return null
    return uri
}
