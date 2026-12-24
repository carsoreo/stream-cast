package com.carsoreo.streamcast.link;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** The TV shows a code, the phone sends it once and gets a token for good. The TV keeps only the tokens' hashes. */
public final class Pairing {

    public interface Store {
        Set<String> load();

        void save(Set<String> hashes);
    }

    static final long CODE_MS = 120_000;
    static final int TRIES = 5;
    private static final long FIRST_LOCK_MS = 60_000;
    private static final long LONGEST_LOCK_MS = 3_600_000;

    private final SecureRandom random = new SecureRandom();
    private final Store store;
    private String code;
    private long codeUntil;
    private int wrong;
    private long lockMs = FIRST_LOCK_MS;
    private long lockedUntil;

    public Pairing(Store store) {
        this.store = store;
    }

    /** The code to show, the same one until it runs out, two minutes after the last call. Null after too many wrong ones: then there is a wait, longer each time. */
    public synchronized String begin(long now) {
        if (now < lockedUntil) return null;
        if (code(now) == null) code = String.format(Locale.ROOT, "%04d", random.nextInt(10_000));
        codeUntil = now + CODE_MS;
        return code;
    }

    /** The code that is valid now, or null. */
    public synchronized String code(long now) {
        if (now >= codeUntil) code = null;
        return code;
    }

    /** A token for the right code, else null. Wrong tries count across codes: asking for a new one does not help a guesser. */
    public synchronized String finish(String typed, long now) {
        if (code(now) == null) return null;
        if (!same(code, typed)) {
            if (++wrong >= TRIES) {
                code = null;
                wrong = 0;
                lockedUntil = now + lockMs;
                lockMs = Math.min(lockMs * 2, LONGEST_LOCK_MS);
            }
            return null;
        }
        code = null;
        wrong = 0;
        lockMs = FIRST_LOCK_MS;
        String token = secret();
        Set<String> hashes = new HashSet<>(store.load());
        hashes.add(hash(token));
        store.save(hashes);
        return token;
    }

    public synchronized void cancel() {
        code = null;
    }

    /** Somebody at the TV does not want it: nobody can put a code on the screen again for a minute. */
    public synchronized void dismiss(long now) {
        code = null;
        lockedUntil = Math.max(lockedUntil, now + FIRST_LOCK_MS);
    }

    public synchronized boolean knows(String token) {
        if (token == null || token.isEmpty()) return false;
        boolean known = false;
        for (String hash : store.load()) known |= same(hash, hash(token));
        return known;
    }

    /** Shows a phone that this is the TV it was paired with, before the phone sends its token: one for every token known here. */
    synchronized List<String> proofs(String nonce) {
        List<String> proofs = new ArrayList<>();
        if (nonce != null && nonce.matches("[A-Za-z0-9_-]{20,64}")) for (String hash : store.load()) proofs.add(proof(hash, nonce));
        return proofs;
    }

    static String proof(String hash, String nonce) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hash.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(nonce.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    public synchronized boolean paired() {
        return !store.load().isEmpty();
    }

    public synchronized void forgetAll() {
        store.save(Set.of());
    }

    /** 256 random bits, fit for a header or a path. */
    public static String secret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Takes equally long wherever the difference is. */
    static boolean same(String a, String b) {
        return b != null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
