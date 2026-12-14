package com.centram.classzy.school.teacher;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.centram.classzy.school.teacher.TchSetDto.*;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Teacher portal: Settings. Name, phone, notification and display preferences are saved through /api/teacher/profile/*. */
@RestController
@RequestMapping("/api/teacher/settings")
@PreAuthorize("hasRole('TEACHER')")
public class TchSetController {
    private final TchSetService s;
    public TchSetController(TchSetService s) { this.s = s; }

    @GetMapping("/extras") public Extras extras() { return s.extras(); }
    @PutMapping("/extras") public Extras saveExtras(@RequestBody ExtrasBody b) { return s.saveExtras(b); }
    @PutMapping("/photo") public Extras photo(@RequestBody PhotoBody b) { return s.setPhoto(b); }
    @DeleteMapping("/photo") public Extras removePhoto() { return s.removePhoto(); }
    @PostMapping("/password") public Map<String, Boolean> password(@RequestBody PasswordBody b) { s.changePassword(b); return Map.of("changed", true); }

    @GetMapping("/export")
    public ResponseEntity<Map<String, Object>> export() {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("my-classzy-data.json").build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.APPLICATION_JSON).body(s.export());
    }

    @GetMapping("/calendar.ics")
    public ResponseEntity<byte[]> calendar() {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("classzy-calendar.ics").build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8")).body(s.calendarIcs().getBytes(StandardCharsets.UTF_8));
    }
}
