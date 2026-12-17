package com.transitandtile.auth;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
class StaffSecondFactorTest {
    @Test void productionStaffWithoutVerifiedClientCertificateIsDenied(){
        var env=new MockEnvironment();env.setActiveProfiles("prod");var check=new StaffSecondFactor(env,"");assertFalse(check.accepts(1,new MockHttpServletRequest()));
    }
    @Test void defaultDevelopmentPathPreserved(){assertTrue(new StaffSecondFactor(new MockEnvironment(),"").accepts(1,new MockHttpServletRequest()));}
}
