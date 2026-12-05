package com.example.EPustok.demo;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.EPustok.identity.RegistrationService;
import com.example.EPustok.identity.UserRepository;
import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

class DemoDatabaseGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://localhost:5432/pustok",
            "jdbc:postgresql://localhost/pustok",
            "jdbc:postgresql://LOCALHOST:5433/pustok",
            "jdbc:postgresql://127.0.0.1:5432/pustok",
            "jdbc:postgresql://db:5432/pustok",
            "jdbc:postgresql://localhost:32768/test?loggerLevel=OFF",
            "jdbc:postgresql://localhost:5432/pustok?sslmode=disable&ApplicationName=demo",
            "jdbc:postgresql://localhost:5432,127.0.0.1:5433/pustok"})
    void acceptsLocalDatabases(String url) {
        assertTrue(DemoDatabaseGuard.isLocal(url), url);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "jdbc:postgresql://aws-1-ap-southeast-1.pooler.supabase.com:5432/postgres?sslmode=require",
            "jdbc:postgresql://dpg-abc123-a:5432/pustok",
            "jdbc:postgresql://10.0.0.5:5432/pustok",
            "jdbc:postgresql://localhost.example.com:5432/pustok",
            "jdbc:postgresql://db.example.com:5432/pustok",
            "jdbc:postgresql://dbserver:5432/pustok",
            "jdbc:postgresql://127.0.0.10:5432/pustok",
            "jdbc:postgresql://localhost:5432@example.com/pustok",
            "jdbc:postgresql://user@example.com:5432/localhost",
            "jdbc:postgresql://localhost:5432,example.com:5432/pustok",
            "jdbc:postgresql://localhost:5432,/pustok",
            "jdbc:postgresql://example.com:5432/pustok?ApplicationName=localhost",
            "jdbc:postgresql://localhost:5432/pustok?PGHOST=example.com",
            "jdbc:postgresql://localhost:5432/pustok?host=example.com",
            "jdbc:postgresql://localhost:5432/pustok?service=production",
            "jdbc:postgresql://localhost:5432/pustok?socketFactory=x.Y",
            "jdbc:postgresql://localhost:5432/pustok?sslmode=require&PG%48OST=example.com",
            "jdbc:postgresql:///pustok",
            "jdbc:postgresql:pustok",
            "jdbc:postgresql://localhost",
            "jdbc:mysql://localhost:3306/pustok"})
    void refusesEverythingElse(String url) {
        assertFalse(DemoDatabaseGuard.isLocal(url), String.valueOf(url));
        assertThrows(IllegalStateException.class, () -> DemoDatabaseGuard.requireLocal(url));
    }

    /** The seeder itself: a hosted database is refused before any transaction, query or service call. */
    @Test void theSeederWritesNothingToAHostedDatabase() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getURL()).thenReturn("jdbc:postgresql://aws-1.pooler.supabase.com:5432/postgres");
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        EntityManager entityManager = mock(EntityManager.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UserRepository users = mock(UserRepository.class);
        RegistrationService registration = mock(RegistrationService.class);
        var seeder = new DemoDataSeeder(dataSource, transactions, entityManager, jdbc, users, registration, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, "");

        var refused = assertThrows(IllegalStateException.class, () -> seeder.run(new DefaultApplicationArguments()));

        assertFalse(refused.getMessage().contains("supabase"), "the message must not repeat the URL");
        verifyNoInteractions(transactions, entityManager, jdbc, users, registration);
    }
}
