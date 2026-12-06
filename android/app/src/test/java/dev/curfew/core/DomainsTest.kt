package dev.curfew.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainsTest {

    @Test fun `normalize strips scheme, www, path and case`() {
        assertEquals("instagram.com", Domains.normalize("https://www.Instagram.com/explore?x=1"))
        assertEquals("x.com", Domains.normalize(" x.com "))
        assertEquals("m.facebook.com", Domains.normalize("m.facebook.com/home"))
    }

    @Test fun `normalize rejects things that are not domains`() {
        assertNull(Domains.normalize("instagram"))
        assertNull(Domains.normalize("instagram reels"))
        assertNull(Domains.normalize(""))
        assertNull(Domains.normalize("exa_mple.com"))
    }

    @Test fun `hostOf reads Chrome address bar text`() {
        assertEquals("instagram.com", Domains.hostOf("instagram.com/reels/abc"))
        assertEquals("www.x.com", Domains.hostOf("https://www.x.com/home"))
        assertEquals("example.com", Domains.hostOf("http://user@example.com:8080/a"))
        assertNull(Domains.hostOf("how to quit instagram"))
    }

    @Test fun `matches the domain and its subdomains only`() {
        assertTrue(Domains.matches("instagram.com", "instagram.com"))
        assertTrue(Domains.matches("www.instagram.com", "instagram.com"))
        assertTrue(Domains.matches("m.x.com", "x.com"))
        assertFalse(Domains.matches("notx.com", "x.com"))
        assertFalse(Domains.matches("x.com.evil.org", "x.com"))
    }
}
