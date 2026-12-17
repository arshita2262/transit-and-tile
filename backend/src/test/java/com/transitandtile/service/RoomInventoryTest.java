package com.transitandtile.service;

import com.transitandtile.entity.BookingStatus;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.repository.projection.StayDates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RoomInventoryTest {

    private static final long ROOM_ID = 1L;
    private static final LocalDate START = LocalDate.of(2027, 1, 10);
    private static final LocalDate END = START.plusDays(5);

    @Mock
    private BookingRepository bookingRepository;

    @InjectMocks
    private RoomInventory roomInventory;

    @Test
    void adjacentStaysShareNoNight() {
        LocalDate changeover = START.plusDays(2);
        stubStays(new StayDates(changeover, END), new StayDates(START, changeover));

        assertEquals(1, roomInventory.peakBookedRooms(ROOM_ID, START, END));
    }

    @Test
    void clipsBookingsToTheRequestedDateRange() {
        stubStays(
                new StayDates(START.minusDays(5), START.plusDays(1)),
                new StayDates(START.minusDays(4), START.plusDays(2)),
                new StayDates(START.minusDays(3), START.plusDays(3)),
                new StayDates(END.minusDays(1), END.plusDays(4)),
                new StayDates(END.minusDays(2), END.plusDays(2))
        );

        assertEquals(3, roomInventory.peakBookedRooms(ROOM_ID, START, END));
    }

    @Test
    void noConfirmedStaysMeansNoOccupiedRooms() {
        stubStays();

        assertEquals(0, roomInventory.peakBookedRooms(ROOM_ID, START, END));
    }

    private void stubStays(StayDates... stays) {
        when(bookingRepository.findOverlappingStays(ROOM_ID, BookingStatus.CONFIRMED, START, END))
                .thenReturn(List.of(stays));
    }
}
