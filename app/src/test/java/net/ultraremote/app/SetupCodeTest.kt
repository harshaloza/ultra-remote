package net.ultraremote.app

import net.ultraremote.app.connection.SetupCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupCodeTest {
    // 32 bytes whose base64 has all the characters that a link would change: + / =
    private val key = "++//" + "A".repeat(39) + "="
    private val escaped = "%2B%2B%2F%2F" + "A".repeat(39) + "%3D"
    private fun code(id: String = "123456789", host: String = "10.0.0.5", k: String = escaped, v: String = "1") =
        SetupCode.read("ultraremote:setup?v=$v&id=$id&host=$host&key=$k")

    @Test fun readsServerKeyAndId() = code()!!.run { assertEquals(listOf("10.0.0.5", key, "123456789", ""), listOf(host, this.key, partnerId, pass)) }
    @Test fun readsThePass() = assertEquals("ab2+x", SetupCode.read("ultraremote:setup?v=1&id=123456789&host=10.0.0.5&key=$escaped&pass=ab2%2Bx")?.pass)
    @Test fun namesAreServersToo() = assertEquals("my-pc.example.net", code(host = "my-pc.example.net")?.host)
    @Test fun idsMayHaveLetters() = assertEquals("office_pc1", code(id = "office_pc1")?.partnerId)

    @Test fun otherCodesAreRefused() {
        for (text in listOf("", "hello", "https://example.com/?host=a&key=b", "otpauth://totp/x?secret=ABC", "ultraremote:setup?", "ultraremote:setup?%", "ultraremote:setup?v=1&id=%ZZ"))
            assertNull(text, SetupCode.read(text))
        assertNull(SetupCode.read("ultraremote:setup?v=1&id=123456789&host=10.0.0.5&key=$escaped&x=" + "a".repeat(1000)))
    }

    @Test fun incompleteOrWrongPartsAreRefused() {
        assertNull("no key: the PC couldn't be verified", code(k = ""))
        assertNull("short key", code(k = "a2V5"))
        assertNull("not a key", code(k = "!".repeat(44)))
        assertNull(code(host = ""))
        assertNull(code(host = "10.0.0.5%3A1234"))
        assertNull(code(host = "a%20b"))
        assertNull(code(id = ""))
        assertNull(code(id = "..%2Fremote"))
        assertNull("a newer kind of code", code(v = "2"))
    }
}
