package com.transitandtile.analytics;

import com.transitandtile.auth.AdminAccess;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/analytics")
class ReportController {
    private final AdminAccess access;
    private final OperationalReports reports;
    ReportController(AdminAccess access,OperationalReports reports){this.access=access;this.reports=reports;}

    @GetMapping
    ResponseEntity<OperationalReports.Report> report(
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,
            @RequestParam(required=false) Long hotelId,@RequestParam(required=false) Long roomId,
            @RequestParam(defaultValue="DAY") OperationalReports.Grain granularity,
            @RequestParam(required=false) String zone,HttpServletRequest req){
        access.require(req);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reports.report(from,to,hotelId,roomId,granularity,zone));
    }
}
