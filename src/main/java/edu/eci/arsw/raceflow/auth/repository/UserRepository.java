package edu.eci.arsw.raceflow.auth.repository;

import edu.eci.arsw.raceflow.auth.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** Spring Data repository for {@link User} rows. */
public interface UserRepository extends JpaRepository<User, Long> {

    /**
     * @param email the email to look up
     * @return the matching user, if any
     */
    Optional<User> findByEmail(String email);

    /**
     * Case-insensitive lookup for accounts stored before emails were
     * normalized to lower case. The oldest row wins if case variants exist.
     *
     * @param email the email to look up, in any case
     * @return the oldest matching user, if any
     */
    // lower() (not the UPPER() Spring derives for IgnoreCase) so the lookup
    // uses the ux_users_email_lower index instead of scanning users.
    @Query(value = "SELECT * FROM users WHERE lower(email) = lower(:email) ORDER BY id LIMIT 1",
            nativeQuery = true)
    Optional<User> findFirstByEmailIgnoreCaseOrderByIdAsc(@Param("email") String email);

    /**
     * Case-insensitive search by email or name substring, used by the
     * friend-search endpoint.
     *
     * @param email substring matched against email
     * @param name  substring matched against name (same value as {@code email})
     * @return at most 10 matches
     */
    List<User> findTop10ByEmailContainingIgnoreCaseOrNameContainingIgnoreCase(String email, String name);

    /**
     * @param email the email to check
     * @return {@code true} if a user with that email is already registered
     */
    @Query("SELECT COUNT(u) > 0 FROM User u WHERE lower(u.email) = lower(:email)")
    boolean existsByEmailIgnoreCase(@Param("email") String email);
}
