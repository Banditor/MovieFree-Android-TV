package local.cinejoytv.app

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64

private val subtitleProxyPath = Regex("/sub/([A-Za-z0-9_=-]{16,2048})")
private val hebrewFileName = Regex("(?:^|[. _-])(?:he|heb|hebrew|iw)(?:[. _-]|$)|עברית", RegexOption.IGNORE_CASE)
private val subRipTiming = Regex("(?m)^\\d{2}:\\d{2}:\\d{2}[,.]\\d{3} +--> +\\d{2}:\\d{2}:\\d{2}[,.]\\d{3}")

internal fun hebrewSubtitleOrigin(proxyUrl: String): URI? {
    val proxy = httpsUri(proxyUrl) ?: return null
    if (proxy.host != "subs2.wing.st" || proxy.rawQuery != null || proxy.rawFragment != null) return null
    val encoded = subtitleProxyPath.matchEntire(proxy.rawPath)?.groupValues?.get(1) ?: return null
    val decoded = runCatching { Base64.getUrlDecoder().decode(encoded).decodeToString(throwOnInvalidSequence = true) }
        .getOrNull() ?: return null
    val origin = httpsUri(decoded) ?: return null
    val name = origin.path.substringAfterLast('/')
    // Limit the direct request to the public subtitle directory behind this specific proxy.
    if (origin.host != "mbpimages.chuaxin.com" || origin.rawQuery != null || origin.rawFragment != null ||
        !origin.path.startsWith("/movie_box/movie/srt/") || origin.path.split('/').any { it == "." || it == ".." } ||
        !name.endsWith(".srt", ignoreCase = true) || !hebrewFileName.containsMatchIn(name)) return null
    return origin
}

internal fun decodeHebrewSubRip(bytes: ByteArray): String? {
    val text = try {
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> Charsets.UTF_16LE
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        bytes.toString(charset("windows-1255"))
    }.removePrefix("\uFEFF")
    return text.takeIf { '\uFFFD' !in it && subRipTiming.containsMatchIn(it) && it.count { char -> char in 'א'..'ת' } >= 16 }
}
