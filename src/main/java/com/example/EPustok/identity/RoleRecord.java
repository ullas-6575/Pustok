package com.example.EPustok.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * A row of identity_roles. The three rows are created by Flyway and never change; accounts are linked to them
 * through identity_user_roles. Code outside this package works with {@link Role}.
 */
@Entity
@Immutable
@Table(name = "identity_roles")
class RoleRecord {
    @Id
    @Column(name = "name", nullable = false, length = 20)
    private String name;

    protected RoleRecord() {}

    RoleRecord(Role role) { this.name = role.name(); }

    String getName() { return name; }

    Role role() { return Role.valueOf(getName()); }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof RoleRecord record && getName().equals(record.getName());
    }

    @Override
    public int hashCode() { return getName().hashCode(); }
}
