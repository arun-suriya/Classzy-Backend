package com.centram.classzy.school.teacher;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.teacher.TchStudioDto.*;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Teacher portal: tests, question bank and attachments. */
@RestController
@RequestMapping("/api/teacher")
@PreAuthorize("hasRole('TEACHER')")
public class TchStudioController {
    private final TchTestService tests;
    private final TchBankService bank;

    public TchStudioController(TchTestService tests, TchBankService bank) { this.tests = tests; this.bank = bank; }

    @GetMapping("/tests/terms") public List<TermOpt> terms() { return tests.terms(); }
    @GetMapping("/tests") public List<TestRow> tests(@RequestParam(name = "sectionId", required = false) Long sectionId, @RequestParam(name = "termId", required = false) Long termId, @RequestParam(name = "subjectId", required = false) Long subjectId) { return tests.list(sectionId, termId, subjectId); }
    @PostMapping("/tests") @ResponseStatus(HttpStatus.CREATED) public Map<String, Object> createTest(@RequestBody TestBody b) { return tests.create(b); }
    @PutMapping("/tests/{examId}/{sectionId}/{subjectId}") public Map<String, Object> updateTest(@PathVariable("examId") Long examId, @PathVariable("sectionId") Long sectionId, @PathVariable("subjectId") Long subjectId, @RequestBody TestBody b) { return tests.update(examId, sectionId, subjectId, b); }
    @DeleteMapping("/tests/{examId}/{sectionId}/{subjectId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void removeTest(@PathVariable("examId") Long examId, @PathVariable("sectionId") Long sectionId, @PathVariable("subjectId") Long subjectId) { tests.cancel(examId, sectionId, subjectId); }

    @PostMapping("/files") @ResponseStatus(HttpStatus.CREATED) public FileInfo upload(@RequestParam("file") MultipartFile file) { return bank.upload(file); }
    @GetMapping("/files/{id}")
    public ResponseEntity<byte[]> file(@PathVariable("id") Long id) {
        Object[] d = bank.download(id);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename((String) d[0]).build().toString())
                .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.parseMediaType((String) d[1])).body((byte[]) d[2]);
    }
    @GetMapping("/attachments") public List<Attach> attachments(@RequestParam(name = "kind") String kind) { return bank.attachments(kind); }
    @PutMapping("/attachments/{kind}/{id}") public Attach attach(@PathVariable("kind") String kind, @PathVariable("id") Long id, @RequestBody AttachBody b) { return bank.attach(kind, id, b); }

    @GetMapping("/questions") public List<Question> questions(@RequestParam(name = "q", required = false) String q, @RequestParam(name = "topic", required = false) String topic, @RequestParam(name = "type", required = false) String type, @RequestParam(name = "subjectId", required = false) Long subjectId) { return bank.questions(q, topic, type, subjectId); }
    @PostMapping("/questions") @ResponseStatus(HttpStatus.CREATED) public Question addQuestion(@RequestBody QuestionBody b) { return bank.addQuestion(b); }
    @PutMapping("/questions/{id}") public Question updateQuestion(@PathVariable("id") Long id, @RequestBody QuestionBody b) { return bank.updateQuestion(id, b); }
    @DeleteMapping("/questions/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void deleteQuestion(@PathVariable("id") Long id) { bank.deleteQuestion(id); }
}
