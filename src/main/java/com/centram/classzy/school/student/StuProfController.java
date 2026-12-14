package com.centram.classzy.school.student;

import java.util.Map;

import com.centram.classzy.school.student.StuProfDto.*;
import com.centram.classzy.security.Roles;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** My Profile for the student / parent portal. */
@RestController
@RequestMapping("/api/student/profile")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuProfController {
    private final StuProfService s;
    public StuProfController(StuProfService s) { this.s = s; }

    @GetMapping public View view(@RequestParam(name = "child", required = false) Long child) { return s.view(child); }
    @PutMapping("/personal") public View personal(@RequestParam(name = "child", required = false) Long child, @RequestBody Map<String, String> b) { return s.savePersonal(child, b); }
    @PutMapping("/medical") public View medical(@RequestParam(name = "child", required = false) Long child, @RequestBody Map<String, String> b) { return s.saveMedical(child, b); }

    @PostMapping("/guardians") @ResponseStatus(HttpStatus.CREATED) public View addGuardian(@RequestParam(name = "child", required = false) Long child, @RequestBody GuardianBody b) { return s.addGuardian(child, b); }
    @PutMapping("/guardians/{id}") public View updateGuardian(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id, @RequestBody GuardianBody b) { return s.updateGuardian(child, id, b); }
    @DeleteMapping("/guardians/{id}") public View deleteGuardian(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.deleteGuardian(child, id); }

    @PostMapping("/emergency") @ResponseStatus(HttpStatus.CREATED) public View addEmergency(@RequestParam(name = "child", required = false) Long child, @RequestBody EmergencyBody b) { return s.addEmergency(child, b); }
    @PutMapping("/emergency/{id}") public View updateEmergency(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id, @RequestBody EmergencyBody b) { return s.updateEmergency(child, id, b); }
    @DeleteMapping("/emergency/{id}") public View deleteEmergency(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.deleteEmergency(child, id); }

    @PostMapping("/photo") public View setPhoto(@RequestParam(name = "child", required = false) Long child, @RequestParam("file") MultipartFile file) { return s.setPhoto(child, file); }
    @GetMapping("/photo") public ResponseEntity<byte[]> photo(@RequestParam(name = "child", required = false) Long child) { return inline(s.photo(child)); }

    @PostMapping("/docs") @ResponseStatus(HttpStatus.CREATED)
    public View addDoc(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "name") String name, @RequestParam(name = "category") String category,
                       @RequestParam(name = "expiry", required = false) String expiry, @RequestParam("file") MultipartFile file) { return s.addDocument(child, name, category, expiry, file); }
    @DeleteMapping("/docs/{id}") public View deleteDoc(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.deleteDocument(child, id); }
    @GetMapping("/docs/{id}/file") public ResponseEntity<byte[]> docFile(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return attachment(s.documentFile(child, id)); }

    static ResponseEntity<byte[]> inline(Object[] f) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType((String) f[1])).body((byte[]) f[2]);
    }
    static ResponseEntity<byte[]> attachment(Object[] f) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) f[0]).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType((String) f[1])).body((byte[]) f[2]);
    }
}

/** School admin side of the same data: see what a student or parent has filled in and verify their documents. */
@RestController
@RequestMapping("/api/school/student-portal")
@PreAuthorize(Roles.WRITE)
class StuProfAdminController {
    private final StuProfService s;
    StuProfAdminController(StuProfService s) { this.s = s; }

    @GetMapping("/{studentId}") View view(@PathVariable("studentId") Long studentId) { return s.adminView(studentId); }
    @GetMapping("/{studentId}/photo") ResponseEntity<byte[]> photo(@PathVariable("studentId") Long studentId) { return StuProfController.inline(s.adminPhoto(studentId)); }
    @GetMapping("/docs/{docId}/file") ResponseEntity<byte[]> file(@PathVariable("docId") Long docId) { return StuProfController.attachment(s.adminDocumentFile(docId)); }
    @PutMapping("/docs/{docId}/review") Map<String, Object> review(@PathVariable("docId") Long docId, @RequestBody ReviewBody b) { return s.review(docId, b.status()); }
}
