package com.centram.classzy.school.student;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.student.StuDto.*;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Student and parent portal. Every call takes an optional child id; a parent with several children picks one, a student always gets their own record. */
@RestController
@RequestMapping("/api/student")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuController {
    private final StuService s;
    public StuController(StuService s) { this.s = s; }

    @GetMapping("/me") public Me me() { return s.me(); }
    @GetMapping("/home") public Home home(@RequestParam(name = "child", required = false) Long child) { return s.home(child); }
    @GetMapping("/academics") public Academics academics(@RequestParam(name = "child", required = false) Long child) { return s.academics(child); }
    @GetMapping("/timetable") public DayView day(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "date", required = false) String date) { return s.dayView(child, date); }
    @GetMapping("/timetable/week") public Week week(@RequestParam(name = "child", required = false) Long child) { return s.week(child); }
    @GetMapping("/exams") public List<ExamRow> exams(@RequestParam(name = "child", required = false) Long child) { return s.examSchedule(child); }
    @GetMapping("/attendance") public Attendance attendance(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "month", required = false) String month) { return s.attendance(child, month); }
    @GetMapping("/leaves") public LeaveOptions leaves(@RequestParam(name = "child", required = false) Long child) { return s.leaveOptions(child); }
    @PostMapping("/leaves") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> applyLeave(@RequestParam(name = "child", required = false) Long child, @RequestBody LeaveBody b) { return s.applyLeave(child, b); }
    @PostMapping("/leaves/{id}/cancel") @ResponseStatus(HttpStatus.NO_CONTENT) public void cancelLeave(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { s.cancelLeave(child, id); }
    @GetMapping("/work") public WorkList work(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "tab", required = false) String tab) { return s.work(child, tab); }
    @GetMapping("/work/{kind}/{id}") public Work workDetail(@RequestParam(name = "child", required = false) Long child, @PathVariable("kind") String kind, @PathVariable("id") Long id) { return s.workDetail(child, kind, id); }
    @GetMapping("/results") public Results results(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "termId", required = false) Long termId) { return s.results(child, termId); }
    @GetMapping("/results/progress") public List<ProgressPoint> progress(@RequestParam(name = "child", required = false) Long child) { return s.progress(child); }
    @GetMapping("/announcements") public List<AnnRow> announcements(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "q", required = false) String q) { return s.announcements(child, q, 100); }
    @GetMapping("/announcements/{id}") public AnnDetail announcement(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.announcement(child, id); }
    @GetMapping("/messages") public List<MsgRow> messages(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "box", required = false) String box) { return s.messages(child, box); }
    @GetMapping("/messages/teachers") public List<Teacher> teachers(@RequestParam(name = "child", required = false) Long child) { return s.teachers(child); }
    @GetMapping("/messages/{id}") public MsgDetail message(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.message(child, id); }
    @PostMapping("/messages") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> send(@RequestParam(name = "child", required = false) Long child, @RequestBody MsgBody b) { return s.send(child, b); }
    @GetMapping("/calendar") public List<Item> calendar(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "month", required = false) String month) { return s.calendar(child, month); }
    @GetMapping("/alerts") public Alerts alerts(@RequestParam(name = "child", required = false) Long child) { return s.alerts(child); }

    @GetMapping("/files/{id}")
    public ResponseEntity<byte[]> file(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) {
        Object[] f = s.file(child, id);
        String type = f[1] == null ? "application/octet-stream" : (String) f[1];
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) f[0]).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType(type)).body((byte[]) f[2]);
    }
}
