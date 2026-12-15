package edu.eci.arsw.raceflow.auth.exception;

/** Thrown when an account has too many recent failed logins and is temporarily locked. */
public class TooManyLoginAttemptsException extends RuntimeException {

    /** @param message user-facing explanation */
    public TooManyLoginAttemptsException(String message) {
        super(message);
    }
}
