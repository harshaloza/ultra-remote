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
    @Test fun readsTheWebAddress() {
        val secret = "0f".repeat(32)
        fun web(address: String, s: String = secret) = SetupCode.read("ultraremote:setup?v=1&id=123456789&host=10.0.0.5&key=$escaped&web=$address&gate=$s")!!.web
        web("pc.tail1234.ts.net")!!.run { assertEquals(listOf("pc.tail1234.ts.net", 443, secret), listOf(host, port, this.secret)) }
        web("pc.tail1234.ts.net%3A8443")!!.run { assertEquals("pc.tail1234.ts.net" to 8443, host to port) }
        assertEquals("the secret must not reach a log", false, web("pc.example.net").toString().contains(secret))
        // Wrong ones are left out; the rest of the code still counts.
        for (wrong in listOf("", "pc", "10.0.0.5", "a%20b.net", "https://pc.example.net", "pc.example.net%3A0", "pc.example.net%3A70000", "pc.example.net%2Fx", "-a.net"))
            assertNull(wrong, web(wrong))
        for (wrong in listOf("", "0f", secret.uppercase(), "zz".repeat(32))) assertNull(wrong, web("pc.example.net", wrong))
    }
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
