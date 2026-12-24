package net.ultraremote.app.update

import org.json.JSONObject

/** A version of this app on our GitHub page. */
data class Release(val version: String, val url: String, val bytes: Long, val sha256: String) {

    companion object {
        const val LATEST = "https://api.github.com/repos/harshaloza/ultra-remote/releases/latest"
        private const val FILES = "https://github.com/harshaloza/ultra-remote/releases/download/"
        private const val MAX_BYTES = 200_000_000L

        /** Reads GitHub's answer. Null when it has no app for phones, or not one of ours with a checksum. */
        fun parse(json: String): Release? {
            val release = JSONObject(json)
            val files = release.optJSONArray("assets") ?: return null
            val apk = (0 until files.length()).map(files::getJSONObject).firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
            val found = Release(
                release.optString("tag_name").removePrefix("v"), apk.optString("browser_download_url"),
                apk.optLong("size"), apk.optString("digest").removePrefix("sha256:").lowercase(),
            )
            return found.takeIf {
                numbers(it.version) != null && it.url.startsWith(FILES) && it.bytes in 1..MAX_BYTES && it.sha256.matches(Regex("[0-9a-f]{64}"))
            }
        }

        fun isNewer(offered: String, installed: String): Boolean {
            val a = numbers(offered) ?: return false
            val b = numbers(installed) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        private fun numbers(version: String): List<Int>? =
            version.split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    }
}
