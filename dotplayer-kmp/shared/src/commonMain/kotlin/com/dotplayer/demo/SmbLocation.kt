package com.dotplayer.demo

class SmbLocation private constructor(
    val host: String,
    val port: Int,
    val share: String,
    val folders: List<String>,
) {
    val authority: String
        get() {
            val server = if (':' in host) "[$host]" else host
            return if (port == 445) server else "$server:$port"
        }
    val title: String get() = folders.lastOrNull() ?: share
    val displayAddress: String get() = "smb://$authority/" + (listOf(share) + folders).joinToString("/")
    val shareKey: String get() = "$authority/${share.lowercase()}"

    fun child(name: String): SmbLocation? =
        if (validSegment(name)) SmbLocation(host, port, share, folders + name) else null

    companion object {
        private val server = Regex("""([a-zA-Z0-9_.-]+|\[[a-fA-F0-9:.]+])(?::([0-9]{1,5}))?""")

        fun parse(input: String): SmbLocation? {
            val value = input.trim().replace('\\', '/')
            val path = if (value.startsWith("smb://", ignoreCase = true)) value.drop(6)
                else value.removePrefix("//")
            val parts = path.trimEnd('/').split('/')
            val address = server.matchEntire(parts.first()) ?: return null
            val host = address.groupValues[1].removeSurrounding("[", "]").lowercase()
            val port = address.groups[2]?.value?.toInt() ?: 445
            if (host in setOf(".", "..") || port !in 1..65535 || parts.size < 2) return null
            if (!parts.drop(1).all(::validSegment)) return null
            return SmbLocation(host, port, parts[1], parts.drop(2))
        }

        private fun validSegment(segment: String): Boolean =
            segment.isNotBlank() && segment != "." && segment != ".." &&
                segment.none { it.isISOControl() || it in "<>:\"/\\|?*" }
    }
}

class SmbLogin(val account: String, val password: String)
