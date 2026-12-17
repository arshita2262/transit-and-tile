ALTER TABLE hotel ADD COLUMN weekend_mask INT NOT NULL DEFAULT 96;

CREATE TABLE pricing_rule (
    rule_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_type_id BIGINT NOT NULL,
    rule_kind VARCHAR(24) NOT NULL,
    label VARCHAR(100) NOT NULL,
    starts_on DATE NOT NULL,
    ends_before DATE NOT NULL,
    priority INT NOT NULL,
    rule_value DECIMAL(16,4) NOT NULL,
    coupon_code VARCHAR(32),
    minimum_nights INT NOT NULL DEFAULT 1,
    created_by BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    supersedes_id BIGINT,
    retired_at DATETIME(6),
    retired_by BIGINT,
    CONSTRAINT fk_price_rule_category FOREIGN KEY (room_type_id) REFERENCES room_type(room_type_id),
    CONSTRAINT fk_price_rule_creator FOREIGN KEY (created_by) REFERENCES users(user_id),
    CONSTRAINT fk_price_rule_retiring_actor FOREIGN KEY (retired_by) REFERENCES users(user_id),
    CONSTRAINT fk_price_rule_previous FOREIGN KEY (supersedes_id) REFERENCES pricing_rule(rule_id),
    CONSTRAINT chk_price_rule_window CHECK (starts_on < ends_before),
    CONSTRAINT chk_price_rule_value CHECK (rule_value >= 0),
    CONSTRAINT chk_price_rule_nights CHECK (minimum_nights > 0)
);
CREATE INDEX idx_price_rule_lookup ON pricing_rule (room_type_id, retired_at, starts_on, ends_before);

CREATE TABLE booking_price_line (
    booking_id BIGINT NOT NULL,
    line_number INT NOT NULL,
    line_kind VARCHAR(20) NOT NULL,
    stay_night DATE,
    label VARCHAR(160) NOT NULL,
    amount DECIMAL(14,2) NOT NULL,
    currency CHAR(3) NOT NULL,
    rule_id BIGINT,
    PRIMARY KEY (booking_id, line_number),
    CONSTRAINT fk_price_line_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id),
    CONSTRAINT fk_price_line_rule FOREIGN KEY (rule_id) REFERENCES pricing_rule(rule_id)
);

-- Preserve the actual historical amount. The details of an old sale are deliberately unknown.
INSERT INTO booking_price_line (booking_id,line_number,line_kind,label,amount,currency)
SELECT booking_id,1,'LEGACY_TOTAL','Historical booking total (breakdown unavailable)',total_amount,'INR'
FROM booking;
