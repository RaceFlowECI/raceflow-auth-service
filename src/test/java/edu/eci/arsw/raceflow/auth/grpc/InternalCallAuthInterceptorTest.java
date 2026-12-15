package edu.eci.arsw.raceflow.auth.grpc;

import edu.eci.arsw.raceflow.auth.entity.User;
import edu.eci.arsw.raceflow.auth.repository.UserRepository;
import edu.eci.arsw.raceflow.auth.service.JwtService;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs the real interceptor in front of the real service over an in-process channel. */
class InternalCallAuthInterceptorTest {

    private static final String SECRET = "test-only-jwt-secret-not-used-anywhere-else-0000000000";

    private final JwtService jwtService = new JwtService(SECRET, 3_600_000L);
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        UserRepository repo = Mockito.mock(UserRepository.class);
        Mockito.when(repo.findByEmail("ana@raceflow.dev")).thenReturn(Optional.of(
                User.builder().email("ana@raceflow.dev").name("Ana").sport("running").build()));
        String name = "internal-auth-" + System.nanoTime();
        server = InProcessServerBuilder.forName(name).directExecutor()
                .addService(ServerInterceptors.intercept(new UserProfileGrpcService(repo),
                        new InternalCallAuthInterceptor(jwtService)))
                .build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        channel.shutdownNow().awaitTermination(2, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(2, TimeUnit.SECONDS);
    }

    private ProfileResponse call(String authorization) {
        UserProfileServiceGrpc.UserProfileServiceBlockingStub stub = UserProfileServiceGrpc.newBlockingStub(channel);
        if (authorization != null) {
            Metadata md = new Metadata();
            md.put(InternalCallAuthInterceptor.AUTHORIZATION, authorization);
            stub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(md));
        }
        return stub.getProfile(ProfileRequest.newBuilder().setEmail("ana@raceflow.dev").build());
    }

    private static String internalToken(String secret, long ttlMs) {
        Date now = new Date();
        return Jwts.builder().subject("realtime-service")
                .claim(JwtService.INTERNAL_SCOPE_CLAIM, JwtService.INTERNAL_GRPC_SCOPE)
                .issuedAt(now).expiration(new Date(now.getTime() + ttlMs))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }

    private static void assertUnauthenticated(Runnable r) {
        assertThatThrownBy(r::run).isInstanceOf(StatusRuntimeException.class)
                .extracting(e -> ((StatusRuntimeException) e).getStatus().getCode())
                .isEqualTo(Status.Code.UNAUTHENTICATED);
    }

    @Test
    void callWithoutTokenIsRejected() {
        assertUnauthenticated(() -> call(null));
    }

    @Test
    void userTokenIsRejected() {
        String userToken = jwtService.generateToken("ana@raceflow.dev", "Ana");
        assertUnauthenticated(() -> call("Bearer " + userToken));
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String forged = internalToken("another-secret-another-secret-another-secret-00", 60_000);
        assertUnauthenticated(() -> call("Bearer " + forged));
    }

    @Test
    void expiredInternalTokenIsRejected() {
        String expired = internalToken(SECRET, -60_000);
        assertUnauthenticated(() -> call("Bearer " + expired));
    }

    @Test
    void validInternalTokenGetsTheProfile() {
        ProfileResponse response = call("Bearer " + internalToken(SECRET, 60_000));
        assertThat(response.getFound()).isTrue();
        assertThat(response.getName()).isEqualTo("Ana");
    }
}
