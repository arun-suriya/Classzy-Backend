package com.centram.classzy.school.teacher;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.academics.AcaDto.AsgBody;
import com.centram.classzy.school.academics.AcaDto.AsgRow;
import com.centram.classzy.school.academics.AcaDto.HwBody;
import com.centram.classzy.school.academics.AcaDto.HwRow;
import com.centram.classzy.school.academics.AcaDto.SubBody;
import com.centram.classzy.school.academics.AcaDto.Submission;
import com.centram.classzy.school.attend.AttnDto;
import com.centram.classzy.school.exams.ExamDto;
import com.centram.classzy.school.teacher.TchDto.*;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** The teacher portal API. Only a TEACHER login may call it; every endpoint is scoped to that teacher's own classes. */
@RestController
@RequestMapping("/api/teacher")
@PreAuthorize("hasRole('TEACHER')")
public class TchController {
    private final TchService s;
    public TchController(TchService s) { this.s = s; }

    @GetMapping("/options") public Options options() { return s.options(); }
    @GetMapping("/home") public Home home() { return s.home(); }

    @GetMapping("/profile") public Profile profile() { return s.profile(); }
    @PutMapping("/profile") public Profile saveProfile(@RequestBody ProfileBody b) { return s.saveProfile(b); }
    @PutMapping("/profile/notifications") public Profile saveNotifications(@RequestBody NotifBody b) { return s.saveNotifications(b); }
    @PutMapping("/profile/preferences") public Profile savePreferences(@RequestBody PrefsBody b) { return s.savePreferences(b); }
    @PostMapping("/profile/quals") @ResponseStatus(HttpStatus.CREATED) public Profile addQual(@RequestBody QualBody b) { return s.addQual(b); }
    @DeleteMapping("/profile/quals/{id}") public Profile deleteQual(@PathVariable("id") Long id) { return s.deleteQual(id); }

    @GetMapping("/classes") public List<MyClass> classes() { return s.classes(); }
    @GetMapping("/classes/{sectionId}/students") public Roster roster(@PathVariable("sectionId") Long sectionId) { return s.roster(sectionId); }
    @GetMapping("/timetable") public Week week() { return s.week(); }
    @GetMapping("/timetable/month") public Month month(@RequestParam(name = "month", required = false) String month) { return s.month(month); }

    @GetMapping("/attendance/today") public AttToday attendanceToday(@RequestParam(name = "date", required = false) String date) { return s.attendanceToday(date); }
    @GetMapping("/attendance/summary") public AttDaySummary attendanceSummary(@RequestParam(name = "date") String date, @RequestParam(name = "sectionId") Long sectionId) { return s.attendanceSummary(date, sectionId); }
    @GetMapping("/attendance/report") public AttReport attendanceReport(@RequestParam(name = "sectionId") Long sectionId, @RequestParam(name = "from") String from, @RequestParam(name = "to") String to) { return s.attendanceReport(sectionId, from, to); }
    @GetMapping("/attendance/daily") public AttnDto.Daily daily(@RequestParam(name = "date") String date, @RequestParam(name = "sectionId") Long sectionId) { return s.daily(date, sectionId); }
    @PutMapping("/attendance/daily") public AttnDto.Daily saveDaily(@RequestBody AttnDto.DailyBody b) { return s.saveDaily(b); }

    @GetMapping("/homework") public List<HwRow> homework(@RequestParam(name = "sectionId", required = false) Long sectionId, @RequestParam(name = "status", required = false) String status) { return s.homework(sectionId, status); }
    @PostMapping("/homework") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> createHomework(@RequestBody HwBody b) { return s.createHomework(b); }
    @PutMapping("/homework/{id}") public Map<String, Object> updateHomework(@PathVariable("id") Long id, @RequestBody HwBody b) { return s.updateHomework(id, b); }
    @PostMapping("/homework/{id}/status") public Map<String, Object> homeworkStatus(@PathVariable("id") Long id, @RequestBody Map<String, String> b) { return s.homeworkStatus(id, b.get("status")); }
    @DeleteMapping("/homework/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void deleteHomework(@PathVariable("id") Long id) { s.deleteHomework(id); }

    @GetMapping("/assignments") public List<AsgRow> assignments(@RequestParam(name = "sectionId", required = false) Long sectionId, @RequestParam(name = "status", required = false) String status) { return s.assignments(sectionId, status); }
    @PostMapping("/assignments") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> createAssignment(@RequestBody AsgBody b) { return s.createAssignment(b); }
    @PutMapping("/assignments/{id}") public Map<String, Object> updateAssignment(@PathVariable("id") Long id, @RequestBody AsgBody b) { return s.updateAssignment(id, b); }
    @PostMapping("/assignments/{id}/status") public Map<String, Object> assignmentStatus(@PathVariable("id") Long id, @RequestBody Map<String, String> b) { return s.assignmentStatus(id, b.get("status")); }
    @DeleteMapping("/assignments/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void deleteAssignment(@PathVariable("id") Long id) { s.deleteAssignment(id); }
    @GetMapping("/assignments/{id}/submissions") public List<Submission> submissions(@PathVariable("id") Long id) { return s.submissions(id); }
    @PutMapping("/assignments/{id}/submissions/{studentId}") public Map<String, Object> saveSubmission(@PathVariable("id") Long id, @PathVariable("studentId") Long studentId, @RequestBody SubBody b) { return s.saveSubmission(id, studentId, b); }

    @GetMapping("/exams") public List<ExamTask> exams() { return s.exams(); }
    @GetMapping("/exams/{examId}/entry") public ExamDto.Entry entry(@PathVariable("examId") Long examId, @RequestParam(name = "subjectId") Long subjectId, @RequestParam(name = "sectionId") Long sectionId) { return s.examEntry(examId, subjectId, sectionId); }
    @PutMapping("/exams/{examId}/entry") public ExamDto.Entry saveMarks(@PathVariable("examId") Long examId, @RequestBody ExamDto.EntryBody b) { return s.saveMarks(examId, b); }
    @PostMapping("/exams/{examId}/submit") public ExamDto.Entry submit(@PathVariable("examId") Long examId, @RequestBody ExamDto.Ref r) { return s.submitMarks(examId, r); }

    @GetMapping("/progress") public Progress progress(@RequestParam(name = "sectionId") Long sectionId, @RequestParam(name = "subjectId", required = false) Long subjectId, @RequestParam(name = "termId", required = false) Long termId) { return s.progress(sectionId, subjectId, termId); }

    @GetMapping("/messages") public List<SentRow> sent() { return s.sent(); }
    @PostMapping("/messages") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> send(@RequestBody SendBody b) { return s.send(b); }
    @GetMapping("/announcements") public List<NoticeRow> announcements() { return s.announcements(); }
    @GetMapping("/calendar") public List<EventRow> calendar(@RequestParam(name = "month", required = false) String month) { return s.calendar(month); }
}
