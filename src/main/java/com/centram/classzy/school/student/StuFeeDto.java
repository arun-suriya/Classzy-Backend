package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuDto.Child;

public final class StuFeeDto {
    private StuFeeDto() {}

    public record TermOpt(long id, String name, String start, String end) {}
    /** status: PAID, PENDING, OVERDUE, VERIFYING (paid online, waiting for the office) */
    public record Item(long id, String name, String description, double amount, String due, String status, Long termId, String term, boolean optional, String remarks) {}
    public record DueDate(String name, String date, int daysLeft) {}
    public record Txn(long id, String date, String txn, String description, String term, double amount, String method, String status, String receiptNo, String reason, String source) {}
    public record Overview(Child child, String yearName, Long termId, String termName, List<TermOpt> terms, double total, double paid, double due, double overdue, double verifying, List<DueDate> dates, List<Txn> recent, String instructions, boolean any) {}
    public record Details(Long termId, String termName, List<TermOpt> terms, List<Item> items, double total, double paid, double due) {}
    public record PayInfo(List<Item> items, double due, String instructions, String upiId, List<String> methods, String firstDue) {}
    public record PayBody(List<Long> itemIds, String method, String reference, String payerRef, String note) {}
    public record Page(List<Txn> rows, int total, int page, int size) {}
    public record Line(String name, String description, String period, double amount) {}
    public record Receipt(String schoolName, String address, String phone, String email, String website, Long institutionId, String receiptNo, String receiptDate, String mode, String status,
                          String studentName, String admissionNo, String classLabel, String guardian, String yearName, String term,
                          String txn, String paidAt, String method, double amount, String payerRef, String reference, List<Line> lines, String words, String remarks) {}
}
