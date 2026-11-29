-- Many-to-many roles. identity_user_roles becomes the only place an account's roles are stored:
-- identity_users.role is copied into it and dropped. This is not readable by earlier application versions.
CREATE TABLE identity_roles (
    name VARCHAR(20) PRIMARY KEY,
    CONSTRAINT chk_identity_roles_name CHECK (name IN ('BUYER', 'SELLER', 'ADMIN'))
);
INSERT INTO identity_roles(name) VALUES ('BUYER'), ('SELLER'), ('ADMIN');

CREATE TABLE identity_user_roles (
    user_id BIGINT NOT NULL REFERENCES identity_users(id) ON DELETE CASCADE,
    role_name VARCHAR(20) NOT NULL REFERENCES identity_roles(name),
    PRIMARY KEY (user_id, role_name)
);
CREATE INDEX idx_identity_user_roles_role ON identity_user_roles(role_name);

-- BUYER stays BUYER. A SELLER keeps buying, so it receives BUYER and SELLER. ADMIN stays ADMIN only.
INSERT INTO identity_user_roles(user_id, role_name) SELECT id, role FROM identity_users;
INSERT INTO identity_user_roles(user_id, role_name) SELECT id, 'BUYER' FROM identity_users WHERE role = 'SELLER';

-- Never drop the old column while an account would be left without a role.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM identity_users u
               WHERE NOT EXISTS (SELECT 1 FROM identity_user_roles r WHERE r.user_id = u.id)) THEN
        RAISE EXCEPTION 'role migration left an account without a role';
    END IF;
END;
$$;

-- Replaces the V17 function: disabling still raises the token version here, and no writer can lower it.
CREATE OR REPLACE FUNCTION identity_bump_token_version() RETURNS trigger AS $$
BEGIN
    IF OLD.enabled AND NOT NEW.enabled THEN
        NEW.token_version := OLD.token_version + 1;
    ELSIF NEW.token_version < OLD.token_version THEN
        NEW.token_version := OLD.token_version;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

ALTER TABLE identity_users DROP COLUMN role;

-- Any granted, removed or rewritten role invalidates the account's earlier tokens, whoever writes it.
-- Created after the copy above, so the upgrade itself signs nobody out.
CREATE FUNCTION identity_bump_token_version_on_role_change() RETURNS trigger AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        UPDATE identity_users SET token_version = token_version + 1 WHERE id = OLD.user_id;
    END IF;
    IF TG_OP = 'INSERT' THEN
        UPDATE identity_users SET token_version = token_version + 1 WHERE id = NEW.user_id;
    ELSIF TG_OP = 'UPDATE' AND NEW.user_id <> OLD.user_id THEN
        UPDATE identity_users SET token_version = token_version + 1 WHERE id = NEW.user_id;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_identity_user_roles_token_version
    AFTER INSERT OR UPDATE OR DELETE ON identity_user_roles
    FOR EACH ROW EXECUTE FUNCTION identity_bump_token_version_on_role_change();
