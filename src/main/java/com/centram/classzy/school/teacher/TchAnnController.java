package com.centram.classzy.school.teacher;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.teacher.TchAnnDto.*;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Teacher portal: announcements and the bell. (The older GET /api/teacher/announcements, used by the home page, is untouched.) */
@RestController
@RequestMapping("/api/teacher")
@PreAuthorize("hasRole('TEACHER')")
public class TchAnnController {
    private final TchAnnService s;
    public TchAnnController(TchAnnService s) { this.s = s; }

    @GetMapping("/ann/options") public Options options() { return s.options(); }
    @GetMapping("/ann")
    public List<Row> list(@RequestParam(name = "tab", required = false) String tab, @RequestParam(name = "audience", required = false) String audience, @RequestParam(name = "category", required = false) String category,
                          @RequestParam(name = "sectionId", required = false) Long sectionId, @RequestParam(name = "status", required = false) String status, @RequestParam(name = "q", required = false) String q) {
        return s.list(tab, audience, category, sectionId, status, q);
    }
    @GetMapping("/ann/{id}") public Detail detail(@PathVariable("id") Long id) { return s.detail(id); }
    @PostMapping("/ann") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> create(@RequestBody Body b) { return s.create(b); }
    @PutMapping("/ann/{id}") public Map<String, Object> update(@PathVariable("id") Long id, @RequestBody Body b) { return s.update(id, b); }
    @DeleteMapping("/ann/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable("id") Long id) { s.delete(id); }
    @GetMapping("/alerts") public Alerts alerts() { return s.alerts(); }
}
