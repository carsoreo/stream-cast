package com.carsoreo.streamcast.link;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TypedTest {

    @Test
    public void addresses() {
        assertEquals("https://a.example/x?y=1", Typed.address(" a.example/x?y=1 "));
        assertEquals("http://a.example", Typed.address("http://a.example"));
        assertEquals("http://192.168.1.5:8080/watch", Typed.address("192.168.1.5:8080/watch"));
        assertEquals("https://8.8.8.8", Typed.address("8.8.8.8"));
        assertEquals("https://a.example/v", Typed.address("A title\nhttps://a.example/v"));
    }

    @Test
    public void words() {
        assertEquals("https://duckduckgo.com/?q=nasa+live", Typed.address("nasa live"));
        assertEquals("https://duckduckgo.com/?q=javascript%3Aalert%281%29", Typed.address("javascript:alert(1)"));
        assertNull(Typed.address("  "));
        assertNull(Typed.address(null));
    }
}
