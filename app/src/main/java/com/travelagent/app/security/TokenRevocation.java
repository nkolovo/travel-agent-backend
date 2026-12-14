package com.travelagent.app.security;

import com.travelagent.app.models.RevokedToken;
import com.travelagent.app.repositories.RevokedTokenRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;

/**
 * Server-side logout. Sign-in tokens are stateless JWTs, so logging out records the token here
 * and the auth filter refuses it from then on, even though it hasn't expired. Stored in the
 * database (not memory) so every Cloud Run instance sees it and it survives restarts.
 */
@Component
public class TokenRevocation {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocation.class);

    private final RevokedTokenRepository repository;
    private final JwtUtil jwtUtil;

    public TokenRevocation(RevokedTokenRepository repository, JwtUtil jwtUtil) {
        this.repository = repository;
        this.jwtUtil = jwtUtil;
    }

    /** Revokes a token. Tokens that are invalid or already expired are ignored. */
    public void revoke(String token) {
        Date expiration;
        try {
            expiration = jwtUtil.extractExpiration(token);
        } catch (RuntimeException e) {
            return; // not a valid, unexpired token: nothing to revoke
        }
        if (expiration == null) {
            return;
        }
        repository.deleteExpired(Instant.now());
        String hash = hash(token);
        if (repository.existsByTokenHash(hash)) {
            return;
        }
        try {
            repository.save(new RevokedToken(hash, expiration.toInstant()));
        } catch (DataIntegrityViolationException e) {
            log.debug("Token was revoked concurrently");
        }
    }

    public boolean isRevoked(String token) {
        return repository.existsByTokenHash(hash(token));
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
