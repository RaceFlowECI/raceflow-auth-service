package edu.eci.arsw.raceflow.auth.service;

import edu.eci.arsw.raceflow.auth.exception.TooManyLoginAttemptsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginAttemptLimiterTest {

    private LoginAttemptLimiter limiter;
    private Instant now;

    @BeforeEach
    void setUp() {
        limiter = new LoginAttemptLimiter();
        now = Instant.parse("2026-12-14T10:00:00Z");
        limiter.setClock(Clock.fixed(now, ZoneOffset.UTC));
    }

    private void fail(String email, int times) {
        for (int i = 0; i < times; i++) {
            limiter.recordFailure(email);
        }
    }

    @Test
    void allowsAttemptsBelowTheLimit() {
        fail("ana@raceflow.dev", LoginAttemptLimiter.MAX_FAILURES - 1);
        assertThatCode(() -> limiter.checkAllowed("ana@raceflow.dev")).doesNotThrowAnyException();
    }

    @Test
    void locksAccountAtTheLimitIgnoringCaseAndSpaces() {
        fail("ana@raceflow.dev", LoginAttemptLimiter.MAX_FAILURES);
        assertThatThrownBy(() -> limiter.checkAllowed(" ANA@raceflow.dev "))
                .isInstanceOf(TooManyLoginAttemptsException.class);
    }

    @Test
    void lockDoesNotAffectOtherAccounts() {
        fail("ana@raceflow.dev", LoginAttemptLimiter.MAX_FAILURES);
        assertThatCode(() -> limiter.checkAllowed("juan@raceflow.dev")).doesNotThrowAnyException();
    }

    @Test
    void lockExpiresAfterTheWindow() {
        fail("ana@raceflow.dev", LoginAttemptLimiter.MAX_FAILURES);
        limiter.setClock(Clock.fixed(now.plus(LoginAttemptLimiter.WINDOW).plusSeconds(1), ZoneOffset.UTC));
        assertThatCode(() -> limiter.checkAllowed("ana@raceflow.dev")).doesNotThrowAnyException();
    }

    @Test
    void successClearsFailures() {
        fail("ana@raceflow.dev", LoginAttemptLimiter.MAX_FAILURES - 1);
        limiter.recordSuccess("ana@raceflow.dev");
        fail("ana@raceflow.dev", LoginAttemptLimiter.MAX_FAILURES - 1);
        assertThatCode(() -> limiter.checkAllowed("ana@raceflow.dev")).doesNotThrowAnyException();
    }
}
