package net.ultraremote.app

import net.ultraremote.app.update.Release
import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    private val sum = "ab".repeat(32)
    private fun answer(
        tag: String = "v0.5.0", name: String = "UltraRemote-0.5.0.apk", size: Long = 14_000_000, digest: String = "sha256:$sum",
        url: String = "https://github.com/harshaloza/ultra-remote/releases/download/v0.5.0/UltraRemote-0.5.0.apk",
    ) = """{"tag_name":"$tag","assets":[{"name":"SHA256SUMS.txt","size":5},{"name":"$name","size":$size,"digest":"$digest","browser_download_url":"$url"}]}"""

    @Test fun reads_the_app_and_skips_other_files() {
        val r = Release.parse(answer())!!
        assertEquals("0.5.0", r.version); assertEquals(sum, r.sha256); assertEquals(14_000_000L, r.bytes); assertTrue(r.url.endsWith(".apk"))
    }

    @Test fun refuses_what_is_not_ours_or_has_no_checksum() {
        assertNull(Release.parse(answer(url = "https://example.com/UltraRemote.apk")))
        assertNull(Release.parse(answer(url = "http://github.com/harshaloza/ultra-remote/releases/download/a.apk")))
        assertNull(Release.parse(answer(digest = "")))
        assertNull(Release.parse(answer(digest = "null")))
        assertNull(Release.parse(answer(size = 0)))
        assertNull(Release.parse(answer(tag = "nightly")))
        assertNull(Release.parse(answer(name = "UltraRemote.exe")))
        assertNull(Release.parse("""{"message":"Not Found"}"""))
    }

    @Test fun compares_numbers_not_letters() {
        assertTrue(Release.isNewer("0.5.0", "0.4.0"))
        assertTrue(Release.isNewer("0.10.0", "0.9.9"))
        assertTrue(Release.isNewer("1.0", "0.9.9"))
        assertTrue(Release.isNewer("0.4.0.1", "0.4.0"))
        assertFalse(Release.isNewer("0.4.0", "0.4.0"))
        assertFalse(Release.isNewer("0.4", "0.4.0"))
        assertFalse(Release.isNewer("0.3.9", "0.4.0"))
        assertFalse(Release.isNewer("x", "0.4.0"))
    }
}
