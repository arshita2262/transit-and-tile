ALTER TABLE hotel ADD COLUMN city VARCHAR(100);
ALTER TABLE hotel ADD COLUMN region VARCHAR(100);
ALTER TABLE hotel ADD COLUMN address VARCHAR(300);
ALTER TABLE hotel ADD COLUMN latitude DECIMAL(9,6);
ALTER TABLE hotel ADD COLUMN longitude DECIMAL(9,6);
ALTER TABLE hotel ADD COLUMN property_type VARCHAR(32);
ALTER TABLE hotel ADD COLUMN stars SMALLINT;
ALTER TABLE hotel ADD COLUMN hotel_zone VARCHAR(64) NOT NULL DEFAULT 'Asia/Kolkata';
ALTER TABLE hotel ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE hotel ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE hotel ADD CONSTRAINT chk_hotel_stars CHECK (stars IS NULL OR stars BETWEEN 1 AND 5);
ALTER TABLE hotel ADD CONSTRAINT chk_hotel_coordinates CHECK (
    (latitude IS NULL AND longitude IS NULL) OR
    (latitude IS NOT NULL AND longitude IS NOT NULL AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180)
);
CREATE INDEX idx_hotel_active_city ON hotel (active, city, hotel_id);

ALTER TABLE room_type ADD COLUMN bed_configuration VARCHAR(80);
ALTER TABLE room_type ADD COLUMN area_m2 DECIMAL(7,2);
ALTER TABLE room_type ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE room_type ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE room_type ADD CONSTRAINT chk_room_area CHECK (area_m2 IS NULL OR area_m2 > 0);
CREATE INDEX idx_room_hotel_active ON room_type(hotel_id, active, room_type_id);
ALTER TABLE room_type ADD CONSTRAINT uk_hotel_room_name UNIQUE (hotel_id, room_name);

ALTER TABLE booking ADD COLUMN guest_count SMALLINT;
ALTER TABLE booking ADD COLUMN booked_terms TEXT;
ALTER TABLE booking ADD CONSTRAINT chk_booking_guest_count CHECK (guest_count IS NULL OR guest_count BETWEEN 1 AND 30);

CREATE TABLE catalog_asset (
  asset_id BIGINT AUTO_INCREMENT PRIMARY KEY,
  hotel_id BIGINT,
  room_type_id BIGINT,
  object_key VARCHAR(512) NOT NULL,
  alt_text VARCHAR(180) NOT NULL,
  position INT NOT NULL DEFAULT 0,
  active BOOLEAN NOT NULL DEFAULT TRUE,
  CONSTRAINT fk_asset_hotel FOREIGN KEY(hotel_id) REFERENCES hotel(hotel_id),
  CONSTRAINT fk_asset_room FOREIGN KEY(room_type_id) REFERENCES room_type(room_type_id),
  CONSTRAINT chk_asset_owner CHECK ((hotel_id IS NULL AND room_type_id IS NOT NULL) OR
    (hotel_id IS NOT NULL AND room_type_id IS NULL)),
  CONSTRAINT chk_asset_position CHECK (position >= 0)
);
CREATE INDEX idx_asset_hotel ON catalog_asset(hotel_id, active, position);
CREATE INDEX idx_asset_room ON catalog_asset(room_type_id, active, position);

CREATE TABLE amenity_link (
  amenity_id BIGINT AUTO_INCREMENT PRIMARY KEY,
  hotel_id BIGINT,
  room_type_id BIGINT,
  code VARCHAR(60) NOT NULL,
  label VARCHAR(100) NOT NULL,
  CONSTRAINT fk_amenity_hotel FOREIGN KEY(hotel_id) REFERENCES hotel(hotel_id),
  CONSTRAINT fk_amenity_room FOREIGN KEY(room_type_id) REFERENCES room_type(room_type_id),
  CONSTRAINT chk_amenity_owner CHECK ((hotel_id IS NULL AND room_type_id IS NOT NULL) OR
    (hotel_id IS NOT NULL AND room_type_id IS NULL)),
  CONSTRAINT uk_amenity_hotel UNIQUE(hotel_id, code),
  CONSTRAINT uk_amenity_room UNIQUE(room_type_id, code)
);
CREATE INDEX idx_amenity_code_hotel ON amenity_link (code, hotel_id);
CREATE INDEX idx_amenity_code_room ON amenity_link (code, room_type_id);
