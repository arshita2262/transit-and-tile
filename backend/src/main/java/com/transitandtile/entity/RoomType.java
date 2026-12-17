package com.transitandtile.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * JPA entity representing the ROOM_TYPE domain table.
 * A hotel has independent inventory pools for its room categories.
 */
@Entity
@Table(name = "room_type", uniqueConstraints = {
    @UniqueConstraint(name = "uk_hotel_room_name", columnNames = {"hotel_id", "room_name"})
})
public class RoomType {

    @Column(name = "cancellation_policy_id", nullable = false)
    private long cancellationPolicyId = 1;

    public long getCancellationPolicyId() { return cancellationPolicyId; }
    public void setCancellationPolicyId(long id) { this.cancellationPolicyId = id; }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "room_type_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "hotel_id", nullable = false)
    private Hotel hotel;

    @Column(name = "room_name", nullable = false, length = 100)
    private String roomName;

    @Column(name = "description", nullable = false, columnDefinition = "TEXT")
    private String description;

    @Column(name = "price_per_night", nullable = false, precision = 10, scale = 2)
    private BigDecimal pricePerNight;

    @Column(name = "capacity", nullable = false)
    private Integer capacity;

    @Column(name = "total_rooms", nullable = false)
    private Integer totalRooms;

    @OneToMany(mappedBy = "roomType", fetch = FetchType.LAZY)
    private List<Booking> bookings = new ArrayList<>();

    @Column(name = "bed_configuration", length = 80)
    private String bedConfiguration;
    @Column(name = "area_m2", precision = 7, scale = 2)
    private BigDecimal areaM2;
    @Column(nullable = false)
    @org.hibernate.annotations.ColumnDefault("TRUE")
    private boolean active = true;
    @Version
    @org.hibernate.annotations.ColumnDefault("0")
    private long version;

    public String getBedConfiguration() { return bedConfiguration; }
    public BigDecimal getAreaM2() { return areaM2; }
    public boolean isActive() { return active; }
    public long getVersion() { return version; }

    public RoomType() {
    }

    public RoomType(Hotel hotel, String roomName, String description,
                    BigDecimal pricePerNight, Integer capacity, Integer totalRooms) {
        this.hotel = hotel;
        this.roomName = roomName;
        this.description = description;
        this.pricePerNight = pricePerNight;
        this.capacity = capacity;
        this.totalRooms = totalRooms;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Hotel getHotel() {
        return hotel;
    }

    public void setHotel(Hotel hotel) {
        this.hotel = hotel;
    }

    public String getRoomName() {
        return roomName;
    }

    public void setRoomName(String roomName) {
        this.roomName = roomName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public BigDecimal getPricePerNight() {
        return pricePerNight;
    }

    public void setPricePerNight(BigDecimal pricePerNight) {
        this.pricePerNight = pricePerNight;
    }

    public Integer getCapacity() {
        return capacity;
    }

    public void setCapacity(Integer capacity) {
        this.capacity = capacity;
    }

    public Integer getTotalRooms() {
        return totalRooms;
    }

    public void setTotalRooms(Integer totalRooms) {
        this.totalRooms = totalRooms;
    }

    public List<Booking> getBookings() {
        return bookings;
    }

    public void setBookings(List<Booking> bookings) {
        this.bookings = bookings;
    }
}
