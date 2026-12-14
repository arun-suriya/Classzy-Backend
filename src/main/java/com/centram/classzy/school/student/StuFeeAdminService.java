package com.centram.classzy.school.student;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** School office side of student fees: fee structure, verifying online payments, recording counter payments. */
@Service
@Transactional
class StuFeeAdminService {
    record Opt(long id, String name) {}
    record Options(List<Opt> classes, List<Opt> terms, List<String> methods) {}
    record ItemRow(long id, Long classId, String className, Long termId, String termName, String name, String description, double amount, String dueDate, boolean optional, String remarks, boolean active, boolean used) {}
    record ItemBody(Long classId, Long termId, String name, String description, Double amount, String dueDate, Boolean optional, String remarks, Boolean active) {}
    record PayRow(long id, long studentId, String student, String admissionNo, String classLabel, double amount, String method, String reference, String payerRef, String note, String status, String source, String createdAt, String receiptNo, String items, String rejectReason) {}
    record StudentRow(long id, String name, String admissionNo, String classLabel) {}
    record OpenItem(long id, String name, double amount, String dueDate, String term) {}
    record OfflineBody(Long studentId, List<Long> itemIds, String method, String reference, String note) {}
    record RejectBody(String reason) {}
    record Settings(String instructions, String upiId) {}
    record Summary(double expected, double collected, double outstanding, int pendingCount, double pendingAmount, int students) {}

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", java.util.Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;

    StuFeeAdminService(JdbcTemplate jdbc, CurrentUser current, AuditService audit) { this.jdbc = jdbc; this.current = current; this.audit = audit; }

    private long inst() { return current.institutionId(); }
    private static double money(BigDecimal b) { return b == null ? 0 : b.setScale(2, java.math.RoundingMode.HALF_UP).doubleValue(); }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }

    @Transactional(readOnly = true)
    Options options() {
        return new Options(jdbc.query("select id, name from school_classes where institution_id = ? and active order by name", (rs, n) -> new Opt(rs.getLong(1), rs.getString(2)), inst()),
                jdbc.query("select id, name from terms where institution_id = ? and active order by start_date", (rs, n) -> new Opt(rs.getLong(1), rs.getString(2)), inst()), StuFeeService.OFFICE_METHODS);
    }

    // ------------------------------------------------------------------ fee structure

    @Transactional(readOnly = true)
    List<ItemRow> items(Long termId, Long classId) {
        List<Object> a = new ArrayList<>(List.of(inst()));
        String w = "";
        if (termId != null) { w += " and i.term_id = ?"; a.add(termId); }
        if (classId != null) { w += " and (i.class_id = ? or i.class_id is null)"; a.add(classId); }
        return jdbc.query("select i.id, i.class_id, c.name, i.term_id, t.name, i.name, i.description, i.amount, i.due_date, i.optional, i.remarks, i.active, exists (select 1 from sfee_payment_lines l where l.item_id = i.id) from sfee_items i"
                + " left join school_classes c on c.id = i.class_id left join terms t on t.id = i.term_id where i.institution_id = ?" + w + " order by i.due_date, i.name",
                (rs, n) -> new ItemRow(rs.getLong(1), (Long) rs.getObject(2), rs.getString(3), (Long) rs.getObject(4), rs.getString(5), rs.getString(6), rs.getString(7), money(rs.getBigDecimal(8)), day(rs.getDate(9)), rs.getBoolean(10), rs.getString(11), rs.getBoolean(12), rs.getBoolean(13)), a.toArray());
    }

    private Object[] check(ItemBody b) {
        Map<String, String> e = new LinkedHashMap<>();
        String name = b.name() == null ? "" : b.name().trim();
        if (name.isEmpty() || name.length() > 120) e.put("name", "Enter a fee name (up to 120 characters).");
        if (b.amount() == null || b.amount() <= 0 || b.amount() > 10000000) e.put("amount", "Enter an amount greater than 0.");
        LocalDate due = null;
        try { due = LocalDate.parse(b.dueDate() == null ? "" : b.dueDate().trim()); } catch (java.time.format.DateTimeParseException x) { e.put("dueDate", "Pick the due date."); }
        if (b.classId() != null && count("select count(*) from school_classes where id = ? and institution_id = ?", b.classId(), inst()) == 0) e.put("classId", "Choose a valid class.");
        if (b.termId() != null && count("select count(*) from terms where id = ? and institution_id = ?", b.termId(), inst()) == 0) e.put("termId", "Choose a valid term.");
        String desc = b.description() == null ? null : b.description().trim();
        if (desc != null && desc.length() > 300) e.put("description", "Keep the description under 300 characters.");
        String rem = b.remarks() == null ? null : b.remarks().trim();
        if (rem != null && rem.length() > 200) e.put("remarks", "Keep the remarks under 200 characters.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        return new Object[] { name, desc == null || desc.isEmpty() ? null : desc, BigDecimal.valueOf(b.amount()).setScale(2, java.math.RoundingMode.HALF_UP), Date.valueOf(due), rem == null || rem.isEmpty() ? null : rem };
    }

    Map<String, Object> createItem(ItemBody b) {
        Object[] v = check(b);
        Long id = jdbc.queryForObject("insert into sfee_items (institution_id, class_id, term_id, name, description, amount, due_date, optional, remarks) values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), b.classId(), b.termId(), v[0], v[1], v[2], v[3], Boolean.TRUE.equals(b.optional()), v[4]);
        audit.record("FEE_ITEM_CREATED", "FEE_ITEM", id, inst(), "Fee item \"" + v[0] + "\" created (Rs. " + v[2] + ")");
        return Map.of("id", id);
    }

    Map<String, Object> updateItem(Long id, ItemBody b) {
        Object[] v = check(b);
        boolean used = count("select count(*) from sfee_payment_lines where item_id = ?", id) > 0;
        if (used) {
            BigDecimal old = jdbc.queryForObject("select amount from sfee_items where id = ? and institution_id = ?", BigDecimal.class, id, inst());
            if (old.compareTo((BigDecimal) v[2]) != 0) throw ApiException.conflict("Payments already exist for this fee, so its amount can't be changed. Create a new fee instead.");
        }
        int n = jdbc.update("update sfee_items set class_id = ?, term_id = ?, name = ?, description = ?, amount = ?, due_date = ?, optional = ?, remarks = ?, active = ? where id = ? and institution_id = ?",
                b.classId(), b.termId(), v[0], v[1], v[2], v[3], Boolean.TRUE.equals(b.optional()), v[4], b.active() == null || b.active(), id, inst());
        if (n == 0) throw ApiException.notFound("Fee item");
        audit.record("FEE_ITEM_UPDATED", "FEE_ITEM", id, inst(), "Fee item \"" + v[0] + "\" updated");
        return Map.of("id", id);
    }

    void deleteItem(Long id) {
        if (count("select count(*) from sfee_items where id = ? and institution_id = ?", id, inst()) == 0) throw ApiException.notFound("Fee item");
        if (count("select count(*) from sfee_payment_lines where item_id = ?", id) > 0) {
            jdbc.update("update sfee_items set active = false where id = ?", id);
        } else jdbc.update("delete from sfee_items where id = ?", id);
        audit.record("FEE_ITEM_REMOVED", "FEE_ITEM", id, inst(), "Fee item removed");
    }

    // ------------------------------------------------------------------ payments

    @Transactional(readOnly = true)
    List<PayRow> payments(String status, String q) {
        List<Object> a = new ArrayList<>(List.of(inst()));
        String w = "";
        if (status != null && !status.isBlank() && !status.equalsIgnoreCase("ALL")) { w += " and p.status = ?"; a.add(status.trim().toUpperCase()); }
        if (q != null && !q.isBlank()) { w += " and (lower(s.full_name) like ? or lower(s.admission_no) like ? or lower(coalesce(p.txn_ref, '')) like ? or lower(coalesce(p.receipt_no, '')) like ?)"; String l = "%" + q.trim().toLowerCase() + "%"; a.add(l); a.add(l); a.add(l); a.add(l); }
        return jdbc.query("select p.id, s.id, s.full_name, s.admission_no, c.name, p.amount, p.method, p.txn_ref, p.payer_ref, p.note, p.status, p.source, p.created_at, p.receipt_no, p.reject_reason,"
                + " (select string_agg(i.name, ', ' order by l.id) from sfee_payment_lines l join sfee_items i on i.id = l.item_id where l.payment_id = p.id) from sfee_payments p join students s on s.id = p.student_id left join school_classes c on c.id = s.school_class_id"
                + " where p.institution_id = ?" + w + " order by case p.status when 'PENDING' then 0 else 1 end, p.created_at desc limit 200",
                (rs, n) -> new PayRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), money(rs.getBigDecimal(6)), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12),
                        rs.getTimestamp(13).toInstant().atZone(IST).format(DT), rs.getString(14), rs.getString(16), rs.getString(15)), a.toArray());
    }

    /** REC + yyyyMMdd + running number of the day; the advisory lock keeps two verifications from taking the same number. */
    private String nextReceipt() {
        jdbc.query("select pg_advisory_xact_lock(?)", (rs) -> { }, inst() + 4800000L);
        String prefix = "REC" + LocalDate.now(IST).format(DateTimeFormatter.BASIC_ISO_DATE) + "-";
        long n = count("select count(*) from sfee_payments where institution_id = ? and receipt_no like ?", inst(), prefix + "%");
        String no;
        do { no = prefix + String.format("%03d", ++n); } while (count("select count(*) from sfee_payments where institution_id = ? and receipt_no = ?", inst(), no) > 0);
        return no;
    }

    Map<String, Object> verify(Long id) {
        Object[] p = jdbc.query("select status, student_id, amount from sfee_payments where id = ? and institution_id = ? for update", (rs, n) -> new Object[] { rs.getString(1), rs.getLong(2), rs.getBigDecimal(3) }, id, inst()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Payment"));
        if (!"PENDING".equals(p[0])) throw ApiException.conflict("This payment has already been " + ("PAID".equals(p[0]) ? "verified." : "rejected."));
        String no = nextReceipt();
        jdbc.update("update sfee_payments set status = 'PAID', receipt_no = ?, verified_by = ?, verified_at = now() where id = ?", no, current.principal().email(), id);
        audit.record("FEE_PAYMENT_VERIFIED", "STUDENT", (Long) p[1], inst(), "Payment of Rs. " + p[2] + " verified, receipt " + no);
        return Map.of("receiptNo", no);
    }

    Map<String, Object> reject(Long id, RejectBody b) {
        String reason = b == null || b.reason() == null ? "" : b.reason().trim();
        if (reason.length() < 3 || reason.length() > 300) throw new FieldErrorsException(Map.of("reason", "Tell the parent why (3-300 characters)."));
        Object[] p = jdbc.query("select status, student_id from sfee_payments where id = ? and institution_id = ? for update", (rs, n) -> new Object[] { rs.getString(1), rs.getLong(2) }, id, inst()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Payment"));
        if (!"PENDING".equals(p[0])) throw ApiException.conflict("Only payments waiting for verification can be rejected.");
        jdbc.update("update sfee_payments set status = 'REJECTED', reject_reason = ?, verified_by = ?, verified_at = now() where id = ?", reason, current.principal().email(), id);
        audit.record("FEE_PAYMENT_REJECTED", "STUDENT", (Long) p[1], inst(), "Payment rejected: " + reason);
        return Map.of("ok", true);
    }

    @Transactional(readOnly = true)
    List<StudentRow> students(String q) {
        String l = "%" + (q == null ? "" : q.trim().toLowerCase()) + "%";
        return jdbc.query("select s.id, s.full_name, s.admission_no, coalesce(c.name, '') || coalesce(' – ' || sec.name, '') from students s left join school_classes c on c.id = s.school_class_id left join sections sec on sec.id = s.section_id where s.institution_id = ? and s.active and (lower(s.full_name) like ? or lower(s.admission_no) like ?) order by s.full_name limit 20",
                (rs, n) -> new StudentRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), inst(), l, l);
    }

    @Transactional(readOnly = true)
    List<OpenItem> openItems(Long studentId) {
        Long classId = jdbc.query("select school_class_id from students where id = ? and institution_id = ?", (rs, n) -> (Long) rs.getObject(1), studentId, inst()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Student"));
        return jdbc.query("select i.id, i.name, i.amount, i.due_date, t.name from sfee_items i left join terms t on t.id = i.term_id where i.institution_id = ? and i.active and (i.class_id is null or i.class_id = ?)"
                + " and not exists (select 1 from sfee_payment_lines l join sfee_payments p on p.id = l.payment_id where l.item_id = i.id and p.student_id = ? and p.status in ('PAID', 'PENDING')) order by i.due_date, i.name",
                (rs, n) -> new OpenItem(rs.getLong(1), rs.getString(2), money(rs.getBigDecimal(3)), day(rs.getDate(4)), rs.getString(5)), inst(), classId, studentId);
    }

    /** A payment taken at the counter: recorded as already verified. */
    Map<String, Object> offline(OfflineBody b) {
        Map<String, String> e = new LinkedHashMap<>();
        String method = b.method() == null ? "" : b.method().trim().toUpperCase();
        if (!StuFeeService.OFFICE_METHODS.contains(method)) e.put("method", "Choose a payment method.");
        String ref = b.reference() == null ? null : b.reference().trim();
        if (ref != null && ref.length() > 60) e.put("reference", "Keep the reference under 60 characters.");
        if (b.studentId() == null) e.put("studentId", "Choose a student.");
        if (b.itemIds() == null || b.itemIds().isEmpty()) e.put("itemIds", "Select at least one fee.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        jdbc.query("select id from students where id = ? and institution_id = ? for update", (rs, n) -> rs.getLong(1), b.studentId(), inst());
        Map<Long, OpenItem> open = new LinkedHashMap<>();
        openItems(b.studentId()).forEach((o) -> open.put(o.id(), o));
        BigDecimal total = BigDecimal.ZERO;
        List<OpenItem> chosen = new ArrayList<>();
        for (Long id : b.itemIds().stream().distinct().toList()) {
            OpenItem o = open.get(id);
            if (o == null) throw ApiException.conflict("One of the selected fees is already paid or being verified.");
            chosen.add(o); total = total.add(BigDecimal.valueOf(o.amount()));
        }
        String no = nextReceipt();
        Long pid = jdbc.queryForObject("insert into sfee_payments (institution_id, student_id, receipt_no, txn_ref, method, amount, status, source, note, created_by, verified_by, verified_at) values (?, ?, ?, ?, ?, ?, 'PAID', 'OFFICE', ?, ?, ?, now()) returning id", Long.class,
                inst(), b.studentId(), no, ref == null || ref.isEmpty() ? null : ref, method, total, b.note() == null || b.note().isBlank() ? null : b.note().trim(), current.principal().email(), current.principal().email());
        for (OpenItem o : chosen) jdbc.update("insert into sfee_payment_lines (payment_id, item_id, amount) values (?, ?, ?)", pid, o.id(), BigDecimal.valueOf(o.amount()));
        audit.record("FEE_PAYMENT_RECORDED", "STUDENT", b.studentId(), inst(), "Counter payment of Rs. " + total + " recorded, receipt " + no);
        return Map.of("id", pid, "receiptNo", no);
    }

    @Transactional(readOnly = true)
    Summary summary() {
        double expected = money(jdbc.queryForObject("select coalesce(sum(i.amount * (select count(*) from students s where s.institution_id = i.institution_id and s.active and (i.class_id is null or s.school_class_id = i.class_id))), 0) from sfee_items i where i.institution_id = ? and i.active and not i.optional", BigDecimal.class, inst()));
        double collected = money(jdbc.queryForObject("select coalesce(sum(amount), 0) from sfee_payments where institution_id = ? and status = 'PAID'", BigDecimal.class, inst()));
        return new Summary(expected, collected, Math.max(0, expected - collected), (int) count("select count(*) from sfee_payments where institution_id = ? and status = 'PENDING'", inst()),
                money(jdbc.queryForObject("select coalesce(sum(amount), 0) from sfee_payments where institution_id = ? and status = 'PENDING'", BigDecimal.class, inst())), (int) count("select count(*) from students where institution_id = ? and active", inst()));
    }

    @Transactional(readOnly = true)
    Settings settings() { return jdbc.query("select instructions, upi_id from sfee_settings where institution_id = ?", (rs, n) -> new Settings(rs.getString(1), rs.getString(2)), inst()).stream().findFirst().orElse(new Settings(null, null)); }

    Settings saveSettings(Settings b) {
        String ins = b.instructions() == null ? null : b.instructions().trim(), upi = b.upiId() == null ? null : b.upiId().trim();
        Map<String, String> e = new LinkedHashMap<>();
        if (ins != null && ins.length() > 1000) e.put("instructions", "Keep the instructions under 1000 characters.");
        if (upi != null && !upi.isEmpty() && !upi.matches("[A-Za-z0-9._-]{2,64}@[A-Za-z0-9.-]{2,32}")) e.put("upiId", "Enter a valid UPI ID like school@bank.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        jdbc.update("insert into sfee_settings (institution_id, instructions, upi_id) values (?, ?, ?) on conflict (institution_id) do update set instructions = excluded.instructions, upi_id = excluded.upi_id, updated_at = now()", inst(), ins == null || ins.isEmpty() ? null : ins, upi == null || upi.isEmpty() ? null : upi);
        return settings();
    }
}
