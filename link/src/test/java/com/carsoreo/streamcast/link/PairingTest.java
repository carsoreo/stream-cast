package com.carsoreo.streamcast.link;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PairingTest {

    static final class Memory implements Pairing.Store {
        Set<String> hashes = new HashSet<>();

        @Override
        public Set<String> load() {
            return hashes;
        }

        @Override
        public void save(Set<String> hashes) {
            this.hashes = hashes;
        }
    }

    private final Memory memory = new Memory();
    private final Pairing pairing = new Pairing(memory);

    private static String wrong(String code) {
        return code.equals("0000") ? "0001" : "0000";
    }

    @Test
    public void theRightCodeGivesAToken() {
        String code = pairing.begin(0);
        assertTrue(code, code.matches("\\d{4}"));
        assertEquals("the same while it is shown", code, pairing.begin(1));
        String token = pairing.finish(code, 2);
        assertTrue(pairing.knows(token));
        assertFalse(pairing.knows(token + "x"));
        assertFalse(pairing.knows(""));
        assertFalse(pairing.knows(null));
        assertFalse("only the hash is kept", memory.hashes.contains(token));
        assertNull("a code counts once", pairing.finish(code, 3));
    }

    @Test
    public void noCodeNoToken() {
        assertNull(pairing.finish("0000", 0));
        assertNull(pairing.finish(null, 0));
        String code = pairing.begin(0);
        assertNull("too late", pairing.finish(code, Pairing.CODE_MS));
    }

    @Test
    public void askedAgainTheCodeLastsLonger() {
        Pairing pairing = new Pairing(new Memory());
        String code = pairing.begin(0);
        assertEquals(code, pairing.begin(Pairing.CODE_MS - 1));
        assertNotNull(pairing.finish(code, Pairing.CODE_MS + 1));
    }

    @Test
    public void sentAwayAtTheTv() {
        Pairing pairing = new Pairing(new Memory());
        String code = pairing.begin(0);
        pairing.dismiss(1_000);
        assertNull(pairing.finish(code, 2_000));
        assertNull(pairing.begin(60_000));
        assertNotNull(pairing.begin(61_000));
    }

    @Test
    public void guessingLocks() {
        long now = 0;
        for (int i = 0; i < Pairing.TRIES; i++) {
            String code = pairing.begin(now);
            assertNotNull(code);
            assertNull(pairing.finish(wrong(code), now));
            if (i == 1 || i == 3) now += Pairing.CODE_MS;          // a new code does not start the count again
        }
        assertNull(pairing.begin(now));
        assertNull(pairing.begin(now + 59_999));
        now += 60_000;
        for (int i = 0; i < Pairing.TRIES; i++) assertNull(pairing.finish(wrong(pairing.begin(now)), now));
        assertNull("longer the second time", pairing.begin(now + 60_000));
        assertNotNull(pairing.begin(now + 120_000));
    }

    @Test
    public void severalPhonesAndNone() {
        String one = pairing.finish(pairing.begin(0), 0);
        String two = pairing.finish(pairing.begin(0), 0);
        assertNotEquals(one, two);
        assertTrue(pairing.knows(one) && pairing.knows(two));
        pairing.forgetAll();
        assertFalse(pairing.knows(one) || pairing.knows(two) || pairing.paired());
    }
}
