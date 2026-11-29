-- Per-user token version. Each JWT carries the version it was issued with; a mismatch rejects the token.
ALTER TABLE identity_users ADD COLUMN token_version INTEGER NOT NULL DEFAULT 0;

-- Bumped in the database so that every writer (admin pages, seller approval, manual SQL) invalidates old tokens.
-- Re-enabling does not lower the version, so tokens issued before the account was disabled stay dead.
CREATE FUNCTION identity_bump_token_version() RETURNS trigger AS $$
BEGIN
    IF NEW.role IS DISTINCT FROM OLD.role OR (OLD.enabled AND NOT NEW.enabled) THEN
        NEW.token_version := OLD.token_version + 1;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_identity_users_token_version
    BEFORE UPDATE ON identity_users
    FOR EACH ROW EXECUTE FUNCTION identity_bump_token_version();

-- Chat history is read newest first, one page at a time.
CREATE INDEX idx_exchange_msg_conv_id ON exchange_chat_message(conversation_id, id);
