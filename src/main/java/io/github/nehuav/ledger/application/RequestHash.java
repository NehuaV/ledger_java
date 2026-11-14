package io.github.nehuav.ledger.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class RequestHash {

    private RequestHash() {}

    /** Prefix each part with its length before hashing so delimiters inside values can't collide. */
    static String of(Object... parts) {
        StringBuilder sb = new StringBuilder();
        for (Object part : parts) {
            String token = String.valueOf(part);
            sb.append(token.length()).append(':').append(token).append(';');
        }
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
