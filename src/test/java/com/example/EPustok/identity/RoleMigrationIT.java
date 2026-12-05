package com.example.EPustok.identity;

import com.example.EPustok.support.PostgresIT;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.junit.jupiter.api.Assertions.*;

/** Upgrades a V20 database, preserving accounts while moving old SELLER roles to MERCHANT. */
class RoleMigrationIT extends PostgresIT {

    @Autowired JdbcConnectionDetails database;

    private final String schema = "roles_" + UUID.randomUUID().toString().replace("-", "");
    private SingleConnectionDataSource source;
    private JdbcTemplate db;

    private long buyer;
    private long seller;
    private long admin;
    private long disabled;

    private void migrate(String target) {
        Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").target(target).load().migrate();
    }

    @BeforeEach void upgradeADatabaseWithData() {
        source = new SingleConnectionDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword(), true);
        migrate("20");
        db = new JdbcTemplate(source);
        db.execute("SET search_path TO " + schema);
        buyer = user("buyer", "BUYER");
        seller = user("seller", "SELLER");
        admin = user("admin", "ADMIN");
        disabled = user("disabled", "SELLER");
        db.update("INSERT INTO seller_profile(id,shop_name,phone,address,status) VALUES (?,'s','1','d','APPROVED')", seller);
        db.update("UPDATE identity_users SET enabled=FALSE WHERE id=?", disabled);
        db.update("UPDATE identity_users SET token_version=7 WHERE id=?", buyer);

        migrate("27");
    }

    @AfterEach void dropSchema() {
        db.execute("DROP SCHEMA " + schema + " CASCADE");
        source.destroy();
    }

    @Test void everyAccountKeepsItsAccessAndSellersAlsoHoldBuyer() {
        assertEquals(List.of("BUYER"), roles(buyer));
        assertEquals(List.of("BUYER", "MERCHANT"), roles(seller));
        assertEquals(List.of("ADMIN"), roles(admin));
        assertEquals(List.of("BUYER", "MERCHANT"), roles(disabled));
        assertEquals(List.of("ADMIN", "BUYER", "MERCHANT"),
                db.queryForList("SELECT name FROM identity_roles ORDER BY name", String.class));
        assertEquals(4, db.queryForObject("SELECT COUNT(*) FROM identity_users", Integer.class));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM seller_profile WHERE status='APPROVED'", Integer.class));
    }

    @Test void theOldColumnIsGoneSoThereIsOneSourceOfTruth() {
        assertEquals(0, db.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=? AND table_name='identity_users' AND column_name='role'",
                Integer.class, schema));
    }

    @Test void theUpgradeItselfSignsNobodyOut() {
        assertEquals(7, version(buyer));
        assertEquals(0, version(seller));
        assertEquals(0, version(admin));
        assertEquals(1, version(disabled));
        assertFalse(db.queryForObject("SELECT enabled FROM identity_users WHERE id=?", Boolean.class, disabled));
    }

    @Test void everyRoleChangeRaisesOnlyThatAccountsTokenVersion() {
        db.update("INSERT INTO identity_user_roles(user_id,role_name) VALUES (?,'MERCHANT')", buyer);
        assertEquals(8, version(buyer), "grant");
        db.update("DELETE FROM identity_user_roles WHERE user_id=? AND role_name='MERCHANT'", buyer);
        assertEquals(9, version(buyer), "removal");
        db.update("UPDATE identity_user_roles SET role_name='MERCHANT' WHERE user_id=?", buyer);
        assertEquals(10, version(buyer), "rewrite");
        assertEquals(0, version(seller));
        // Moving a row between accounts changes both.
        db.update("UPDATE identity_user_roles SET user_id=? WHERE user_id=? AND role_name='MERCHANT'", admin, seller);
        assertEquals(1, version(seller));
        assertEquals(1, version(admin));
    }

    @Test void disablingStillRaisesTheVersionAndNoWriterCanLowerIt() {
        db.update("UPDATE identity_users SET enabled=FALSE WHERE id=?", seller);
        assertEquals(1, version(seller));
        db.update("UPDATE identity_users SET enabled=TRUE WHERE id=?", seller);
        assertEquals(1, version(seller));
        db.update("UPDATE identity_users SET token_version=0 WHERE id=?", buyer);
        assertEquals(7, version(buyer));
        db.update("UPDATE identity_users SET token_version=token_version+1 WHERE id=?", buyer);
        assertEquals(8, version(buyer), "sign out everywhere");
    }

    @Test void theJoinTableOnlyHoldsKnownRolesOnce() {
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("INSERT INTO identity_user_roles(user_id,role_name) VALUES (?,'ROOT')", buyer));
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("INSERT INTO identity_user_roles(user_id,role_name) VALUES (?,'BUYER')", buyer));
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("INSERT INTO identity_roles(name) VALUES ('ROOT')"));
    }

    @Test void deletingAnAccountRemovesItsRoleRows() {
        db.update("DELETE FROM identity_users WHERE id=?", buyer);
        assertEquals(List.of(), roles(buyer));
        assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM identity_roles", Integer.class));
    }

    private long user(String name, String role) {
        return db.queryForObject(
                "INSERT INTO identity_users(name,email,password_hash,role) VALUES (?,?,'x',?) RETURNING id",
                Long.class, name, name + "@example.com", role);
    }

    private List<String> roles(long user) {
        return db.queryForList("SELECT role_name FROM identity_user_roles WHERE user_id=? ORDER BY role_name",
                String.class, user);
    }

    private int version(long user) {
        return db.queryForObject("SELECT token_version FROM identity_users WHERE id=?", Integer.class, user);
    }
}
