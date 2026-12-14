package com.centram.classzy.school.student;

import java.io.IOException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
import com.centram.classzy.school.student.StuDto.Opt;
import com.centram.classzy.school.student.StuLvDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Leave Application area of the student / parent portal. Requests are the same school_att_leaves rows the school office and
 * the teachers already work with, so an approval there shows up here (and marks the child On Leave in attendance).
 * Allowances per leave type and the rules come from sleave_policy / sleave_settings (sensible defaults when the school has set none).
 */
@Service
@Transactional
public class StuLvService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH);
    private static final long MAX_BYTES = 5L * 1024 * 1024;

    /** code, label, default days per year, default "certificate needed after N days", default note */
    static final List<Object[]> TYPES = List.of(
            new Object[] { "MEDICAL", "Medical Leave", 8, 2, "For illness / medical reasons. Certificate needed for longer absences." },
            new Object[] { "FAMILY", "Family Leave", 4, null, "For family occasions. Requires prior approval." },
            new Object[] { "FUNCTION", "Function / Event", 3, null, "For planned functions or events. Subject to approval." },
            new Object[] { "TRAVEL", "Travel", 2, null, "For planned travel. Requires prior approval." },
            new Object[] { "OTHER", "Other", 3, null, "For any other reason. As per school policy." });
    private static final List<String> DEFAULT_GUIDELINES = List.of("Submit your request as early as you can.", "Attach a medical certificate for medical leave of more than 2 days.", "Leaves are subject to approval by the class teacher / school administration.", "You will be notified once the request is approved or rejected.", "In case of an emergency, contact the class teacher.");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final StuService stu;
    private Boolean hasEnd;

    public StuLvService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, StuService stu) { this.jdbc = jdbc; this.current = current; this.audit = audit; this.stu = stu; }

    private long inst() { return current.institutionId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static String stamp(Timestamp t) { return t == null ? null : t.toInstant().atZone(IST).format(STAMP); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); if (t.isEmpty()) return null; return t.length() > max ? t.substring(0, max) : t; }
    private static int days(LocalDate a, LocalDate b) { return (int) ChronoUnit.DAYS.between(a, b) + 1; }
    private static String label(String code) { for (Object[] t : TYPES) if (t[0].equals(code)) return (String) t[1]; return code; }

    // ------------------------------------------------------------------ year, policy, settings

    private record Yr(long id, String name, LocalDate start, LocalDate end) {}

    private synchronized boolean endCol() {
        if (hasEnd == null) hasEnd = jdbc.queryForObject("select count(*) from information_schema.columns where table_name = 'academic_years' and column_name = 'end_date' and table_schema = current_schema()", Integer.class) > 0;
        return hasEnd;
    }
    private Yr yearRow(String where, Object... a) {
        String end = endCol() ? "coalesce(end_date, start_date + interval '1 year' - interval '1 day')::date" : "(start_date + interval '1 year' - interval '1 day')::date";
        List<Yr> l = jdbc.query("select id, name, start_date, " + end + " from academic_years where institution_id = ? " + where, (rs, n) -> new Yr(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4).toLocalDate()), prepend(inst(), a));
        return l.isEmpty() ? null : l.get(0);
    }
    private static Object[] prepend(Object first, Object[] rest) { Object[] r = new Object[rest.length + 1]; r[0] = first; System.arraycopy(rest, 0, r, 1, rest.length); return r; }
    private Yr currentYear() {
        Yr y = yearRow("and active order by is_current desc, start_date desc limit 1");
        if (y != null) return y;
        LocalDate t = today(); int sy = t.getMonthValue() >= 4 ? t.getYear() : t.getYear() - 1;
        return new Yr(0, sy + "-" + (sy + 1), LocalDate.of(sy, 4, 1), LocalDate.of(sy + 1, 3, 31));
    }
    private List<Yr> years() {
        String end = endCol() ? "coalesce(end_date, start_date + interval '1 year' - interval '1 day')::date" : "(start_date + interval '1 year' - interval '1 day')::date";
        return jdbc.query("select id, name, start_date, " + end + " from academic_years where institution_id = ? order by start_date desc", (rs, n) -> new Yr(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4).toLocalDate()), inst());
    }
    private String yearOf(LocalDate d, List<Yr> ys) { for (Yr y : ys) if (!d.isBefore(y.start()) && !d.isAfter(y.end())) return y.name(); return String.valueOf(d.getYear()); }

    private record Pol(int days, Integer docAfter, String notes) {}
    private Map<String, Pol> policy() {
        Map<String, Pol> m = new LinkedHashMap<>();
        for (Object[] t : TYPES) m.put((String) t[0], new Pol((Integer) t[2], (Integer) t[3], (String) t[4]));
        jdbc.query("select leave_type, days_per_year, doc_after_days, notes from sleave_policy where institution_id = ?", (rs) -> {
            String c = rs.getString(1);
            if (m.containsKey(c)) { Integer d = (Integer) rs.getObject(3); String nt = rs.getString(4); m.put(c, new Pol(rs.getInt(2), d, nt == null || nt.isBlank() ? m.get(c).notes() : nt)); }
        }, inst());
        return m;
    }
    private Rules rules() {
        List<Rules> r = jdbc.query("select advance_days, max_days, backdate_days from sleave_settings where institution_id = ?", (rs, n) -> new Rules(rs.getInt(1), rs.getInt(2), rs.getInt(3), today().toString()), inst());
        return r.isEmpty() ? new Rules(0, 15, 7, today().toString()) : r.get(0);
    }
    private List<String> guidelines() {
        List<String> g = jdbc.query("select guidelines from sleave_settings where institution_id = ?", (rs, n) -> rs.getString(1), inst());
        if (g.isEmpty() || g.get(0) == null || g.get(0).isBlank()) return DEFAULT_GUIDELINES;
        return java.util.Arrays.stream(g.get(0).split("\\r?\\n")).map(String::trim).filter((s) -> !s.isEmpty()).toList();
    }

    // ------------------------------------------------------------------ balance maths

    private record Req(long id, String type, LocalDate from, LocalDate to, String status) {}
    private List<Req> reqs(long studentId) {
        return jdbc.query("select id, leave_type, from_date, to_date, status from school_att_leaves where student_id = ? and institution_id = ? and status in ('PENDING', 'APPROVED')", (rs, n) -> new Req(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4).toLocalDate(), rs.getString(5)), studentId, inst());
    }
    private static int overlap(Req r, Yr y) {
        LocalDate a = r.from().isBefore(y.start()) ? y.start() : r.from(), b = r.to().isAfter(y.end()) ? y.end() : r.to();
        return b.isBefore(a) ? 0 : days(a, b);
    }
    private List<Bal> balances(long studentId, Yr y) {
        Map<String, Pol> pol = policy(); List<Req> rq = reqs(studentId);
        List<Bal> out = new ArrayList<>();
        for (Map.Entry<String, Pol> e : pol.entrySet()) {
            int used = 0, pd = 0, pc = 0;
            for (Req r : rq) { if (!r.type().equals(e.getKey())) continue; int d = overlap(r, y); if (d == 0) continue; if (r.status().equals("APPROVED")) used += d; else { pd += d; pc++; } }
            int allowed = e.getValue().days();
            int rem = Math.max(0, allowed - used - pd);
            out.add(new Bal(e.getKey(), label(e.getKey()), allowed, used, pd, pc, rem, allowed == 0 ? 0 : Math.min(100, (int) Math.round((used + pd) * 100.0 / allowed)), e.getValue().docAfter(), e.getValue().notes()));
        }
        return out;
    }
    private static Bal sum(List<Bal> l) {
        int a = 0, u = 0, pd = 0, pc = 0, r = 0;
        for (Bal b : l) { a += b.allowed(); u += b.used(); pd += b.pendingDays(); pc += b.pendingCount(); r += b.remaining(); }
        return new Bal("TOTAL", "Total", a, u, pd, pc, r, a == 0 ? 0 : Math.min(100, (int) Math.round((u + pd) * 100.0 / a)), null, null);
    }

    // ------------------------------------------------------------------ rows

    private static final String SEL = "select l.id, l.leave_type, l.from_date, l.to_date, l.reason, l.status, l.created_at, l.decided_by, l.decided_at, l.decision_note, (select count(*) from sleave_docs d where d.leave_id = l.id) from school_att_leaves l ";
    private Row row(java.sql.ResultSet rs, List<Yr> ys) throws java.sql.SQLException {
        LocalDate f = rs.getDate(3).toLocalDate(), t = rs.getDate(4).toLocalDate(); Timestamp ca = rs.getTimestamp(7);
        LocalDate applied = ca == null ? f : ca.toInstant().atZone(IST).toLocalDate();
        long id = rs.getLong(1);
        return new Row(id, "LV" + applied.format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + String.format("%03d", id % 1000), yearOf(f, ys), rs.getString(2), label(rs.getString(2)), f.toString(), t.toString(), days(f, t), rs.getString(5), rs.getString(6), stamp(ca), rs.getInt(11) > 0);
    }

    @Transactional(readOnly = true)
    public Overview overview(Long child) {
        Child c = stu.pick(child); Yr y = currentYear(); List<Yr> ys = years();
        List<Bal> bal = balances(c.id(), y); Bal t = sum(bal);
        List<Row> recent = jdbc.query(SEL + "where l.student_id = ? and l.institution_id = ? order by l.created_at desc, l.id desc limit 3", (rs, n) -> row(rs, ys), c.id(), inst());
        String[] g = jdbc.query("select guardian_name, guardian_phone from students where id = ?", (rs, n) -> new String[] { rs.getString(1), rs.getString(2) }, c.id()).stream().findFirst().orElse(new String[] { null, null });
        String teacher = c.sectionId() == null ? null : jdbc.query("select t.full_name from sections s join teachers t on t.id = s.teacher_id where s.id = ?", (rs, n) -> rs.getString(1), c.sectionId()).stream().findFirst().orElse(null);
        return new Overview(c, y.name(), c.className() == null ? "" : c.className() + (c.sectionName() == null ? "" : " - " + c.sectionName()), g[0], g[1], t.allowed(), t.used(), t.remaining(), t.pendingCount(), recent, bal, guidelines(), teacher);
    }

    @Transactional(readOnly = true)
    public StuLvDto.Balance balance(Long child, Long yearId) {
        Child c = stu.pick(child);
        Yr y = yearId == null ? currentYear() : years().stream().filter((x) -> x.id() == yearId).findFirst().orElseThrow(() -> ApiException.notFound("Academic year"));
        List<Bal> bal = balances(c.id(), y); Bal t = sum(bal);
        int a = Math.max(1, t.allowed());
        return new StuLvDto.Balance(c, y.name(), bal, t, Math.round(t.used() * 100f / a), Math.round(t.remaining() * 100f / a), Math.round(t.pendingDays() * 100f / a),
                List.of("Leave balance shown is for the academic year " + y.name() + ".", "Pending leave requests are held against your balance until they are decided.", "A medical certificate may be needed for medical leave of more than a few days.", "Leave policies may vary based on school rules.", "For any queries, please contact the class teacher or school administration."));
    }

    @Transactional(readOnly = true)
    public Options options(Long child) { Child c = stu.pick(child); Yr y = currentYear(); return new Options(c, y.name(), balances(c.id(), y), rules(), guidelines()); }

    @Transactional(readOnly = true)
    public Page list(Long child, String year, String type, String status, String q, int page, int size) {
        Child c = stu.pick(child); List<Yr> ys = years();
        StringBuilder w = new StringBuilder("where l.student_id = ? and l.institution_id = ?"); List<Object> a = new ArrayList<>(List.of(c.id(), inst()));
        if (year != null && !year.isBlank() && !year.equalsIgnoreCase("ALL")) {
            Yr y = null;
            if (year.equalsIgnoreCase("CUR")) y = currentYear();
            else { try { long yid = Long.parseLong(year.trim()); y = ys.stream().filter((x) -> x.id() == yid).findFirst().orElse(null); } catch (NumberFormatException ex) { throw ApiException.badRequest("Unknown academic year."); } }
            if (y != null) { w.append(" and l.from_date between ? and ?"); a.add(Date.valueOf(y.start())); a.add(Date.valueOf(y.end())); }
        }
        if (type != null && !type.isBlank() && !type.equals("ALL")) { w.append(" and l.leave_type = ?"); a.add(type.trim().toUpperCase(Locale.ROOT)); }
        if (status != null && !status.isBlank() && !status.equals("ALL")) { w.append(" and l.status = ?"); a.add(status.trim().toUpperCase(Locale.ROOT)); }
        if (q != null && !q.isBlank()) { w.append(" and (lower(coalesce(l.reason, '')) like ? or lower(l.leave_type) like ?)"); String p = "%" + q.trim().toLowerCase(Locale.ROOT).replace("%", "").replace("_", "") + "%"; a.add(p); a.add(p); }
        long total = jdbc.queryForObject("select count(*) from school_att_leaves l " + w, Long.class, a.toArray());
        int sz = Math.min(Math.max(size, 1), 50), pg = Math.max(page, 1);
        List<Object> a2 = new ArrayList<>(a); a2.add(sz); a2.add((pg - 1) * sz);
        List<Row> rows = jdbc.query(SEL + w + " order by l.from_date desc, l.id desc limit ? offset ?", (rs, n) -> row(rs, ys), a2.toArray());
        return new Page(rows, (int) total, pg, sz, ys.stream().map((x) -> new YearOpt(x.id(), x.name())).toList());
    }

    private String who(String email) {
        if (email == null) return null;
        List<String[]> r = jdbc.query("select u.role, (select t.full_name from teachers t where t.user_id = u.id limit 1) from users u where lower(u.email) = lower(?) limit 1", (rs, n) -> new String[] { rs.getString(1), rs.getString(2) }, email);
        if (r.isEmpty()) return email;
        String role = r.get(0)[0], name = r.get(0)[1];
        if ("TEACHER".equals(role)) return (name == null ? email : name) + " (Teacher)";
        if ("PARENT".equals(role) || "STUDENT".equals(role)) return email;
        return "School Administration";
    }

    @Transactional(readOnly = true)
    public Detail detail(Long child, Long id) {
        Child c = stu.pick(child); List<Yr> ys = years();
        List<Object[]> r = jdbc.query(SEL + "where l.id = ? and l.student_id = ? and l.institution_id = ?", (rs, n) -> new Object[] { row(rs, ys), rs.getString(8), rs.getTimestamp(9), rs.getString(10), rs.getString(6) }, id, c.id(), inst());
        if (r.isEmpty()) throw ApiException.notFound("Leave request");
        Row row = (Row) r.get(0)[0]; String by = who((String) r.get(0)[1]); Timestamp at = (Timestamp) r.get(0)[2]; String note = (String) r.get(0)[3];
        Doc doc = jdbc.query("select id, file_name, content_type, size_bytes from sleave_docs where leave_id = ? order by id limit 1", (rs, n) -> new Doc(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)), id).stream().findFirst().orElse(null);
        String st = row.status();
        List<Step> steps = new ArrayList<>();
        steps.add(new Step("Request Submitted", row.appliedOn(), "Leave request submitted by " + (c.self() ? c.name() : "parent for " + c.name()), null, "done"));
        if (st.equals("PENDING")) steps.add(new Step("Waiting for decision", null, "Your request is with the class teacher / school office.", null, "wait"));
        else if (st.equals("CANCELLED") && at == null) steps.add(new Step("Cancelled", null, "Request was cancelled.", null, "bad"));
        else steps.add(new Step(st.equals("APPROVED") ? "Approved" : st.equals("REJECTED") ? "Final Decision" : "Cancelled", stamp(at), (st.equals("APPROVED") ? "Approved by " : st.equals("REJECTED") ? "Rejected by " : "Cancelled by ") + (by == null ? "the school" : by), note, st.equals("APPROVED") ? "done" : "bad"));
        // balance for the type, before and after
        Yr y = ys.stream().filter((x) -> row.from().compareTo(x.start().toString()) >= 0 && row.from().compareTo(x.end().toString()) <= 0).findFirst().orElse(currentYear());
        List<Bal> bal = balances(c.id(), y);
        List<After> after = new ArrayList<>();
        for (Bal b : bal) {
            boolean mine = b.code().equals(row.type());
            int rem = b.allowed() - b.used() - b.pendingDays();
            int before = mine && (st.equals("APPROVED") || st.equals("PENDING")) ? rem + row.days() : Math.max(0, rem);
            String nt = !mine ? "No change" : st.equals("APPROVED") ? row.days() + " day" + (row.days() == 1 ? "" : "s") + " deducted" : st.equals("PENDING") ? row.days() + " day" + (row.days() == 1 ? "" : "s") + " held" : "No change";
            after.add(new After(b.label(), before, Math.max(0, mine && (st.equals("REJECTED") || st.equals("CANCELLED")) ? before : Math.max(0, rem)), nt));
        }
        String title = st.equals("APPROVED") ? "Leave Balance After Approval" : st.equals("PENDING") ? "Leave Balance (request pending)" : "Leave Balance (No change as request was " + st.toLowerCase(Locale.ROOT) + ")";
        return new Detail(row, c, c.className() == null ? "" : c.className() + (c.sectionName() == null ? "" : " - " + c.sectionName()), note, by, stamp(at), doc, steps, after, title);
    }

    // ------------------------------------------------------------------ apply

    private static String sniff(byte[] d) {
        if (d.length > 4 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F') return "application/pdf";
        if (d.length > 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return "image/png";
        if (d.length > 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) return "image/jpeg";
        return null;
    }
    private static String cleanName(String n) {
        String s = n == null ? "file" : n.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ ()-]", "_").trim();
        return s.isEmpty() ? "file" : s.length() > 150 ? s.substring(s.length() - 150) : s;
    }

    public Map<String, Object> apply(Long child, String typeIn, String fromIn, String toIn, String reasonIn, MultipartFile file) {
        Child c = stu.pick(child); Rules ru = rules(); Yr y = currentYear(); Map<String, Pol> pol = policy();
        Map<String, String> e = new LinkedHashMap<>();
        String type = typeIn == null ? "" : typeIn.trim().toUpperCase(Locale.ROOT);
        if (!pol.containsKey(type)) e.put("type", "Choose a leave type.");
        LocalDate from = null, to = null;
        try { from = LocalDate.parse(fromIn == null ? "" : fromIn.trim()); } catch (DateTimeParseException x) { e.put("from", "Pick the first day of leave."); }
        try { to = LocalDate.parse(toIn == null ? "" : toIn.trim()); } catch (DateTimeParseException x) { e.put("to", "Pick the last day of leave."); }
        String reason = clip(reasonIn, 500);
        if (reason == null) e.put("reason", "Tell the school why.");
        int n = 0;
        if (from != null && to != null) {
            n = days(from, to);
            if (to.isBefore(from)) e.put("to", "The last day can't be before the first day.");
            else if (from.isBefore(today().minusDays(ru.backdateDays()))) e.put("from", ru.backdateDays() == 0 ? "Leave can't be requested for past days." : "Leave can only be requested for the last " + ru.backdateDays() + " days or later.");
            else if (from.isAfter(today()) && ChronoUnit.DAYS.between(today(), from) < ru.advanceDays()) e.put("from", "Leave must be requested at least " + ru.advanceDays() + " day(s) in advance.");
            else if (n > ru.maxDays()) e.put("to", "A request can cover up to " + ru.maxDays() + " days.");
            else if (to.isAfter(today().plusYears(1))) e.put("to", "Pick a date within the next year.");
            else if (jdbc.queryForObject("select count(*) from school_att_leaves where student_id = ? and status in ('PENDING', 'APPROVED') and from_date <= ? and to_date >= ?", Long.class, c.id(), Date.valueOf(to), Date.valueOf(from)) > 0) e.put("from", "There is already a leave request for these dates.");
        }
        byte[] data = null; String ctype = null;
        if (file != null && !file.isEmpty()) {
            try { data = file.getBytes(); } catch (IOException x) { e.put("file", "The file couldn't be read."); }
            if (data != null) { if (data.length > MAX_BYTES) e.put("file", "The file must be 5 MB or smaller."); else { ctype = sniff(data); if (ctype == null) e.put("file", "Only PDF, JPG and PNG files are allowed."); } }
        }
        if (e.isEmpty() && pol.containsKey(type)) {
            Pol p = pol.get(type);
            if (p.docAfter() != null && n > p.docAfter() && data == null) e.put("file", "Attach a supporting document (e.g. medical certificate) for " + label(type) + " longer than " + p.docAfter() + " day(s).");
            Bal b = balances(c.id(), y).stream().filter((x) -> x.code().equals(type)).findFirst().orElse(null);
            LocalDate f = from, t = to;
            Req tmp = new Req(0, type, f, t, "PENDING");
            if (b != null && overlap(tmp, y) > b.remaining() && overlap(tmp, y) > 0) e.put("type", "Only " + b.remaining() + " day(s) of " + b.label() + " left this year. Choose another type or fewer days.");
        }
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        Long id = jdbc.queryForObject("insert into school_att_leaves (institution_id, student_id, leave_type, from_date, to_date, reason, created_by) values (?, ?, ?, ?, ?, ?, ?) returning id", Long.class, inst(), c.id(), type, Date.valueOf(from), Date.valueOf(to), reason, current.principal().email());
        if (data != null) jdbc.update("insert into sleave_docs (leave_id, institution_id, file_name, content_type, size_bytes, data) values (?, ?, ?, ?, ?, ?)", id, inst(), cleanName(file.getOriginalFilename()), ctype, data.length, data);
        audit.record("LEAVE_REQUESTED", "LEAVE", id, inst(), "Leave requested for " + c.name() + " (" + from + " to " + to + ") from the " + (c.self() ? "student" : "parent") + " portal");
        return Map.of("id", id);
    }

    @Transactional(readOnly = true)
    public Object[] file(Long child, Long fileId) {
        Child c = stu.pick(child);
        List<Object[]> r = jdbc.query("select d.file_name, d.content_type, d.data from sleave_docs d join school_att_leaves l on l.id = d.leave_id where d.id = ? and l.student_id = ? and l.institution_id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, fileId, c.id(), inst());
        if (r.isEmpty()) throw ApiException.notFound("File");
        return r.get(0);
    }

    /** Same rule as the older cancel endpoint: only a request that is still waiting. */
    public void cancel(Long child, Long id) {
        Child c = stu.pick(child);
        List<String> st = jdbc.query("select status from school_att_leaves where id = ? and student_id = ? and institution_id = ?", (rs, n) -> rs.getString(1), id, c.id(), inst());
        if (st.isEmpty()) throw ApiException.notFound("Leave request");
        if (!"PENDING".equals(st.get(0))) throw ApiException.conflict("Only a request that is still waiting for a decision can be cancelled. Ask the school office to change the rest.");
        jdbc.update("update school_att_leaves set status = 'CANCELLED', decided_by = ?, decided_at = now() where id = ?", current.principal().email(), id);
        audit.record("LEAVE_CANCELLED", "LEAVE", id, inst(), "Leave request cancelled for " + c.name() + " from the portal");
    }
}
