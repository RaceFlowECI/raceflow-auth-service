package edu.eci.arsw.raceflow.auth.integration;

import edu.eci.arsw.raceflow.auth.dto.AuthResponse;
import edu.eci.arsw.raceflow.auth.dto.LoginRequest;
import edu.eci.arsw.raceflow.auth.dto.RegisterRequest;
import edu.eci.arsw.raceflow.auth.config.EmailIndexInitializer;
import edu.eci.arsw.raceflow.auth.entity.User;
import edu.eci.arsw.raceflow.auth.exception.EmailAlreadyExistsException;
import edu.eci.arsw.raceflow.auth.repository.UserRepository;
import edu.eci.arsw.raceflow.auth.service.AuthService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test against a real PostgreSQL instance in Docker (Testcontainers),
 * not the fast H2 in-memory database the rest of the suite uses. Exercises the
 * full register/login flow -- password hashing, unique-email constraint, JWT
 * issuance -- with the exact database engine used in production.
 */
@Testcontainers
@SpringBootTest
class AuthPostgresIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("auth")
            .withUsername("raceflow")
            .withPassword("secret");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        // src/test/resources/application.yml hardcodes the H2 driver for the rest of the
        // (fast, brokerless) suite -- override it here too, not just the URL, or Hibernate
        // tries to speak H2's dialect over a Postgres connection and fails to boot.
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);

        // This test's @DynamicPropertySource forces a fresh (non-cached) Spring context,
        // which can run concurrently in the same JVM as AuthApplicationTests' context --
        // both would otherwise try to bind GrpcServerLifecycle's gRPC server to the same
        // fixed port 9090 and fail with "Address already in use".
        registry.add("grpc.server.port", () -> "9091");
    }

    @Autowired
    private AuthService authService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmailIndexInitializer emailIndexInitializer;

    @Test
    void caseInsensitiveLookupsUseTheLowerEmailIndex() {
        // Enough rows and fresh statistics for the planner to pick an index on
        // its own; on a tiny table it may legitimately prefer another plan.
        jdbcTemplate.execute("INSERT INTO users (email, password_hash, name) "
                + "SELECT 'bulk' || g || '@raceflow.dev', 'x', 'Bulk' FROM generate_series(1, 5000) g");
        jdbcTemplate.execute("ANALYZE users");
        try {
            for (String query : new String[] {
                    "SELECT * FROM users WHERE lower(email) = lower('bulk42@raceflow.dev') ORDER BY id LIMIT 1",
                    "SELECT COUNT(*) > 0 FROM users WHERE lower(email) = lower('bulk42@raceflow.dev')"}) {
                String plan = String.join("\n", jdbcTemplate.queryForList("EXPLAIN " + query, String.class));
                assertTrue(plan.contains("ux_users_email_lower"), plan);
            }
        } finally {
            jdbcTemplate.update("DELETE FROM users WHERE email LIKE 'bulk%@raceflow.dev'");
        }
    }

    @Test
    void initializerRebuildsAnIndexLeftInvalidByAFailedBuild() {
        jdbcTemplate.execute("UPDATE pg_index SET indisvalid = false WHERE indexrelid = 'ux_users_email_lower'::regclass");

        emailIndexInitializer.run(null);

        Boolean valid = jdbcTemplate.queryForObject(
                "SELECT indisvalid FROM pg_index WHERE indexrelid = 'ux_users_email_lower'::regclass", Boolean.class);
        assertEquals(true, valid);
    }

    @Test
    void shouldRegisterAndLoginAgainstRealPostgres() {
        RegisterRequest register = new RegisterRequest();
        register.setEmail("integration@raceflow.dev");
        register.setPassword("Sup3rSecret");
        register.setName("Integration Test");
        register.setAcceptedLegal(true);
        register.setLegalVersion("2026-12-14");

        AuthResponse registered = authService.register(register);
        assertNotNull(registered.getToken());
        assertEquals("integration@raceflow.dev", registered.getEmail());

        LoginRequest login = new LoginRequest();
        login.setEmail("integration@raceflow.dev");
        login.setPassword("Sup3rSecret");

        AuthResponse loggedIn = authService.login(login);
        assertNotNull(loggedIn.getToken());
        assertEquals("integration@raceflow.dev", loggedIn.getEmail());
    }

    @Test
    void shouldRejectDuplicateEmailAgainstRealPostgres() {
        RegisterRequest first = new RegisterRequest();
        first.setEmail("duplicate@raceflow.dev");
        first.setPassword("Sup3rSecret");
        first.setName("First");
        first.setAcceptedLegal(true);
        first.setLegalVersion("2026-12-14");
        authService.register(first);

        RegisterRequest second = new RegisterRequest();
        second.setEmail("duplicate@raceflow.dev");
        second.setPassword("Other1234");
        second.setName("Second");
        second.setAcceptedLegal(true);
        second.setLegalVersion("2026-12-14");

        assertThrows(EmailAlreadyExistsException.class, () -> authService.register(second));
    }

    @Test
    void uniqueIndexRejectsCaseVariantsOfTheSameEmail() {
        userRepository.saveAndFlush(User.builder()
                .email("Case@RaceFlow.dev").passwordHash("x").name("Upper").build());

        User caseVariant = User.builder()
                .email("case@raceflow.dev").passwordHash("x").name("Lower").build();

        assertThrows(DataIntegrityViolationException.class, () -> userRepository.saveAndFlush(caseVariant));
    }

    @Test
    void shouldLoginLegacyMixedCaseAccountAgainstRealPostgres() {
        userRepository.saveAndFlush(User.builder()
                .email("Legacy@RaceFlow.dev")
                .passwordHash(new BCryptPasswordEncoder().encode("Sup3rSecret"))
                .name("Legacy").build());

        LoginRequest login = new LoginRequest();
        login.setEmail("legacy@raceflow.dev");
        login.setPassword("Sup3rSecret");

        assertNotNull(authService.login(login).getToken());
    }

    @Test
    void shouldRejectLoginWithWrongPasswordAgainstRealPostgres() {
        RegisterRequest register = new RegisterRequest();
        register.setEmail("wrongpass@raceflow.dev");
        register.setPassword("Correct123");
        register.setName("Wrong Pass");
        register.setAcceptedLegal(true);
        register.setLegalVersion("2026-12-14");
        authService.register(register);

        LoginRequest login = new LoginRequest();
        login.setEmail("wrongpass@raceflow.dev");
        login.setPassword("Incorrect999");

        assertThrows(BadCredentialsException.class, () -> authService.login(login));
    }
}
