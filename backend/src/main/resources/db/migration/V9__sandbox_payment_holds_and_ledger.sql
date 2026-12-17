-- Historic and non-payment stays keep a NULL hold, with no generated payment or invoice rows.
ALTER TABLE booking ADD COLUMN hold_expires_at DATETIME(6);
CREATE INDEX idx_checkout_room_hold ON booking(room_type_id,status,hold_expires_at);
CREATE INDEX idx_checkout_due_hold ON booking(status,hold_expires_at,booking_id);
CREATE INDEX idx_stay_event_confirmed ON booking_status_history(booking_id,to_status,event_at);

CREATE TABLE sandbox_payment_order (
    order_id CHAR(36) PRIMARY KEY,
    booking_id BIGINT NOT NULL,
    amount_minor BIGINT NOT NULL,
    currency CHAR(3) NOT NULL,
    capture_state VARCHAR(24) NOT NULL,
    capture_attempt_id CHAR(36),
    captured_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_sandbox_booking_order UNIQUE (booking_id),
    CONSTRAINT fk_sandbox_order_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id),
    CONSTRAINT chk_sandbox_order_amount CHECK (amount_minor>=0),
    CONSTRAINT chk_sandbox_order_currency CHECK (currency='INR')
);
CREATE TABLE sandbox_payment_attempt (
    attempt_id CHAR(36) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    ordinal INT NOT NULL,
    attempt_state VARCHAR(24) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    checked_at DATETIME(6),
    CONSTRAINT uk_sandbox_order_attempt UNIQUE (order_id,ordinal),
    CONSTRAINT fk_sandbox_attempt_order FOREIGN KEY (order_id) REFERENCES sandbox_payment_order(order_id)
);
CREATE INDEX idx_sandbox_attempt_check ON sandbox_payment_attempt(attempt_state,checked_at);
CREATE TABLE sandbox_provider_result (
    attempt_id CHAR(36) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    merchant_id VARCHAR(32) NOT NULL,
    amount_minor BIGINT NOT NULL,
    currency CHAR(3) NOT NULL,
    result_state VARCHAR(24) NOT NULL,
    changed_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_sandbox_provider_attempt FOREIGN KEY (attempt_id) REFERENCES sandbox_payment_attempt(attempt_id)
);
CREATE TABLE sandbox_provider_capture (
    order_id CHAR(36) PRIMARY KEY,
    attempt_id CHAR(36) NOT NULL,
    CONSTRAINT uk_sandbox_one_provider_capture UNIQUE (attempt_id),
    CONSTRAINT fk_sandbox_provider_capture_order FOREIGN KEY (order_id) REFERENCES sandbox_payment_order(order_id),
    CONSTRAINT fk_sandbox_provider_capture_attempt FOREIGN KEY (attempt_id) REFERENCES sandbox_provider_result(attempt_id)
);
CREATE TABLE sandbox_payment_event (
    event_id VARCHAR(96) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    attempt_id CHAR(36) NOT NULL,
    result_state VARCHAR(24) NOT NULL,
    evidence_hash CHAR(64) NOT NULL,
    received_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_sandbox_event_order FOREIGN KEY (order_id) REFERENCES sandbox_payment_order(order_id),
    CONSTRAINT fk_sandbox_event_attempt FOREIGN KEY (attempt_id) REFERENCES sandbox_payment_attempt(attempt_id)
);
CREATE TABLE sandbox_refund (
    refund_id CHAR(36) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    purpose VARCHAR(24) NOT NULL,
    amount_minor BIGINT NOT NULL,
    refund_state VARCHAR(24) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6) NOT NULL,
    last_result VARCHAR(40),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_sandbox_refund_order FOREIGN KEY (order_id) REFERENCES sandbox_payment_order(order_id),
    CONSTRAINT uk_sandbox_refund_purpose UNIQUE (order_id,purpose),
    CONSTRAINT chk_sandbox_refund_amount CHECK (amount_minor>0)
);
CREATE INDEX idx_sandbox_refund_due ON sandbox_refund(refund_state,next_attempt_at);
CREATE TABLE sandbox_provider_refund (
    refund_id CHAR(36) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    amount_minor BIGINT NOT NULL,
    currency CHAR(3) NOT NULL,
    merchant_id VARCHAR(32) NOT NULL,
    settled_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_sandbox_provider_refund FOREIGN KEY (refund_id) REFERENCES sandbox_refund(refund_id)
);
CREATE TABLE sandbox_invoice (
    invoice_id VARCHAR(48) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    booking_id BIGINT NOT NULL,
    frozen_summary MEDIUMTEXT NOT NULL,
    issued_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_sandbox_invoice_order UNIQUE (order_id),
    CONSTRAINT uk_sandbox_invoice_booking UNIQUE (booking_id),
    CONSTRAINT fk_sandbox_invoice_order FOREIGN KEY (order_id) REFERENCES sandbox_payment_order(order_id),
    CONSTRAINT fk_sandbox_invoice_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id)
);
CREATE TABLE sandbox_payment_exception (
    exception_id CHAR(36) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    reason_code VARCHAR(40) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    resolved_at DATETIME(6),
    CONSTRAINT uk_sandbox_exception_reason UNIQUE (order_id,reason_code),
    CONSTRAINT fk_sandbox_exception_order FOREIGN KEY (order_id) REFERENCES sandbox_payment_order(order_id)
);
