package edu.eci.arsw.raceflow.auth.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/** A registered athlete: credentials plus the profile data other services resolve by email. */
@Entity
@Table(name = "users")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    @Column(nullable = false)
    private String name;

    private String sport;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    /**
     * Proof of the data-processing authorization (Decreto 1377 de 2013, art. 9):
     * when the athlete accepted and which version of the legal texts. Null for
     * accounts created before consent was recorded.
     */
    @Column(updatable = false)
    private LocalDateTime legalAcceptedAt;

    @Column(updatable = false, length = 10)
    private String legalVersion;
}
