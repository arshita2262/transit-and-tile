package com.transitandtile.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * JPA entity representing the HOTEL domain table.
 */
@Entity
@Table(name = "hotel", indexes = {
    @Index(name = "idx_hotel_location", columnList = "location")
})
public class Hotel {

    @Column(name = "weekend_mask", nullable = false)
    private int weekendMask = 96;

    public int getWeekendMask() { return weekendMask; }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "hotel_id")
    private Long id;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "location", nullable = false, length = 150)
    private String location;

    @Column(name = "description", nullable = false, columnDefinition = "TEXT")
    private String description;

    @Convert(converter = StringListJsonConverter.class)
    @Column(name = "amenities", columnDefinition = "TEXT")
    private List<String> amenities = new ArrayList<>();

    @Column(name = "rating", nullable = false, precision = 2, scale = 1)
    private BigDecimal rating;

    @Convert(converter = StringListJsonConverter.class)
    @Column(name = "image_urls", columnDefinition = "TEXT")
    private List<String> imageUrls = new ArrayList<>();

    @Column(name = "check_in_time", nullable = false)
    private LocalTime checkInTime;

    @Column(name = "check_out_time", nullable = false)
    private LocalTime checkOutTime;

    @Column(name = "cancellation_policy", nullable = false, columnDefinition = "TEXT")
    private String cancellationPolicy;

    @OneToMany(mappedBy = "hotel", fetch = FetchType.LAZY)
    @OrderBy("id ASC")
    private List<RoomType> roomTypes = new ArrayList<>();

    @Column(length = 100)
    private String city;
    @Column(length = 100)
    private String region;
    @Column(length = 300)
    private String address;
    @Column(precision = 9, scale = 6)
    private BigDecimal latitude;
    @Column(precision = 9, scale = 6)
    private BigDecimal longitude;
    @Column(name = "property_type", length = 32)
    private String propertyType;
    private Short stars;
    @Column(name = "hotel_zone", nullable = false, length = 64)
    @org.hibernate.annotations.ColumnDefault("'Asia/Kolkata'")
    private String hotelZone = "Asia/Kolkata";
    @Column(nullable = false)
    @org.hibernate.annotations.ColumnDefault("TRUE")
    private boolean active = true;
    @Version
    @org.hibernate.annotations.ColumnDefault("0")
    private long version;

    public Hotel() {
    }

    public Hotel(String name, String location, String description, List<String> amenities,
                 BigDecimal rating, List<String> imageUrls, LocalTime checkInTime,
                 LocalTime checkOutTime, String cancellationPolicy) {
        this.name = name;
        this.location = location;
        this.description = description;
        this.amenities = amenities != null ? amenities : new ArrayList<>();
        this.rating = rating;
        this.imageUrls = imageUrls != null ? imageUrls : new ArrayList<>();
        this.checkInTime = checkInTime;
        this.checkOutTime = checkOutTime;
        this.cancellationPolicy = cancellationPolicy;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public List<String> getAmenities() {
        return amenities;
    }

    public void setAmenities(List<String> amenities) {
        this.amenities = amenities;
    }

    public BigDecimal getRating() {
        return rating;
    }

    public void setRating(BigDecimal rating) {
        this.rating = rating;
    }

    public List<String> getImageUrls() {
        return imageUrls;
    }

    public void setImageUrls(List<String> imageUrls) {
        this.imageUrls = imageUrls;
    }

    public LocalTime getCheckInTime() {
        return checkInTime;
    }

    public void setCheckInTime(LocalTime checkInTime) {
        this.checkInTime = checkInTime;
    }

    public LocalTime getCheckOutTime() {
        return checkOutTime;
    }

    public void setCheckOutTime(LocalTime checkOutTime) {
        this.checkOutTime = checkOutTime;
    }

    public String getCancellationPolicy() {
        return cancellationPolicy;
    }

    public void setCancellationPolicy(String cancellationPolicy) {
        this.cancellationPolicy = cancellationPolicy;
    }

    // The legacy view uses one designated (oldest active) category. New readers use the list.
    public RoomType getRoomType() {
        return roomTypes.stream().filter(RoomType::isActive).findFirst().orElse(null);
    }

    public void setRoomType(RoomType roomType) {
        if (roomType != null && !roomTypes.contains(roomType)) {
            roomTypes.add(roomType);
            if (roomType.getHotel() != this) roomType.setHotel(this);
        }
    }

    public List<RoomType> getRoomTypes() { return java.util.Collections.unmodifiableList(roomTypes); }
    public boolean isActive() { return active; }
    public String getCity() { return city; }
    public String getRegion() { return region; }
    public String getAddress() { return address; }
    public BigDecimal getLatitude() { return latitude; }
    public BigDecimal getLongitude() { return longitude; }
    public String getPropertyType() { return propertyType; }
    public Short getStars() { return stars; }
    public String getHotelZone() { return hotelZone; }
}
