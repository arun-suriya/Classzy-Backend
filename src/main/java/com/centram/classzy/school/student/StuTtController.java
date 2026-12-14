package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuTtDto.*;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Timetable area of the student / parent portal. */
@RestController
@RequestMapping("/api/student/tt")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuTtController {
    private final StuTtService s;
    public StuTtController(StuTtService s) { this.s = s; }

    @GetMapping("/overview") public Overview overview(@RequestParam(name = "child", required = false) Long child) { return s.overview(child); }
    @GetMapping("/subjects") public List<Subj> subjects(@RequestParam(name = "child", required = false) Long child) { return s.subjects(child); }
    @GetMapping("/subjects/{id}") public SubjDetail subject(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.subject(child, id); }
    @GetMapping("/week") public Week week(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "start", required = false) String start) { return s.week(child, start); }
    @GetMapping("/calendar") public List<CalItem> calendar(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "month", required = false) String month) { return s.calendar(child, month); }
    @GetMapping("/exams") public List<Exam> exams(@RequestParam(name = "child", required = false) Long child) { return s.exams(child); }
    @GetMapping("/exams/{examId}/{subjectId}") public ExamDetail exam(@RequestParam(name = "child", required = false) Long child, @PathVariable("examId") Long examId, @PathVariable("subjectId") Long subjectId) { return s.examDetail(child, examId, subjectId); }

    @GetMapping("/resources/{id}/file")
    public ResponseEntity<byte[]> resource(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) {
        Object[] f = s.resourceFile(child, id);
        String type = f[1] == null ? "application/octet-stream" : (String) f[1];
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) f[0]).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType(type)).body((byte[]) f[2]);
    }
}
