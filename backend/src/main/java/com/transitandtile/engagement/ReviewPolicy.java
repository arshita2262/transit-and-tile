package com.transitandtile.engagement;

import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.exception.BookingNotFoundException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

final class ReviewPolicy {
    private ReviewPolicy(){}
    static void owner(Booking booking,long user){
        if(booking.getOwnerId()==null||booking.getOwnerId()!=user)throw new BookingNotFoundException();
    }
    static boolean eligible(Booking booking){
        return booking.getStatus()==BookingStatus.CHECKED_OUT&&booking.getArrivedAt()!=null&&booking.getDepartedAt()!=null;
    }
    static String checkedText(Integer score,String input){
        if(score==null||score<1||score>5||input==null||input.isBlank()||input.length()>2000
                ||input.chars().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\t'&&c!='\r'))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Give a rating from 1 to 5 and a plain-text review of 1–2,000 characters.");
        return input.strip();
    }
}
