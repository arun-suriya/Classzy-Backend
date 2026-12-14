package com.centram.classzy.school.student;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.student.StuAsgDto.*;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Assignments area of the student / parent portal. */
@RestController
@RequestMapping("/api/student/asg")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuAsgController {
    private final StuAsgService s;
    public StuAsgController(StuAsgService s) { this.s = s; }

    @GetMapping("/overview") public Overview overview(@RequestParam(name = "child", required = false) Long child) { return s.overview(child); }

    @GetMapping("/list")
    public Page list(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "view", defaultValue = "ALL") String view, @RequestParam(name = "subject", required = false) String subject, @RequestParam(name = "type", required = false) String type,
                     @RequestParam(name = "status", required = false) String status, @RequestParam(name = "from", required = false) String from, @RequestParam(name = "to", required = false) String to, @RequestParam(name = "q", required = false) String q,
                     @RequestParam(name = "page", defaultValue = "1") int page, @RequestParam(name = "size", defaultValue = "6") int size) { return s.list(child, view, subject, type, status, from, to, q, page, size); }

    @GetMapping("/{kind}/{id}") public Detail detail(@RequestParam(name = "child", required = false) Long child, @PathVariable("kind") String kind, @PathVariable("id") Long id) { return s.detail(child, kind, id); }

    @PutMapping("/{kind}/{id}/submission")
    public Detail submit(@RequestParam(name = "child", required = false) Long child, @PathVariable("kind") String kind, @PathVariable("id") Long id, @RequestParam(name = "action") String action,
                         @RequestParam(name = "note", required = false) String note, @RequestParam(name = "remove", required = false) List<Long> remove, @RequestParam(name = "files", required = false) List<MultipartFile> files) { return s.submit(child, kind, id, action, note, remove, files); }

    @PostMapping("/{kind}/{id}/read")
    public Map<String, Object> read(@RequestParam(name = "child", required = false) Long child, @PathVariable("kind") String kind, @PathVariable("id") Long id) { s.markRead(child, kind, id); return Map.of("ok", true); }

    @GetMapping("/files/{fileId}")
    public ResponseEntity<byte[]> file(@RequestParam(name = "child", required = false) Long child, @PathVariable("fileId") Long fileId, @RequestParam(name = "inline", defaultValue = "false") boolean inline) {
        Object[] f = s.file(child, fileId);
        ContentDisposition cd = (inline ? ContentDisposition.inline() : ContentDisposition.attachment()).filename((String) f[0]).build();
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, cd.toString()).header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType((String) f[1])).body((byte[]) f[2]);
    }
}
