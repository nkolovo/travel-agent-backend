package com.travelagent.app.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.app.models.RevokedToken;
import com.travelagent.app.repositories.RevokedTokenRepository;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class TokenRevocationTest {

    private final RevokedTokenRepository repository = mock(RevokedTokenRepository.class);
    private final JwtUtil jwtUtil = jwtUtil(60_000);
    private final TokenRevocation revocation = new TokenRevocation(repository, jwtUtil);

    @Test
    void storesOnlyAHashOfTheTokenUntilItExpires() {
        String token = jwtUtil.generateToken("nik", "DEVELOPER");

        revocation.revoke(token);

        ArgumentCaptor<RevokedToken> saved = ArgumentCaptor.forClass(RevokedToken.class);
        verify(repository).save(saved.capture());
        assertEquals(64, saved.getValue().getTokenHash().length());
        assertFalse(saved.getValue().getTokenHash().contains(token));
        assertEquals(jwtUtil.extractExpiration(token).toInstant(), saved.getValue().getExpiresAt());
        verify(repository).deleteExpired(any());
    }

    @Test
    void revokedTokensAreRecognised() {
        String token = jwtUtil.generateToken("nik", "DEVELOPER");
        when(repository.existsByTokenHash(TokenRevocation.hash(token))).thenReturn(true);

        assertTrue(revocation.isRevoked(token));
        assertFalse(revocation.isRevoked(jwtUtil.generateToken("chris", "MANAGER")));
    }

    @Test
    void invalidOrExpiredTokensAreIgnored() {
        revocation.revoke("not-a-jwt");
        revocation.revoke(jwtUtil(-1_000).generateToken("nik", "DEVELOPER"));

        verify(repository, never()).save(any());
    }

    private static JwtUtil jwtUtil(long expirationMs) {
        JwtUtil util = new JwtUtil();
        ReflectionTestUtils.setField(util, "secret", "test-secret-test-secret-test-secret-test-secret");
        ReflectionTestUtils.setField(util, "expirationMs", expirationMs);
        return util;
    }
}
