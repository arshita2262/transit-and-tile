ALTER TABLE users ADD COLUMN session_epoch BIGINT NOT NULL DEFAULT 0;

CREATE TABLE capacity_period (
    capacity_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_type_id BIGINT NOT NULL,
    effective_from DATE NOT NULL,
    units INT NOT NULL,
    actor_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_capacity_room FOREIGN KEY (room_type_id) REFERENCES room_type(room_type_id),
    CONSTRAINT fk_capacity_actor FOREIGN KEY (actor_id) REFERENCES users(user_id),
    CONSTRAINT uk_capacity_date UNIQUE (room_type_id, effective_from),
    CONSTRAINT chk_capacity_units CHECK (units > 0)
);

CREATE TABLE inventory_block (
    block_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_type_id BIGINT NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    units INT NOT NULL,
    reason VARCHAR(300) NOT NULL,
    actor_id BIGINT NOT NULL,
    release_from DATE,
    released_at DATETIME(6),
    released_by BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_block_room FOREIGN KEY (room_type_id) REFERENCES room_type(room_type_id),
    CONSTRAINT fk_block_actor FOREIGN KEY (actor_id) REFERENCES users(user_id),
    CONSTRAINT fk_block_release_actor FOREIGN KEY (released_by) REFERENCES users(user_id),
    CONSTRAINT chk_block_units CHECK (units > 0),
    CONSTRAINT chk_block_dates CHECK (start_date < end_date),
    CONSTRAINT chk_block_release CHECK (release_from IS NULL OR release_from BETWEEN start_date AND end_date)
);
CREATE INDEX idx_block_interval ON inventory_block (room_type_id, start_date, end_date);

CREATE TABLE audit_log (
    audit_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor_id BIGINT NOT NULL,
    action VARCHAR(64) NOT NULL,
    resource VARCHAR(40) NOT NULL,
    resource_key VARCHAR(80) NOT NULL,
    before_after TEXT NOT NULL,
    reason VARCHAR(300) NOT NULL,
    trace_id VARCHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_audit_actor FOREIGN KEY (actor_id) REFERENCES users(user_id)
);
CREATE INDEX idx_audit_resource ON audit_log (resource, resource_key, created_at);
CREATE INDEX idx_audit_actor ON audit_log (actor_id, created_at);

CREATE TABLE catalog_media (
    media_key VARCHAR(64) PRIMARY KEY,
    content_type VARCHAR(32) NOT NULL,
    encoded_image MEDIUMBLOB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
