package com.carsoreo.streamcast.link;

import org.junit.Test;

import java.net.InetAddress;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PrivateAddressTest {

    @Test
    public void home() throws Exception {
        for (String a : new String[]{"192.168.1.5", "10.1.2.3", "172.16.0.1", "172.31.255.1", "127.0.0.1", "169.254.1.1", "::1", "fe80::1", "fd12::1", "::ffff:192.168.1.5"}) {
            assertTrue(a, PrivateAddress.ok(InetAddress.getByName(a)));
        }
    }

    @Test
    public void outside() throws Exception {
        for (String a : new String[]{"8.8.8.8", "172.32.0.1", "172.15.0.1", "192.169.0.1", "100.64.0.1", "0.0.0.0", "224.0.0.251", "2001:db8::1", "::", "::ffff:8.8.8.8"}) {
            assertFalse(a, PrivateAddress.ok(InetAddress.getByName(a)));
        }
        assertFalse(PrivateAddress.ok(null));
    }

    @Test
    public void typed() {
        assertEquals("192.168.1.50:47810", PrivateAddress.clean(" 192.168.1.50 ", 47810));
        assertEquals("192.168.1.50:81", PrivateAddress.clean("http://192.168.1.50:81/", 47810));
        assertEquals("[fd12::1]:47810", PrivateAddress.clean("[fd12::1]", 47810));
        for (String typed : new String[]{null, "", "tv.example", "8.8.8.8", "192.168.1", "192.168.1.256", "192.168.1.5:0", "192.168.1.5:70000", "192.168.1.5/x", "192.168.1.5@8.8.8.8", "[x]"}) {
            assertNull(typed, PrivateAddress.clean(typed, 47810));
        }
    }
}
