package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuResDto.*;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Results area (overview, results, report cards, progress) of the student / parent portal. */
@RestController
@RequestMapping("/api/student/res")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuResController {
    private final StuResService s;
    public StuResController(StuResService s) { this.s = s; }

    @GetMapping("/terms") public List<TermOpt> terms(@RequestParam(name = "child", required = false) Long child) { return s.terms(child); }
    @GetMapping("/overview") public Overview overview(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term) { return s.overview(child, term); }
    @GetMapping("/results") public Results results(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term) { return s.results(child, term); }
    @GetMapping("/reportcard") public Card card(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term) { return s.reportCard(child, term); }
    @GetMapping("/progress") public Progress progress(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term, @RequestParam(name = "subject", required = false) Long subject) { return s.progress(child, term, subject); }
}
