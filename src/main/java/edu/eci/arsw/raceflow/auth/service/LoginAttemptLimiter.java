package edu.eci.arsw.raceflow.auth.service;

import edu.eci.arsw.raceflow.auth.exception.TooManyLoginAttemptsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limits password guessing per account: after {@value #MAX_FAILURES} failed
 * logins inside {@link #WINDOW}, further attempts for that email are refused
 * until the oldest failure leaves the window. A successful login clears the
 * account's failures.
 */
@Component
public class LoginAttemptLimiter {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private final Map<String, Deque<Long>> failures = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();

    /**
     * @param email the email the caller is trying to log in as
     * @throws TooManyLoginAttemptsException if the account is locked
     */
    public void checkAllowed(String email) {
        String key = key(email);
        long now = clock.millis();
        Deque<Long> recent = failures.get(key);
        if (recent == null) {
            return;
        }
        synchronized (recent) {
            prune(recent, now);
            if (recent.size() >= MAX_FAILURES) {
                throw new TooManyLoginAttemptsException(
                        "Demasiados intentos fallidos. Espera unos minutos e inténtalo de nuevo.");
            }
            if (recent.isEmpty()) {
                failures.remove(key, recent);
            }
        }
    }

    /** @param email the email whose login just failed */
    public void recordFailure(String email) {
        long now = clock.millis();
        Deque<Long> recent = failures.computeIfAbsent(key(email), k -> new ArrayDeque<>());
        synchronized (recent) {
            prune(recent, now);
            recent.addLast(now);
        }
    }

    /** @param email the email that just logged in successfully */
    public void recordSuccess(String email) {
        failures.remove(key(email));
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    private static void prune(Deque<Long> recent, long now) {
        long cutoff = now - WINDOW.toMillis();
        while (!recent.isEmpty() && recent.peekFirst() <= cutoff) {
            recent.pollFirst();
        }
    }

    private static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
