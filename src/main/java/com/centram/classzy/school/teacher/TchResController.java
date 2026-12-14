package com.centram.classzy.school.teacher;

import java.util.List;

import com.centram.classzy.school.teacher.TchResDto.*;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Teacher portal: learning resources. Files themselves go through /api/teacher/files. */
@RestController
@RequestMapping("/api/teacher/resources")
@PreAuthorize("hasRole('TEACHER')")
public class TchResController {
    private final TchResService s;
    public TchResController(TchResService s) { this.s = s; }

    @GetMapping("/mine") public List<Row> mine(@RequestParam(name = "q", required = false) String q, @RequestParam(name = "sectionId", required = false) Long sectionId, @RequestParam(name = "subjectId", required = false) Long subjectId, @RequestParam(name = "type", required = false) String type) { return s.mine(q, sectionId, subjectId, type); }
    @GetMapping("/library") public List<Row> library(@RequestParam(name = "q", required = false) String q, @RequestParam(name = "subjectId", required = false) Long subjectId, @RequestParam(name = "type", required = false) String type) { return s.library(q, subjectId, type); }
    @GetMapping("/shared") public List<Row> shared(@RequestParam(name = "by", required = false) Long by) { return s.shared(by); }
    @GetMapping("/subject") public List<Row> subject(@RequestParam(name = "sectionId") Long sectionId, @RequestParam(name = "subjectId") Long subjectId) { return s.forSubject(sectionId, subjectId); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public Row create(@RequestBody Body b) { return s.create(b); }
    @PutMapping("/{id}") public Row update(@PathVariable("id") Long id, @RequestBody Body b) { return s.update(id, b); }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable("id") Long id) { s.delete(id); }
}
