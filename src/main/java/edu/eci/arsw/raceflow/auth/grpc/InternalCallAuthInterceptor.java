package edu.eci.arsw.raceflow.auth.grpc;

import edu.eci.arsw.raceflow.auth.service.JwtService;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.springframework.stereotype.Component;

/**
 * Rejects every gRPC call that does not carry a valid internal service token
 * ({@code authorization: Bearer <jwt>} with {@code scope=internal-grpc}), so
 * only peers holding the shared JWT secret can read user profiles.
 */
@Component
public class InternalCallAuthInterceptor implements ServerInterceptor {

    static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String BEARER = "Bearer ";

    private final JwtService jwtService;

    /** @param jwtService verifies the internal service token */
    public InternalCallAuthInterceptor(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    public <Q, R> ServerCall.Listener<Q> interceptCall(
            ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
        String header = headers.get(AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER)
                || !jwtService.isInternalServiceToken(header.substring(BEARER.length()))) {
            call.close(Status.UNAUTHENTICATED.withDescription("Missing or invalid internal service token"),
                    new Metadata());
            return new ServerCall.Listener<>() { };
        }
        return next.startCall(call, headers);
    }
}
