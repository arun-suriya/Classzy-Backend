package com.centram.classzy.school.student;

import java.util.Map;

import com.centram.classzy.school.student.StuLvDto.*;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Leave Application area of the student / parent portal. */
@RestController
@RequestMapping("/api/student/lv")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuLvController {
    private final StuLvService s;
    public StuLvController(StuLvService s) { this.s = s; }

    @GetMapping("/overview") public Overview overview(@RequestParam(name = "child", required = false) Long child) { return s.overview(child); }
    @GetMapping("/balance") public Balance balance(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "year", required = false) Long year) { return s.balance(child, year); }
    @GetMapping("/options") public Options options(@RequestParam(name = "child", required = false) Long child) { return s.options(child); }

    @GetMapping("/list")
    public Page list(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "year", required = false) String year, @RequestParam(name = "type", required = false) String type, @RequestParam(name = "status", required = false) String status,
                     @RequestParam(name = "q", required = false) String q, @RequestParam(name = "page", defaultValue = "1") int page, @RequestParam(name = "size", defaultValue = "5") int size) { return s.list(child, year, type, status, q, page, size); }

    @PostMapping("/apply")
    public Map<String, Object> apply(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "type") String type, @RequestParam(name = "from") String from, @RequestParam(name = "to") String to,
                                     @RequestParam(name = "reason", required = false) String reason, @RequestParam(name = "file", required = false) MultipartFile file) { return s.apply(child, type, from, to, reason, file); }

    @GetMapping("/{id}") public Detail detail(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.detail(child, id); }

    @PostMapping("/{id}/cancel") public Map<String, Object> cancel(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { s.cancel(child, id); return Map.of("ok", true); }

    @GetMapping("/files/{fileId}")
    public ResponseEntity<byte[]> file(@RequestParam(name = "child", required = false) Long child, @PathVariable("fileId") Long fileId, @RequestParam(name = "inline", defaultValue = "false") boolean inline) {
        Object[] f = s.file(child, fileId);
        ContentDisposition cd = (inline ? ContentDisposition.inline() : ContentDisposition.attachment()).filename((String) f[0]).build();
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, cd.toString()).header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType((String) f[1])).body((byte[]) f[2]);
    }
}
