package com.centram.classzy.school.teacher;

import java.util.List;

import com.centram.classzy.school.teacher.TchStudentsDto.*;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** The teacher portal's Students page. Attendance, marks and messages reuse the other teacher endpoints. */
@RestController
@RequestMapping("/api/teacher/students")
@PreAuthorize("hasRole('TEACHER')")
public class TchStudentsController {
    private final TchStudentsService s;
    public TchStudentsController(TchStudentsService s) { this.s = s; }

    @GetMapping("/overview") public Overview overview(@RequestParam(name = "sectionId") Long sectionId, @RequestParam(name = "q", required = false) String q) { return s.overview(sectionId, q); }
    @GetMapping("/{id}/attendance") public AttHistory history(@PathVariable("id") Long id, @RequestParam(name = "from") String from, @RequestParam(name = "to") String to) { return s.history(id, from, to); }
    @GetMapping("/guardians") public List<Guardian> guardians(@RequestParam(name = "sectionId") Long sectionId) { return s.guardians(sectionId); }

    @GetMapping("/notes") public List<NoteRow> notes(@RequestParam(name = "sectionId") Long sectionId, @RequestParam(name = "category", required = false) String category, @RequestParam(name = "studentId", required = false) Long studentId) { return s.notes(sectionId, category, studentId); }
    @PostMapping("/notes") @ResponseStatus(HttpStatus.CREATED) public NoteRow addNote(@RequestBody NoteBody b) { return s.addNote(b); }
    @PutMapping("/notes/{id}") public NoteRow updateNote(@PathVariable("id") Long id, @RequestBody NoteBody b) { return s.updateNote(id, b); }
    @PostMapping("/notes/{id}/complete") public NoteRow complete(@PathVariable("id") Long id) { return s.completeFollowUp(id); }
    @DeleteMapping("/notes/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void deleteNote(@PathVariable("id") Long id) { s.deleteNote(id); }
}
