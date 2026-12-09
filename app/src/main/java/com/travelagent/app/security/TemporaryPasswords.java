package com.travelagent.app.security;

import java.security.SecureRandom;

/** Random one-time passwords a manager shares with a new or reset account. */
public final class TemporaryPasswords {

    // No look-alike characters (0/O, 1/l/I), so the password is easy to read out or type
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
    private static final int LENGTH = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private TemporaryPasswords() {
    }

    public static String generate() {
        StringBuilder password = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            password.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return password.toString();
    }
}
