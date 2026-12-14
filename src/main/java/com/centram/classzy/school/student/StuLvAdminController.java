package com.centram.classzy.school.student;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.student.StuLvAdminService.*;
import com.centram.classzy.security.Roles;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** School office endpoints for student leave allowances, rules and decisions. */
@RestController
@RequestMapping("/api/school/student-leave")
@PreAuthorize(Roles.WRITE)
class StuLvAdminController {
    private final StuLvAdminService s;
    StuLvAdminController(StuLvAdminService s) { this.s = s; }

    @GetMapping("/policy") Policy policy() { return s.policy(); }
    @PutMapping("/policy") Policy save(@RequestBody PolicyBody b) { return s.save(b); }
    @GetMapping("/requests") List<Req> requests(@RequestParam(name = "status", defaultValue = "PENDING") String status, @RequestParam(name = "q", required = false) String q) { return s.requests(status, q); }
    @PutMapping("/requests/{id}/decide") Map<String, Object> decide(@PathVariable("id") Long id, @RequestBody DecideBody b) { return s.decide(id, b); }

    @GetMapping("/docs/{docId}")
    ResponseEntity<byte[]> doc(@PathVariable("docId") Long docId) {
        Object[] f = s.doc(docId);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) f[0]).build().toString()).header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType((String) f[1])).body((byte[]) f[2]);
    }
}
