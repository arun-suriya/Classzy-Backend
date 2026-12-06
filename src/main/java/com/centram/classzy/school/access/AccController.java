package com.centram.classzy.school.access;

import java.util.List;

import com.centram.classzy.school.access.AccDto.*;
import com.centram.classzy.security.Roles;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Create / reset / disable sign-in accounts for staff, students and parents of the admin's own school. */
@RestController
@RequestMapping("/api/school/access")
@PreAuthorize(Roles.WRITE)
public class AccController {
    private final AccService s;
    public AccController(AccService s) { this.s = s; }

    @GetMapping("/states") public List<LoginRow> states(@RequestParam(name = "kind") String kind) { return s.states(kind); }
    @GetMapping("/{kind}/{id}") public List<Slot> slots(@PathVariable("kind") String kind, @PathVariable("id") Long id) { return s.slots(kind, id); }
    @PostMapping("/{slot}/{id}/create") public Issued create(@PathVariable("slot") String slot, @PathVariable("id") Long id, @RequestBody CreateBody b) { return s.create(slot, id, b); }
    @PostMapping("/{slot}/{id}/reset") public Issued reset(@PathVariable("slot") String slot, @PathVariable("id") Long id) { return s.reset(slot, id); }
    @PostMapping("/{slot}/{id}/status") public Slot status(@PathVariable("slot") String slot, @PathVariable("id") Long id, @RequestBody StatusBody b) { return s.setActive(slot, id, Boolean.TRUE.equals(b.active())); }
}
