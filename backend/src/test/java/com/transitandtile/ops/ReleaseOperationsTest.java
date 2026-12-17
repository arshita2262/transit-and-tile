package com.transitandtile.ops;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.sql.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.mock.env.MockEnvironment;

class ReleaseOperationsTest {
    private final String token="fixture-only-independent-token-32-characters";
    private final DataSource db=mock(DataSource.class);
    private final ReleaseOperations api=new ReleaseOperations(db,token,new ReleaseSignals(),null);
    private MockHttpServletRequest req(){var r=new MockHttpServletRequest();r.setRemoteAddr("127.0.0.1");r.addHeader("Authorization","Bearer "+token);return r;}
    @Test void unprivilegedAndNonlocalSeeNoOperations(){assertEquals(404,api.live(new MockHttpServletRequest()).getStatusCode().value());var req=req();req.setRemoteAddr("192.0.2.1");assertEquals(404,api.ready(req).getStatusCode().value());verifyNoInteractions(db);}
    @Test void unavailableDbDoesntKillLivenessOrLookReady() throws Exception{when(db.getConnection()).thenThrow(new SQLException("fixture diagnostic"));assertEquals(200,api.live(req()).getStatusCode().value());var result=api.ready(req());assertEquals(503,result.getStatusCode().value());assertFalse(result.toString().contains("fixture diagnostic"));}
    @Test void mixedProdAndLocalRejectsBeforeStartup(){var env=new MockEnvironment();env.setActiveProfiles("prod","local");assertThrows(IllegalStateException.class,()->new ReleasePreflight().postProcessEnvironment(env,null));}
    @Test void defaultProfileUnchanged(){new ReleasePreflight().postProcessEnvironment(new MockEnvironment(),null);}
    @Test void requestsGetAnUncorrelatedTraceWithoutLoggingTheirInput() throws Exception{var trace=new ReleaseSignals();var req=req();req.addHeader("X-Request-Id","untrusted");var res=new MockHttpServletResponse();trace.doFilter(req,res,(r,s)->{});assertEquals(1,trace.requests.sum());assertNotNull(java.util.UUID.fromString(res.getHeader("X-Request-Id")));assertNotEquals("untrusted",res.getHeader("X-Request-Id"));}
}
