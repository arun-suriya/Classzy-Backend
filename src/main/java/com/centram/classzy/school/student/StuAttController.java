package com.centram.classzy.school.student;

import com.centram.classzy.school.student.StuAttDto.*;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Attendance area of the student / parent portal. */
@RestController
@RequestMapping("/api/student/att")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuAttController {
    private final StuAttService s;
    public StuAttController(StuAttService s) { this.s = s; }

    @GetMapping("/overview")
    public Overview overview(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term, @RequestParam(name = "month", required = false) String month) { return s.overview(child, term, month); }

    @GetMapping("/daily")
    public Page daily(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term, @RequestParam(name = "from", required = false) String from, @RequestParam(name = "to", required = false) String to,
                      @RequestParam(name = "status", required = false) String status, @RequestParam(name = "page", defaultValue = "1") int page, @RequestParam(name = "size", defaultValue = "10") int size) { return s.daily(child, term, from, to, status, page, size); }

    @GetMapping("/day")
    public Day day(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "date", required = false) String date) { return s.day(child, date); }

    @GetMapping("/month")
    public Month month(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "month", required = false) String month) { return s.month(child, month); }

    @GetMapping("/report")
    public Report report(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term) { return s.report(child, term); }

    @GetMapping("/report/download")
    public ResponseEntity<byte[]> download(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "kind", defaultValue = "MONTH") String kind, @RequestParam(name = "month", required = false) String month, @RequestParam(name = "term", required = false) Long term) {
        String[] f = s.csv(child, kind, month, term);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f[0]).build().toString()).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8")).body(f[1].getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
