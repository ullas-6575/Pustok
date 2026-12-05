package com.example.EPustok.identity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "identity_users", uniqueConstraints = @UniqueConstraint(name = "uk_identity_users_email", columnNames = "email"))
public class User {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 120)
    private String name;
    @Column(nullable = false, length = 254)
    private String email;
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;
    /** The account's roles, stored only in identity_user_roles. Loaded with the account. */
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "identity_user_roles",
            joinColumns = @JoinColumn(name = "user_id", nullable = false),
            inverseJoinColumns = @JoinColumn(name = "role_name", nullable = false))
    @BatchSize(size = 100)
    private Set<RoleRecord> roleRecords = new HashSet<>();
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    /**
     * Maintained by the database (V17, V21): it rises when a role is granted or removed, when the account is disabled
     * and when the account is signed out everywhere.
     */
    @Column(name = "token_version", nullable = false, insertable = false, updatable = false)
    private int tokenVersion;

    protected User() {}
    /** A new account holds BUYER. */
    public User(String name, String email, String passwordHash) {
        this.name = name; this.email = email; this.passwordHash = passwordHash;
        grantRole(Role.BUYER);
    }
    public Long getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    /** A read-only copy, in the order the {@link Role} constants are declared. */
    public Set<Role> getRoles() {
        EnumSet<Role> roles = EnumSet.noneOf(Role.class);
        roleRecords.forEach(record -> roles.add(record.role()));
        return Collections.unmodifiableSet(roles);
    }
    public boolean hasRole(Role role) { return getRoles().contains(role); }
    /** A buyer that is neither a merchant nor an admin: the only kind that may apply to become a merchant. */
    public boolean isBuyerOnly() { return getRoles().equals(EnumSet.of(Role.BUYER)); }
    public boolean isEnabled() { return enabled; }
    public int getTokenVersion() { return tokenVersion; }
    public void grantRole(Role role) { roleRecords.add(new RoleRecord(role)); }
    public void revokeRole(Role role) { roleRecords.removeIf(record -> record.role() == role); }
    /** Makes the account hold exactly these roles. Rows for roles it keeps are left untouched. */
    public void replaceRoles(Set<Role> roles) {
        roleRecords.removeIf(record -> !roles.contains(record.role()));
        roles.forEach(this::grantRole);
    }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
