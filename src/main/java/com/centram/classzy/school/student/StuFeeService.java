package com.centram.classzy.school.student;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.student.StuDto.Child;
import com.centram.classzy.school.student.StuFeeDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Student / parent Fees & Payments. Fee items are set up by the school office (sfee_items). A parent records an online payment, which stays
 * PENDING until the office verifies it; the office can also record a payment taken at the counter. Only verified payments produce a receipt.
 * No card or bank details are collected or stored here.
 */
@Service
@Transactional
public class StuFeeService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final List<String> METHODS = List.of("UPI", "CARD", "NET_BANKING", "WALLET");
    static final List<String> OFFICE_METHODS = List.of("CASH", "CHEQUE", "UPI", "CARD", "NET_BANKING", "WALLET", "BANK_TRANSFER");
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final StuService stu;

    public StuFeeService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, StuService stu) { this.jdbc = jdbc; this.current = current; this.audit = audit; this.stu = stu; }

    private long inst() { return current.institutionId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static double money(BigDecimal b) { return b == null ? 0 : b.setScale(2, RoundingMode.HALF_UP).doubleValue(); }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static long cls(Child c) { return c.classId() == null ? 0 : c.classId(); }

    private List<TermOpt> terms() {
        return jdbc.query("select id, name, start_date, end_date from terms where institution_id = ? and active order by start_date", (rs, n) -> new TermOpt(rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(4))), inst());
    }
    private Long currentTerm(List<TermOpt> terms) {
        String t = today().toString();
        return terms.stream().filter((x) -> t.compareTo(x.start()) >= 0 && t.compareTo(x.end()) <= 0).map(TermOpt::id).findFirst().orElse(terms.isEmpty() ? null : terms.get(0).id());
    }

    /** status per item for one student: PAID, VERIFYING, or open */
    private Map<Long, String> itemState(long studentId) {
        Map<Long, String> m = new HashMap<>();
        jdbc.query("select l.item_id, p.status from sfee_payment_lines l join sfee_payments p on p.id = l.payment_id where p.student_id = ? and p.institution_id = ? and p.status in ('PAID', 'PENDING')", (rs) -> {
            String s = rs.getString(2).equals("PAID") ? "PAID" : "VERIFYING";
            if (!"PAID".equals(m.get(rs.getLong(1)))) m.put(rs.getLong(1), s);
        }, studentId, inst());
        return m;
    }

    /** Items that apply to the child (class + term filter). Optional items only count once they've been paid (or are being paid). */
    private List<Item> items(Child c, Long termId) {
        Map<Long, String> state = itemState(c.id());
        LocalDate t = today();
        List<Object> a = new ArrayList<>(List.of(inst(), cls(c)));
        String w = "";
        if (termId != null) { w = " and i.term_id = ?"; a.add(termId); }
        return jdbc.query("select i.id, i.name, i.description, i.amount, i.due_date, i.term_id, te.name, i.optional, i.remarks from sfee_items i left join terms te on te.id = i.term_id where i.institution_id = ? and i.active and (i.class_id is null or i.class_id = ?)" + w + " order by i.due_date, i.id",
                (rs, n) -> {
                    long id = rs.getLong(1);
                    String st = state.get(id);
                    LocalDate due = rs.getDate(5).toLocalDate();
                    String status = st != null ? st : due.isBefore(t) ? "OVERDUE" : "PENDING";
                    return new Item(id, rs.getString(2), rs.getString(3), money(rs.getBigDecimal(4)), due.toString(), status, (Long) rs.getObject(6), rs.getString(7), rs.getBoolean(8), rs.getString(9));
                }, a.toArray());
    }
    /** items that count towards the totals: every mandatory item, plus optional items that are paid or being paid */
    private static boolean counts(Item i) { return !i.optional() || i.status().equals("PAID") || i.status().equals("VERIFYING"); }
    private static double sum(List<Item> l, String... st) { Set<String> s = Set.of(st); return l.stream().filter((i) -> s.contains(i.status())).mapToDouble(Item::amount).sum(); }

    private String instructions() { return jdbc.query("select instructions from sfee_settings where institution_id = ?", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null); }
    private String upi() { return jdbc.query("select upi_id from sfee_settings where institution_id = ?", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null); }

    // ------------------------------------------------------------------ overview / details

    @Transactional(readOnly = true)
    public Overview overview(Long child, Long termId) {
        Child c = stu.pick(child);
        List<TermOpt> terms = terms();
        Long tid = termId != null ? termId : currentTerm(terms);
        List<Item> all = items(c, tid).stream().filter(StuFeeService::counts).toList();
        double total = all.stream().mapToDouble(Item::amount).sum(), paid = sum(all, "PAID"), verifying = sum(all, "VERIFYING"), overdue = sum(all, "OVERDUE");
        List<DueDate> dates = new ArrayList<>();
        Map<String, Double> seen = new LinkedHashMap<>();
        for (Item i : items(c, null)) if (!i.status().equals("PAID") && !i.status().equals("VERIFYING") && !i.optional()) {
            String key = i.due() + "|" + (i.term() == null ? "Fees" : i.term());
            if (seen.putIfAbsent(key, i.amount()) == null) dates.add(new DueDate((i.term() == null ? "Fee" : i.term()) + " Fee Due Date", i.due(), (int) ChronoUnit.DAYS.between(today(), LocalDate.parse(i.due()))));
        }
        dates.sort((x, y) -> x.date().compareTo(y.date()));
        String termName = terms.stream().filter((x) -> tid != null && x.id() == tid).map(TermOpt::name).findFirst().orElse(null);
        return new Overview(c, stu.yearName(), tid, termName, terms, total, paid, total - paid - verifying, overdue, verifying, dates.stream().limit(4).toList(), history(c, null, null, null, null, null, 1, 5).rows(), instructions(), !all.isEmpty());
    }

    @Transactional(readOnly = true)
    public Details details(Long child, Long termId) {
        Child c = stu.pick(child);
        List<TermOpt> terms = terms();
        Long tid = termId != null ? termId : currentTerm(terms);
        List<Item> all = items(c, tid);
        List<Item> cnt = all.stream().filter(StuFeeService::counts).toList();
        double total = cnt.stream().mapToDouble(Item::amount).sum(), paid = sum(cnt, "PAID");
        return new Details(tid, terms.stream().filter((x) -> tid != null && x.id() == tid).map(TermOpt::name).findFirst().orElse(null), terms, all, total, paid, total - paid);
    }

    @Transactional(readOnly = true)
    public PayInfo payInfo(Long child, Long termId) {
        Child c = stu.pick(child);
        Long tid = termId != null ? termId : null;
        List<Item> open = items(c, tid).stream().filter((i) -> i.status().equals("PENDING") || i.status().equals("OVERDUE")).toList();
        return new PayInfo(open, open.stream().filter((i) -> !i.optional()).mapToDouble(Item::amount).sum(), instructions(), upi(), METHODS, open.stream().filter((i) -> !i.optional()).map(Item::due).findFirst().orElse(null));
    }

    // ------------------------------------------------------------------ pay

    public Txn pay(Long child, PayBody b) {
        Child c = stu.pick(child);
        Map<String, String> e = new LinkedHashMap<>();
        String method = b.method() == null ? "" : b.method().trim().toUpperCase();
        if (!METHODS.contains(method)) e.put("method", "Choose a payment method.");
        String ref = b.reference() == null ? "" : b.reference().trim();
        if (ref.length() < 6 || ref.length() > 60 || !ref.matches("[A-Za-z0-9._/-]+")) e.put("reference", "Enter the transaction / reference number you got when you paid (6-60 letters or digits).");
        String payer = b.payerRef() == null ? null : b.payerRef().trim();
        if (payer != null && payer.length() > 100) e.put("payerRef", "That is too long.");
        String note = b.note() == null ? null : b.note().trim();
        if (note != null && note.length() > 300) e.put("note", "Keep the note under 300 characters.");
        List<Long> ids = b.itemIds() == null ? List.of() : b.itemIds().stream().distinct().toList();
        if (ids.isEmpty()) e.put("itemIds", "Select at least one fee to pay.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        jdbc.query("select id from students where id = ? and institution_id = ? for update", (rs, n) -> rs.getLong(1), c.id(), inst());
        if (jdbc.queryForObject("select count(*) from sfee_payments where institution_id = ? and txn_ref = ? and status <> 'REJECTED'", Long.class, inst(), ref) > 0) throw ApiException.conflict("That transaction number has already been used.");
        Map<Long, Item> open = new HashMap<>();
        items(c, null).stream().filter((i) -> i.status().equals("PENDING") || i.status().equals("OVERDUE")).forEach((i) -> open.put(i.id(), i));
        BigDecimal total = BigDecimal.ZERO;
        List<Item> chosen = new ArrayList<>();
        for (Long id : ids) {
            Item i = open.get(id);
            if (i == null) throw ApiException.conflict("One of the selected fees is already paid, being verified or not available.");
            chosen.add(i);
            total = total.add(BigDecimal.valueOf(i.amount()));
        }
        Long pid = jdbc.queryForObject("insert into sfee_payments (institution_id, student_id, txn_ref, method, amount, status, source, payer_ref, note, created_by) values (?, ?, ?, ?, ?, 'PENDING', 'PORTAL', ?, ?, ?) returning id", Long.class,
                inst(), c.id(), ref, method, total, payer == null || payer.isEmpty() ? null : payer, note == null || note.isEmpty() ? null : note, current.principal().email());
        for (Item i : chosen) jdbc.update("insert into sfee_payment_lines (payment_id, item_id, amount) values (?, ?, ?)", pid, i.id(), BigDecimal.valueOf(i.amount()));
        audit.record("STUDENT_FEE_PAYMENT_SUBMITTED", "STUDENT", c.id(), inst(), "Payment of Rs. " + total + " (ref " + ref + ") submitted for " + c.name() + " from the " + (c.self() ? "student" : "parent") + " portal, waiting for verification");
        return history(c, null, null, null, null, null, 1, 50).rows().stream().filter((t) -> t.id() == pid).findFirst().orElseThrow(() -> ApiException.notFound("Payment"));
    }

    // ------------------------------------------------------------------ history / receipts

    private String describe(long paymentId) {
        List<String> n = jdbc.query("select i.name from sfee_payment_lines l join sfee_items i on i.id = l.item_id where l.payment_id = ? order by l.id", (rs, x) -> rs.getString(1), paymentId);
        return n.size() <= 2 ? String.join(", ", n) : n.get(0) + ", " + n.get(1) + " +" + (n.size() - 2) + " more";
    }

    @Transactional(readOnly = true)
    public Page history(Child c, Long termId, String method, String status, String from, String to, int page, int size) {
        List<Object> a = new ArrayList<>(List.of(inst(), c.id()));
        StringBuilder w = new StringBuilder();
        if (termId != null) { w.append(" and exists (select 1 from sfee_payment_lines l join sfee_items i on i.id = l.item_id where l.payment_id = p.id and i.term_id = ?)"); a.add(termId); }
        if (method != null && !method.isBlank() && !method.equalsIgnoreCase("ALL")) { w.append(" and p.method = ?"); a.add(method.trim().toUpperCase()); }
        if (status != null && !status.isBlank() && !status.equalsIgnoreCase("ALL")) { w.append(" and p.status = ?"); a.add(status.trim().toUpperCase()); }
        try {
            if (from != null && !from.isBlank()) { w.append(" and p.paid_at >= ?"); a.add(Date.valueOf(LocalDate.parse(from.trim()))); }
            if (to != null && !to.isBlank()) { w.append(" and p.paid_at < ?"); a.add(Date.valueOf(LocalDate.parse(to.trim()).plusDays(1))); }
        } catch (java.time.format.DateTimeParseException ex) { throw ApiException.badRequest("Pick a valid date."); }
        int sz = Math.max(5, Math.min(size, 50)), pg = Math.max(page, 1);
        long total = jdbc.queryForObject("select count(*) from sfee_payments p where p.institution_id = ? and p.student_id = ?" + w, Long.class, a.toArray());
        List<Object> b = new ArrayList<>(a); b.add(sz); b.add((pg - 1) * sz);
        List<Txn> rows = jdbc.query("select p.id, p.paid_at, p.txn_ref, p.amount, p.method, p.status, p.receipt_no, p.reject_reason, p.source, (select string_agg(distinct te.name, ', ') from sfee_payment_lines l join sfee_items i on i.id = l.item_id join terms te on te.id = i.term_id where l.payment_id = p.id)"
                + " from sfee_payments p where p.institution_id = ? and p.student_id = ?" + w + " order by p.paid_at desc, p.id desc limit ? offset ?",
                (rs, n) -> new Txn(rs.getLong(1), rs.getTimestamp(2).toInstant().atZone(IST).toLocalDate().toString(), rs.getString(3), describe(rs.getLong(1)), rs.getString(10), money(rs.getBigDecimal(4)), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9)), b.toArray());
        return new Page(rows, (int) total, pg, sz);
    }

    @Transactional(readOnly = true)
    public Page history(Long child, Long termId, String method, String status, String from, String to, int page, int size) { return history(stu.pick(child), termId, method, status, from, to, page, size); }

    @Transactional(readOnly = true)
    public List<Txn> receipts(Long child, Long termId, String q) {
        Child c = stu.pick(child);
        String needle = q == null ? "" : q.trim().toLowerCase();
        return history(c, termId, null, "PAID", null, null, 1, 50).rows().stream().filter((t) -> needle.isEmpty() || (t.receiptNo() != null && t.receiptNo().toLowerCase().contains(needle)) || t.description().toLowerCase().contains(needle)).toList();
    }

    @Transactional(readOnly = true)
    public Receipt receipt(Long child, Long paymentId) {
        Child c = stu.pick(child);
        Object[] p = jdbc.query("select receipt_no, txn_ref, method, amount, status, payer_ref, note, paid_at, verified_at, source from sfee_payments where id = ? and student_id = ? and institution_id = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getTimestamp(8), rs.getTimestamp(9), rs.getString(10) }, paymentId, c.id(), inst()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Receipt"));
        if (!"PAID".equals(p[4])) throw ApiException.conflict("A receipt is available once the school has verified the payment.");
        List<Line> lines = jdbc.query("select i.name, i.description, te.name, te.start_date, te.end_date, l.amount from sfee_payment_lines l join sfee_items i on i.id = l.item_id left join terms te on te.id = i.term_id where l.payment_id = ? order by l.id",
                (rs, n) -> new Line(rs.getString(1), rs.getString(2), rs.getString(3) == null ? "—" : rs.getString(3) + (rs.getDate(4) == null ? "" : " (" + rs.getDate(4).toLocalDate().format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)) + " – " + rs.getDate(5).toLocalDate().format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)) + ")"), money(rs.getBigDecimal(6))), paymentId);
        Map<String, Object> school = jdbc.queryForMap("select * from institutions where id = ?", inst());
        String guardian = jdbc.query("select guardian_name from students where id = ?", (rs, n) -> rs.getString(1), c.id()).stream().findFirst().orElse(null);
        String term = lines.stream().map(Line::period).filter((s) -> !s.equals("—")).map((s) -> s.contains(" (") ? s.substring(0, s.indexOf(" (")) : s).distinct().reduce((x, y) -> x + ", " + y).orElse("—");
        java.sql.Timestamp ver = (java.sql.Timestamp) p[8], paid = (java.sql.Timestamp) p[7];
        double amount = money((BigDecimal) p[3]);
        String addr = pick(school, "address", "address_line1", "address_line_1", "street");
        String city = pick(school, "city", "district"), state = pick(school, "state"), pin = pick(school, "pincode", "postal_code", "zip");
        String full = String.join(", ", java.util.stream.Stream.of(addr, city, state).filter((s) -> s != null && !s.isBlank()).toList()) + (pin == null || pin.isBlank() ? "" : " - " + pin);
        String method = (String) p[2];
        return new Receipt(String.valueOf(school.get("name")), full.isBlank() ? null : full, pick(school, "phone", "contact_phone", "mobile", "contact_number"), pick(school, "email", "contact_email", "admin_email"), pick(school, "website", "web_site", "url"), inst(),
                (String) p[0], (ver == null ? paid : ver).toInstant().atZone(IST).format(D), method.replace('_', ' '), "PAID", c.name(), c.admissionNo(), StuService.label(c), guardian, stu.yearName(), term,
                (String) p[1], paid.toInstant().atZone(IST).format(DT), method.replace('_', ' '), amount, (String) p[5], (String) p[1], lines, words(amount), (String) p[6]);
    }
    private static String pick(Map<String, Object> m, String... keys) { for (String k : keys) { Object v = m.get(k); if (v != null && !v.toString().isBlank()) return v.toString(); } return null; }

    // ------------------------------------------------------------------ amount in words (Indian numbering)

    private static final String[] ONES = { "", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen" };
    private static final String[] TENS = { "", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety" };
    private static String below100(long n) { return n < 20 ? ONES[(int) n] : TENS[(int) n / 10] + (n % 10 == 0 ? "" : " " + ONES[(int) n % 10]); }
    private static String below1000(long n) { return n < 100 ? below100(n) : ONES[(int) n / 100] + " Hundred" + (n % 100 == 0 ? "" : " " + below100(n % 100)); }
    static String words(double amount) {
        long rupees = (long) Math.floor(amount + 1e-9), paise = Math.round((amount - rupees) * 100);
        if (rupees == 0 && paise == 0) return "Rupees Zero Only";
        StringBuilder s = new StringBuilder();
        long crore = rupees / 10000000, lakh = rupees / 100000 % 100, thousand = rupees / 1000 % 100, rest = rupees % 1000;
        if (crore > 0) s.append(below1000(crore)).append(" Crore ");
        if (lakh > 0) s.append(below100(lakh)).append(" Lakh ");
        if (thousand > 0) s.append(below100(thousand)).append(" Thousand ");
        if (rest > 0) s.append(below1000(rest)).append(' ');
        String r = s.toString().trim();
        return "Rupees " + (r.isEmpty() ? "Zero" : r) + (paise > 0 ? " and " + below100(paise) + " Paise" : "") + " Only";
    }
}
