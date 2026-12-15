package edu.eci.arsw.raceflow.auth.service;

import edu.eci.arsw.raceflow.auth.dto.AuthResponse;
import edu.eci.arsw.raceflow.auth.dto.LoginRequest;
import edu.eci.arsw.raceflow.auth.dto.RegisterRequest;
import edu.eci.arsw.raceflow.auth.dto.UserProfileResponse;
import edu.eci.arsw.raceflow.auth.entity.User;
import edu.eci.arsw.raceflow.auth.exception.EmailAlreadyExistsException;
import edu.eci.arsw.raceflow.auth.metrics.AuthMetrics;
import edu.eci.arsw.raceflow.auth.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Locale;

/** Implements registration and login: password hashing, JWT issuance, and metrics. */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final AuthMetrics authMetrics;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    /**
     * @param userRepository persistence for {@link User} rows
     * @param jwtService     issues and validates JWTs
     * @param authMetrics    records registration/login counters
     * @param loginAttemptLimiter locks an account after repeated failed logins
     */
    public AuthService(UserRepository userRepository, JwtService jwtService, AuthMetrics authMetrics,
                       LoginAttemptLimiter loginAttemptLimiter) {
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.authMetrics = authMetrics;
        this.loginAttemptLimiter = loginAttemptLimiter;
    }

    /**
     * Registers a new user: hashes the password with BCrypt, persists the
     * user, and issues a JWT.
     *
     * @param req registration payload
     * @return the issued token and basic profile
     * @throws EmailAlreadyExistsException if the email is already registered
     */
    public AuthResponse register(RegisterRequest req) {
        // Case variants of an address must not become separate accounts: other
        // services match invitations and friend requests ignoring case.
        String email = normalize(req.getEmail());
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new EmailAlreadyExistsException("Email already registered: " + req.getEmail());
        }

        User user = User.builder()
                .email(email)
                .passwordHash(passwordEncoder.encode(req.getPassword()))
                .name(req.getName())
                .sport(req.getSport())
                .build();
        try {
            // Flush now so a concurrent registration of the same address hits the
            // unique index here and maps to 409 instead of a 500 at commit time.
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // Only a duplicate address is the caller's fault; any other
            // integrity failure is a real error and must not look like a 409.
            if (userRepository.existsByEmailIgnoreCase(email)) {
                throw new EmailAlreadyExistsException("Email already registered: " + req.getEmail());
            }
            throw e;
        }

        authMetrics.recordRegistration();

        String token = jwtService.generateToken(user.getEmail(), user.getName());
        return AuthResponse.builder()
                .token(token)
                .email(user.getEmail())
                .name(user.getName())
                .build();
    }

    /**
     * Authenticates a user by verifying the password against the stored
     * BCrypt hash, and issues a fresh JWT on success.
     *
     * @param req login payload
     * @return the issued token and basic profile
     * @throws org.springframework.security.authentication.BadCredentialsException
     *         if the email is unknown or the password does not match
     * @throws edu.eci.arsw.raceflow.auth.exception.TooManyLoginAttemptsException
     *         if the account has too many recent failed logins
     */
    public AuthResponse login(LoginRequest req) {
        loginAttemptLimiter.checkAllowed(req.getEmail());
        // Exact match first; then ignore case, so accounts stored with capitals
        // before normalization still log in however the user types the address.
        User user = userRepository.findByEmail(req.getEmail())
                .or(() -> userRepository.findFirstByEmailIgnoreCaseOrderByIdAsc(normalize(req.getEmail())))
                .orElseThrow(() -> {
                    authMetrics.recordLoginFailure();
                    loginAttemptLimiter.recordFailure(req.getEmail());
                    return new BadCredentialsException("Invalid email or password");
                });

        if (!passwordEncoder.matches(req.getPassword(), user.getPasswordHash())) {
            authMetrics.recordLoginFailure();
            loginAttemptLimiter.recordFailure(req.getEmail());
            throw new BadCredentialsException("Invalid email or password");
        }

        loginAttemptLimiter.recordSuccess(req.getEmail());
        String token = jwtService.generateToken(user.getEmail(), user.getName());
        return AuthResponse.builder()
                .token(token)
                .email(user.getEmail())
                .name(user.getName())
                .build();
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * @param email the authenticated caller's email (from the JWT subject)
     * @return the caller's profile
     */
    public UserProfileResponse me(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new BadCredentialsException("User not found"));
        return UserProfileResponse.builder()
                .email(user.getEmail())
                .name(user.getName())
                .sport(user.getSport())
                .build();
    }
}
