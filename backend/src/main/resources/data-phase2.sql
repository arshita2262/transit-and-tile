-- Local demo fixtures only. No genuine property addresses, classifications or stock are claimed.
UPDATE hotel SET city='Jaipur', region='Rajasthan', property_type='Heritage stay'
WHERE hotel_id=1 AND name='The Grand Heritage Haveli';
UPDATE hotel SET city='Candolim', region='Goa', property_type='Beach resort'
WHERE hotel_id=2 AND name='Azure Sands Beach Resort';
UPDATE hotel SET city='Old Manali', region='Himachal Pradesh', property_type='Mountain lodge'
WHERE hotel_id=3 AND name='Pinecrest Mountain Lodge';
UPDATE hotel SET city='Munnar', region='Kerala', property_type='Tea estate stay'
WHERE hotel_id=4 AND name='Misty Valley Tea Estate Stay';
UPDATE hotel SET city='Udaipur', region='Rajasthan', property_type='Heritage stay'
WHERE hotel_id=5 AND name='Lakeview Serenade Palace';

UPDATE room_type SET bed_configuration='1 king bed', area_m2=39
WHERE room_type_id=1 AND room_name='Royal Deluxe Haveli Room';
UPDATE room_type SET bed_configuration='1 king bed', area_m2=42
WHERE room_type_id=2 AND room_name='Deluxe Ocean Vista Suite';

INSERT IGNORE INTO room_type (hotel_id, room_name, description, price_per_night, capacity, total_rooms, bed_configuration, area_m2)
SELECT hotel_id, 'Courtyard Family Suite', 'Two sleeping areas around a quieter inner courtyard, with space for a family.',
       8900.00, 4, 2, '1 queen bed and 2 twin beds', 56
FROM hotel WHERE hotel_id=1 AND name='The Grand Heritage Haveli';

INSERT IGNORE INTO room_type (hotel_id, room_name, description, price_per_night, capacity, total_rooms, bed_configuration, area_m2)
SELECT hotel_id, 'Garden Twin Room', 'Two twin beds and a shaded terrace looking onto the gardens.',
       4600.00, 2, 3, '2 twin beds', 30
FROM hotel WHERE hotel_id=2 AND name='Azure Sands Beach Resort';

INSERT IGNORE INTO amenity_link (room_type_id, code, label)
SELECT r.room_type_id, 'courtyard-terrace', 'Courtyard terrace'
FROM room_type r JOIN hotel h ON h.hotel_id=r.hotel_id
WHERE r.room_name='Courtyard Family Suite' AND h.hotel_id=1 AND h.name='The Grand Heritage Haveli';
INSERT IGNORE INTO amenity_link (room_type_id, code, label)
SELECT r.room_type_id, 'separate-sleeping-areas', 'Separate sleeping areas'
FROM room_type r JOIN hotel h ON h.hotel_id=r.hotel_id
WHERE r.room_name='Courtyard Family Suite' AND h.hotel_id=1 AND h.name='The Grand Heritage Haveli';
INSERT IGNORE INTO amenity_link (room_type_id, code, label)
SELECT r.room_type_id, 'shaded-garden-terrace', 'Shaded garden terrace'
FROM room_type r JOIN hotel h ON h.hotel_id=r.hotel_id
WHERE r.room_name='Garden Twin Room' AND h.hotel_id=2 AND h.name='Azure Sands Beach Resort';

-- Image is illustrative, not a photo of an actual inventory unit.
INSERT INTO catalog_asset (room_type_id, object_key, alt_text, position)
SELECT r.room_type_id, 'https://images.unsplash.com/photo-1618773928121-c32242e63f39?w=640',
       'Illustrative family room interior', 0
FROM room_type r JOIN hotel h ON h.hotel_id=r.hotel_id
WHERE r.room_name='Courtyard Family Suite' AND h.hotel_id=1 AND h.name='The Grand Heritage Haveli'
AND NOT EXISTS (SELECT 1 FROM catalog_asset a WHERE a.room_type_id=r.room_type_id
                AND a.object_key='https://images.unsplash.com/photo-1618773928121-c32242e63f39?w=640');
