CREATE TABLE favorite_hotel (
    user_id BIGINT NOT NULL,
    hotel_id BIGINT NOT NULL,
    saved_at DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, hotel_id),
    CONSTRAINT fk_favorite_customer FOREIGN KEY (user_id) REFERENCES users(user_id),
    CONSTRAINT fk_favorite_hotel FOREIGN KEY (hotel_id) REFERENCES hotel(hotel_id)
);
CREATE INDEX idx_favorite_customer_order ON favorite_hotel (user_id, saved_at, hotel_id);

CREATE TABLE verified_review (
    review_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    booking_id BIGINT NOT NULL,
    hotel_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    score SMALLINT NOT NULL,
    review_text VARCHAR(2000) NOT NULL,
    review_state VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_verified_review_booking UNIQUE (booking_id),
    CONSTRAINT fk_verified_review_booking FOREIGN KEY (booking_id) REFERENCES booking(booking_id),
    CONSTRAINT fk_verified_review_property FOREIGN KEY (hotel_id) REFERENCES hotel(hotel_id),
    CONSTRAINT fk_verified_review_author FOREIGN KEY (author_id) REFERENCES users(user_id),
    CONSTRAINT chk_verified_review_score CHECK (score BETWEEN 1 AND 5),
    CONSTRAINT chk_verified_review_state CHECK (review_state IN ('PUBLISHED','HIDDEN','WITHDRAWN'))
);
CREATE INDEX idx_review_public_property ON verified_review (hotel_id,review_state,review_id);
CREATE INDEX idx_review_staff_state ON verified_review (review_state,review_id);
-- The demo rating field is not a set of guest votes; do not modify or backfill it.
