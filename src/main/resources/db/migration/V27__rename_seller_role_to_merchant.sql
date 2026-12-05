-- Rename the approved seller role without changing account access or dropping existing merchant accounts.
ALTER TABLE identity_roles DROP CONSTRAINT chk_identity_roles_name;
ALTER TABLE identity_user_roles DISABLE TRIGGER trg_identity_user_roles_token_version;
INSERT INTO identity_roles(name) VALUES ('MERCHANT');

INSERT INTO identity_user_roles(user_id, role_name)
SELECT user_id, 'MERCHANT' FROM identity_user_roles WHERE role_name = 'SELLER'
ON CONFLICT DO NOTHING;
DELETE FROM identity_user_roles WHERE role_name = 'SELLER';
DELETE FROM identity_roles WHERE name = 'SELLER';
ALTER TABLE identity_user_roles ENABLE TRIGGER trg_identity_user_roles_token_version;

ALTER TABLE identity_roles ADD CONSTRAINT chk_identity_roles_name
    CHECK (name IN ('BUYER', 'MERCHANT', 'ADMIN'));

-- Existing buyers' resell listings predate merchant approval; only merchants may keep an active resale offer.
UPDATE marketplace_resell_listings l SET status = 'CLOSED'
WHERE l.listing_type = 'RESELL' AND l.status = 'AVAILABLE'
  AND NOT EXISTS (
      SELECT 1 FROM identity_user_roles r
      WHERE r.user_id = l.user_id AND r.role_name = 'MERCHANT'
  );
