package edu.eci.arsw.raceflow.auth.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Creates a unique index on {@code lower(email)} so two case variants of one
 * address can never both be stored, even under concurrent registrations.
 * Hibernate's {@code ddl-auto: update} cannot create expression indexes, so
 * this runs at startup. PostgreSQL only; other databases are skipped.
 *
 * <p>If existing rows already collide (accounts created before emails were
 * normalized), index creation fails: the service still starts and logs a
 * warning so the duplicates can be merged by hand.
 */
@Component
public class EmailIndexInitializer implements ApplicationRunner {

    // CONCURRENTLY: on an existing table a plain build would block writes to
    // users (and registrations on other instances) for the whole build. It
    // cannot run in a transaction; the pool's connections autocommit.
    static final String CREATE_INDEX_SQL =
            "CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS ux_users_email_lower ON users (lower(email))";

    // A failed concurrent build leaves an INVALID index that IF NOT EXISTS
    // would keep forever; drop it so the next start rebuilds it.
    static final String INVALID_INDEX_SQL =
            "SELECT COUNT(*) FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid "
            + "WHERE c.relname = 'ux_users_email_lower' AND NOT i.indisvalid";
    static final String DROP_INDEX_SQL = "DROP INDEX CONCURRENTLY IF EXISTS ux_users_email_lower";

    private static final Logger log = LoggerFactory.getLogger(EmailIndexInitializer.class);

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    public EmailIndexInitializer(DataSource dataSource) {
        this.dataSource = dataSource;
        this.jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!isPostgres()) {
            return;
        }
        try {
            Integer invalid = jdbcTemplate.queryForObject(INVALID_INDEX_SQL, Integer.class);
            if (invalid != null && invalid > 0) {
                log.warn("Dropping invalid index ux_users_email_lower left by a failed build");
                jdbcTemplate.execute(DROP_INDEX_SQL);
            }
            jdbcTemplate.execute(CREATE_INDEX_SQL);
        } catch (DataAccessException e) {
            log.warn("Could not create unique index on lower(email); "
                    + "check users for case-variant duplicate emails", e);
        }
    }

    private boolean isPostgres() {
        try (Connection connection = dataSource.getConnection()) {
            return "PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            log.warn("Could not read database product name; skipping email index", e);
            return false;
        }
    }
}
