package com.centram.classzy.school.teacher;

import com.centram.classzy.school.teacher.TchMeetDto.*;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Teacher portal: parent meetings. */
@RestController
@RequestMapping("/api/teacher/meetings")
@PreAuthorize("hasRole('TEACHER')")
public class TchMeetController {
    private final TchMeetService s;
    public TchMeetController(TchMeetService s) { this.s = s; }

    @GetMapping public Page list(@RequestParam(name = "tab", required = false) String tab, @RequestParam(name = "sectionId", required = false) Long sectionId, @RequestParam(name = "from", required = false) String from,
                                 @RequestParam(name = "to", required = false) String to, @RequestParam(name = "status", required = false) String status) { return s.list(tab, sectionId, from, to, status); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public Row schedule(@RequestBody Body b) { return s.schedule(b); }
    @PostMapping("/requests") @ResponseStatus(HttpStatus.CREATED) public Row logRequest(@RequestBody Body b) { return s.logRequest(b); }
    @PostMapping("/{id}/accept") public Row accept(@PathVariable("id") Long id, @RequestBody(required = false) Slot b) { return s.accept(id, b); }
    @PostMapping("/{id}/propose") public Row propose(@PathVariable("id") Long id, @RequestBody Slot b) { return s.propose(id, b); }
    @PostMapping("/{id}/decline") public Row decline(@PathVariable("id") Long id, @RequestBody(required = false) Reason b) { return s.decline(id, b); }
    @PostMapping("/{id}/reschedule") public Row reschedule(@PathVariable("id") Long id, @RequestBody Slot b) { return s.reschedule(id, b); }
    @PostMapping("/{id}/cancel") public Row cancel(@PathVariable("id") Long id, @RequestBody(required = false) Reason b) { return s.cancel(id, b); }
    @PostMapping("/{id}/complete") public Row complete(@PathVariable("id") Long id, @RequestBody Outcome b) { return s.complete(id, b); }
    @PostMapping("/{id}/follow-up") public Row followUp(@PathVariable("id") Long id) { return s.completeFollowUp(id); }
}
