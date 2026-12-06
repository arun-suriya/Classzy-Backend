package com.centram.classzy.school.teacher;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.teacher.TchCommDto.*;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Teacher portal: messages, parent threads, announcements, student progress and reports. */
@RestController
@RequestMapping("/api/teacher")
@PreAuthorize("hasRole('TEACHER')")
public class TchCommController {
    private final TchCommService comm;
    private final TchReportService rpt;

    public TchCommController(TchCommService comm, TchReportService rpt) { this.comm = comm; this.rpt = rpt; }

    @GetMapping("/inbox") public List<InboxRow> inbox() { return comm.inbox(); }
    @GetMapping("/inbox/unread") public Map<String, Long> unread() { return Map.of("unread", comm.unreadCount()); }
    @PostMapping("/inbox/read-all") public void readAll() { comm.markAllRead(); }
    @GetMapping("/outbox") public List<OutRow> outbox() { return comm.outbox(); }
    @GetMapping("/inbox/{source}/{id}") public MessageDetail message(@PathVariable("source") String source, @PathVariable("id") Long id) { return comm.message(source, id); }
    @GetMapping("/recipients") public List<RecipientOpt> recipients() { return comm.recipients(); }
    @PostMapping("/compose") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> compose(@RequestBody ComposeBody b) { return comm.compose(b); }

    @GetMapping("/parents") public List<ParentRow> parents(@RequestParam(name = "sectionId") Long sectionId, @RequestParam(name = "studentId", required = false) Long studentId) { return comm.parents(sectionId, studentId); }
    @GetMapping("/parents/{studentId}/thread") public ParentThread thread(@PathVariable("studentId") Long studentId) { return comm.thread(studentId); }
    @PostMapping("/parents/{studentId}/thread") @ResponseStatus(HttpStatus.CREATED) public ParentThread post(@PathVariable("studentId") Long studentId, @RequestBody ThreadBody b) { return comm.post(studentId, b); }

    @GetMapping("/notices") public List<Notice> notices(@RequestParam(name = "sectionId", required = false) Long sectionId) { return comm.notices(sectionId); }
    @PostMapping("/notices") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> addNotice(@RequestBody NoticeBody b) { return comm.addNotice(b); }
    @PutMapping("/notices/{id}") public Map<String, Object> updateNotice(@PathVariable("id") Long id, @RequestBody NoticeBody b) { return comm.updateNotice(id, b); }
    @DeleteMapping("/notices/{id}") public void deleteNotice(@PathVariable("id") Long id) { comm.deleteNotice(id); }

    @GetMapping("/progress/student/{studentId}") public StudentDetail student(@PathVariable("studentId") Long studentId, @RequestParam(name = "termId", required = false) Long termId) { return rpt.student(studentId, termId); }
    @GetMapping("/reports/columns") public List<ColumnOpt> columns() { return rpt.columns(); }
    @PostMapping("/reports/run") public ReportTable run(@RequestBody ReportBody b) { return rpt.run(b); }
    @GetMapping("/reports/saved") public List<Saved> saved() { return rpt.saved(); }
    @PostMapping("/reports/saved") @ResponseStatus(HttpStatus.CREATED) public Saved save(@RequestBody SavedBody b) { return rpt.save(b); }
    @DeleteMapping("/reports/saved/{id}") public void deleteSaved(@PathVariable("id") Long id) { rpt.delete(id); }
}
