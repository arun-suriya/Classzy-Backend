package com.centram.classzy.school.student;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.student.StuFeeAdminService.*;
import com.centram.classzy.security.Roles;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** School office endpoints for the fees that parents see in the portal. */
@RestController
@RequestMapping("/api/school/student-fees")
@PreAuthorize(Roles.WRITE)
class StuFeeAdminController {
    private final StuFeeAdminService s;
    StuFeeAdminController(StuFeeAdminService s) { this.s = s; }

    @GetMapping("/options") Options options() { return s.options(); }
    @GetMapping("/summary") Summary summary() { return s.summary(); }
    @GetMapping("/items") List<ItemRow> items(@RequestParam(name = "termId", required = false) Long termId, @RequestParam(name = "classId", required = false) Long classId) { return s.items(termId, classId); }
    @PostMapping("/items") Map<String, Object> create(@RequestBody ItemBody b) { return s.createItem(b); }
    @PutMapping("/items/{id}") Map<String, Object> update(@PathVariable("id") Long id, @RequestBody ItemBody b) { return s.updateItem(id, b); }
    @DeleteMapping("/items/{id}") Map<String, Object> delete(@PathVariable("id") Long id) { s.deleteItem(id); return Map.of("ok", true); }
    @GetMapping("/payments") List<PayRow> payments(@RequestParam(name = "status", defaultValue = "PENDING") String status, @RequestParam(name = "q", required = false) String q) { return s.payments(status, q); }
    @PutMapping("/payments/{id}/verify") Map<String, Object> verify(@PathVariable("id") Long id) { return s.verify(id); }
    @PutMapping("/payments/{id}/reject") Map<String, Object> reject(@PathVariable("id") Long id, @RequestBody RejectBody b) { return s.reject(id, b); }
    @GetMapping("/students") List<StudentRow> students(@RequestParam(name = "q", defaultValue = "") String q) { return s.students(q); }
    @GetMapping("/students/{id}/open") List<OpenItem> open(@PathVariable("id") Long id) { return s.openItems(id); }
    @PostMapping("/payments/offline") Map<String, Object> offline(@RequestBody OfflineBody b) { return s.offline(b); }
    @GetMapping("/settings") Settings settings() { return s.settings(); }
    @PutMapping("/settings") Settings save(@RequestBody Settings b) { return s.saveSettings(b); }
}
