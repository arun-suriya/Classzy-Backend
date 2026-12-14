package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuFeeDto.*;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Fees & Payments area of the student / parent portal. */
@RestController
@RequestMapping("/api/student/fee")
@PreAuthorize("hasAnyRole('STUDENT', 'PARENT')")
public class StuFeeController {
    private final StuFeeService s;
    public StuFeeController(StuFeeService s) { this.s = s; }

    @GetMapping("/overview") public Overview overview(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term) { return s.overview(child, term); }
    @GetMapping("/details") public Details details(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term) { return s.details(child, term); }
    @GetMapping("/payable") public PayInfo payable(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term) { return s.payInfo(child, term); }
    @PostMapping("/pay") public Txn pay(@RequestParam(name = "child", required = false) Long child, @RequestBody PayBody body) { return s.pay(child, body); }

    @GetMapping("/history")
    public Page history(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term, @RequestParam(name = "method", required = false) String method, @RequestParam(name = "status", required = false) String status,
                        @RequestParam(name = "from", required = false) String from, @RequestParam(name = "to", required = false) String to, @RequestParam(name = "page", defaultValue = "1") int page, @RequestParam(name = "size", defaultValue = "10") int size) { return s.history(child, term, method, status, from, to, page, size); }

    @GetMapping("/receipts") public List<Txn> receipts(@RequestParam(name = "child", required = false) Long child, @RequestParam(name = "term", required = false) Long term, @RequestParam(name = "q", required = false) String q) { return s.receipts(child, term, q); }
    @GetMapping("/receipts/{id}") public Receipt receipt(@RequestParam(name = "child", required = false) Long child, @PathVariable("id") Long id) { return s.receipt(child, id); }
}
